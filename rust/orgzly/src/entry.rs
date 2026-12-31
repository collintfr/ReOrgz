//! One heading and the text under it.

use std::fmt;
use std::sync::{Arc, LazyLock};

use itertools::Itertools;
use regex::Regex;

use crate::text::{
    before, ending, eq_ignore_case, indent, is_blank, is_line_break, lines, pad_end, pattern, split_lines, trim, trim_end, trim_start, utf16_len,
};
use crate::timestamp::{TimeRange, Timestamp, any_date};

/// The words that mark a task as open or done, in order.
#[derive(Clone, Debug, PartialEq, Eq)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct Keywords {
    pub todo: Vec<String>,
    pub done: Vec<String>,
}

impl Default for Keywords {
    fn default() -> Self {
        Keywords { todo: vec!["TODO".to_owned()], done: vec!["DONE".to_owned()] }
    }
}

pattern!(SETTING, r"(?i)\A#\+(?:SEQ_|TYP_)?TODO:({DOT}*){END}");

impl Keywords {
    pub fn all(&self) -> impl Iterator<Item = &String> {
        self.todo.iter().chain(&self.done)
    }

    pub fn is_done(&self, state: Option<&str>) -> bool {
        state.is_some_and(|s| self.done.iter().any(|w| w == s))
    }

    pub fn is_todo(&self, state: Option<&str>) -> bool {
        state.is_some_and(|s| self.todo.iter().any(|w| w == s))
    }

    /// Reads "#+TODO:" lines. Returns `None` if the text has none.
    pub fn from_preamble(preamble: &str) -> Option<Keywords> {
        let (mut todo, mut done) = (Vec::new(), Vec::new());
        for line in lines(preamble) {
            let Some(found) = SETTING.captures(trim(line)) else { continue };
            let words: Vec<&str> = found.get(1).map_or("", |m| m.as_str()).split([' ', '\t']).filter(|w| !is_blank(w)).collect();
            // Without a bar, the last word means done.
            let (open, closed) = match (words.iter().position(|w| *w == "|"), words.split_last()) {
                (Some(bar), _) => (&words[..bar], &words[bar + 1..]),
                (None, Some((_, open))) => (open, &words[open.len()..]),
                (None, None) => continue,
            };
            let name = |w: &&str| before(w, '(').to_owned();
            todo.extend(open.iter().map(name));
            done.extend(closed.iter().map(name));
        }
        (!todo.is_empty() || !done.is_empty()).then(|| Keywords { todo: todo.into_iter().unique().collect(), done: done.into_iter().unique().collect() })
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct Property {
    pub name: String,
    pub value: String,
}

/// The three dates that org keeps on the line under a heading.
#[derive(Clone, Copy, Debug, PartialEq, Eq, strum::Display)]
#[strum(serialize_all = "UPPERCASE")]
#[cfg_attr(feature = "phone", derive(uniffi::Enum))]
pub enum Plan {
    Scheduled,
    Deadline,
    Closed,
}

struct PlanPatterns {
    date: Regex,
    range: Regex,
}

static PLANS: LazyLock<[PlanPatterns; 3]> = LazyLock::new(|| {
    [Plan::Scheduled, Plan::Deadline, Plan::Closed].map(|p| {
        let date = any_date();
        PlanPatterns {
            date: crate::text::compile(&format!("{p}:{{S}}*({date})")),
            range: crate::text::compile(&format!("{p}:{{S}}*(?:{date})(?:--(?:{date}))?")),
        }
    })
});

impl Plan {
    fn patterns(self) -> &'static PlanPatterns {
        &PLANS[self as usize]
    }
}

/// The parts of a heading line. Change some and pass it to [`Entry::with_heading`].
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Heading {
    pub level: usize,
    pub state: Option<String>,
    pub priority: Option<char>,
    pub title: String,
    pub tags: Vec<String>,
}

impl Heading {
    /// A heading at the top level with nothing but a title.
    pub fn titled(title: impl Into<String>) -> Heading {
        Heading { level: 1, state: None, priority: None, title: title.into(), tags: Vec::new() }
    }
}

#[derive(Debug)]
struct Parts {
    raw: String,
    /// Where the heading line, the dates and the drawer end.
    ends: [usize; 3],
    keywords: Arc<Keywords>,
    heading: Heading,
}

/// One heading and the text under it, without its child headings. It keeps the exact source text
/// in four parts, and [`Entry::raw`] holds them together. A clone shares the text.
#[derive(Clone, Debug)]
pub struct Entry(Arc<Parts>);

impl Entry {
    /// True if both share one place in memory. Equal entries can still give false.
    pub(crate) fn is_same(&self, other: &Entry) -> bool {
        Arc::ptr_eq(&self.0, &other.0)
    }
}

impl PartialEq for Entry {
    fn eq(&self, other: &Self) -> bool {
        self.raw() == other.raw() && self.keywords() == other.keywords()
    }
}
impl Eq for Entry {}

impl fmt::Display for Entry {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(self.raw())
    }
}

