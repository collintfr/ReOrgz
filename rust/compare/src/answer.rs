//! Answers each case with the Rust library. `kotlin/Answer.kt` does the same with the Kotlin one,
//! so keep the two files in step.

use std::collections::{BTreeMap, HashMap};
use std::fmt::{Debug, Display};
use std::ops::Range;
use std::sync::Arc;

use orgzly::editing::{self, Vocabulary};
use orgzly::entry::{clean_tag, protect};
use orgzly::query::{Condition, StateType, Target};
use orgzly::text::{
    byte_at, compare, contains_ignore_case, eq_ignore_case, is_blank, split_lines, starts_with_ignore_case, trim, trim_end, upper, utf16_len, whole_number,
};
use orgzly::{Date, DateTime, Document, Entry, Heading, Keep, Keywords, Plan, Query, Side, Time, TimeRange, Timestamp, Way, diff, merge};

use crate::{chat, parts, rules};

pub const ITEM: &str = "\u{1}";
pub const PART: &str = "\u{2}";

pub fn show(value: Option<impl Display>) -> String {
    value.map_or("~".to_owned(), |v| format!("={v}"))
}

pub(crate) fn read(value: &str) -> Option<&str> {
    value.strip_prefix('=')
}

pub(crate) fn list(value: &str) -> Vec<String> {
    if value.is_empty() { Vec::new() } else { value.split(PART).map(str::to_owned).collect() }
}

fn keywords(value: &str) -> Arc<Keywords> {
    let (todo, done) = value.split_once(ITEM).unwrap();
    Arc::new(Keywords { todo: list(todo), done: list(done) })
}

pub(crate) fn date(value: &str) -> Date {
    Date::EPOCH.plus_days(value.parse().unwrap()).unwrap()
}

pub(crate) fn moment(value: &str) -> DateTime {
    let (day, second) = value.split_once(' ').unwrap();
    let second: u32 = second.parse().unwrap();
    date(day).at(Time::new(second / 3600, second / 60 % 60).and_then(|t| t.with_seconds(second % 60)).unwrap())
}

/// Prints a list as Kotlin does.
pub(crate) fn listed<T: Display>(values: impl IntoIterator<Item = T>) -> String {
    format!("[{}]", values.into_iter().map(|v| v.to_string()).collect::<Vec<_>>().join(", "))
}

pub(crate) fn or_null<T: Display>(value: Option<T>) -> String {
    value.map_or("null".to_owned(), |v| v.to_string())
}

fn ranges(found: &[TimeRange]) -> Vec<String> {
    found.iter().map(|r| format!("{}--{}", r.from, or_null(r.to.as_ref()))).collect()
}

/// Turns "OpenDrawer" into "open_drawer".
pub(crate) fn name(value: impl Debug) -> String {
    let mut result = String::new();
    for c in format!("{value:?}").chars() {
        if c.is_uppercase() && !result.is_empty() {
            result.push('_');
        }
        result.push(c.to_ascii_lowercase());
    }
    result
}

fn positions(text: &str, range: &Range<usize>) -> String {
    format!("{}..{}", utf16_len(&text[..range.start]), utf16_len(&text[..range.end]))
}

fn parts(d: &Document) -> String {
    let entries: Vec<_> = d.entries().iter().map(|e| [e.headline(), e.planning(), e.drawer(), e.body()].join(PART)).collect();
    format!("{}{ITEM}{}", d.preamble(), entries.join(ITEM))
}

fn document(out: &mut Vec<String>, d: &Document) {
    out.push(format!("parts: {}", parts(d)));
    out.push(format!("text: {}", d.text()));
    let words = d.keywords();
    out.push(format!("words: {}{ITEM}{}", words.todo.join(PART), words.done.join(PART)));
    out.push(format!("title: {}", show(d.title())));
    out.push(format!("file tags: {}", d.file_tags().join(PART)));
    for (i, e) in d.entries().iter().enumerate() {
        let mut add = |name: &str, value: String| out.push(format!("{name} {i}: {value}"));
        add("heading", [e.level().to_string(), show(e.state()), show(e.priority()), e.title().to_owned(), e.tags().join(PART)].join(ITEM));
        add("flags", listed([e.is_done(), e.is_open(), e.is_archived()]));
        add("dates", listed([e.scheduled(), e.deadline(), e.closed()].map(show)));
        add("properties", e.properties().iter().map(|p| format!("{}{PART}{}", p.name, p.value)).collect::<Vec<_>>().join(ITEM));
        add("events", listed(ranges(&e.events())));
        add("text", e.text());
        add("until", show(e.repeat_until()));
        add("repeats", listed(e.repeats()));
        let run = d.subtree(i);
        add("place", format!("{} {} {}..{} {}", or_null(d.parent_of(i)), listed(d.ancestors_of(i)), run.start, run.end, listed(d.children_of(i))));
        add("all tags", format!("{}{ITEM}{}", d.all_tags(i).join(PART), d.inherited_tags(i).join(PART)));
        add("path", d.path(i).join(PART));
        add("inherited", show(d.inherited_property(i, "Effort")));
    }
}

