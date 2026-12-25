//! What a suggestion changes, in the parts that a person knows.

use orgzly::diff::{self, DiffLine, Side};
use orgzly::text::lines;
use orgzly::{Date, Document, Entry, Timestamp};

use super::change::{Change, ChangeKind};

/// The parts of a note that have one value.
#[derive(Clone, Debug, PartialEq, Eq)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct Face {
    pub title: String,
    pub state: Option<String>,
    pub priority: Option<char>,
    pub start: Option<Timestamp>,
    pub due: Option<Timestamp>,
    pub last_date: Option<Date>,
}

impl Face {
    fn of(e: &Entry) -> Face {
        Face {
            title: e.title().to_owned(),
            state: e.state().map(str::to_owned),
            priority: e.priority(),
            start: e.scheduled(),
            due: e.deadline(),
            last_date: e.repeat_until(),
        }
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct TagChange {
    pub tag: String,
    pub side: Side,
}

#[derive(Clone, Debug, PartialEq, Eq)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct PropertyChange {
    pub name: String,
    pub old: Option<String>,
    pub new: Option<String>,
}

/// A change to one note: title, dates, tags and text. For a new note, `old` and `new` are the same.
#[derive(Clone, Debug, PartialEq, Eq)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct Preview {
    pub old: Face,
    pub new: Face,
    pub tags: Vec<TagChange>,
    pub properties: Vec<PropertyChange>,
    pub text: Vec<DiffLine>,
    /// Notes under this one. They move or go with it.
    pub inside: usize,
}

impl Preview {
    pub fn of(change: &Change) -> Option<Preview> {
        let (old, new) = (Document::parse(&change.before), Document::parse(&change.after));
        let (old, new) = (old.entries(), new.entries());
        let b = new.first().or(old.first())?;
        let a = if change.kind == ChangeKind::Update { old.first().unwrap_or(b) } else { b };
        Some(Preview { inside: old.len().max(new.len()) - 1, ..Preview::between(a, b) })
    }

    pub fn between(a: &Entry, b: &Entry) -> Preview {
        let mut names: Vec<String> = Vec::new();
        for name in a.properties().iter().chain(&b.properties()).map(|p| p.name.to_uppercase()) {
            if name != "REPEAT_UNTIL" && !names.contains(&name) {
                names.push(name);
            }
        }
        let tag = |tag: &String, side| TagChange { tag: tag.clone(), side };
        let kept = a.tags().iter().map(|t| tag(t, if b.tags().contains(t) { Side::Same } else { Side::Removed }));
        let added = b.tags().iter().filter(|t| !a.tags().contains(t)).map(|t| tag(t, Side::Added));
        let value = |e: &Entry, name: &str| e.property(name).map(str::to_owned);
        let (old, new) = (a.text(), b.text());
        let text = if old.is_empty() && new.is_empty() {
            Vec::new()
        } else if old == new {
            lines(&old).into_iter().map(|l| DiffLine { side: Side::Same, text: l.to_owned() }).collect()
        } else {
            diff::lines(&old, &new)
        };
        Preview {
            old: Face::of(a),
            new: Face::of(b),
            tags: kept.chain(added).collect(),
            properties: names.into_iter().map(|n| PropertyChange { old: value(a, &n), new: value(b, &n), name: n }).collect(),
            text,
            inside: 0,
        }
    }

    pub fn changes_text(&self) -> bool {
        self.text.iter().any(|l| l.side != Side::Same)
    }

    pub fn is_empty(&self) -> bool {
        self.old == self.new && self.tags.iter().all(|t| t.side == Side::Same) && self.properties.iter().all(|p| p.old == p.new) && !self.changes_text()
    }
}