pub const ARCHIVE_TAG: &str = "ARCHIVE";
/// Emacs right-aligns tags at this column.
const TAG_COLUMN: usize = 77;

pattern!(PRIORITY, r"\A\[#([A-Z0-9])\]");
pattern!(TAGS, r"(?:\A|[ \t]+):([\p{L}\p{N}_@#%:]+):{END}");
pattern!(PROPERTY, r"\A:({NOT_S}+?):(?:{S}+({DOT}*)|{S}*)\z");
pattern!(PROPERTY_START, r"\A{S}*:{NOT_S}+?:[ \t]*");
pattern!(PLANNING, r"\A{S}*(?:SCHEDULED|DEADLINE|CLOSED):{S}*[<\[]");
pattern!(NOT_TAG, r"[^\p{L}\p{N}_@#%]+");
pattern!(SPACES, " {2,}");

/// Does this line start an entry?
pub fn is_headline(line: &str) -> bool {
    line.starts_with('*') && line.trim_start_matches('*').starts_with(' ')
}

/// Turns any text into a valid tag, or returns `None` if nothing is left.
pub fn clean_tag(text: &str) -> Option<String> {
    let tag = NOT_TAG.replace_all(trim(text), "_");
    let tag = tag.trim_matches('_');
    (!tag.is_empty()).then(|| tag.to_owned())
}

/// Body text can't start a line with "* ", because org reads that as a heading.
pub fn protect(text: &str) -> String {
    lines(text).into_iter().map(|l| if is_headline(l) { format!(" {l}") } else { l.to_owned() }).join("\n")
}

fn read_heading(headline: &str, keywords: &Keywords) -> Heading {
    let level = headline.len() - headline.trim_start_matches('*').len();
    let mut rest = trim(headline.trim_end_matches(is_line_break).get(level..).unwrap_or_default());
    let word = before(rest, ' ');
    let state = keywords.all().any(|k| k == word).then(|| word.to_owned());
    if state.is_some() {
        rest = trim(&rest[word.len()..]);
    }
    let priority = PRIORITY.find(rest).and_then(|m| m.as_str().chars().nth(2));
    if priority.is_some() {
        rest = trim(&rest[4..]);
    }
    let found = TAGS.captures(rest);
    let tags = found.as_ref().map_or_else(Vec::new, |c| c[1].split(':').filter(|t| !t.is_empty()).map(str::to_owned).collect());
    let title = found.and_then(|c| c.get(0)).map_or(rest, |m| trim(&rest[..m.start()])).to_owned();
    Heading { level, state, priority, title, tags }
}

fn property_name(line: &str) -> Option<&str> {
    PROPERTY.captures(trim(line)).and_then(|c| c.get(1)).map(|m| m.as_str())
}

impl Entry {
    fn new(parts: [&str; 4], keywords: Arc<Keywords>) -> Entry {
        let [headline, planning, drawer, _] = parts;
        let first = headline.len();
        let second = first + planning.len();
        Entry(Arc::new(Parts { heading: read_heading(headline, &keywords), raw: parts.concat(), ends: [first, second, second + drawer.len()], keywords }))
    }

