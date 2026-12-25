//! Puts recent and common words first.

use orgzly::text::{compare, contains_ignore_case, starts_with_ignore_case};

use crate::notebook::Notebook;

pub const LIMIT: usize = 30;

/// Moves `name` to the front.
pub fn use_word(recent: &[String], name: &str) -> Vec<String> {
    let mut left = recent.to_vec();
    if let Some(at) = left.iter().position(|r| r == name) {
        left.remove(at);
    }
    left.insert(0, name.to_owned());
    left.truncate(LIMIT);
    left
}

/// Tags that match `typed`: recent ones first, then the most common.
pub fn rank(recent: &[String], counts: &[(String, usize)], typed: &str) -> Vec<String> {
    let mut common: Vec<&(String, usize)> = counts.iter().collect();
    common.sort_by(|a, b| b.1.cmp(&a.1).then_with(|| compare(&a.0.to_lowercase(), &b.0.to_lowercase())));
    let known = recent.iter().filter(|r| counts.is_empty() || counts.iter().any(|c| c.0 == **r));
    let mut all: Vec<&String> = Vec::new();
    for word in known.chain(common.into_iter().map(|c| &c.0)) {
        if !all.contains(&word) {
            all.push(word);
        }
    }
    let (first, rest): (Vec<_>, Vec<_>) = all.into_iter().partition(|w| starts_with_ignore_case(w, typed));
    first.into_iter().chain(rest.into_iter().filter(|w| contains_ignore_case(w, typed))).cloned().collect()
}

/// How often each tag is used, in the order that the tags first appear.
pub fn count_tags(notebooks: &[Notebook]) -> Vec<(String, usize)> {
    let mut counts: Vec<(String, usize)> = Vec::new();
    for n in notebooks.iter().filter(|n| !n.is_archive()) {
        for tag in n.doc.entries().iter().flat_map(|e| e.tags().iter().cloned()).chain(n.doc.file_tags()) {
            match counts.iter_mut().find(|c| c.0 == tag) {
                Some(count) => count.1 += 1,
                None => counts.push((tag, 1)),
            }
        }
    }
    counts
}
