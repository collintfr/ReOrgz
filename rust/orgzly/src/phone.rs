//! What the app on the phone can call. UniFFI turns this file into Kotlin code, in the package
//! `com.collintfr.orgzly`. `uniffi.toml` says which Kotlin type stands for each date and time.
//!
//! An [`Entry`] goes to Kotlin as plain data, so a screen can read it without a call. A
//! [`Document`] stays here, and Kotlin holds a handle to it.

use std::collections::{BTreeMap, HashMap};
use std::hash::{Hash, Hasher};
use std::ops::Range;
use std::sync::Arc;

use crate::entry::clean_tag;
use crate::text::{byte_at, split_lines, utf16_len};
use crate::{Arranged, Date, DateTime, Document, Entry, Heading, Keep, Keywords, MergeResult, Plan, Property, Time, TimeRange, Timestamp, Way};
use crate::{actions, diff, editing, merge};

uniffi::custom_type!(usize, i32, { remote, try_lift: |n| Ok(n.try_into()?), lower: |n| i32::try_from(n).unwrap_or(i32::MAX) });
uniffi::custom_type!(Date, i64, { try_lift: |days| Date::EPOCH.plus_days(days).ok_or_else(|| uniffi::deps::anyhow::anyhow!("no such day: {days}")), lower: |d| d.days_since_epoch() });
uniffi::custom_type!(Time, i64, { try_lift: |n| Time::from_nanos(n).ok_or_else(|| uniffi::deps::anyhow::anyhow!("no such time: {n}")), lower: |t| t.nanos() });
uniffi::custom_type!(DateTime, String, { try_lift: |t| DateTime::parse(&t).ok_or_else(|| uniffi::deps::anyhow::anyhow!("no such time: {t}")), lower: |t| t.to_string() });
uniffi::custom_type!(Entry, EntryData, { try_lift: |e| Ok(Entry::parse(&e.raw, &e.keywords.into())), lower: |e| EntryData::from(e) });
uniffi::custom_type!(Document, Arc<DocumentHandle>, { try_lift: |d| Ok(d.0.clone()), lower: |d| Arc::new(DocumentHandle(d)) });

/// One heading and the text under it. `raw` is the exact source, and the rest comes from it. To
/// change an entry, call a function that starts with "with". A copy with other fields has no effect.
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct EntryData {
    pub raw: String,
    pub level: usize,
    pub state: Option<String>,
    pub priority: Option<String>,
    pub title: String,
    pub tags: Vec<String>,
    pub scheduled: Option<Timestamp>,
    pub deadline: Option<Timestamp>,
    pub closed: Option<Timestamp>,
    pub properties: Vec<Property>,
    /// Active dates in the title and body.
    pub events: Vec<TimeRange>,
    pub body: String,
    /// The body without blank lines around it.
    pub text: String,
    pub keywords: Keywords,
    pub is_done: bool,
    pub is_open: bool,
    pub repeat_until: Option<Date>,
    /// The notebook that an archived entry came from.
    pub archived_from: Option<String>,
}

impl From<Entry> for EntryData {
    fn from(e: Entry) -> EntryData {
        EntryData {
            raw: e.raw().to_owned(),
            level: e.level(),
            state: e.state().map(str::to_owned),
            priority: e.priority().map(String::from),
            title: e.title().to_owned(),
            tags: e.tags().to_vec(),
            scheduled: e.scheduled(),
            deadline: e.deadline(),
            closed: e.closed(),
            properties: e.properties(),
            events: e.events(),
            body: e.body().to_owned(),
            text: e.text(),
            keywords: e.keywords().clone(),
            is_done: e.is_done(),
            is_open: e.is_open(),
            repeat_until: e.repeat_until(),
            archived_from: e.archived_from().map(str::to_owned),
        }
    }
}

impl EntryData {
    fn entry(&self) -> Entry {
        Entry::parse(&self.raw, &self.keywords.clone().into())
    }

    fn heading(&self, change: impl FnOnce(&mut Heading)) -> Entry {
        let entry = self.entry();
        let mut heading = entry.heading().clone();
        change(&mut heading);
        entry.with_heading(heading)
    }
}

