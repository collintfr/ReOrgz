// Copied from QRAlarm (GPLv3), https://github.com/sweakpl/qralarm-android, and its fork by collintfr.
//! Recognizes an item by the words printed on it. When you add an item, this keeps the words that
//! it reads in several photos of the label ("keywords"). When an alarm rings, a camera frame counts
//! if it shows enough of those keywords. Only text matters, so the background plays no part.

use std::cmp::Reverse;
use std::sync::LazyLock;

use orgzly::text::{compile, is_digit, is_letter, utf16_len};
use regex::Regex;
use strsim::levenshtein;

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Rules {
    /// A keyword must be in at least this share of the photos, and in two.
    pub keyword_frame_share: f64,
    pub max_keywords: usize,
    /// A frame counts if it shows at least this many keywords...
    pub min_matched: usize,
    /// ...and at least this share of all keywords...
    pub min_matched_share: f64,
    /// ...and one of them is at least this long, so short common words are never enough.
    pub min_long_keyword: usize,
}

impl Default for Rules {
    fn default() -> Self {
        Rules { keyword_frame_share: 0.25, max_keywords: 12, min_matched: 3, min_matched_share: 0.4, min_long_keyword: 6 }
    }
}

/// Words that say nothing about which product it is.
const STOP_WORDS: [&str; 23] = [
    "THE", "AND", "FOR", "WITH", "NET", "WT", "USE", "ONLY", "TABLET", "TABLETS", "CAPSULE", "CAPSULES", "MG", "ML", "OZ", "FL", "PER", "EACH", "NEW", "NOT",
    "ARE", "THIS", "YOUR",
];

/// The words in `lines`, in capitals and without doubles. "180 mg" becomes "180MG".
pub fn tokens<T: AsRef<str>>(lines: &[T]) -> Vec<String> {
    static UNIT: LazyLock<Regex> = LazyLock::new(|| compile(r"\A[0-9]+(?:MG|ML|G|OZ|HR|HOUR|CT|MCG|IU|L|KG|%)\z"));
    static WORD: LazyLock<Regex> = LazyLock::new(|| compile(r"[\p{L}\p{N}%]+"));
    let mut found: Vec<String> = Vec::new();
    for line in lines {
        let line = line.as_ref().to_uppercase();
        let mut words = WORD.find_iter(&line).map(|m| m.as_str()).peekable();
        while let Some(word) = words.next() {
            let mut word = word.to_owned();
            if word.chars().all(is_digit)
                && let Some(joined) = words.peek().map(|unit| word.clone() + unit).filter(|j| UNIT.is_match(j))
            {
                word = joined;
                words.next();
            }
            let is_stop = STOP_WORDS.contains(&word.as_str()) || word == "ALL";
            if utf16_len(&word) >= 3 && !is_stop && word.chars().any(is_letter) && !found.contains(&word) {
                found.push(word);
            }
        }
    }
    found
}

/// Picks keywords from the words in each photo: the most common first, then the longest.
pub fn select_keywords(frames: &[Vec<String>], rules: &Rules) -> Vec<String> {
    let mut counts: Vec<(&String, usize)> = Vec::new();
    for word in frames.iter().flatten() {
        match counts.iter_mut().find(|c| c.0 == word) {
            Some(count) => count.1 += 1,
            None => counts.push((word, 1)),
        }
    }
    let needed = ((frames.len() as f64 * rules.keyword_frame_share).ceil() as usize).max(2);
    counts.retain(|c| c.1 >= needed);
    counts.sort_by_key(|c| (Reverse(c.1), Reverse(utf16_len(c.0))));
    counts.into_iter().take(rules.max_keywords).map(|c| c.0.clone()).collect()
}

/// True if the keywords are special enough to recognize the item.
pub fn is_usable(keywords: &[String], rules: &Rules) -> bool {
    keywords.len() >= rules.min_matched && keywords.iter().any(|k| utf16_len(k) >= rules.min_long_keyword)
}

/// The camera misreads a letter or two in longer words. Short words must be exact.
pub fn matches(keyword: &str, frame: &[String]) -> bool {
    let limit = match utf16_len(keyword) {
        0..=4 => 0,
        5..=8 => 1,
        _ => 2,
    };
    frame.iter().any(|t| t == keyword || limit > 0 && levenshtein(keyword, t) <= limit)
}

#[derive(Clone, Debug, PartialEq, Eq)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct Verdict {
    pub matched: Vec<String>,
    pub verified: bool,
}

pub fn verify(keywords: &[String], frame: &[String], rules: &Rules) -> Verdict {
    let matched: Vec<String> = keywords.iter().filter(|k| matches(k, frame)).cloned().collect();
    let verified = !keywords.is_empty()
        && matched.len() >= rules.min_matched.min(keywords.len())
        && matched.len() as f64 >= rules.min_matched_share * keywords.len() as f64
        && matched.iter().any(|m| utf16_len(m) >= rules.min_long_keyword);
    Verdict { matched, verified }
}
