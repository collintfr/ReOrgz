//! A change that waits for approval, and how it reaches the notes.

use std::collections::{BTreeMap, HashMap};

use orgzly::text::{eq_ignore_case, is_blank, trim_end};
use orgzly::{DateTime, Document, Entry, Plan, Timestamp, merge};
use serde::{Deserialize, Serialize};

use super::ids::Shift;
use super::when;
use crate::notebook::{EntryRef, Notebook, find, is_ours, named};

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
#[cfg_attr(feature = "phone", derive(uniffi::Enum))]
pub enum ChangeKind {
    /// `notebook` is the new name, and `after` is the whole file.
    CreateNotebook,
    Create,
    Update,
    Move,
    Archive,
    Delete,
}

/// `before` is the entry's text when Thoughty suggested the change. If the entry differs later, the
/// change no longer applies.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct Change {
    pub kind: ChangeKind,
    pub notebook: String,
    #[serde(default)]
    pub target: Option<EntryRef>,
    #[serde(default)]
    pub parent: Option<EntryRef>,
    #[serde(default)]
    pub before: String,
    #[serde(default)]
    pub after: String,
    /// The date counts from the user's message, such as "in 5 min". It must still ring if the approval comes late.
    #[serde(default)]
    pub is_timer: bool,
}

/// New text for each notebook that changed. `shift` says where notes went, and `added` is how many
/// new ones came in at that place.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Done {
    pub documents: BTreeMap<String, Document>,
    pub shift: Shift,
    pub added: usize,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Refused {
    /// Both sides changed the same part, or the entry is gone.
    Expired,
    /// The edited text isn't one org entry.
    NotAnEntry,
}

fn same_as(entries: &[Entry], text: &str) -> bool {
    let plain = |entries: &[Entry]| {
        let first = entries[0].level();
        let raw: String = entries.iter().map(|e| e.with_level((e.level() + 1).saturating_sub(first)).terminated().raw().to_owned()).collect();
        trim_end(&raw).to_owned()
    };
    let old = Document::parse_with(text, entries[0].keywords().clone().into());
    !old.entries().is_empty() && plain(old.entries()) == plain(entries)
}

fn only(doc: &Document) -> Option<&Entry> {
    if let [one] = doc.entries() { Some(one) } else { None }
}

impl Change {
    /// A timer that ran out before the user approved it rings at the next minute.
    fn on_time(&self, now: DateTime) -> Option<Change> {
        let doc = Document::parse(&self.after);
        let entry = only(&doc).filter(|_| self.is_timer)?;
        let soon = when::whole_minute(now.plus_seconds(1)?);
        let late = |t: Option<Timestamp>| t.filter(|t| t.time.is_some() && t.start() <= now).map(|t| Timestamp { date: soon.date, time: Some(soon.time), ..t });
        let mut next = entry.clone();
        for (plan, stamp) in [(Plan::Scheduled, late(entry.scheduled())), (Plan::Deadline, late(entry.deadline()))] {
            if stamp.is_some() {
                next = next.with_plan(plan, stamp.as_ref());
            }
        }
        Some(Change { after: next.raw().to_owned(), ..self.clone() })
    }

    /// Makes an approved change.
    pub fn apply(&self, notebooks: &[Notebook], now: DateTime) -> Result<Done, Refused> {
        self.on_time(now).as_ref().unwrap_or(self).apply_now(notebooks, now)
    }