    /// Parses one heading and its text. `raw` must start with a heading line.
    pub fn parse(raw: &str, keywords: &Arc<Keywords>) -> Entry {
        let lines = split_lines(raw);
        let is = |i: usize, word: &str| lines.get(i).is_some_and(|l| eq_ignore_case(trim(l), word));
        let head = lines.first().map_or(0, |l| l.len());
        let mut next = 1;
        let mut planned = head;
        if let Some(line) = lines.get(next).filter(|l| PLANNING.is_match(l)) {
            planned += line.len();
            next += 1;
        }
        let mut drawn = planned;
        if is(next, ":PROPERTIES:")
            && let Some(end) = (next..lines.len()).find(|&i| is(i, ":END:"))
        {
            drawn += lines[next..=end].iter().map(|l| l.len()).sum::<usize>();
        }
        Entry::new([&raw[..head], &raw[head..planned], &raw[planned..drawn], &raw[drawn..]], keywords.clone())
    }

    /// Makes a new entry. The keywords are "TODO" and "DONE" until you add it to a document.
    pub fn create(heading: Heading, text: &str) -> Entry {
        Entry::parse("* \n", &Arc::default()).with_heading(heading).with_text(text)
    }

    pub fn raw(&self) -> &str {
        &self.0.raw
    }

    pub fn headline(&self) -> &str {
        &self.0.raw[..self.0.ends[0]]
    }

    /// The line with the scheduled, deadline and closed dates, or "".
    pub fn planning(&self) -> &str {
        &self.0.raw[self.0.ends[0]..self.0.ends[1]]
    }

    /// The property drawer with its first and last line, or "".
    pub fn drawer(&self) -> &str {
        &self.0.raw[self.0.ends[1]..self.0.ends[2]]
    }

    pub fn body(&self) -> &str {
        &self.0.raw[self.0.ends[2]..]
    }

    pub fn keywords(&self) -> &Keywords {
        &self.0.keywords
    }

    pub fn heading(&self) -> &Heading {
        &self.0.heading
    }

    pub fn level(&self) -> usize {
        self.0.heading.level
    }

    pub fn state(&self) -> Option<&str> {
        self.0.heading.state.as_deref()
    }

    pub fn priority(&self) -> Option<char> {
        self.0.heading.priority
    }

    pub fn title(&self) -> &str {
        &self.0.heading.title
    }

    pub fn tags(&self) -> &[String] {
        &self.0.heading.tags
    }

    pub fn is_done(&self) -> bool {
        self.keywords().is_done(self.state())
    }

    pub fn is_open(&self) -> bool {
        self.keywords().is_todo(self.state())
    }

    /// True if the entry itself has this tag.
    pub fn has_tag(&self, tag: &str) -> bool {
        self.tags().iter().any(|t| t == tag)
    }

    pub fn is_archived(&self) -> bool {
        self.has_tag(ARCHIVE_TAG)
    }

    pub fn plan(&self, plan: Plan) -> Option<Timestamp> {
        if self.planning().is_empty() {
            return None;
        }
        Timestamp::parse(plan.patterns().date.captures(self.planning())?.get(1)?.as_str())
    }

    pub fn scheduled(&self) -> Option<Timestamp> {
        self.plan(Plan::Scheduled)
    }

    pub fn deadline(&self) -> Option<Timestamp> {
        self.plan(Plan::Deadline)
    }

    pub fn closed(&self) -> Option<Timestamp> {
        self.plan(Plan::Closed)
    }

    pub fn properties(&self) -> Vec<Property> {
        self.properties_iter().map(|(name, value)| Property { name: name.to_owned(), value: value.to_owned() }).collect()
    }

    fn properties_iter(&self) -> impl Iterator<Item = (&str, &str)> {
        lines(self.drawer()).into_iter().filter_map(|line| {
            let c = PROPERTY.captures(trim(line))?;
            let name = c.get(1)?.as_str();
            let edge = eq_ignore_case(name, "PROPERTIES") || eq_ignore_case(name, "END");
            (!edge).then(|| (name, trim(c.get(2).map_or("", |m| m.as_str()))))
        })
    }

