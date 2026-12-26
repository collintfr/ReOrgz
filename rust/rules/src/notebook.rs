//! Notebooks, and names for entries that stay the same when other entries move.

use std::collections::HashMap;

use orgzly::text::trim_end;
use orgzly::{Document, Entry};
use serde::{Deserialize, Serialize};

use crate::colors::NOTEBOOKS;

pub(crate) const ARCHIVE_ENDING: &str = "_archive";
/// The settings in the file that hold the look that the user picked.
pub const COLOR: &str = "REORGZ_COLOR";
pub const ICON: &str = "REORGZ_ICON";

/// Thoughty's own notebook, for people and facts that last. Like any other, it changes only when the user approves.
pub const BRAIN: &str = "thoughtys-brain.org";

/// Thoughty's own notebook, if there is no such file yet. It's a real file from the start, so that the user can always check it.
pub fn new_brain(notebooks: &[Notebook]) -> Option<Notebook> {
    let is_there = notebooks.iter().any(|n| n.name == BRAIN);
    (!is_there).then(|| Notebook { name: BRAIN.to_owned(), doc: Document::parse("#+title: Thoughty's Brain\n\n") })
}

/// Adds Thoughty's own notebook while there is no such file, for example in a new repository.
pub fn with_brain(mut notebooks: Vec<Notebook>) -> Vec<Notebook> {
    if let Some(brain) = new_brain(&notebooks) {
        notebooks.push(brain);
    }
    notebooks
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
        self.doc.title().unwrap_or(self.name.strip_suffix(".org").unwrap_or(&self.name)).to_owned()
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

    /// Looks at the title first, because a whole path takes longer.
    fn is_at(&self, index: usize, path: &[String]) -> bool {
        path.last().is_some_and(|title| self.doc.entries()[index].title() == title) && self.doc.path(index) == path
    }
}

pub fn is_notebook(name: &str) -> bool {
    name.strip_suffix(ARCHIVE_ENDING).unwrap_or(name).ends_with(".org")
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
}

pub fn find<'a>(notebooks: &'a [Notebook], wanted: &EntryRef) -> Option<Found<'a>> {
    let notebook = notebooks.iter().find(|n| n.name == wanted.notebook)?;
    notebook.find(wanted).map(|index| Found { notebook, index })
}

pub fn find_handle<'a>(notebooks: &'a [Notebook], handle: &str) -> Option<Found<'a>> {
    notebooks.iter().find_map(|notebook| {
        let index = (0..notebook.doc.entries().len()).find(|&i| notebook.entry_ref(i).handle() == handle)?;
        Some(Found { notebook, index })
    })
}

/// Finds the notes that are new or different after another app or Thoughty changed a notebook.
pub fn fresh(old: &Notebook, new: &Notebook) -> Vec<EntryRef> {
    let mut left: HashMap<&str, usize> = HashMap::new();
    for e in old.doc.entries() {
        *left.entry(trim_end(e.raw())).or_default() += 1;
    }
    let is_new = |e: &Entry| match left.get_mut(trim_end(e.raw())) {
        Some(count) if *count > 0 => {
            *count -= 1;
            false
        }
        _ => true,
    };
    let found: Vec<bool> = new.doc.entries().iter().map(is_new).collect();
    (0..found.len()).filter(|&i| found[i]).map(|i| new.entry_ref(i)).collect()
}
