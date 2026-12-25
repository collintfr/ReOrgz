//! The search language from Orgzly: "s.today", "it.todo t.work", ".t.home", "(p.a or p.b) o.d".

use std::cmp::Ordering;

use crate::document::Document;
use crate::entry::Entry;
use crate::text::{compare, contains_ignore_case, eq_ignore_case, pattern, upper};
use crate::time::{Date, Time};
use crate::timestamp::{TimeUnit, Timestamp, add};

/// Groups inside groups stop here, so a strange search can't use up the memory.
const DEEPEST: usize = 1500;

pattern!(TOKEN, r#"\(|\)|"(?:\\{DOT}|[^"\\])*"|(?:[^ \t\n\x0B\f\r()"]|"(?:\\{DOT}|[^"\\])*")+"#);
pattern!(SORT, r"\A(\.?)o\.([a-zA-Z_0-9]+){END}");
pattern!(DAYS, r"\Aad\.([0-9]+){END}");
pattern!(INTERVAL, r"\A([+\-]?)([0-9]+)([hdwmy]){END}");

/// A search. One with an "ad.7" part shows an agenda for that many days.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Query {
    pub condition: Option<Condition>,
    pub order: Vec<Order>,
    pub agenda_days: Option<i32>,
}

/// One entry to test or sort.
#[derive(Clone, Copy, Debug)]
pub struct Target<'a> {
    pub doc: &'a Document,
    pub index: usize,
    pub notebook: &'a str,
    pub today: Date,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Condition {
    And(Vec<Condition>),
    Or(Vec<Condition>),
    Not(Box<Condition>),
    Text(String),
    Notebook(String),
    State(String),
    StateType(StateType),
    Priority(char),
    /// `own` leaves out the tags that an entry gets from its parents.
    Tag {
        tag: String,
        own: bool,
    },
    /// `days` counts from today. `None` means the entry has no such date.
    Date {
        field: Field,
        relation: Relation,
        days: Option<i64>,
        unit: TimeUnit,
    },
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum StateType {
    Todo,
    Done,
    None,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Field {
    Scheduled,
    Deadline,
    Closed,
    Created,
    Event,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Relation {
    Eq,
    Ne,
    Lt,
    Le,
    Gt,
    Ge,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum SortBy {
    Notebook,
    Title,
    Scheduled,
    Deadline,
    Event,
    Created,
    Closed,
    Priority,
    State,
    Position,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Order {
    pub by: SortBy,
    pub descending: bool,
}

impl<'a> Target<'a> {
    pub fn entry(&self) -> &'a Entry {
        &self.doc.entries()[self.index]
    }
}

fn created(entry: &Entry) -> Option<Timestamp> {
    entry.property("CREATED").and_then(Timestamp::parse)
}

impl Condition {
    pub fn test(&self, t: &Target) -> bool {
        let entry = t.entry();
        match self {
            Condition::And(parts) => parts.iter().all(|p| p.test(t)),
            Condition::Or(parts) => parts.iter().any(|p| p.test(t)),
            Condition::Not(part) => !part.test(t),
            Condition::Text(text) => contains_ignore_case(entry.title(), text) || contains_ignore_case(entry.body(), text),
            Condition::Notebook(name) => eq_ignore_case(t.notebook.strip_suffix(".org").unwrap_or(t.notebook), name),
            Condition::State(state) => entry.state().is_some_and(|s| eq_ignore_case(s, state)),
            Condition::StateType(StateType::Todo) => entry.is_open(),
            Condition::StateType(StateType::Done) => entry.is_done(),
            Condition::StateType(StateType::None) => entry.state().is_none(),
            Condition::Priority(priority) => entry.priority() == Some(*priority),
            Condition::Tag { tag, own: true } => entry.tags().iter().any(|x| contains_ignore_case(x, tag)),
            Condition::Tag { tag, own: false } => t.doc.all_tags(t.index).iter().any(|x| contains_ignore_case(x, tag)),
            Condition::Date { field, relation, days, unit } => {
                let dates: Vec<Date> = match field {
                    Field::Scheduled => entry.scheduled().into_iter().map(|s| s.date).collect(),
                    Field::Deadline => entry.deadline().into_iter().map(|s| s.date).collect(),
                    Field::Closed => entry.closed().into_iter().map(|s| s.date).collect(),
                    Field::Created => created(entry).into_iter().map(|s| s.date).collect(),
                    Field::Event => entry.events().into_iter().flat_map(|e| [Some(e.from.date), e.to.map(|to| to.date)]).flatten().collect(),
                };
                let Some(days) = days else { return dates.is_empty() == (*relation != Relation::Ne) };
                let Some(limit) = add(t.today.at(Time::MIDNIGHT), *days, *unit).map(|l| l.date) else { return false };
                dates.iter().any(|d| match relation {
                    Relation::Eq => *d == limit,
                    Relation::Ne => *d != limit,
                    Relation::Lt => *d < limit,
                    Relation::Le => *d <= limit,
                    Relation::Gt => *d > limit,
                    Relation::Ge => *d >= limit,
                })
            }
        }
    }
}

impl Order {
    fn compare(self, a: &Target, b: &Target) -> Ordering {
        // An entry without the date goes last.
        let date = |get: &dyn Fn(&Entry) -> Option<Timestamp>| {
            let key = |t: &Target| get(t.entry()).map_or((true, None), |s| (false, Some(s.start())));
            key(a).cmp(&key(b))
        };
        let state = |t: &Target| t.entry().state().and_then(|s| t.entry().keywords().all().position(|k| k == s)).unwrap_or(usize::MAX);
        let result = match self.by {
            SortBy::Notebook => by_notebook(a, b),
            SortBy::Title => compare(&a.entry().title().to_lowercase(), &b.entry().title().to_lowercase()),
            SortBy::Scheduled => date(&Entry::scheduled),
            SortBy::Deadline => date(&Entry::deadline),
            SortBy::Closed => date(&Entry::closed),
            SortBy::Created => date(&created),
            SortBy::Event => date(&|e| e.events().into_iter().map(|r| r.from).min_by_key(Timestamp::start)),
            SortBy::Priority => a.entry().priority().unwrap_or('B').cmp(&b.entry().priority().unwrap_or('B')),
            SortBy::State => state(a).cmp(&state(b)),
            SortBy::Position => a.index.cmp(&b.index),
        };
        if self.descending { result.reverse() } else { result }
    }
}

fn by_notebook(a: &Target, b: &Target) -> Ordering {
    compare(&a.notebook.to_lowercase(), &b.notebook.to_lowercase())
}

fn sort_key(word: &str) -> Option<SortBy> {
    Some(match word {
        "b" | "book" | "notebook" => SortBy::Notebook,
        "t" | "title" => SortBy::Title,
        "s" | "sched" | "scheduled" => SortBy::Scheduled,
        "d" | "dead" | "deadline" => SortBy::Deadline,
        "e" | "event" => SortBy::Event,
        "cr" | "created" => SortBy::Created,
        "c" | "close" | "closed" => SortBy::Closed,
        "p" | "pri" | "prio" | "priority" => SortBy::Priority,
        "state" | "st" => SortBy::State,
        "pos" | "position" => SortBy::Position,
        _ => return None,
    })
}

impl Query {
    pub fn matches(&self, target: &Target) -> bool {
        self.condition.as_ref().is_none_or(|c| c.test(target))
    }

    /// Sorts by each chosen order, then by notebook and position.
    pub fn compare(&self, a: &Target, b: &Target) -> Ordering {
        let chosen = self.order.iter().fold(Ordering::Equal, |found, o| found.then_with(|| o.compare(a, b)));
        chosen.then_with(|| by_notebook(a, b)).then_with(|| a.index.cmp(&b.index))
    }

    /// Any text is a valid search. A part that has no meaning counts as plain text.
    pub fn parse(text: &str) -> Query {
        let mut order = Vec::new();
        let mut agenda_days = None;
        let mut tokens = Vec::new();
        for token in TOKEN.find_iter(text).map(|m| m.as_str()) {
            let sort = SORT.captures(token).and_then(|m| Some(Order { by: sort_key(&m[2])?, descending: &m[1] == "." }));
            let days = DAYS.captures(token).and_then(|m| m[1].parse::<i32>().ok());
            if let Some(sort) = sort {
                order.push(sort);
            } else if let Some(days) = days {
                agenda_days = Some(days.clamp(1, 366));
            } else {
                tokens.push(token);
            }
        }
        let mut parts = Vec::new();
        let mut rest = tokens.into_iter();
        while rest.len() > 0 {
            parts.extend(group(&mut rest, 0));
        }
        Query { condition: join(parts, Condition::And), order, agenda_days }
    }
}

/// One part stands for itself. Several become a list.
fn join(mut parts: Vec<Condition>, list: fn(Vec<Condition>) -> Condition) -> Option<Condition> {
    if parts.len() > 1 { Some(list(parts)) } else { parts.pop() }
}

/// Reads up to the closing bracket.
fn group(tokens: &mut std::vec::IntoIter<&str>, depth: usize) -> Option<Condition> {
    let mut groups = Vec::new();
    let mut all = Vec::new();
    while let Some(token) = tokens.next() {
        match token {
            ")" => break,
            "(" if depth < DEEPEST => all.extend(group(tokens, depth + 1)),
            "(" | "and" => {}
            "or" => groups.extend(join(std::mem::take(&mut all), Condition::And)),
            _ => all.push(term(token)),
        }
    }
    groups.extend(join(all, Condition::And));
    join(groups, Condition::Or)
}

fn unquote(text: &str) -> String {
    match text.strip_prefix('"').and_then(|t| t.strip_suffix('"')) {
        Some(inside) => inside.replace("\\\"", "\"").replace("\\\\", "\\"),
        None => text.to_owned(),
    }
}

fn term(token: &str) -> Condition {
    if token.starts_with('"') {
        return Condition::Text(unquote(token));
    }
    let body = token.strip_prefix('.');
    let (key, value) = body.unwrap_or(token).split_once('.').unwrap_or_default();
    match rule(key, unquote(value)) {
        None => Condition::Text(token.to_owned()),
        Some(found) if body.is_some() => Condition::Not(Box::new(found)),
        Some(found) => found,
    }
}

fn rule(key: &str, value: String) -> Option<Condition> {
    if value.is_empty() {
        return None;
    }
    let field = match key {
        "b" => return Some(Condition::Notebook(value)),
        "i" => return Some(Condition::State(value)),
        "it" => {
            return Some(Condition::StateType(match value.to_lowercase().as_str() {
                "todo" => StateType::Todo,
                "done" => StateType::Done,
                "none" => StateType::None,
                _ => return None,
            }));
        }
        "p" | "ps" => {
            let mut letters = value.chars();
            return letters.next().filter(|c| letters.next().is_none() && c.len_utf16() == 1).map(|c| Condition::Priority(upper(c)));
        }
        "t" => return Some(Condition::Tag { tag: value, own: false }),
        "tn" => return Some(Condition::Tag { tag: value, own: true }),
        "s" => Field::Scheduled,
        "d" => Field::Deadline,
        "c" => Field::Closed,
        "cr" => Field::Created,
        "e" => Field::Event,
        _ => return None,
    };
    let relation = value.split_once('.').and_then(|(word, span)| {
        let relation = match word {
            "eq" => Relation::Eq,
            "ne" => Relation::Ne,
            "lt" => Relation::Lt,
            "le" => Relation::Le,
            "gt" => Relation::Gt,
            "ge" => Relation::Ge,
            _ => return None,
        };
        Some((relation, span))
    });
    // Orgzly reads "s.today" as "today or earlier" and "c.today" as "today or later".
    let usual = if matches!(field, Field::Closed | Field::Created) { Relation::Ge } else { Relation::Le };
    let (relation, span) = relation.unwrap_or((usual, &value));
    let days = |days| Some(Condition::Date { field, relation, days: Some(days), unit: TimeUnit::Day });
    match span.to_lowercase().as_str() {
        "none" | "no" => {
            let relation = if relation == Relation::Ne { relation } else { Relation::Eq };
            Some(Condition::Date { field, relation, days: None, unit: TimeUnit::Day })
        }
        "today" | "tod" => days(0),
        "tomorrow" | "tmrw" | "tom" => days(1),
        "yesterday" => days(-1),
        _ => {
            let m = INTERVAL.captures(span)?;
            let count = m[2].parse::<i64>().ok().filter(|c| *c <= 100_000)?;
            Some(Condition::Date { field, relation, days: Some(if &m[1] == "-" { -count } else { count }), unit: TimeUnit::of(&m[3])? })
        }
    }
}
