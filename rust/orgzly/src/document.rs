//! An org file.

use std::ops::Range;
use std::sync::Arc;

use crate::entry::{Entry, Keywords, is_headline};
use crate::text::{distinct, is_blank, lines, split_lines, starts_with_ignore_case, trim, trim_start};

/// An org file. The entries are in file order, and each one keeps its exact source text, so
/// [`Document::text`] returns the original bytes when nothing has changed.
#[derive(Clone, Debug)]
pub struct Document {
    preamble: String,
    entries: Vec<Entry>,
    defaults: Arc<Keywords>,
    parents: Vec<Option<usize>>,
}

impl PartialEq for Document {
    fn eq(&self, other: &Self) -> bool {
        // Most copies share their entries, so check that first.
        let shares = self.preamble == other.preamble && self.entries.len() == other.entries.len();
        shares && self.entries.iter().zip(&other.entries).all(|(a, b)| a.is_same(b)) || self.text() == other.text()
    }
}
impl Eq for Document {}

/// Past the entry before or after, under the entry before, or out to the parent's level.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
#[cfg_attr(feature = "phone", derive(uniffi::Enum))]
pub enum Way {
    Up,
    Down,
    In,
    Out,
}

/// A document after a move. `order` holds the old place of each entry.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Arranged {
    pub doc: Document,
    pub order: Vec<usize>,
}

/// Shifts a subtree so that its first entry has `level`.
pub fn relevel(entries: &[Entry], level: usize) -> Vec<Entry> {
    match entries.first().map(Entry::level) {
        Some(first) if first != level => entries.iter().map(|e| e.with_level((e.level() + level).saturating_sub(first))).collect(),
        _ => entries.to_vec(),
    }
}

/// Moves the items in `run` so that they start at `to`.
fn cut<T: Clone>(items: &[T], run: Range<usize>, to: usize) -> Vec<T> {
    let mut left = items.to_vec();
    let moved: Vec<T> = left.drain(run).collect();
    left.splice(to..to, moved);
    left
}

fn is_setting(line: &str, name: &str) -> bool {
    starts_with_ignore_case(trim_start(line), &format!("#+{name}:"))
}

impl Document {
    pub fn parse(text: &str) -> Document {
        Document::parse_with(text, Arc::default())
    }

    /// `defaults` are the task words for a file that doesn't name its own.
    pub fn parse_with(text: &str, defaults: Arc<Keywords>) -> Document {
        let mut starts = Vec::new();
        let mut at = 0;
        for line in split_lines(text) {
            if is_headline(line) {
                starts.push(at);
            }
            at += line.len();
        }
        let preamble = &text[..starts.first().copied().unwrap_or(text.len())];
        let words = words(preamble, &defaults);
        let entries =
            starts.iter().enumerate().map(|(i, &start)| Entry::parse(&text[start..starts.get(i + 1).copied().unwrap_or(text.len())], &words)).collect();
        Document::new(preamble.to_owned(), entries, defaults)
    }

    fn new(preamble: String, entries: Vec<Entry>, defaults: Arc<Keywords>) -> Document {
        let mut stack: Vec<usize> = Vec::new();
        let parents = entries
            .iter()
            .enumerate()
            .map(|(i, e)| {
                while stack.last().is_some_and(|&s| entries[s].level() >= e.level()) {
                    stack.pop();
                }
                let parent = stack.last().copied();
                stack.push(i);
                parent
            })
            .collect();
        Document { preamble, entries, defaults, parents }
    }

    pub fn preamble(&self) -> &str {
        &self.preamble
    }

    pub fn entries(&self) -> &[Entry] {
        &self.entries
    }

    pub fn defaults(&self) -> &Arc<Keywords> {
        &self.defaults
    }

    pub fn text(&self) -> String {
        let mut text = self.preamble.clone();
        text.extend(self.entries.iter().map(Entry::raw));
        text
    }

    pub fn keywords(&self) -> Arc<Keywords> {
        words(&self.preamble, &self.defaults)
    }