fn heading(c: &[&str]) -> Heading {
    Heading {
        level: c[2].parse().unwrap(),
        title: c[3].to_owned(),
        state: read(c[4]).map(str::to_owned),
        priority: read(c[5]).and_then(|p| p.chars().next()),
        tags: list(c[6]),
    }
}

fn edit(out: &mut Vec<String>, a: &[String]) {
    let now = moment(&a[2]);
    let mut doc = Document::parse_with(&a[1], keywords(&a[0]));
    let mut other = Document::parse_with("", keywords(&a[0]));
    for step in &a[3..] {
        let c: Vec<&str> = step.split(ITEM).collect();
        let size = doc.entries().len();
        let n: usize = c[1].parse().unwrap();
        let i = if size == 0 { 0 } else { n % size };
        match c[0] {
            "setting" => doc = doc.with_setting(c[2], read(c[3])),
            "preamble" => doc = doc.with_preamble(c[2]),
            "append" => doc = doc.append((size > 0 && !n.is_multiple_of(3)).then_some(i), &[Entry::create(heading(&c), c[7])]),
            _ if size == 0 => {}
            "insert" => doc = doc.insert(i, &[Entry::create(heading(&c), c[7])]),
            "remove" => doc = doc.remove(i),
            "state" => doc = doc.change_state(i, read(c[2]), now),
            "arrange" => {
                let chosen: Vec<usize> = list(c[3]).iter().map(|x| x.parse::<usize>().unwrap() % size).collect();
                let result = doc.arrange(&chosen, [Way::Up, Way::Down, Way::In, Way::Out][c[2].parse::<usize>().unwrap()]);
                out.push(format!("order: {}", listed(result.order)));
                doc = result.doc;
            }
            "archive" => {
                let t = doc.archive_target(i, c[2]);
                out.push(format!("target: {}{ITEM}{}", t.file_name, show(t.heading)));
                let result = doc.archive(i, c[2], (c[3] != "new").then_some(&other), now);
                out.push(format!("at: {}", result.at));
                (doc, other) = (result.source, result.archive);
            }
            "sweep" => {
                let result = doc.sweep(c[2], &BTreeMap::from([(c[3].to_owned(), other.clone())]), now);
                out.push(format!("swept: {} {}", result.moved, result.stayed));
                let mut files: Vec<_> = result.archives.iter().collect();
                files.sort_by(|x, y| compare(x.0, y.0));
                out.extend(files.iter().map(|(name, d)| format!("file: {name}{ITEM}{}", parts(d))));
                doc = result.source;
            }
            "restore" => {
                if !other.entries().is_empty() {
                    let result = other.restore(n % other.entries().len(), &doc);
                    out.push(format!("at: {}", result.at));
                    (doc, other) = (result.source, result.archive);
                }
            }
            _ => {
                let e = &doc.entries()[i];
                let changed = match c[0] {
                    "heading" => e.with_heading(heading(&c)),
                    "plan" => {
                        let plan = [Plan::Scheduled, Plan::Deadline, Plan::Closed].into_iter().find(|p| p.name() == c[2]).unwrap();
                        e.with_plan(plan, read(c[3]).and_then(Timestamp::parse).as_ref())
                    }
                    "property" => e.with_property(c[2], read(c[3])),
                    "text" => e.with_text(c[2]),
                    "body" => e.with_body(c[2]),
                    "log" => e.with_log(c[2]),
                    "level" => e.with_level(c[2].parse().unwrap()),
                    "until" => e.with_repeat_until(read(c[2]).map(date)),
                    "toggle" => e.toggle_checkbox(c[2].parse().unwrap()),
                    "change" => {
                        let result = e.change_state(read(c[2]), now);
                        out.push(format!("repeated: {}", result.repeated));
                        result.entry
                    }
                    step => panic!("Unknown step {step}"),
                };
                doc = doc.replace(i, changed);
            }
        }
        out.push(format!("{}: {}", c[0], parts(&doc)));
        out.push(format!("other: {}", parts(&other)));
    }
    document(out, &doc);
}