#[uniffi::export]
impl EntryData {
    /// The first property with this name, in small or capital letters.
    pub fn property(&self, name: &str) -> Option<String> {
        self.entry().property(name).map(str::to_owned)
    }

    pub fn with_title(&self, title: String) -> Entry {
        self.heading(|h| h.title = title)
    }

    pub fn with_state(&self, state: Option<String>) -> Entry {
        self.heading(|h| h.state = state)
    }

    pub fn with_priority(&self, priority: Option<String>) -> Entry {
        self.heading(|h| h.priority = priority.and_then(|p| p.chars().next()))
    }

    pub fn with_tags(&self, tags: Vec<String>) -> Entry {
        self.heading(|h| h.tags = tags)
    }

    /// Sets a date, or takes it away if `stamp` is null.
    pub fn with_plan(&self, plan: Plan, stamp: Option<Timestamp>) -> Entry {
        self.entry().with_plan(plan, stamp.as_ref())
    }

    pub fn with_repeat_until(&self, date: Option<Date>) -> Entry {
        self.entry().with_repeat_until(date)
    }

    /// Sets a property, or takes it away if `value` is null.
    pub fn with_property(&self, name: &str, value: Option<String>) -> Entry {
        self.entry().with_property(name, value.as_deref())
    }

    pub fn with_text(&self, text: &str) -> Entry {
        self.entry().with_text(text)
    }

    pub fn with_body(&self, body: &str) -> Entry {
        self.entry().with_body(body)
    }

    pub fn with_keywords(&self, keywords: Keywords) -> Entry {
        self.entry().with_keywords(&keywords.into())
    }

    /// Ticks or clears the checkbox on a line of the body.
    pub fn toggle_checkbox(&self, line: usize) -> Entry {
        self.entry().toggle_checkbox(line)
    }
}

/// Makes a new entry without text.
#[uniffi::export]
pub fn create_entry(title: String, tags: Vec<String>, keywords: Keywords) -> Entry {
    let empty = Entry::parse("* \n", &keywords.into());
    empty.with_heading(Heading { tags, ..Heading::titled(title) })
}

/// Turns any text into a valid tag, or returns null if nothing is left.
#[uniffi::export(name = "cleanTag")]
pub fn tag_from(text: &str) -> Option<String> {
    clean_tag(text)
}

#[uniffi::export]
pub fn default_keywords() -> Keywords {
    Keywords::default()
}

#[uniffi::export]
impl Keywords {
    #[uniffi::method(name = "isDoneState")]
    pub fn finishes(&self, state: Option<String>) -> bool {
        self.is_done(state.as_deref())
    }
}

/// An org file. Nothing changes it. Each edit gives a new one.
#[derive(Debug, PartialEq, Eq, uniffi::Object)]
#[uniffi::export(Eq, Hash)]
pub struct DocumentHandle(Document);

impl Hash for DocumentHandle {
    fn hash<H: Hasher>(&self, state: &mut H) {
        self.0.text().hash(state);
    }
}

#[derive(uniffi::Record)]
pub struct Archive {
    pub source: Document,
    pub archive: Document,
}

/// `archives` holds each archive file that changed. `stayed` counts finished entries with open tasks inside.
#[derive(uniffi::Record)]
pub struct Sweep {
    pub source: Document,
    pub archives: HashMap<String, Document>,
    pub moved: usize,
    pub stayed: usize,
}

/// A document after a move. `order` holds the old place of each entry.
#[derive(uniffi::Record)]
pub struct Moved {
    pub doc: Document,
    pub order: Vec<usize>,
}

#[uniffi::export]
impl DocumentHandle {
    #[uniffi::constructor]
    pub fn parse(text: &str) -> DocumentHandle {
        DocumentHandle(Document::parse(text))
    }

    pub fn text(&self) -> String {
        self.0.text()
    }

    /// The text before the first heading.
    pub fn preamble(&self) -> String {
        self.0.preamble().to_owned()
    }

