// Copied from QRAlarm (GPLv3), https://github.com/sweakpl/qralarm-android, and its fork by collintfr.
//! Checks that a written reason is real text and not filler.
//!
//! The Unicode library splits the text, so languages without spaces between words work too. Some
//! checks only make sense for English, so they apply only there.

use std::sync::LazyLock;

use icu_segmenter::options::{SentenceBreakInvariantOptions, WordBreakInvariantOptions};
use icu_segmenter::{SentenceSegmenter, WordSegmenter};
use orgzly::text::{compile, is_letter, trim, utf16_len};
use regex::Regex;

/// A reason may be this many words longer than the minimum.
pub const EXTRA_WORDS: usize = 50;
const MIN_UNIQUE_WORD_RATIO: f64 = 0.40;
const MAX_SINGLE_WORD_SHARE: f64 = 0.07;
const MAX_REPEATED_PHRASE_SHARE: f64 = 0.10;
const PHRASE_LENGTH: usize = 5;
const MIN_SENTENCES: usize = 4;
const MAX_UNREADABLE_WORD_SHARE: f64 = 0.05;
const MIN_ENGLISH_FUNCTION_WORD_SHARE: f64 = 0.20;
const MIN_FILLER_WORDS: usize = 5;

const VOWELS: &str = "aeiouyàáâäãåāèéêëēìíîïòóôöõøōùúûüūæœ";
const FILLER_WORDS: [&str; 21] = [
    "lorem",
    "ipsum",
    "dolor",
    "amet",
    "consectetur",
    "adipiscing",
    "elit",
    "eiusmod",
    "tempor",
    "incididunt",
    "labore",
    "dolore",
    "aliqua",
    "veniam",
    "nostrud",
    "exercitation",
    "ullamco",
    "laboris",
    "aliquip",
    "commodo",
    "consequat",
];
const ENGLISH_FUNCTION_WORDS: [&str; 113] = [
    "a", "about", "after", "again", "all", "also", "am", "an", "and", "any", "are", "as", "at", "be", "because", "been", "before", "being", "but", "by", "can",
    "can't", "cannot", "could", "did", "didn't", "do", "does", "doesn't", "don't", "down", "for", "from", "had", "has", "have", "haven't", "he", "her", "here",
    "him", "his", "how", "i", "i'm", "i've", "i'll", "i'd", "if", "in", "into", "is", "isn't", "it", "it's", "its", "just", "me", "my", "no", "not", "now",
    "of", "off", "on", "once", "only", "or", "other", "our", "out", "over", "own", "should", "so", "some", "such", "than", "that", "that's", "the", "their",
    "them", "then", "there", "these", "they", "this", "those", "through", "to", "too", "under", "until", "up", "very", "was", "wasn't", "we", "were", "what",
    "when", "where", "which", "while", "who", "why", "will", "with", "won't", "would", "you", "your",
];

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Issue {
    TooShort(usize),
    TooLong(usize),
    TooRepetitive,
    OverusedWord(String),
    RepeatedPhrases,
    TooFewSentences,
    UnreadableWords,
    NotProse,
    FillerText,
}

/// The text between each place where it can break.
fn pieces(text: &str, breaks: impl Iterator<Item = usize>) -> Vec<&str> {
    let breaks: Vec<usize> = breaks.collect();
    breaks.windows(2).map(|b| &text[b[0]..b[1]]).collect()
}

pub fn words(text: &str) -> Vec<String> {
    let segmenter = WordSegmenter::new_auto(WordBreakInvariantOptions::default());
    let found = pieces(text, segmenter.segment_str(text));
    found.into_iter().filter(|p| p.chars().any(is_letter)).map(|p| p.to_lowercase().replace('’', "'")).collect()
}

/// How many sentences have at least ten letters.
fn sentences(text: &str) -> usize {
    let text = trim(text);
    let segmenter = SentenceSegmenter::new(SentenceBreakInvariantOptions::default());
    pieces(text, segmenter.segment_str(text)).into_iter().filter(|p| p.chars().filter(|&c| is_letter(c)).count() >= 10).count()
}

