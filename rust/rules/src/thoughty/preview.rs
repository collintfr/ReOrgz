//! What a suggestion changes, in the parts that a person knows.

use orgzly::diff::{self, DiffLine, Side};
use orgzly::text::lines;
use orgzly::{Date, Document, Entry, Timestamp};

use super::change::{Change, ChangeKind};

/// An old and a new value. For a new note, both are the same.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Values<T> {
    pub old: T,
    pub new: T,
}

impl<T: PartialEq> Values<T> {
    fn of<'e>(a: &'e Entry, b: &'e Entry, get: impl Fn(&'e Entry) -> T) -> Values<T> {
        Values { old: get(a), new: get(b) }
    }

    pub fn changed(&self) -> bool {
        self.old != self.new
    }
}

/// A change to one note: title, dates, tags and text.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Preview {
    pub title: Values<String>,
    pub state: Values<Option<String>>,
    pub priority: Values<Option<char>>,
    pub start: Values<Option<Timestamp>>,
    pub due: Values<Option<Timestamp>>,
    pub last_date: Values<Option<Date>>,
    pub tags: Vec<(String, Side)>,
    pub properties: Vec<(String, Values<Option<String>>)>,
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
        let kept = a.tags().iter().map(|t| (t.clone(), if b.tags().contains(t) { Side::Same } else { Side::Removed }));
        let added = b.tags().iter().filter(|t| !a.tags().contains(t)).map(|t| (t.clone(), Side::Added));
        let (old, new) = (a.text(), b.text());
        let text = if old.is_empty() && new.is_empty() {
            Vec::new()
        } else if old == new {
            lines(&old).into_iter().map(|l| DiffLine { side: Side::Same, text: l.to_owned() }).collect()
        } else {
            diff::lines(&old, &new)
        };
        Preview {
            title: Values::of(a, b, |e| e.title().to_owned()),
            state: Values::of(a, b, |e| e.state().map(str::to_owned)),
            priority: Values::of(a, b, Entry::priority),
            start: Values::of(a, b, Entry::scheduled),
            due: Values::of(a, b, Entry::deadline),
            last_date: Values::of(a, b, Entry::repeat_until),
            tags: kept.chain(added).collect(),
            properties: names.into_iter().map(|n| (n.clone(), Values::of(a, b, |e| e.property(&n).map(str::to_owned)))).collect(),
            text,
            inside: 0,
        }
    }

    pub fn changes_text(&self) -> bool {
        self.text.iter().any(|l| l.side != Side::Same)
    }

    pub fn is_empty(&self) -> bool {
        let is_same = !(self.title.changed()
            || self.state.changed()
            || self.priority.changed()
            || self.start.changed()
            || self.due.changed()
            || self.last_date.changed());
        is_same && self.tags.iter().all(|t| t.1 == Side::Same) && !self.properties.iter().any(|p| p.1.changed()) && !self.changes_text()
    }
}