    pub fn keywords(&self) -> Keywords {
        (*self.0.keywords()).clone()
    }

    pub fn title(&self) -> Option<String> {
        self.0.title().map(str::to_owned)
    }

    /// Sets a "#+NAME:" line, or takes it away if `value` is null.
    pub fn with_setting(&self, name: &str, value: Option<String>) -> Document {
        self.0.with_setting(name, value.as_deref())
    }

    pub fn size(&self) -> usize {
        self.0.entries().len()
    }

    /// Copies one entry to Kotlin.
    pub fn entry(&self, index: usize) -> Entry {
        self.0.entries()[index].clone()
    }

    /// Copies every entry to Kotlin. Keep the result if you need it again.
    pub fn entries(&self) -> Vec<Entry> {
        self.0.entries().to_vec()
    }

    pub fn parent_of(&self, index: usize) -> Option<usize> {
        self.0.parent_of(index)
    }

    pub fn children_of(&self, index: usize) -> Vec<usize> {
        self.0.children_of(index)
    }

    /// The place just after everything under `index`.
    pub fn end_of(&self, index: usize) -> usize {
        self.0.end(Some(index))
    }

    /// For each entry, the place just after everything under it.
    pub fn ends(&self) -> Vec<usize> {
        (0..self.size()).map(|i| self.end_of(i)).collect()
    }

    /// The source text of an entry and everything under it.
    pub fn subtree_text(&self, index: usize) -> String {
        self.0.subtree_entries(index).iter().map(Entry::raw).collect()
    }

    /// Only the entries that aren't inside another one in `indices`, in order.
    pub fn tops(&self, indices: Vec<usize>) -> Vec<usize> {
        self.0.tops(&indices)
    }

    pub fn replace(&self, index: usize, entry: Entry) -> Document {
        self.0.replace(index, entry)
    }

    /// Replaces an entry and everything under it with `text`. Returns null if the text has no
    /// heading, or has words before the first one.
    pub fn replace_subtree(&self, index: usize, text: &str) -> Option<Document> {
        let added = Document::parse_with(text, self.0.keywords());
        let is_plain = !added.entries().is_empty() && crate::text::is_blank(added.preamble());
        is_plain.then(|| self.0.splice(self.0.subtree(index), added.entries().iter().map(Entry::terminated).collect()))
    }

    /// Adds an entry as the last child of `parent`, or at the end of the file.
    pub fn append(&self, parent: Option<usize>, entry: Entry) -> Document {
        self.0.append(parent, &[entry])
    }

    /// Adds a copy of an entry from another document, with everything under it.
    pub fn append_from(&self, parent: Option<usize>, from: Document, index: usize) -> Document {
        self.0.append(parent, from.subtree_entries(index))
    }

    pub fn remove(&self, index: usize) -> Document {
        self.0.remove(index)
    }

    /// Moves several entries together, each with everything under it.
    pub fn arrange(&self, indices: Vec<usize>, way: Way) -> Moved {
        let Arranged { doc, order } = self.0.arrange(&indices, way);
        Moved { doc, order }
    }

    pub fn change_state(&self, index: usize, state: Option<String>, now: DateTime) -> Document {
        self.0.change_state(index, state.as_deref(), now)
    }

    /// The file that an entry goes to when you archive it.
    pub fn archive_file(&self, index: usize, file: &str) -> String {
        self.0.archive_target(index, file).file_name
    }

    pub fn archive(&self, index: usize, file: &str, archive: Option<Document>, now: DateTime) -> Archive {
        let actions::Archived { source, archive, .. } = self.0.archive(index, file, archive.as_ref(), now);
        Archive { source, archive }
    }

    /// Archives every finished task, except those that hold open tasks.
    pub fn sweep(&self, file: &str, archives: HashMap<String, Document>, now: DateTime) -> Sweep {
        let done = self.0.sweep(file, &archives.into_iter().collect::<BTreeMap<_, _>>(), now);
        Sweep { source: done.source, archives: done.archives.into_iter().collect(), moved: done.moved, stayed: done.stayed }
    }

