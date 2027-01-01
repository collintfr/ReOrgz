//! The tabs of the desktop app, and how its search box finds things by name.

use itertools::Itertools;
use serde::{Deserialize, Serialize};

/// The open tabs, each with a number of its own. The app remembers which page each one shows.
///
/// There is always at least one tab. A tab is never on both sides.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct Tabs {
    pub all: Vec<u32>,
    pub left: u32,
    /// The tab on the right, if the user sees two side by side.
    pub right: Option<u32>,
    /// True if the user works on the right side.
    pub is_right: bool,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
#[cfg_attr(feature = "phone", derive(uniffi::Enum))]
pub enum TabAct {
    /// Opens a new tab after the current one.
    Open,
    Show {
        tab: u32,
    },
    Close {
        tab: u32,
    },
    /// Puts a tab on the right side.
    Split {
        tab: u32,
    },
    /// Shows one side only: the one where the user works.
    Join,
    Move {
        tab: u32,
        to: u32,
    },
    Next {
        back: bool,
    },
}

impl Default for Tabs {
    fn default() -> Self {
        Self { all: vec![0], left: 0, right: None, is_right: false }
    }
}

impl Tabs {
    /// The tab where the user works.
    pub fn current(&self) -> u32 {
        self.right.filter(|_| self.is_right).unwrap_or(self.left)
    }

    fn place(&self, tab: u32) -> usize {
        self.all.iter().position(|t| *t == tab).unwrap_or(0)
    }

    fn shows(&self, tab: u32) -> bool {
        self.left == tab || self.right == Some(tab)
    }

    fn add(&mut self, at: usize) -> u32 {
        let new = self.all.iter().max().map_or(0, |t| t + 1);
        self.all.insert(at, new);
        new
    }

    /// Shows a tab on the side where the user works.
    fn show(&mut self, tab: u32) {
        if self.is_right { self.right = Some(tab) } else { self.left = tab }
    }

    /// The closest tab that the user doesn't see: the next one, or the one before. It makes a new one if there is none.
    fn beside(&mut self, tab: u32) -> u32 {
        let at = self.place(tab);
        let next = self.all[at + 1..].iter().chain(self.all[..at].iter().rev()).copied().find(|t| !self.shows(*t));
        next.unwrap_or_else(|| self.add(at))
    }

    /// What is left after something changed the saved tabs.
    fn repaired(mut self) -> Self {
        self.all = self.all.into_iter().unique().collect();
        let Some(first) = self.all.first().copied() else { return Self::default() };
        if !self.all.contains(&self.left) {
            self.left = first;
        }
        self.right = self.right.filter(|r| *r != self.left && self.all.contains(r));
        self.is_right &= self.right.is_some();
        self
    }

    pub fn after(&self, act: TabAct) -> Self {
        let mut t = self.clone().repaired();
        match act {
            TabAct::Open => {
                let new = t.add(t.place(t.current()) + 1);
                t.show(new);
            }
            TabAct::Show { tab } | TabAct::Close { tab } | TabAct::Split { tab } | TabAct::Move { tab, .. } if !t.all.contains(&tab) => {}
            TabAct::Show { tab } if t.shows(tab) => t.is_right = t.right == Some(tab),
            TabAct::Show { tab } => t.show(tab),
            TabAct::Close { tab } => {
                if t.right == Some(tab) {
                    (t.right, t.is_right) = (None, false);
                } else if t.left == tab {
                    // The other side takes all the room.
                    t.left = t.right.take().unwrap_or_else(|| t.beside(tab));
                    t.is_right = false;
                }
                t.all.retain(|x| *x != tab);
            }
            TabAct::Split { tab } => {
                if t.left == tab {
                    t.left = t.right.take().unwrap_or_else(|| t.beside(tab));
                }
                (t.right, t.is_right) = (Some(tab), true);
            }
            TabAct::Join => {
                t.left = t.current();
                (t.right, t.is_right) = (None, false);
            }
            TabAct::Move { tab, to } => {
                t.all.retain(|x| *x != tab);
                t.all.insert((to as usize).min(t.all.len()), tab);
            }
            TabAct::Next { back } => {
                let at = t.place(t.current());
                let (before, from) = t.all.split_at(at);
                let mut round = from[1..].iter().chain(before).copied().filter(|x| !t.shows(*x));
                let next = if back { round.next_back() } else { round.next() };
                if let Some(next) = next {
                    t.show(next);
                }
            }
        }
        t
    }
}

/// The names that fit what the user typed, best first, as places in `names`.
///
/// Every word must be in the name. A name that starts with the text comes first, then one where each word starts a word.
pub fn find_names(query: &str, names: &[String]) -> Vec<usize> {
    let query = query.trim().to_lowercase();
    let words = query.split_whitespace().collect_vec();
    let starts = |name: &str, word: &str| name.match_indices(word).any(|(i, _)| !name[..i].ends_with(char::is_alphanumeric));
    let rank = |name: &str| {
        let name = name.to_lowercase();
        words.iter().all(|w| name.contains(w)).then(|| {
            (
                if name == query {
                    0
                } else if name.starts_with(&query) {
                    1
                } else if words.iter().all(|w| starts(&name, w)) {
                    2
                } else {
                    3
                },
                name.chars().count(),
            )
        })
    };
    let fits = names.iter().enumerate().filter_map(|(i, n)| rank(n).map(|r| (r, i)));
    fits.sorted().map(|(_, i)| i).collect()
}
