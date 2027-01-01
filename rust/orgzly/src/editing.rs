//! Help for the org editor: colors, likely mistakes and suggestions. Positions count bytes.
//! [`crate::text::utf16_len`] turns them into the positions that Android uses.

use std::ops::Range;
use std::sync::Arc;

use itertools::Itertools;
use regex::{Match, Regex};

use crate::actions::REPEAT_UNTIL;
use crate::document::Document;
use crate::entry::{Entry, Keywords, is_headline};
use crate::text::{
    byte_at, contains_ignore_case, eq_ignore_case, fits, is_line_break, lines, pattern, split_lines, starts_with_ignore_case, trim, trim_end, trim_start,
    utf16_len,
};
use crate::time::Date;
use crate::timestamp::{PATTERN, Timestamp};

/// Colors for the org editor.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
#[cfg_attr(feature = "phone", derive(uniffi::Enum))]
pub enum Style {
    Stars,
    StateOpen,
    StateDone,
    Priority,
    Heading,
    Tag,
    Date,
    Keyword,
    Property,
    Link,
    Bold,
    Italic,
    Code,
    Comment,
    Block,
    Checkbox,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Span {
    pub range: Range<usize>,
    pub style: Style,
}

pattern!(LINK, r"\[\[[^\]\n]+\](?:\[[^\]\n]+\])?\]|(?-u:\b)https?://[^ \t\n\x0B\f\r>\])]+");
/// The addresses of the links with brackets in `text`, such as "file:work.org::*Plan" for `[[file:work.org::*Plan][Plan]]`.
pub fn links(text: &str) -> Vec<&str> {
    let address = |m: regex::Match<'_>| m.as_str().strip_prefix("[[").and_then(|l| text.get(m.start() + 2..m.start() + 2 + l.find(']')?));
    LINK.find_iter(text).filter_map(address).collect()
}

pattern!(DRAWER, r"\A{S}*:[a-zA-Z_0-9\-]+:(?:{S}{DOT}*)?\z");
pattern!(BOX, r"\A{S}*(?:[-+*]|[0-9]+[.)]){S}+(\[[ xX\-]\])");
pattern!(PLAN, r"(?-u:\b)(?:SCHEDULED|DEADLINE|CLOSED|CLOCK):");

pattern!(MARK, r"\p{Mn}");
pattern!(LETTER, r"[\p{L}\p{Nd}]");

/// Every match that `accepts` takes, given the text before it. The search goes on inside a match that doesn't fit.
fn find_where<'t>(pattern: &Regex, text: &'t str, accepts: impl Fn(&str, &str) -> bool) -> Vec<Match<'t>> {
    let mut result = Vec::new();
    let mut from = 0;
    while let Some(m) = pattern.find_at(text, from) {
        if accepts(&text[..m.start()], m.as_str()) {
            from = m.end();
            result.push(m);
        } else {
            // Every pattern here starts with a character of one byte.
            from = m.start() + 1;
        }
    }
    result
}

/// In Java, an accent that follows a letter as its own character belongs to the word.
fn starts_word(before: &str, _: &str) -> bool {
    let base = before.trim_end_matches(|c: char| !c.is_ascii() && fits(c, &MARK));
    base.len() == before.len() || !base.ends_with(|c| fits(c, &LETTER))
}

fn is_ascii_space(c: char) -> bool {
    matches!(c, ' ' | '\t' | '\n' | '\x0B' | '\x0C' | '\r')
}

/// Text between two equal marks, such as "*bold*", where a space or punctuation stands on each side.
fn marked(text: &str, marks: &[char]) -> Vec<Range<usize>> {
    let opens = |c: char| is_ascii_space(c) || "('\"{-".contains(c);
    let closes = |c: char| is_ascii_space(c) || "-.,:!?;'\")}".contains(c);
    let end = |rest: &str| matches!(rest, "" | "\u{85}" | "\u{2028}" | "\u{2029}");
    let mut result = Vec::new();
    let mut from = 0;
    while let Some(start) = text[from..].find(marks).map(|i| from + i) {
        // Every mark is one byte.
        from = start + 1;
        if start > 0 && !text[..start].ends_with(opens) {
            continue;
        }
        let Some(close) = text[from..].find(marks).map(|i| from + i) else { break };
        let inside = &text[from..close];
        let after = &text[close + 1..];
        if text.as_bytes()[start] == text.as_bytes()[close]
            && !inside.is_empty()
            && !inside.starts_with(is_ascii_space)
            && !inside.ends_with(is_ascii_space)
            && (end(after) || after.starts_with(closes))
        {
            result.push(start..close + 1);
            from = close + 1;
        }
    }
    result
}