    fn apply_now(&self, notebooks: &[Notebook], now: DateTime) -> Result<Done, Refused> {
        if self.kind == ChangeKind::CreateNotebook {
            return self.create_notebook(notebooks);
        }
        let home = named(notebooks, &self.notebook).ok_or(Refused::Expired)?;
        if self.kind == ChangeKind::Create {
            return self.create(home);
        }
        let found = self.target.as_ref().and_then(|t| find(notebooks, t)).ok_or(Refused::Expired)?;
        let (doc, name) = (&found.notebook.doc, &found.notebook.name);
        let run = doc.subtree(found.index);
        let went = |to: Option<String>, at: usize| Shift { source: name.clone(), from: run.clone(), to, at };
        let done = |documents: Vec<(&String, Document)>, shift: Shift| Done {
            documents: documents.into_iter().map(|(name, doc)| (name.clone(), doc)).collect(),
            shift,
            added: 0,
        };
        Ok(match self.kind {
            ChangeKind::CreateNotebook | ChangeKind::Create => unreachable!("handled above"),
            ChangeKind::Update => {
                let edited = self.update(found.entry(), doc)?;
                done(vec![(name, doc.replace(found.index, edited))], Shift { from: 0..0, ..went(Some(name.clone()), 0) })
            }
            ChangeKind::Delete => {
                if !same_as(doc.subtree_entries(found.index), &self.before) {
                    return Err(Refused::Expired);
                }
                done(vec![(name, doc.remove(found.index))], went(None, 0))
            }
            ChangeKind::Archive => {
                let target = doc.archive_target(found.index, name).file_name;
                let moved = doc.archive(found.index, name, named(notebooks, &target).map(|n| &n.doc), now);
                done(vec![(&target, moved.archive), (name, moved.source)], went(Some(target.clone()), moved.at))
            }
            ChangeKind::Move => {
                let under = match &self.parent {
                    None => None,
                    Some(p) => {
                        if p.notebook == *name && found.notebook.find(p).is_some_and(|i| run.contains(&i)) {
                            return Err(Refused::Expired);
                        }
                        // Taking the note out can change which of two equal parents this is, so find it by its place.
                        let i = home.find(p).ok_or(Refused::Expired)?;
                        Some(if home.name == *name && i >= run.end { i - run.len() } else { i })
                    }
                };
                let left = doc.remove(found.index);
                let into = if home.name == *name { &left } else { &home.doc };
                let at = into.end(under);
                let joined = into.append(under, doc.subtree_entries(found.index));
                done(vec![(name, left), (&home.name, joined)], went(Some(home.name.clone()), at))
            }
        })
    }

    /// True if a notebook has this name already. Some systems see no difference between small and capital letters.
    pub(super) fn is_taken(&self, notebooks: &[Notebook]) -> bool {
        self.kind == ChangeKind::CreateNotebook && notebooks.iter().any(|n| eq_ignore_case(&n.name, &self.notebook))
    }

    fn create_notebook(&self, notebooks: &[Notebook]) -> Result<Done, Refused> {
        if self.is_taken(notebooks) || !is_ours(&self.notebook) {
            return Err(Refused::Expired);
        }
        let (name, doc) = (&self.notebook, Document::parse(&self.after));
        let shift = Shift { source: name.clone(), from: 0..0, to: Some(name.clone()), at: 0 };
        Ok(Done { added: doc.entries().len(), documents: BTreeMap::from([(name.clone(), doc)]), shift })
    }

    fn create(&self, home: &Notebook) -> Result<Done, Refused> {
        let added = Document::parse_with(&self.after, home.doc.keywords());
        if added.entries().is_empty() || !is_blank(added.preamble()) {
            return Err(Refused::NotAnEntry);
        }
        let under = self.parent.as_ref().map(|p| home.find(p).ok_or(Refused::Expired)).transpose()?;
        let at = home.doc.end(under);
        Ok(Done {
            documents: BTreeMap::from([(home.name.clone(), home.doc.append(under, added.entries()))]),
            shift: Shift { source: home.name.clone(), from: 0..0, to: Some(home.name.clone()), at },
            added: added.entries().len(),
        })
    }

    /// The new text for an entry that is now `current`.
    fn update(&self, current: &Entry, doc: &Document) -> Result<Entry, Refused> {
        let edited = Document::parse_with(&self.after, doc.keywords());
        let mine = only(&edited).filter(|_| is_blank(edited.preamble())).ok_or(Refused::NotAnEntry)?;
        let before = Document::parse_with(&self.before, doc.keywords());
        let Some(old) = only(&before) else { return Ok(mine.clone()) };
        if same_as(std::slice::from_ref(current), &self.before) {
            return Ok(if mine.level() == old.level() { mine.with_level(current.level()) } else { mine.clone() });
        }
        // The note changed since the suggestion, so keep both changes if they fit together.
        let level = |e: &Entry| e.with_level(1).terminated().raw().to_owned();
        let merged = merge::merge(Some(&level(old)), &level(mine), &level(current), &HashMap::new(), &doc.keywords());
        let joined = Document::parse_with(&merged.text, doc.keywords());
        only(&joined).filter(|_| merged.conflicts.is_empty()).map(|e| e.with_level(current.level())).ok_or(Refused::Expired)
    }
}