    pub fn property(&self, name: &str) -> Option<&str> {
        self.properties_iter().find(|(n, _)| eq_ignore_case(n, name)).map(|(_, value)| value)
    }

    /// Active dates in the title and body.
    pub fn events(&self) -> Vec<TimeRange> {
        let mut found = TimeRange::find_active(self.title());
        found.extend(TimeRange::find_active(self.body()));
        found
    }

    /// The body without blank lines around it.
    pub fn text(&self) -> String {
        let lines = lines(self.body());
        let filled = |l: &&str| !is_blank(l);
        match (lines.iter().position(&filled), lines.iter().rposition(filled)) {
            (Some(first), Some(last)) => lines[first..=last].join("\n"),
            _ => String::new(),
        }
    }

    fn newline(&self) -> &'static str {
        if self.headline().ends_with("\r\n") { "\r\n" } else { "\n" }
    }

    /// Adds the final line break if the source file had none.
    pub fn terminated(&self) -> Entry {
        if self.raw().ends_with('\n') {
            return self.clone();
        }
        Entry::parse(&format!("{}{}", self.raw(), self.newline()), &self.0.keywords)
    }

    pub fn with_keywords(&self, keywords: &Arc<Keywords>) -> Entry {
        if *keywords == self.0.keywords { self.clone() } else { Entry::parse(self.raw(), keywords) }
    }

    /// Changes only the stars and keeps the rest of the line.
    pub fn with_level(&self, level: usize) -> Entry {
        Entry::parse(&format!("{}{}", "*".repeat(level.max(1)), &self.raw()[self.level()..]), &self.0.keywords)
    }

    /// Every part except the last must end its line.
    fn with(&self, parts: [&str; 4]) -> Entry {
        let last = parts.iter().rposition(|p| !p.is_empty()).unwrap_or(0);
        let mut fixed = parts.map(str::to_owned);
        for part in &mut fixed[..last] {
            if !part.is_empty() && !part.ends_with('\n') {
                part.push_str(self.newline());
            }
        }
        Entry::new([&fixed[0], &fixed[1], &fixed[2], &fixed[3]], self.0.keywords.clone())
    }

    pub fn with_heading(&self, new: Heading) -> Entry {
        if new == self.0.heading {
            return self.clone();
        }
        let mut line = "*".repeat(new.level.max(1)) + " ";
        if let Some(state) = &new.state {
            line = line + state + " ";
        }
        if let Some(p) = new.priority {
            line += &format!("[#{p}] ");
        }
        line += trim(&new.title.replace(is_line_break, " "));
        if !new.tags.is_empty() {
            let block = format!(":{}:", new.tags.join(":"));
            let used = utf16_len(&line) + utf16_len(&block);
            line = line + &" ".repeat(TAG_COLUMN.saturating_sub(used).max(1)) + &block;
        }
        self.with([&(line + ending(self.headline())), self.planning(), self.drawer(), self.body()])
    }

    pub fn with_state(&self, state: Option<&str>) -> Entry {
        self.with_heading(Heading { state: state.map(str::to_owned), ..self.heading().clone() })
    }

    pub fn with_title(&self, title: &str) -> Entry {
        self.with_heading(Heading { title: title.to_owned(), ..self.heading().clone() })
    }

    pub fn with_tags(&self, tags: Vec<String>) -> Entry {
        self.with_heading(Heading { tags, ..self.heading().clone() })
    }

    /// Sets one planning date, or removes it if `stamp` is `None`. Other dates stay as they are.
    pub fn with_plan(&self, plan: Plan, stamp: Option<&Timestamp>) -> Entry {
        let old = self.planning();
        let set = stamp.map(|s| format!("{plan}: {s}"));
        let updated = match (plan.patterns().range.find(old), set) {
            (Some(found), Some(set)) => format!("{}{set}{}", &old[..found.start()], &old[found.end()..]),
            (Some(found), None) => {
                let left = format!("{}{}", &old[..found.start()], &old[found.end()..]);
                if is_blank(&left) { String::new() } else { format!("{}{}{}", indent(old), SPACES.replace_all(trim(&left), " "), ending(old)) }
            }
            (None, None) => old.to_owned(),
            (None, Some(set)) if is_blank(old) => set + self.newline(),
            (None, Some(set)) if plan == Plan::Closed => format!("{}{set} {}", indent(old), trim_start(old)),
            (None, Some(set)) => format!("{} {set}{}", trim_end(old), ending(old)),
        };
        self.with([self.headline(), &updated, self.drawer(), self.body()])
    }

    /// Sets a property, or removes it if `value` is `None`. Other lines in the drawer stay as they are.
    pub fn with_property(&self, name: &str, value: Option<&str>) -> Entry {
        let clean = value.map(|v| trim(&v.replace(is_line_break, " ")).to_owned());
        if self.property(name) == clean.as_deref() {
            return self.clone();
        }
        let newline = self.newline();
        let mut lines: Vec<String> = split_lines(self.drawer()).into_iter().map(str::to_owned).collect();
        let at = lines.iter().position(|l| property_name(l).is_some_and(|n| eq_ignore_case(n, name)));
        match (at, clean) {
            (None, None) => return self.clone(),
            (Some(at), None) => {
                lines.remove(at);
                if lines.len() <= 2 {
                    lines.clear();
                }
            }
            // Keep the name and the spaces after it.
            (Some(at), Some(clean)) => {
                let start = PROPERTY_START.find(&lines[at]).map_or("", |m| m.as_str());
                lines[at] = format!("{start}{}{clean}{newline}", if start.ends_with(':') { " " } else { "" });
            }
            (None, Some(clean)) => {
                let row = format!("{} {clean}", pad_end(&format!(":{name}:"), 10));
                let row = trim_end(&row);
                match lines.last().map(|last| format!("{}{row}{newline}", indent(last))) {
                    None => lines = vec![format!(":PROPERTIES:{newline}"), format!("{row}{newline}"), format!(":END:{newline}")],
                    Some(row) => lines.insert(lines.len() - 1, row),
                }
            }
        }
        self.with([self.headline(), self.planning(), &lines.concat(), self.body()])
    }

    /// Replaces the text under the heading and keeps the blank lines around it.
    pub fn with_text(&self, value: &str) -> Entry {
        let text = self.text();
        if value == text {
            return self.clone();
        }
        let newline = self.newline();
        let safe = protect(value.trim_matches(is_line_break)).replace("\r\n", "\n").replace('\n', newline);
        let lines = split_lines(self.body());
        let (mut leading, mut trailing) = (String::new(), String::new());
        if !text.is_empty() {
            let first = lines.iter().position(|l| !is_blank(l)).unwrap_or(lines.len());
            let last = lines.iter().rposition(|l| !is_blank(l)).map_or(0, |i| i + 1);
            (leading, trailing) = (lines[..first].concat(), lines[last..].concat());
        }
        if is_blank(&safe) { self.with_body(&trailing) } else { self.with_body(&format!("{leading}{safe}{newline}{trailing}")) }
    }

    pub fn with_body(&self, value: &str) -> Entry {
        self.with([self.headline(), self.planning(), self.drawer(), value])
    }

    /// Adds a line to the LOGBOOK drawer. New lines go first, as in Emacs.
    pub fn with_log(&self, line: &str) -> Entry {
        let newline = self.newline();
        let lines = split_lines(self.body());
        let open = lines.iter().position(|l| !is_blank(l)).filter(|&i| eq_ignore_case(trim(lines[i]), ":LOGBOOK:"));
        self.with_body(&match open {
            Some(at) => format!("{}{line}{newline}{}", lines[..=at].concat(), lines[at + 1..].concat()),
            None => format!(":LOGBOOK:{newline}{line}{newline}:END:{newline}{}", self.body()),
        })
    }
}