/// Finds what is wrong with a reason. An empty list means that it's fine.
pub fn check(text: &str, is_english: bool, min_words: usize) -> Vec<Issue> {
    let words = &words(text);
    let count = words.len();
    let share = |n: usize| n as f64 / count as f64;
    let mut issues = Vec::new();
    if count < min_words {
        issues.push(Issue::TooShort(count));
    }
    if count > min_words + EXTRA_WORDS {
        issues.push(Issue::TooLong(count));
    }
    // The other checks need enough text. Until then, only the length counts.
    if count < min_words / 2 {
        return issues;
    }
    let mut counts: Vec<(&str, usize)> = Vec::new();
    for word in words {
        match counts.iter_mut().find(|c| c.0 == word) {
            Some(count) => count.1 += 1,
            None => counts.push((word, 1)),
        }
    }
    let is_function_word = |w: &str| ENGLISH_FUNCTION_WORDS.contains(&w);
    if share(counts.len()) < MIN_UNIQUE_WORD_RATIO {
        issues.push(Issue::TooRepetitive);
    }
    let mut most: Option<(&str, usize)> = None;
    for c in counts.iter().filter(|c| if is_english { !is_function_word(c.0) } else { utf16_len(c.0) > 3 }) {
        if most.is_none_or(|m| c.1 > m.1) {
            most = Some(*c);
        }
    }
    if let Some((word, _)) = most.filter(|m| share(m.1) > MAX_SINGLE_WORD_SHARE) {
        issues.push(Issue::OverusedWord(word.to_owned()));
    }
    if repeated_phrase_share(words) > MAX_REPEATED_PHRASE_SHARE {
        issues.push(Issue::RepeatedPhrases);
    }
    if sentences(text) < MIN_SENTENCES {
        issues.push(Issue::TooFewSentences);
    }
    let latin: Vec<&String> = words.iter().filter(|w| w.chars().all(is_latin_or_apostrophe)).collect();
    if latin.len() >= count / 2 {
        let unreadable = latin.iter().filter(|w| looks_like_keyboard_mash(w)).count();
        if unreadable as f64 / latin.len() as f64 > MAX_UNREADABLE_WORD_SHARE {
            issues.push(Issue::UnreadableWords);
        }
    }
    if is_english && share(words.iter().filter(|w| is_function_word(w)).count()) < MIN_ENGLISH_FUNCTION_WORD_SHARE {
        issues.push(Issue::NotProse);
    }
    if counts.iter().filter(|c| FILLER_WORDS.contains(&c.0)).count() >= MIN_FILLER_WORDS {
        issues.push(Issue::FillerText);
    }
    issues
}

/// The share of words in a phrase of five words that comes more than once.
fn repeated_phrase_share(words: &[String]) -> f64 {
    let phrases: Vec<&[String]> = words.windows(PHRASE_LENGTH).collect();
    let mut covered = vec![false; words.len()];
    for (i, phrase) in phrases.iter().enumerate() {
        if phrases.iter().filter(|p| *p == phrase).count() > 1 {
            covered[i..i + PHRASE_LENGTH].fill(true);
        }
    }
    if phrases.is_empty() { 0.0 } else { covered.iter().filter(|c| **c).count() as f64 / words.len() as f64 }
}

fn looks_like_keyboard_mash(word: &str) -> bool {
    let letters: Vec<char> = word.chars().filter(|&c| is_letter(c)).collect();
    let is_vowel = |c: &char| VOWELS.contains(*c);
    if letters.len() < 4 {
        return false;
    }
    if !letters.iter().any(is_vowel) || letters.split(is_vowel).any(|run| run.len() >= 5) {
        return true;
    }
    letters.len() >= 6 && letters.iter().all(|c| *c == letters[0] || Some(c) == letters.iter().find(|c| **c != letters[0]))
}

fn is_latin_or_apostrophe(c: char) -> bool {
    static LATIN: LazyLock<Regex> = LazyLock::new(|| compile(r"\A\p{Latin}\z"));
    c == '\'' || is_letter(c) && LATIN.is_match(c.encode_utf8(&mut [0; 4]))
}
