//! Notebooks, and names for entries that stay the same when other entries move.

use itertools::Itertools;
use orgzly::document::stem;
use orgzly::query::Target;
use orgzly::text::{shorten, trim, trim_end};
use orgzly::{Date, Document, Entry, Query};
use serde::{Deserialize, Serialize};

use crate::colors::NOTEBOOKS;
use crate::sync::conflict_of;

pub(crate) const ARCHIVE_ENDING: &str = "_archive";
/// The settings in the file that hold the look that the user picked.
pub const COLOR: &str = "REORGZ_COLOR";
pub const ICON: &str = "REORGZ_ICON";

/// Thoughty's own notebook, for people and facts that last. Like any other, it changes only when the user approves.
pub const BRAIN: &str = "thoughtys-brain.org";
/// In Thoughty's own notebook, Thoughty sees an entry with this tag in every chat, with everything under it.
pub const ALWAYS: &str = "always";
/// The heading for everything else there. Thoughty searches it only when it needs something.
const MEMORIES: &str = "Memories";
const EMPTY_BRAIN: &str = "#+title: Thoughty's Brain

* Always in mind :always:
# Thoughty sees these in every chat. Keep them few and short.
* Memories
# Thoughty looks these up only when it needs them.
";
/// More than this would take the room that a small model needs for the chat.
const MOST_ALWAYS: usize = 4_000;

/// Thoughty's own notebook, if there is no such file yet. It's a real file from the start, so that the user can always check it.
pub fn new_brain(notebooks: &[Notebook]) -> Option<Notebook> {
    named(notebooks, BRAIN).is_none().then(|| Notebook { name: BRAIN.to_owned(), doc: Document::parse(EMPTY_BRAIN) })
}

/// Adds Thoughty's own notebook while there is no such file, for example in a new repository.
pub fn with_brain(mut notebooks: Vec<Notebook>) -> Vec<Notebook> {
    notebooks.extend(new_brain(&notebooks));
    notebooks
}

/// What Thoughty always has in mind: each entry of its own notebook with the tag, as a list. Lines that start
/// with "# " are notes to the reader, and property drawers are for the app, so both stay out.
pub fn always_in_mind(brain: &Document) -> String {
    let line = |i: usize| {
        let (e, text) = (&brain.entries()[i], brain.entries()[i].text());
        let facts = text.lines().map(str::trim).filter(|l| !l.is_empty() && *l != "#" && !l.starts_with("# ")).join(" ");
        // A heading with the tag and no text of its own only groups what is under it.
        let is_group = facts.is_empty() && e.level() == 1 && (!text.is_empty() || !brain.children_of(i).is_empty());
        (!is_group && !e.is_done()).then(|| if facts.is_empty() { format!("- {}", e.title()) } else { format!("- {}: {facts}", e.title()) })
    };
    let all = (0..brain.entries().len()).filter(|&i| brain.all_tags(i).iter().any(|t| t == ALWAYS)).filter_map(line).join("\n");
    shorten(&all, MOST_ALWAYS, "\n(The rest doesn't fit. Tell the user that this part of your notebook is too long.)")
}

/// Where a new entry in Thoughty's own notebook goes, if the notebook still has its two headings.
pub fn brain_place(brain: &Document, is_always: bool) -> Option<usize> {
    let is_home = |e: &Entry| e.level() == 1 && if is_always { e.has_tag(ALWAYS) } else { e.title() == MEMORIES };
    brain.entries().iter().position(is_home)
}

/// An org file. `name` is its path inside the notebooks folder, such as "home/bills.org".
#[derive(Clone, Debug, PartialEq, Eq)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct Notebook {
    pub name: String,
    pub doc: Document,
}

/// Points to an entry even after other entries move. `copy` tells apart entries that have the
/// same titles above them.
#[derive(Clone, Debug, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct EntryRef {
    pub notebook: String,
    pub path: Vec<String>,
    #[serde(default)]
    pub copy: usize,
}

#[cfg_attr(feature = "phone", uniffi::export)]
impl EntryRef {
    /// A short name for the agent and for Android, which need plain text.
    pub fn handle(&self) -> String {
        let whole = format!("{}\0{}\0{}", self.notebook, self.path.join("\u{1}"), self.copy);
        let hash = whole.encode_utf16().fold(1_125_899_906_842_597_i64, |hash, c| hash.wrapping_mul(31).wrapping_add(i64::from(c)));
        let mut left = hash & i64::MAX;
        let mut digits = [b'0'; 7];
        for digit in digits.iter_mut().rev() {
            *digit = b"0123456789abcdefghijklmnopqrstuvwxyz"[(left % 36) as usize];
            left /= 36;
        }
        digits.iter().map(|&d| char::from(d)).collect()
    }
}

impl EntryRef {
    pub fn title(&self) -> &str {
        self.path.last().map_or("", String::as_str)
    }
}

#[cfg_attr(feature = "phone", uniffi::export)]
impl Notebook {
    pub fn is_archive(&self) -> bool {
        self.name.ends_with(ARCHIVE_ENDING)
    }

    /// The color that the user picked.
    pub fn color(&self) -> Option<String> {
        self.doc.setting(COLOR).map(str::to_lowercase).filter(|c| NOTEBOOKS.iter().any(|n| n.0 == c))
    }

