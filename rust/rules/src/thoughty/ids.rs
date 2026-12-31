//! The ids that Thoughty uses for notes. An id stays with its note when the note moves or changes.

use std::collections::{HashMap, HashSet};
use std::ops::Range;

use orgzly::Entry;
use orgzly::text::{is_blank, trim};
use serde::{Deserialize, Serialize};

use crate::notebook::{EntryRef, Found, Notebook, find, find_handle, named};

/// An id that Thoughty knows, and the note it stands for. `head` and `rest` are short prints of the
/// note's heading and of everything under it. They find the note again after it moves.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct KnownId {
    pub id: String,
    #[serde(rename = "ref")]
    pub entry_ref: EntryRef,
    #[serde(default)]
    pub head: i32,
    #[serde(default)]
    pub rest: i32,
}

/// Says where entries went after a change: the run `from` left its notebook and now starts at `at` in `to`.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Shift {
    pub source: String,
    pub from: Range<usize>,
    pub to: Option<String>,
    pub at: usize,
}

impl Shift {
    /// The new place of an entry, or `None` if it is gone. `added` entries came in from outside.
    pub fn place(&self, notebook: &str, index: usize, added: usize) -> Option<(String, usize)> {
        let was_here = notebook == self.source;
        if was_here && self.from.contains(&index) {
            return self.to.clone().map(|to| (to, self.at + index - self.from.start));
        }
        let left = if was_here && index >= self.from.end { index - self.from.len() } else { index };
        let is_pushed = self.to.as_deref() == Some(notebook) && left >= self.at;
        Some((notebook.to_owned(), if is_pushed { left + self.from.len() + added } else { left }))
    }
}

/// An id without the brackets that lists show around it. Models often copy those too.
pub(super) fn bare(id: &str) -> &str {
    trim(id).trim_matches(['[', ']'])
}

/// Java's `hashCode`, because the phone saves these prints with each chat.
pub(super) fn hash(text: &str) -> i32 {
    text.encode_utf16().fold(0_i32, |h, c| h.wrapping_mul(31).wrapping_add(i32::from(c)))
}

fn hash_all(parts: impl IntoIterator<Item = i32>) -> i32 {
    parts.into_iter().fold(1_i32, |h, part| h.wrapping_mul(31).wrapping_add(part))
}

/// The stars and spaces before tags change when a note moves, so this leaves them out.
fn head(e: &Entry) -> i32 {
    hash_all([e.state().map_or(0, hash), e.priority().map_or(0, |p| p as i32), hash(e.title()), hash_all(e.tags().iter().map(|t| hash(t)))])
}

fn below(e: &Entry) -> String {
    [e.planning(), e.drawer(), &e.text()].concat()
}

impl KnownId {
    pub fn new(id: &str, found: Found) -> KnownId {
        KnownId::at(id, &found.entry_ref(), &Print::of(found.entry()))
    }

    fn at(id: &str, entry_ref: &EntryRef, print: &Print) -> KnownId {
        KnownId { id: id.to_owned(), entry_ref: entry_ref.clone(), head: print.head, rest: print.rest }
    }
}

struct Print {
    head: i32,
    rest: i32,
    has_text: bool,
}

impl Print {
    fn of(e: &Entry) -> Print {
        let below = below(e);
        Print { head: head(e), rest: hash(&below), has_text: !is_blank(&below) }
    }

    fn fits(&self, k: &KnownId) -> bool {
        self.head == k.head && self.rest == k.rest
    }
}

/// Points each id at its note again, after any app changed the notes.
pub fn refresh(ids: &[KnownId], notebooks: &[Notebook]) -> Vec<KnownId> {
    if ids.is_empty() {
        return Vec::new();
    }
    let places: Vec<(EntryRef, Print)> = notebooks.iter().flat_map(Notebook::places).map(|f| (f.entry_ref(), Print::of(f.entry()))).collect();
    let by_ref: HashMap<&EntryRef, &Print> = places.iter().map(|(r, p)| (r, p)).collect();
    let mut search = Search { ids, places: &places, found: HashMap::new(), taken: HashSet::new() };
    for k in ids {
        if let Some(print) = by_ref.get(&k.entry_ref).filter(|p| p.fits(k)) {
            search.take(k, &k.entry_ref, print);
        }
    }
    // Only one note has this path, so it is the same note with a change inside it. If its text
    // belongs to another id, then that note took this place.
    for k in search.left() {
        let Some(print) = by_ref.get(&k.entry_ref) else { continue };
        let is_other = search.left().iter().any(|o| o.id != k.id && print.fits(o));
        let is_only = k.entry_ref.copy == 0 && !by_ref.contains_key(&EntryRef { copy: 1, ..k.entry_ref.clone() });
        if is_only && !is_other && !search.taken.contains(&k.entry_ref) {
            search.take(k, &k.entry_ref, print);
        }
    }
    search.run(|k, _, print| print.fits(k), false);
    search.run(|k, entry_ref, _| *entry_ref == k.entry_ref, false);
    // The same text under another title is a renamed note.
    search.run(|k, _, print| print.has_text && print.rest == k.rest, true);
    ids.iter().map(|k| search.found.remove(k.id.as_str()).unwrap_or_else(|| k.clone())).collect()
}