/// Finds the colors in an org text. Spans never cross lines, and they stay in file order.
pub fn spans(text: &str, keywords: &Arc<Keywords>) -> Vec<Span> {
    let mut result = Vec::new();
    let mut offset = 0;
    let mut block = false;
    for line in split_lines(text) {
        let content = line.trim_end_matches(is_line_break);
        let mut add = |range: Range<usize>, style: Style| {
            if range.end > range.start {
                result.push(Span { range: offset + range.start..offset + range.end, style });
            }
        };
        let whole = 0..content.len();
        let start = trim_start(content);
        let mut inline = true;
        if is_headline(content) {
            block = false;
            let entry = Entry::parse(content, keywords);
            add(0..entry.level(), Style::Stars);
            add(entry.level()..content.len(), Style::Heading);
            let mut at = content.find(|c| c != '*' && c != ' ').unwrap_or(0);
            if let Some(state) = entry.state() {
                let end = at + byte_at(&content[at..], utf16_len(state));
                add(at..end, if entry.is_done() { Style::StateDone } else { Style::StateOpen });
                at = end;
            }
            if let Some(found) = entry.priority().and_then(|_| content[at..].find("[#")) {
                add(at + found..at + found + 4, Style::Priority);
            }
            if !entry.tags().is_empty() {
                let end = trim_end(content);
                add(end.rfind(' ').map_or(0, |i| i + 1)..end.len(), Style::Tag);
            }
        } else if starts_with_ignore_case(start, "#+end_") {
            block = false;
            add(whole, Style::Keyword);
            inline = false;
        } else if block {
            add(whole, Style::Block);
            inline = false;
        } else if start.starts_with("#+") {
            block = starts_with_ignore_case(start, "#+begin_");
            add(whole, Style::Keyword);
            inline = false;
        } else if start == "#" || start.starts_with("# ") {
            add(whole, Style::Comment);
            inline = false;
        } else if DRAWER.is_match(content) {
            add(whole, Style::Property);
        } else {
            find_where(&PLAN, content, starts_word).into_iter().for_each(|m| add(m.range(), Style::Keyword));
            if let Some(found) = BOX.captures(content).and_then(|c| c.get(1)) {
                add(found.range(), Style::Checkbox);
            }
        }
        if inline {
            PATTERN.find_iter(content).for_each(|m| add(m.range(), Style::Date));
            let links = find_where(&LINK, content, |before, link| link.starts_with('[') || starts_word(before, link));
            links.into_iter().for_each(|m| add(m.range(), Style::Link));
            for (marks, style) in [(&['*'][..], Style::Bold), (&['/'], Style::Italic), (&['=', '~'], Style::Code)] {
                marked(content, marks).into_iter().for_each(|range| add(range, style));
            }
        }
        offset += line.len();
    }
    result.sort_by_key(|s| s.range.start);
    result
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
#[cfg_attr(feature = "phone", derive(uniffi::Enum))]
pub enum Problem {
    BadDate,
    OpenDrawer,
    OpenBlock,
    DatesNotUnderHeading,
    PropertiesNotUnderHeading,
    LevelSkipped,
    EndWithoutRepeat,
}

/// A likely mistake on a line, counted from 0.
#[derive(Clone, Debug, PartialEq, Eq)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct Warning {
    pub line: usize,
    pub problem: Problem,
}

pattern!(LOOSE_DATE, r"[<\[][0-9]{4}-[0-9]{1,2}-[0-9]{1,2}[^>\]\n]*[>\]]");
pattern!(DATES, r"\A{S}*(?:SCHEDULED|DEADLINE):");

