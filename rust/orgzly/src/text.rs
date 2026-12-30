//! Text rules that match Kotlin. Rust and Java differ on what counts as a space, how
//! to ignore case, where a line ends and how long a text is. Those differences would change files.

use std::cmp::Ordering;

use itertools::Itertools;

/// The end of the text, or the place just before a final line break. This is `$` in Java.
pub(crate) const END: &str = r"(?:\r\n|[\n\r\x{85}\x{2028}\x{2029}])?\z";
/// Any character except a line break. This is `.` in Java.
pub(crate) const DOT: &str = r"[^\n\r\x{85}\x{2028}\x{2029}]";
/// `\s` in Java.
pub const S: &str = r"[ \t\n\x0B\f\r]";
/// `\S` in Java.
pub(crate) const NOT_S: &str = r"[^ \t\n\x0B\f\r]";

/// Declares a pattern that is built once. `{S}`, `{NOT_S}`, `{DOT}` and `{END}` stand for the rules above.
#[macro_export]
macro_rules! pattern {
    ($(#[$note:meta])* $vis:vis $name:ident, $source:expr) => {
        $(#[$note])*
        $vis static $name: std::sync::LazyLock<regex::Regex> = std::sync::LazyLock::new(|| $crate::text::compile($source));
    };
}
pub use pattern;

/// Builds a pattern with the rules above.
pub fn compile(source: &str) -> regex::Regex {
    let full = source.replace("{S}", S).replace("{NOT_S}", NOT_S).replace("{DOT}", DOT).replace("{END}", END);
    regex::Regex::new(&full).expect("every pattern in this code is fixed and valid")
}

pub fn is_space(c: char) -> bool {
    (c.is_whitespace() && c != '\u{85}') || ('\u{1c}'..='\u{1f}').contains(&c)
}

pub fn is_blank(text: &str) -> bool {
    text.chars().all(is_space)
}

/// True if the pattern finds this one character. Kotlin looks at one half of a rare letter at a time, so those never fit.
pub fn fits(c: char, pattern: &regex::Regex) -> bool {
    c.len_utf16() == 1 && pattern.is_match(c.encode_utf8(&mut [0; 4]))
}

pub fn is_letter(c: char) -> bool {
    pattern!(LETTER, r"\p{L}");
    c.is_ascii_alphabetic() || !c.is_ascii() && fits(c, &LETTER)
}

pub fn is_digit(c: char) -> bool {
    pattern!(DIGIT, r"\p{Nd}");
    c.is_ascii_digit() || !c.is_ascii() && fits(c, &DIGIT)
}

/// Reads a whole number, with digits from any script, such as "５" or "٥".
pub fn whole_number(text: &str) -> Option<i32> {
    // Each script has its ten digits in a row, so the digits before this one give its value.
    let value = |c: char| (0..u32::from(c)).rev().take_while(|&code| char::from_u32(code).is_some_and(is_digit)).count() % 10;
    let digit = |c: char| if is_digit(c) { char::from_digit(value(c) as u32, 10) } else { Some(c).filter(|c| "+-".contains(*c)) };
    text.chars().map(digit).collect::<Option<String>>()?.parse().ok()
}

pub fn trim(text: &str) -> &str {
    text.trim_matches(is_space)
}

pub fn trim_start(text: &str) -> &str {
    text.trim_start_matches(is_space)
}

pub fn trim_end(text: &str) -> &str {
    text.trim_end_matches(is_space)
}

/// The length that Kotlin gives. The editor on Android counts positions the same way.
pub fn utf16_len(text: &str) -> usize {
    if text.is_ascii() { text.len() } else { text.encode_utf16().count() }
}

/// Turns a position that Kotlin counts into a byte position. A position inside a character moves back to its start.
pub fn byte_at(text: &str, utf16: usize) -> usize {
    let mut seen = 0;
    for (at, c) in text.char_indices() {
        if seen + c.len_utf16() > utf16 {
            return at;
        }
        seen += c.len_utf16();
    }
    text.len()
}

pub(crate) fn pad_end(text: &str, width: usize) -> String {
    format!("{text}{}", " ".repeat(width.saturating_sub(utf16_len(text))))
}

/// The order of Java's `compareTo`, which compares UTF-16 units.
pub fn compare(a: &str, b: &str) -> Ordering {
    a.encode_utf16().cmp(b.encode_utf16())
}

/// One capital letter for one letter, as Java's `Character.toUpperCase` gives it.
pub fn upper(c: char) -> char {
    let mut all = c.to_uppercase();
    match (all.next(), all.next()) {
        (Some(one), None) => one,
        // These have one capital letter as well as a longer form.
        _ => match c {
            '\u{1f80}'..='\u{1f87}' | '\u{1f90}'..='\u{1f97}' | '\u{1fa0}'..='\u{1fa7}' => char::from_u32(c as u32 + 8).unwrap_or(c),
            '\u{1fb3}' | '\u{1fc3}' | '\u{1ff3}' => char::from_u32(c as u32 + 9).unwrap_or(c),
            _ => c,
        },
    }
}

fn lower(c: char) -> char {
    c.to_lowercase().next().unwrap_or(c)
}

fn same_letter(a: char, b: char) -> bool {
    a == b || {
        let (a, b) = (upper(a), upper(b));
        a == b || lower(a) == lower(b)
    }
}

pub fn eq_ignore_case(a: &str, b: &str) -> bool {
    let (mut a, mut b) = (a.chars(), b.chars());
    loop {
        match (a.next(), b.next()) {
            (None, None) => return true,
            (Some(x), Some(y)) if same_letter(x, y) => {}
            _ => return false,
        }
    }
}

pub fn starts_with_ignore_case(text: &str, start: &str) -> bool {
    let mut text = text.chars();
    start.chars().all(|c| text.next().is_some_and(|t| same_letter(t, c)))
}

pub fn contains_ignore_case(text: &str, part: &str) -> bool {
    part.is_empty() || text.char_indices().any(|(i, _)| starts_with_ignore_case(&text[i..], part))
}

/// Splits text into lines and keeps each line break, so joining the result gives the same text.
pub fn split_lines(text: &str) -> Vec<&str> {
    text.split_inclusive('\n').collect()
}

/// Splits at "\r\n", "\n" and "\r", and drops the breaks. An empty text has one empty line.
pub fn lines(text: &str) -> Vec<&str> {
    let mut result = Vec::new();
    let mut rest = text;
    while let Some(at) = rest.find(['\n', '\r']) {
        result.push(&rest[..at]);
        rest = &rest[at + if rest[at..].starts_with("\r\n") { 2 } else { 1 }..];
    }
    result.push(rest);
    result
}

/// The part before the first `mark`, or the whole text.
pub(crate) fn before(text: &str, mark: char) -> &str {
    text.split_once(mark).map_or(text, |(start, _)| start)
}

pub(crate) fn is_line_break(c: char) -> bool {
    c == '\n' || c == '\r'
}

/// The line breaks at the end.
pub(crate) fn ending(text: &str) -> &str {
    &text[text.trim_end_matches(is_line_break).len()..]
}

/// The spaces and tabs at the start.
pub(crate) fn indent(text: &str) -> &str {
    &text[..text.len() - text.trim_start_matches([' ', '\t']).len()]
}

/// Adds a line break at the end if there is none. An empty text stays empty.
pub fn ended(text: &str) -> String {
    let gap = if text.is_empty() || text.ends_with('\n') { "" } else { "\n" };
    format!("{text}{gap}")
}

/// The text in one line, with one space between words.
pub fn one_line(text: &str) -> String {
    text.split_whitespace().join(" ")
}

/// The first `most` characters. If that leaves something out, `mark` follows them.
pub fn shorten(text: &str, most: usize, mark: &str) -> String {
    text.char_indices().nth(most).map_or_else(|| text.to_owned(), |(end, _)| format!("{}{mark}", &text[..end]))
}