    /// The value of a "#+NAME:" line.
    pub fn setting(&self, name: &str) -> Option<&str> {
        let line = lines(&self.preamble).into_iter().find(|l| is_setting(l, name))?;
        line.split_once(':').map(|(_, value)| trim(value))
    }

    /// Sets a "#+NAME:" line, or removes it if `value` is `None`. The rest of the file stays the same.
    pub fn with_setting(&self, name: &str, value: Option<&str>) -> Document {
        let lines = split_lines(&self.preamble);
        let newline = if self.text().contains("\r\n") { "\r\n" } else { "\n" };
        let line = value.map(|v| format!("#+{name}: {v}{newline}"));
        if let Some(at) = lines.iter().position(|l| is_setting(l, name)) {
            return self.with_preamble(&format!("{}{}{}", lines[..at].concat(), line.unwrap_or_default(), lines[at + 1..].concat()));
        }
        let Some(line) = line else { return self.clone() };
        let next = lines.iter().rposition(|l| trim_start(l).starts_with("#+")).map_or(0, |i| i + 1);
        let mut text = lines[..next].concat();
        if !text.is_empty() && !text.ends_with('\n') {
            text += newline;
        }
        self.with_preamble(&format!("{text}{line}{}", lines[next..].concat()))
    }

    pub fn title(&self) -> Option<&str> {
        self.setting("TITLE").filter(|t| !t.is_empty())
    }

    pub fn file_tags(&self) -> Vec<String> {
        self.setting("FILETAGS").unwrap_or_default().split([':', ' ']).filter(|t| !is_blank(t)).map(str::to_owned).collect()
    }

    pub fn parent_of(&self, index: usize) -> Option<usize> {
        self.parents[index]
    }

    /// Parents from the top level down, without the entry itself.
    pub fn ancestors_of(&self, index: usize) -> Vec<usize> {
        let mut found: Vec<usize> = std::iter::successors(self.parents[index], |&i| self.parents[i]).collect();
        found.reverse();
        found
    }

    /// The entry and everything under it.
    pub fn subtree(&self, index: usize) -> Range<usize> {
        let level = self.entries[index].level();
        let under = self.entries[index + 1..].iter().take_while(|e| e.level() > level).count();
        index..index + 1 + under
    }

    pub fn children_of(&self, index: usize) -> Vec<usize> {
        self.subtree(index).skip(1).filter(|&i| self.parents[i] == Some(index)).collect()
    }

    pub fn inherited_tags(&self, index: usize) -> Vec<String> {
        distinct(self.file_tags().into_iter().chain(self.ancestors_of(index).into_iter().flat_map(|i| self.entries[i].tags().to_vec())))
    }

    pub fn all_tags(&self, index: usize) -> Vec<String> {
        distinct(self.inherited_tags(index).into_iter().chain(self.entries[index].tags().to_vec()))
    }

    pub fn inherited_property(&self, index: usize, name: &str) -> Option<&str> {
        std::iter::successors(Some(index), |&i| self.parents[i]).find_map(|i| self.entries[i].property(name))
    }

    /// Titles from the top level down to this entry.
    pub fn path(&self, index: usize) -> Vec<String> {
        self.ancestors_of(index).into_iter().chain([index]).map(|i| self.entries[i].title().to_owned()).collect()
    }

    pub fn replace(&self, index: usize, entry: Entry) -> Document {
        if entry.raw() == self.entries[index].raw() {
            return self.clone();
        }
        self.splice(index..index + 1, vec![entry])
    }

    /// Replaces a run of entries. The result always keeps one heading per line.
    pub fn splice(&self, range: Range<usize>, replacement: Vec<Entry>) -> Document {
        let mut entries = self.entries.clone();
        entries.splice(range, replacement);
        let mut head = self.preamble.clone();
        if !entries.is_empty() && !head.is_empty() && !head.ends_with('\n') {
            head.push('\n');
        }
        let words = words(&head, &self.defaults);
        let last = entries.len().saturating_sub(1);
        for (i, e) in entries.iter_mut().enumerate() {
            *e = if i < last { e.terminated() } else { e.clone() }.with_keywords(&words);
        }
        Document::new(head, entries, self.defaults.clone())
    }