    /// The icon that the user picked.
    pub fn icon(&self) -> Option<String> {
        self.doc.setting(ICON).map(str::to_lowercase)
    }

    /// The name that the user sees.
    pub fn label(&self) -> String {
        self.doc.title().unwrap_or(self.stem()).to_owned()
    }

    pub fn entry_ref(&self, index: usize) -> EntryRef {
        let path = self.doc.path(index);
        let copy = (0..index).filter(|&i| self.is_at(i, &path)).count();
        EntryRef { notebook: self.name.clone(), path, copy }
    }

    pub fn find(&self, wanted: &EntryRef) -> Option<usize> {
        if wanted.notebook != self.name {
            return None;
        }
        (0..self.doc.entries().len()).filter(|&i| self.is_at(i, &wanted.path)).nth(wanted.copy)
    }
}

impl Notebook {
    /// The file name without ".org".
    pub fn stem(&self) -> &str {
        stem(&self.name)
    }

    pub fn places(&self) -> impl Iterator<Item = Found<'_>> {
        (0..self.doc.entries().len()).map(|index| Found { notebook: self, index })
    }

    /// Looks at the title first, because a whole path takes longer.
    fn is_at(&self, index: usize, path: &[String]) -> bool {
        path.last().is_some_and(|title| self.doc.entries()[index].title() == title) && self.doc.path(index) == path
    }
}

pub fn is_notebook(name: &str) -> bool {
    name.strip_suffix(ARCHIVE_ENDING).unwrap_or(name).ends_with(".org")
}

/// Only visible org files inside the notebooks folder. Git never gives a name that leaves it, but a model might.
pub fn is_ours(name: &str) -> bool {
    let is_plain = |part: &str| !part.trim().is_empty() && !part.starts_with('.');
    is_notebook(name) && name.split('/').all(is_plain) && !name.contains(['\0', '\\']) && conflict_of(name).is_none()
}

/// The file name for a new notebook, or `None` if nothing in `title` can be part of one. With `in_folder`, a slash
/// puts the notebook into a folder.
pub fn file_name(title: &str, in_folder: bool) -> Option<String> {
    let clean = |part: &str| {
        let is_bad = |c: char| matches!(c, '/' | '\\' | ':' | '*' | '?' | '"' | '<' | '>' | '|' | '\0'..='\u{1f}');
        part.split(is_bad).filter(|p| !p.is_empty()).join("-").trim_matches(['.', ' ', '-']).to_owned()
    };
    let title = trim(title);
    let title = title.strip_suffix(".org").unwrap_or(title);
    let parts: Vec<String> = if in_folder { title.split('/').map(clean).filter(|p| !p.is_empty()).collect() } else { vec![clean(title)] };
    Some(format!("{}.org", parts.join("/"))).filter(|name| is_ours(name) && name != ".org")
}

#[derive(Clone, Copy, Debug)]
pub struct Found<'a> {
    pub notebook: &'a Notebook,
    pub index: usize,
}

impl<'a> Found<'a> {
    pub fn entry(&self) -> &'a Entry {
        &self.notebook.doc.entries()[self.index]
    }

    pub fn entry_ref(&self) -> EntryRef {
        self.notebook.entry_ref(self.index)
    }

    /// The entry's own tags and the ones that it gets from its parents and its file.
    pub fn all_tags(&self) -> Vec<String> {
        self.notebook.doc.all_tags(self.index)
    }

    pub fn target(&self, today: Date) -> Target<'a> {
        Target { doc: &self.notebook.doc, index: self.index, notebook: &self.notebook.name, today }
    }
}

pub fn named<'a>(notebooks: &'a [Notebook], name: &str) -> Option<&'a Notebook> {
    notebooks.iter().find(|n| n.name == name)
}

/// Every notebook that isn't an archive.
pub fn current(notebooks: &[Notebook]) -> impl Iterator<Item = &Notebook> {
    notebooks.iter().filter(|n| !n.is_archive())
}

/// The entries that fit the search, in the order that it asks for.
pub fn search<'a>(notebooks: impl Iterator<Item = &'a Notebook>, query: &Query, today: Date) -> Vec<Found<'a>> {
    let hits = notebooks.flat_map(Notebook::places).filter(|f| query.matches(&f.target(today)));
    hits.sorted_by(|a, b| query.compare(&a.target(today), &b.target(today))).collect()
}

pub fn find<'a>(notebooks: &'a [Notebook], wanted: &EntryRef) -> Option<Found<'a>> {
    let notebook = named(notebooks, &wanted.notebook)?;
    notebook.find(wanted).map(|index| Found { notebook, index })
}

pub fn find_handle<'a>(notebooks: &'a [Notebook], handle: &str) -> Option<Found<'a>> {
    notebooks.iter().flat_map(Notebook::places).find(|f| f.entry_ref().handle() == handle)
}

/// Finds the notes that are new or different after another app or Thoughty changed a notebook.
pub fn fresh(old: &Notebook, new: &Notebook) -> Vec<EntryRef> {
    let mut left = old.doc.entries().iter().counts_by(|e| trim_end(e.raw()));
    let is_new = |f: &Found| match left.get_mut(trim_end(f.entry().raw())) {
        Some(count) if *count > 0 => {
            *count -= 1;
            false
        }
        _ => true,
    };
    new.places().filter(is_new).map(|f| f.entry_ref()).collect()
}
