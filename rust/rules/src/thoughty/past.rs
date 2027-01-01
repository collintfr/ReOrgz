//! Older versions of one note. The server gives each older version of the file, and this follows the note through them.

use itertools::Itertools;
use orgzly::text::{trim_end, utf16_len};
use orgzly::{Date, DateTime, Document};
use serde_json::Value;

use super::ids::{self, IdBook, KnownId, bare};
use super::tools::short;
use super::wire::{ToolCall, text};
use super::{Thoughty, when};
use crate::notebook::{Notebook, find};

/// A chat has no room for more.
const MOST_TEXT: usize = 10_000;

/// A version, and the time when the note first had this text.
#[derive(Clone, Debug, PartialEq, Eq)]
struct Version {
    since: DateTime,
    text: String,
}

/// What the note said, newest first.
#[derive(Clone, Debug)]
pub struct Past {
    known: KnownId,
    before: Option<Date>,
    versions: Vec<Version>,
    /// Why nothing is older, once that's clear.
    end: Option<&'static str>,
}

impl Thoughty<'_> {
    /// Reads a call to note_history. A note in a hidden notebook stays hidden.
    pub fn past(&self, call: &ToolCall, known: &[KnownId]) -> Result<Past, String> {
        let given: Value = serde_json::from_str(&call.arguments).map_err(|_| "the arguments aren't valid JSON.")?;
        let arg = |name: &str| text(&given[name]).unwrap_or_default();
        let visible = self.visible();
        let id = arg("id");
        let found = IdBook::new(&ids::refresh(known, self.notebooks), &visible).find(bare(&id)).ok_or("no entry has this id. Use search to find the entry.")?;
        let before = match arg("before") {
            day if day.trim().is_empty() => None,
            day => Some(when::parse(&day, None).ok_or("'before' isn't a date. Write it like 2026-12-24.")?.date),
        };
        Ok(Past { known: KnownId::new(bare(&id), found), before, versions: Vec::new(), end: None })
    }
}

impl Past {
    pub fn notebook(&self) -> &str {
        &self.known.entry_ref.notebook
    }

    /// Takes the next older version of the file, and the time it was saved. Returns false if nothing older can help.
    pub fn take(&mut self, saved: DateTime, doc: Document) -> bool {
        let file = [Notebook { name: self.notebook().to_owned(), doc }];
        let known = ids::refresh(std::slice::from_ref(&self.known), &file).remove(0);
        let Some(found) = find(&file, &known.entry_ref) else {
            self.end = Some("Before that, it wasn't in this notebook.");
            return false;
        };
        let text = trim_end(found.entry().with_level(1).raw()).to_owned();
        self.known = known;
        match self.versions.last_mut().filter(|v| v.text == text) {
            Some(same) => same.since = saved,
            None => self.versions.push(Version { since: saved, text }),
        }
        let is_wanted = |v: &&Version| self.before.is_none_or(|day| v.since.date < day);
        // The last one may still turn out to be older, so its length counts only when the next one comes.
        self.versions.iter().rev().skip(1).filter(is_wanted).map(|v| utf16_len(&v.text)).sum::<usize>() < MOST_TEXT
    }

    /// The notebook has no older version.
    pub fn ends(&mut self) {
        self.end = Some("This is the first version in the history.");
    }

    /// What the model reads.
    pub fn show(&self) -> String {
        let time = |at: DateTime| format!("{} {}", at.date, at.time);
        let show = |(i, v): (usize, &Version)| {
            let until = if i == 0 { "now".to_owned() } else { time(self.versions[i - 1].since) };
            format!("=== From {} until {until} ===\n{}", time(v.since), v.text)
        };
        let wanted = self.versions.iter().enumerate().filter(|(_, v)| self.before.is_none_or(|day| v.since.date < day)).map(show).join("\n");
        if wanted.is_empty() {
            return "There is no version from that time.".to_owned();
        }
        let end = self.end.unwrap_or("There may be older versions. To see them, set 'before'.");
        format!("{}\n({end})", short(wanted))
    }
}