fn time(out: &mut Vec<String>, a: &[String]) {
    let now = moment(&a[1]);
    let parsed = Timestamp::parse(&a[0]);
    out.push(format!("parsed: {}", or_null(parsed.as_ref())));
    let found = TimeRange::find_active(&a[0]);
    out.push(format!("ranges: {}", listed(ranges(&found).iter().zip(&found).map(|(text, r)| format!("{text} {}", r.contains(now.date))))));
    let Some(t) = parsed else { return };
    let nanos = |time: Time| (time.hour() * 60 + time.minute()) * 60_000_000_000;
    out.push(format!("start: {} {}", t.start().date.days_since_epoch(), nanos(t.start().time)));
    out.extend([0, 1, 2, 7, 100].map(|n| format!("shift {n}: {}", t.shift(n))));
    out.push(format!("done: {}", t.after_done(now)));
    out.push(format!("done twice: {}", t.after_done(now).after_done(now)));
    out.push(format!("next: {}", t.next_after(now)));
    out.extend([0, 14, 400].map(|n| format!("warning {n}: {}", t.warning_date(n))));
}

fn condition(c: &Condition) -> String {
    let all = |parts: &[Condition]| parts.iter().map(condition).collect::<Vec<_>>().join(ITEM);
    match c {
        Condition::And(parts) => format!("and({})", all(parts)),
        Condition::Or(parts) => format!("or({})", all(parts)),
        Condition::Not(part) => format!("not({})", condition(part)),
        Condition::Text(text) => format!("text({text})"),
        Condition::Notebook(name) => format!("notebook({name})"),
        Condition::State(state) => format!("state({state})"),
        Condition::StateType(StateType::Todo) => "type(todo)".to_owned(),
        Condition::StateType(StateType::Done) => "type(done)".to_owned(),
        Condition::StateType(StateType::None) => "type(none)".to_owned(),
        Condition::Priority(p) => format!("priority({p})"),
        Condition::Tag { tag, own } => format!("tag({tag} {own})"),
        Condition::Date { field, relation, days, unit } => format!("date({} {} {} {})", name(field), name(relation), or_null(*days), unit.letter()),
    }
}

fn query(out: &mut Vec<String>, a: &[String]) {
    let q = Query::parse(&a[0]);
    let today = date(&a[1]);
    let order = listed(q.order.iter().map(|o| format!("{} {}", name(o.by), o.descending)));
    out.push(format!("query: {} {order} {}", q.condition.as_ref().map_or("all".to_owned(), condition), or_null(q.agenda_days)));
    let docs: Vec<(&str, Document)> = a[2..].chunks(2).map(|p| (p[0].as_str(), Document::parse(&p[1]))).collect();
    let mut targets: Vec<Target> =
        docs.iter().flat_map(|(notebook, doc)| (0..doc.entries().len()).map(move |index| Target { doc, index, notebook, today })).collect();
    let shown = |t: &Target| format!("{} {}", t.notebook, t.index);
    out.push(format!("found: {}", listed(targets.iter().filter(|t| q.matches(t)).map(shown))));
    targets.sort_by(|x, y| q.compare(x, y));
    out.push(format!("sorted: {}", listed(targets.iter().map(shown))));
}

fn merged(out: &mut Vec<String>, a: &[String]) {
    let mut choices = HashMap::new();
    let keeps = a[4].as_bytes();
    for round in 0..3 {
        let r = merge(read(&a[1]), &a[2], &a[3], &choices, &keywords(&a[0]));
        out.push(format!("merged: {}", r.text));
        for (i, c) in r.conflicts.into_iter().enumerate() {
            out.push(format!("conflict: {}", [&c.id, &c.path.join(PART), &c.part.to_string(), &c.mine, &c.theirs].map(String::as_str).join(ITEM)));
            if let Some(keep) = [Keep::Mine, Keep::Theirs, Keep::Both].get(usize::from(keeps[(i + round) % keeps.len()] - b'0')) {
                choices.insert(c.id, *keep);
            }
        }
    }
}