    pub fn with_preamble(&self, value: &str) -> Document {
        let gap = if value.is_empty() || value.ends_with('\n') || self.entries.is_empty() { "" } else { "\n" };
        let mut text = format!("{value}{gap}");
        text.extend(self.entries.iter().map(Entry::raw));
        Document::parse_with(&text, self.defaults.clone())
    }

    /// Adds `added` as the last children of `parent`, or at the end of the file if it is `None`.
    pub fn append(&self, parent: Option<usize>, added: &[Entry]) -> Document {
        if added.is_empty() {
            return self.clone();
        }
        let level = parent.map_or(1, |p| self.entries[p].level() + 1);
        self.insert(self.end(parent), &relevel(added, level))
    }

    /// The place just after everything under `parent`, or after the whole file.
    pub fn end(&self, parent: Option<usize>) -> usize {
        parent.map_or(self.entries.len(), |p| self.subtree(p).end)
    }

    pub fn insert(&self, at: usize, added: &[Entry]) -> Document {
        self.splice(at..at, added.iter().map(Entry::terminated).collect())
    }

    /// Removes the entry and everything under it.
    pub fn remove(&self, index: usize) -> Document {
        self.splice(self.subtree(index), Vec::new())
    }

    pub fn subtree_entries(&self, index: usize) -> &[Entry] {
        &self.entries[self.subtree(index)]
    }

    /// Only the entries that aren't inside another one in `indices`, in order.
    pub fn tops(&self, indices: &[usize]) -> Vec<usize> {
        let mut found: Vec<usize> = indices.iter().copied().filter(|&i| !self.ancestors_of(i).iter().any(|a| indices.contains(a))).collect();
        found.sort_unstable();
        found.dedup();
        found
    }

    /// Moves several entries together, each with everything under it. An entry at the edge of its
    /// list stays, and so do the chosen ones that stand against it.
    pub fn arrange(&self, indices: &[usize], way: Way) -> Arranged {
        let chosen = self.tops(indices);
        let mut doc = self.clone();
        let mut order: Vec<usize> = (0..self.entries.len()).collect();
        // Start at the side that the entries move to, so they never jump over each other.
        let mut queue = chosen.clone();
        if matches!(way, Way::Down | Way::Out) {
            queue.reverse();
        }
        for old in queue {
            let Some(i) = order.iter().position(|&o| o == old) else { continue };
            let mine = doc.subtree(i);
            let free = |j: Option<usize>| j.filter(|&j| !chosen.contains(&order[j]));
            let level = doc.entries[i].level();
            let target = match way {
                Way::Up => free(doc.sibling_before(i)).map(|j| (j, level)),
                Way::Down => free(doc.sibling_after(i)).map(|j| (doc.subtree(j).len() + i, level)),
                Way::In => free(doc.sibling_before(i)).map(|j| (i, doc.entries[j].level() + 1)),
                // Out means next to the old parent, so the notes that come after don't end up under this one.
                Way::Out => doc.parent_of(i).map(|p| (doc.subtree(p).end - mine.len(), doc.entries[p].level())),
            };
            let Some((to, level)) = target else { continue };
            let mut all = cut(&doc.entries, mine.clone(), to);
            let run = to..to + mine.len();
            let moved = relevel(&all[run.clone()], level);
            all.splice(run, moved);
            order = cut(&order, mine, to);
            doc = doc.splice(0..doc.entries.len(), all);
        }
        Arranged { doc, order }
    }

    fn is_sibling(&self, a: usize, b: usize) -> bool {
        self.parents[a] == self.parents[b] && self.entries[a].level() == self.entries[b].level()
    }

    fn sibling_before(&self, index: usize) -> Option<usize> {
        (0..index).rev().find(|&i| self.is_sibling(i, index))
    }

    fn sibling_after(&self, index: usize) -> Option<usize> {
        (index + 1..self.entries.len()).find(|&i| self.is_sibling(i, index))
    }
}

fn words(preamble: &str, defaults: &Arc<Keywords>) -> Arc<Keywords> {
    Keywords::from_preamble(preamble).map_or_else(|| defaults.clone(), Arc::new)
}