/// Text in brackets that looks like a date. It doesn't count right after a letter, a digit, "_" or "<".
fn loose_dates(line: &str) -> Vec<Match<'_>> {
    find_where(&LOOSE_DATE, line, |before, _| !before.ends_with(|c: char| c.is_ascii_alphanumeric() || c == '_' || c == '<'))
}

pub fn check(text: &str, keywords: &Arc<Keywords>) -> Vec<Warning> {
    let mut result: Vec<Warning> = Vec::new();
    let lines: Vec<&str> = text.split('\n').map(|l| l.trim_end_matches('\r')).collect();
    let mut drawer: Option<usize> = None;
    let mut block: Option<usize> = None;
    let mut level = 0;
    let mut since_heading: Option<usize> = None;
    let close = |drawer: &mut Option<usize>, block: &mut Option<usize>, result: &mut Vec<Warning>| {
        result.extend(drawer.take().map(|line| Warning { line, problem: Problem::OpenDrawer }));
        result.extend(block.take().map(|line| Warning { line, problem: Problem::OpenBlock }));
    };
    for (i, line) in lines.iter().enumerate() {
        let t = trim(line);
        if is_headline(line) {
            close(&mut drawer, &mut block, &mut result);
            let next = Entry::parse(line, keywords).level();
            if level > 0 && next > level + 1 {
                result.push(Warning { line: i, problem: Problem::LevelSkipped });
            }
            level = next;
            since_heading = Some(0);
        } else {
            since_heading = since_heading.map(|n| n + 1);
        }
        let properties = eq_ignore_case(t, ":PROPERTIES:");
        if starts_with_ignore_case(t, "#+begin_") {
            block = block.or(Some(i));
        } else if starts_with_ignore_case(t, "#+end_") {
            block = None;
        } else if block.is_some() {
            // Org doesn't read the text in a block.
        } else if properties || eq_ignore_case(t, ":LOGBOOK:") {
            let after_dates = since_heading == Some(2) && DATES.is_match(lines[i - 1]);
            if properties && level > 0 && since_heading != Some(1) && !after_dates {
                result.push(Warning { line: i, problem: Problem::PropertiesNotUnderHeading });
            }
            drawer = Some(i);
        } else if eq_ignore_case(t, ":END:") {
            drawer = None;
        } else if since_heading != Some(1) && DATES.is_match(line) {
            result.push(Warning { line: i, problem: Problem::DatesNotUnderHeading });
        }
        if block.is_none() {
            let bad = loose_dates(line).into_iter().filter(|d| Timestamp::parse(d.as_str()).is_none());
            result.extend(bad.map(|_| Warning { line: i, problem: Problem::BadDate }));
        }
    }
    close(&mut drawer, &mut block, &mut result);
    let doc = Document::parse(text);
    let breaks = |s: &str| s.matches('\n').count();
    let mut at = breaks(doc.preamble());
    for e in doc.entries() {
        if e.repeat_until().is_some() && e.repeats().is_empty() {
            result.push(Warning { line: at, problem: Problem::EndWithoutRepeat });
        }
        at += breaks(e.raw());
    }
    result.sort_by_key(|w| w.line);
    result
}

/// What the editor knows when it makes suggestions.
#[derive(Clone, Debug)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct Vocabulary {
    pub keywords: Keywords,
    pub tags: Vec<String>,
    pub properties: Vec<String>,
    pub headings: Vec<String>,
    pub today: Date,
}

/// Replaces `replace` with `text`.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Suggestion {
    pub label: String,
    pub text: String,
    pub replace: Range<usize>,
}

const SETTINGS: [&str; 8] = [
    "#+TITLE: ",
    "#+FILETAGS: ",
    "#+TODO: ",
    "#+ARCHIVE: ",
    "#+CATEGORY: ",
    "#+BEGIN_SRC\n\n#+END_SRC",
    "#+BEGIN_QUOTE\n\n#+END_QUOTE",
    "#+BEGIN_EXAMPLE\n\n#+END_EXAMPLE",
];
const KNOWN_PROPERTIES: [&str; 12] = [
    "ID",
    "CREATED",
    "CATEGORY",
    "ARCHIVE",
    REPEAT_UNTIL,
    "ALARM_AT",
    "ALARM_LEAD",
    "ALARM_DISMISS",
    "ALARM_SOUND",
    "ALARM_SNOOZE",
    "ALARM_DAYS",
    "ALARM_LOCK",
];