    /// Moves an entry from this archive back to `notebook`.
    pub fn restore(&self, index: usize, notebook: Document) -> Archive {
        let actions::Archived { source, archive, .. } = self.0.restore(index, &notebook);
        Archive { source, archive }
    }
}

#[uniffi::export]
impl Timestamp {
    /// The date after `steps` repeats.
    #[uniffi::method(name = "shift")]
    pub fn moved(&self, steps: i64) -> Timestamp {
        self.shift(steps)
    }

    /// The date after you finish the task at `now`.
    #[uniffi::method(name = "afterDone")]
    pub fn finished(&self, now: DateTime) -> Timestamp {
        self.after_done(now)
    }
}

/// An active date with no time and no repeat.
#[uniffi::export]
pub fn date_stamp(date: Date) -> Timestamp {
    Timestamp::on(date)
}

/// The kind of date that org writes when something happened.
#[uniffi::export]
pub fn inactive_stamp(at: DateTime) -> Timestamp {
    Timestamp::inactive(at)
}

/// Joins two edited copies of a notebook. `text` uses "mine" for every conflict that has no choice yet.
#[uniffi::export(name = "merge", default(choices))]
pub fn merge_texts(base: Option<String>, mine: &str, theirs: &str, choices: HashMap<String, Keep>) -> MergeResult {
    merge(base.as_deref(), mine, theirs, &choices, &Arc::default())
}

#[uniffi::export]
pub fn diff_lines(before: &str, after: &str) -> Vec<diff::DiffLine> {
    diff::lines(before, after)
}

/// A place in a text, counted as Kotlin counts. `end` is just after the last character.
#[derive(uniffi::Record)]
pub struct Span {
    pub start: usize,
    pub end: usize,
    pub style: editing::Style,
}

#[derive(uniffi::Record)]
pub struct Suggestion {
    pub label: String,
    /// Goes in place of the text from `start` to `end`.
    pub text: String,
    pub start: usize,
    pub end: usize,
}

/// Turns places that count bytes into places that count UTF-16 units. It walks the text once if the places come in order.
struct Places<'a> {
    text: &'a str,
    byte: usize,
    unit: usize,
}

impl<'a> Places<'a> {
    fn of(text: &'a str) -> Places<'a> {
        Places { text, byte: 0, unit: 0 }
    }

    fn unit(&mut self, byte: usize) -> usize {
        self.unit = if byte >= self.byte { self.unit + utf16_len(&self.text[self.byte..byte]) } else { self.unit - utf16_len(&self.text[byte..self.byte]) };
        self.byte = byte;
        self.unit
    }

    fn range(&mut self, bytes: &Range<usize>) -> (usize, usize) {
        (self.unit(bytes.start), self.unit(bytes.end))
    }
}

/// The colors of org text in the editor.
#[uniffi::export]
pub fn highlight(text: &str, keywords: Keywords) -> Vec<Span> {
    let mut places = Places::of(text);
    let span = |s: editing::Span| {
        let (start, end) = places.range(&s.range);
        Span { start, end, style: s.style }
    };
    editing::spans(text, &keywords.into()).into_iter().map(span).collect()
}

/// Finds likely mistakes in org text.
#[uniffi::export]
pub fn check_text(text: &str, keywords: Keywords) -> Vec<editing::Warning> {
    editing::check(text, &keywords.into())
}

/// Suggests what fits at `cursor`.
#[uniffi::export]
pub fn suggest(text: &str, cursor: usize, words: &editing::Vocabulary) -> Vec<Suggestion> {
    let mut places = Places::of(text);
    let offer = |s: editing::Suggestion| {
        let (start, end) = places.range(&s.replace);
        Suggestion { label: s.label, text: s.text, start, end }
    };
    editing::suggest(text, byte_at(text, cursor), words, 8).into_iter().map(offer).collect()
}

/// Splits text into lines and keeps each line break.
#[uniffi::export(name = "splitLines")]
pub fn lines_of(text: &str) -> Vec<String> {
    split_lines(text).into_iter().map(str::to_owned).collect()
}