fn editor(out: &mut Vec<String>, a: &[String]) {
    let text = &a[0];
    let words = keywords(&a[1]);
    out.push(format!("spans: {}", listed(editing::spans(text, &words).iter().map(|s| format!("{} {}", positions(text, &s.range), name(s.style))))));
    out.push(format!("problems: {}", listed(editing::check(text, &words).iter().map(|w| format!("{} {}", w.line, name(w.problem))))));
    let known = Vocabulary { keywords: (*words).clone(), tags: list(&a[2]), properties: list(&a[3]), headings: list(&a[4]), today: date(&a[5]) };
    for cursor in &a[6..] {
        let found = editing::suggest(text, byte_at(text, cursor.parse().unwrap()), &known, 8);
        let found: Vec<_> = found.iter().map(|s| [s.label.as_str(), &s.text, &positions(text, &s.replace)].join(PART)).collect();
        out.push(format!("suggest {cursor}: {}", found.join(ITEM)));
    }
}

fn pair(a: &str, b: &str) -> String {
    listed([
        eq_ignore_case(a, b).to_string(),
        starts_with_ignore_case(a, b).to_string(),
        contains_ignore_case(a, b).to_string(),
        (compare(a, b) as i32).to_string(),
        is_blank(a).to_string(),
        show(Some(trim(a))),
        show(Some(trim_end(a))),
    ])
}

/// The case for 64 characters. Each comes with its forms, so that Kotlin can tell which ones Java knows.
pub fn letters_case(from: u32) -> Vec<String> {
    let forms = |code| char::from_u32(code).map_or(String::new(), |c| format!("{c}{}{}", c.to_uppercase(), c.to_lowercase()));
    ["letters".to_owned(), from.to_string()].into_iter().chain((from..from + 64).map(forms)).collect()
}

fn letters(out: &mut Vec<String>, from: u32, count: u32) {
    out.extend((from..from + count).map(|code| {
        let Some(letter) = char::from_u32(code) else { return String::new() };
        let c = letter.to_string();
        let capital = if letter.len_utf16() == 1 { format!("{} {}", upper(letter), letter.is_uppercase()) } else { String::new() };
        let forms = [c.to_lowercase(), c.to_uppercase(), c.to_uppercase().to_lowercase(), c.to_lowercase().to_uppercase()];
        format!(
            "{code} {} {} {} {capital} {}",
            or_null(whole_number(&c)),
            pair(&c, ""),
            or_null(clean_tag(&(c.clone() + "x"))),
            listed(forms.iter().map(|n| pair(&c, n)))
        )
    }));
}

pub fn answer(case: &[String]) -> Vec<String> {
    let mut out = Vec::new();
    let a = &case[1..];
    match case[0].as_str() {
        "document" => document(&mut out, &Document::parse_with(&a[1], keywords(&a[0]))),
        "edit" => edit(&mut out, a),
        "time" => time(&mut out, a),
        "query" => query(&mut out, a),
        "merge" => merged(&mut out, a),
        "editor" => editor(&mut out, a),
        "diff" => out.extend(diff::lines(&a[0], &a[1]).into_iter().map(|l| {
            let side = match l.side {
                Side::Same => "same",
                Side::Removed => "removed",
                Side::Added => "added",
            };
            format!("{side}: {}", l.text)
        })),
        "words" => {
            out.push(format!("tag: {}", show(clean_tag(&a[0]))));
            out.push(format!("protect: {}", protect(&a[0])));
            out.push(format!("lines: {}", split_lines(&a[0]).join(PART)));
        }
        "notebooks" => rules::books(&mut out, a),
        "agenda" => rules::agenda(&mut out, a),
        "alarms" => rules::rings(&mut out, a),
        "names" => rules::names(&mut out, &a[0]),
        "pair" => out.push(format!("pair: {}", pair(&a[0], &a[1]))),
        "letters" => letters(&mut out, a[0].parse().unwrap(), a.len() as u32 - 1),
        "colors" => parts::colors(&mut out, a[0].parse().unwrap(), a[1].parse().unwrap()),
        "sync" => parts::sync(&mut out, a),
        "update" => parts::update(&mut out, &a[0], &a[1]),
        "ringing" => parts::ringing(&mut out, a),
        "label" => parts::label(&mut out, a),
        "confirm" => parts::confirm(&mut out, a),
        "reason" => parts::reason(&mut out, &a[0], a[1] == "true", a[2].parse().unwrap()),
        "prose" => chat::prose(&mut out, &a[0]),
        "when" => chat::whenever(&mut out, &a[0], moment(&a[1])),
        "wire" => chat::wire(&mut out, a),
        "chat" => chat::chat(&mut out, a),
        kind => panic!("Unknown case {kind}"),
    }
    out
}