struct Search<'a> {
    ids: &'a [KnownId],
    places: &'a [(EntryRef, Print)],
    found: HashMap<&'a str, KnownId>,
    taken: HashSet<EntryRef>,
}

impl<'a> Search<'a> {
    fn left(&self) -> Vec<&'a KnownId> {
        self.ids.iter().filter(|k| !self.found.contains_key(k.id.as_str())).collect()
    }

    fn take(&mut self, k: &'a KnownId, entry_ref: &EntryRef, print: &Print) {
        self.taken.insert(entry_ref.clone());
        self.found.insert(&k.id, KnownId::at(&k.id, entry_ref, print));
    }

    fn run(&mut self, test: impl Fn(&KnownId, &EntryRef, &Print) -> bool, only_one: bool) {
        for k in self.left() {
            let hits: Vec<_> = self.places.iter().filter(|(r, p)| !self.taken.contains(r) && test(k, r, p)).collect();
            let best = hits.iter().find(|h| h.0.notebook == k.entry_ref.notebook).or(hits.first());
            if let Some((entry_ref, print)) = best.filter(|_| !only_one || hits.len() == 1) {
                self.take(k, entry_ref, print);
            }
        }
    }
}

/// Follows a note through a change that Thoughty made, where the new place of each note is certain.
pub fn follow(entry_ref: &EntryRef, before: &[Notebook], after: &[Notebook], shift: &Shift, added: usize) -> Option<EntryRef> {
    let old = find(before, entry_ref)?;
    let (name, index) = shift.place(&entry_ref.notebook, old.index, added)?;
    let notebook = named(after, &name)?;
    (index < notebook.doc.entries().len()).then(|| notebook.entry_ref(index))
}

/// Gives out ids for one tool call and looks them up. `known` holds the old ids and the new ones.
#[derive(Clone, Debug)]
pub struct IdBook<'a> {
    notebooks: &'a [Notebook],
    known: Vec<KnownId>,
    by_id: HashMap<String, usize>,
    by_ref: HashMap<EntryRef, String>,
}

impl<'a> IdBook<'a> {
    pub fn new(ids: &[KnownId], notebooks: &'a [Notebook]) -> IdBook<'a> {
        let mut book = IdBook { notebooks, known: Vec::new(), by_id: HashMap::new(), by_ref: HashMap::new() };
        for k in ids {
            book.add(k.clone());
        }
        book
    }

    fn add(&mut self, k: KnownId) {
        self.by_ref.insert(k.entry_ref.clone(), k.id.clone());
        match self.by_id.get(&k.id) {
            Some(&at) => self.known[at] = k,
            None => {
                self.by_id.insert(k.id.clone(), self.known.len());
                self.known.push(k);
            }
        }
    }

    pub fn known(self) -> Vec<KnownId> {
        self.known
    }

    pub fn of(&mut self, found: Found) -> String {
        let entry_ref = found.entry_ref();
        if let Some(id) = self.by_ref.get(&entry_ref) {
            return id.clone();
        }
        // A note that moved here can already use this id, so try the next one.
        let id = (0..)
            .map(|i| if i == 0 { entry_ref.handle() } else { EntryRef { copy: entry_ref.copy + 1000 * i, ..entry_ref.clone() }.handle() })
            .find(|id| !self.by_id.contains_key(id))
            .expect("there is always another id");
        self.add(KnownId::new(&id, found));
        id
    }

    pub fn of_ref(&mut self, entry_ref: &EntryRef) -> String {
        match find(self.notebooks, entry_ref) {
            Some(found) => self.of(found),
            None => entry_ref.handle(),
        }
    }

    pub fn find(&self, id: &str) -> Option<Found<'a>> {
        match self.by_id.get(id) {
            Some(&at) => find(self.notebooks, &self.known[at].entry_ref),
            None => find_handle(self.notebooks, id),
        }
    }
}
