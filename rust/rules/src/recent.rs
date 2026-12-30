//! Puts recent and common words first.

use std::hash::Hash;

use indexmap::IndexMap;
use itertools::Itertools;
use orgzly::text::{compare, contains_ignore_case, starts_with_ignore_case};

use crate::notebook::{Notebook, current};

pub const LIMIT: usize = 30;

/// Moves `name` to the front.
pub fn use_word(recent: &[String], name: &str) -> Vec<String> {
    std::iter::once(name).chain(recent.iter().map(String::as_str)).unique().take(LIMIT).map(str::to_owned).collect()
}

/// Tags that match `typed`: recent ones first, then the most common.
pub fn rank(recent: &[String], counts: &[(String, usize)], typed: &str) -> Vec<String> {
    let common = counts.iter().sorted_by(|a, b| b.1.cmp(&a.1).then_with(|| compare(&a.0.to_lowercase(), &b.0.to_lowercase())));
    let known = recent.iter().filter(|r| counts.is_empty() || counts.iter().any(|c| c.0 == **r));
    let (first, rest): (Vec<_>, Vec<_>) = known.chain(common.map(|c| &c.0)).unique().partition(|w| starts_with_ignore_case(w, typed));
    first.into_iter().chain(rest.into_iter().filter(|w| contains_ignore_case(w, typed))).cloned().collect()
}

/// How often each value comes, in the order that the values first appear.
pub(crate) fn tally<T: Hash + Eq>(values: impl IntoIterator<Item = T>) -> IndexMap<T, usize> {
    let mut counts = IndexMap::new();
    values.into_iter().for_each(|v| *counts.entry(v).or_default() += 1);
    counts
}

/// How often each tag is used, in the order that the tags first appear.
pub fn count_tags(notebooks: &[Notebook]) -> Vec<(String, usize)> {
    let tags = |n: &Notebook| n.doc.entries().iter().flat_map(|e| e.tags().to_vec()).chain(n.doc.file_tags()).collect::<Vec<_>>();
    tally(current(notebooks).flat_map(tags)).into_iter().collect()
}