pattern!(OPEN_LINK, r"\[\[\*?([^\]\n]*)\z");
pattern!(OPEN_DATE, r"([<\[])([a-zA-Z_0-9+\-]*){END}");
pattern!(OPEN_TAG, r"{S}:((?:[\p{L}\p{N}_@#%]+:)*)([\p{L}\p{N}_@#%]*){END}");
pattern!(OPEN_STATE, r"\A\*+ ({NOT_S}*){END}");

/// Suggests what fits at `cursor`, a byte position. A position inside a character moves back to its start.
pub fn suggest(text: &str, cursor: usize, words: &Vocabulary, limit: usize) -> Vec<Suggestion> {
    let at = text.floor_char_boundary(cursor);
    let start = text[..at].rfind('\n').map_or(0, |i| i + 1);
    let line = &text[start..at];
    let filter = |typed: &str, from: usize, options: Vec<(String, String)>| -> Vec<Suggestion> {
        let found = options.into_iter().filter(|(name, text)| starts_with_ignore_case(name, typed) && text != typed);
        let suggestion = |(name, text): (String, String)| Suggestion { label: trim(lines(&name)[0]).to_owned(), text, replace: start + from..at };
        found.map(suggestion).unique_by(|s| s.text.clone()).take(limit).collect()
    };
    let same = |options: &[&str]| -> Vec<(String, String)> { options.iter().map(|o| (o.to_string(), o.to_string())).collect() };
    // Where the last `typed` characters start.
    let back = |typed: &str| byte_at(line, utf16_len(line) - utf16_len(typed));

    let headline = is_headline(line);
    if let Some(m) = OPEN_LINK.captures(line) {
        let from = start + m.get(0).map_or(0, |m| m.start());
        let found = words.headings.iter().filter(|h| contains_ignore_case(h, &m[1])).unique();
        return found.take(limit).map(|h| Suggestion { label: h.clone(), text: format!("[[*{h}]]"), replace: from..at }).collect();
    }
    if let Some(m) = OPEN_DATE.captures(line).filter(|_| !line.ends_with('[') || !headline) {
        let active = &m[1] == "<";
        if active || !m[2].is_empty() {
            let dates = [("today", 0), ("tomorrow", 1), ("in a week", 7)]
                .into_iter()
                .filter_map(|(label, days)| Some((label.to_owned(), Timestamp { active, ..Timestamp::on(words.today.plus_days(days)?) }.to_string())))
                .collect();
            return filter(&m[2], m.get(0).map_or(0, |m| m.start()), dates);
        }
    }
    if headline {
        if let Some(m) = OPEN_TAG.captures(line) {
            let used: Vec<&str> = m[1].split(':').collect();
            let tags = words.tags.iter().filter(|t| !used.contains(&t.as_str())).map(|t| (t.clone(), format!("{t}:"))).collect();
            return filter(&m[2], back(&m[2]), tags);
        }
        if let Some(m) = OPEN_STATE.captures(line) {
            return filter(&m[1], back(&m[1]), words.keywords.all().map(|k| (k.clone(), format!("{k} "))).collect());
        }
        return Vec::new();
    }
    let typed = trim_start(line);
    let indent = line.len() - typed.len();
    if typed.starts_with('#') {
        filter(typed, indent, same(&SETTINGS))
    } else if typed.starts_with(':') && !typed[1..].contains(':') {
        let known = KNOWN_PROPERTIES.iter().copied().chain(words.properties.iter().map(String::as_str));
        let drawer = (":PROPERTIES:".to_owned(), ":PROPERTIES:\n\n:END:".to_owned());
        filter(typed, indent, std::iter::once(drawer).chain(known.map(|p| (format!(":{p}:"), format!(":{p}: ")))).collect())
    } else if utf16_len(typed) >= 2 && typed.chars().all(char::is_uppercase) {
        filter(typed, indent, same(&["SCHEDULED: ", "DEADLINE: "]))
    } else {
        Vec::new()
    }
}
