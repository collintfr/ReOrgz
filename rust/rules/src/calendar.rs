//! Turns a calendar link into a notebook. The calendar owns the entries, so each refresh writes them
//! all again. The same calendar on the same day always gives the same text, on the phone and on the server.

use std::collections::{BTreeMap, HashSet};
use std::str::FromStr;
use std::sync::LazyLock;

use calcard::common::timezone::Tz;
use calcard::icalendar::dates::TimeOrDelta;
use calcard::icalendar::{ICalendar, ICalendarComponent, ICalendarComponentType, ICalendarProperty, ICalendarStatus, ICalendarValue};
use chrono::{Datelike, NaiveDateTime, Timelike};
use orgzly::entry::Heading;
use orgzly::text::{compile, is_blank, trim};
use orgzly::{Date, DateTime, Document, Entry, Time, TimeRange, Timestamp};
use regex::Regex;

use crate::notebook::{ICON, Notebook};

/// The setting in the file that holds the link.
pub const LINK: &str = "REORGZ_CALENDAR";
const NOTE: &str = "# ReOrgz writes the entries below again at each refresh. Change them in the calendar, not here.\n";
/// A daily event reaches this after 50 years. It stops a broken rule that repeats each second.
const MAX_REPEATS: usize = 20_000;
/// How long a refresh stays good, in milliseconds. Regular syncs come up to a few minutes early.
const FRESH: i64 = 55 * 60_000;
const MONTHS_BACK: i64 = 1;
const MONTHS_AHEAD: i64 = 13;
/// Some invitations carry pages of legal text.
const MAX_TEXT: usize = 4_000;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
#[cfg_attr(feature = "phone", derive(uniffi::Error))]
pub enum BadCalendar {
    /// The answer isn't a calendar, or only a part of one arrived.
    NotACalendar,
}

impl std::fmt::Display for BadCalendar {
    fn fmt(&self, f: &mut std::fmt::Formatter) -> std::fmt::Result {
        f.write_str("the link doesn't lead to a whole calendar")
    }
}

impl std::error::Error for BadCalendar {}

impl Notebook {
    /// The link behind this notebook, if a calendar fills it.
    pub fn calendar_link(&self) -> Option<&str> {
        self.doc.setting(LINK).filter(|l| !l.is_empty())
    }

    /// True if `new` changes entries that belong to a calendar. The name and the look are the user's own.
    pub fn is_locked(&self, new: &Document) -> bool {
        self.calendar_link().is_some() && self.doc.entries() != new.entries()
    }
}

/// Reads what the user typed or pressed. Returns `None` if it can't be the link of a calendar.
pub fn read_link(text: &str) -> Option<String> {
    static FORM: LazyLock<Regex> = LazyLock::new(|| compile(r"(?i)\A(webcals?|https?)://([^\s/?#]+[^\s]*)\z"));
    let found = FORM.captures(trim(text))?;
    let scheme = if found[1].eq_ignore_ascii_case("http") { "http" } else { "https" };
    Some(format!("{scheme}://{}", &found[2]))
}

/// True for a link in a note that surely leads to a calendar.
pub fn is_link(text: &str) -> bool {
    static FORM: LazyLock<Regex> = LazyLock::new(|| compile(r"(?i)\A(?:webcals?://|https?://[^?#\s]*\.ics(?:[?#]|\z))"));
    FORM.is_match(trim(text)) && read_link(text).is_some()
}

/// A notebook for a new calendar, still without its events.
pub fn new_notebook(title: &str, link: &str) -> Document {
    let blank = Document::parse(NOTE).with_setting("TITLE", Some(trim(title)));
    blank.with_setting(ICON, Some("calendar")).with_setting(LINK, Some(link))
}

/// True if it is time to get the calendars again.
pub fn is_due(last: Option<i64>, now: i64) -> bool {
    last.is_none_or(|last| !(0..FRESH).contains(&(now - last)))
}

struct Event {
    first: DateTime,
    title: String,
    id: String,
    place: String,
    text: String,
    dates: Vec<(DateTime, String)>,
}

/// Fills the notebook from `ics`, the text behind its link. `zone` is the user's own time zone, such as
/// "Europe/Paris". The top of the file stays, because it holds the name, the color and the link.
pub fn refresh(old: &Document, ics: &str, today: Date, zone: &str) -> Result<Document, BadCalendar> {
    let whole = trim(ics.trim_start_matches('\u{feff}'));
    let ends = |end: &str| whole.get(whole.len().saturating_sub(end.len())..).is_some_and(|e| e.eq_ignore_ascii_case(end));
    if !ends("END:VCALENDAR") {
        return Err(BadCalendar::NotACalendar);
    }
    let zone = chrono_tz::Tz::from_str(zone).unwrap_or(chrono_tz::UTC);
    let calendars = all(whole)?;
    let (year, month, _) = today.parts();
    let start_of = |months: i64| {
        let count = year * 12 + i64::from(month) - 1 + months;
        Date::new(count.div_euclid(12), count.rem_euclid(12) as u32 + 1, 1).unwrap_or(today)
    };
    let window = (start_of(-MONTHS_BACK), start_of(MONTHS_AHEAD));
    let mut events: Vec<Event> = calendars.iter().flat_map(|c| events(c, zone, window)).collect();
    events.sort_by(|a, b| (a.first, &a.title, &a.id, &a.text).cmp(&(b.first, &b.title, &b.id, &b.text)));

    let mut used = HashSet::new();
    let entries: Vec<Entry> = events.into_iter().map(|e| entry(e, &mut used)).collect();
    let mut text = old.preamble().to_owned();
    if !text.is_empty() && !text.ends_with('\n') {
        text.push('\n');
    }
    entries.iter().for_each(|e| text.push_str(e.raw()));
    Ok(Document::parse(&text))
}

/// Every calendar in the text. Usually there is one.
fn all(text: &str) -> Result<Vec<ICalendar>, BadCalendar> {
    let mut parser = calcard::Parser::new(text);
    let mut found = Vec::new();
    loop {
        match parser.entry() {
            calcard::Entry::ICalendar(calendar) => found.push(calendar),
            calcard::Entry::Eof => break,
            // One line that breaks the rules must not hide every other event.
            calcard::Entry::InvalidLine(_) => {}
            _ => return Err(BadCalendar::NotACalendar),
        }
    }
    if found.is_empty() { Err(BadCalendar::NotACalendar) } else { Ok(found) }
}

fn text_of(c: &ICalendarComponent, name: &ICalendarProperty) -> String {
    let value = c.property(name).and_then(|e| e.values.first()).and_then(|v| v.as_text()).unwrap_or_default();
    // Other control characters have no place in a note.
    trim(&value.replace("\r\n", "\n").replace('\r', "\n").replace(|c: char| c.is_control() && c != '\n' && c != '\t', "")).to_owned()
}

fn events(calendar: &ICalendar, zone: chrono_tz::Tz, window: (Date, Date)) -> Vec<Event> {
    let zones: Vec<&ICalendarComponent> = calendar.components.iter().filter(|c| c.component_type == ICalendarComponentType::VTimezone).collect();
    let mut by_id: BTreeMap<String, Vec<&ICalendarComponent>> = BTreeMap::new();
    for (i, c) in calendar.components.iter().enumerate().filter(|(_, c)| c.component_type == ICalendarComponentType::VEvent) {
        // An event without an id is only itself.
        let id = c.uid().map_or_else(|| format!("\0{i}"), str::to_owned);
        by_id.entry(id).or_default().push(c);
    }
    // A time that a change of the clocks skips has no zone. Its own numbers are the best guess.
    let here = |at: &chrono::DateTime<Tz>| if at.timezone() == Tz::Floating { at.naive_local() } else { at.with_timezone(&zone).naive_local() };
    let mut found = Vec::new();
    for (id, parts) in by_id {
        // The library looks for moved events by their time and version alone, so give it one event at a time.
        // Many calendars also change the version of a moved event, so leave that out.
        let clean = |c: &&ICalendarComponent| {
            let mut c = (*c).clone();
            c.entries.retain(|e| e.name != ICalendarProperty::Sequence);
            c
        };
        let one = ICalendar { components: zones.iter().chain(&parts).map(clean).collect() };
        let mut groups: BTreeMap<(String, String, String), Vec<(DateTime, String)>> = BTreeMap::new();
        for at in one.expand_dates(zone, MAX_REPEATS).events {
            let Some(c) = one.components.get(at.comp_id as usize) else { continue };
            if c.status() == Some(&ICalendarStatus::Cancelled) {
                continue;
            }
            let start = here(&at.start);
            let end = match at.end {
                TimeOrDelta::Time(end) => here(&end),
                TimeOrDelta::Delta(delta) => here(&(at.start + delta)),
            };
            let Some((first, last, stamp)) = stamp(start, end, is_all_day(c)) else { continue };
            if last >= window.0 && first.date < window.1 {
                let key = (text_of(c, &ICalendarProperty::Summary), text_of(c, &ICalendarProperty::Location), text_of(c, &ICalendarProperty::Description));
                groups.entry(key).or_default().push((first, stamp));
            }
        }
        for ((title, place, text), mut dates) in groups {
            dates.sort();
            dates.dedup();
            found.push(Event { first: dates[0].0, title, id: id.trim_start_matches('\0').to_owned(), place, text, dates });
        }
    }
    found
}

fn is_all_day(c: &ICalendarComponent) -> bool {
    let start = c.property(&ICalendarProperty::Dtstart).and_then(|e| e.values.first());
    matches!(start, Some(ICalendarValue::PartialDateTime(d)) if !d.has_time())
}

fn local(at: NaiveDateTime) -> Option<DateTime> {
    Some(Date::new(i64::from(at.year()), at.month(), at.day())?.at(Time::new(at.hour(), at.minute())?))
}

/// The start, the last day, and the org date or range.
fn stamp(start: NaiveDateTime, end: NaiveDateTime, all_day: bool) -> Option<(DateTime, Date, String)> {
    let (from, to) = (local(start)?, local(end)?.max(local(start)?));
    let date = |date: Date, time: Option<Time>, end_time: Option<Time>| Timestamp { date, time, end_time, active: true, repeater: None, delay: None };
    if all_day {
        // The calendar names the first day after the event. Half a day covers a change of the clocks.
        let days = ((end - start).num_hours() + 12) / 24;
        let last = from.date.plus_days((days - 1).max(0))?;
        let first = date(from.date, None, None);
        return Some((from, last, if last == from.date { first.to_string() } else { format!("{first}--{}", date(last, None, None)) }));
    }
    if to.date == from.date {
        let end = (to.time != from.time).then_some(to.time);
        return Some((from, from.date, date(from.date, Some(from.time), end).to_string()));
    }
    if to.time == Time::MIDNIGHT && from.date.plus_days(1) == Some(to.date) {
        // Org has no 24:00, and the next day must not show this event.
        return Some((from, from.date, date(from.date, Some(from.time), Time::new(23, 59).filter(|t| *t > from.time)).to_string()));
    }
    Some((from, to.date, format!("{}--{}", date(from.date, Some(from.time), None), date(to.date, Some(to.time), None))))
}

fn entry(event: Event, used: &mut HashSet<String>) -> Entry {
    let title = event.title.split_whitespace().collect::<Vec<_>>().join(" ");
    let heading = |title: String| Heading { level: 1, state: None, priority: None, title, tags: Vec::new() };
    let mut made = Entry::create(heading(title.clone()), "");
    if made.title() != title || made.state().is_some() {
        // An invisible mark stops org from reading a state or tags in the title.
        made = Entry::create(heading(format!("\u{200b}{title}\u{200b}")), "");
    }
    let id: String = event.id.split_whitespace().collect();
    if !id.is_empty() {
        // An event that differs on some days has an entry for each version.
        let versions = std::iter::once(id.clone()).chain(std::iter::once(format!("{id}/{}", event.first.date))).chain((2..).map(|n| format!("{id}/{n}")));
        let own = versions.into_iter().find(|v| used.insert(v.clone()));
        made = made.with_property("ID", own.as_deref());
    }
    if !event.place.is_empty() {
        made = made.with_property("LOCATION", Some(&event.place));
    }
    let dates = event.dates.iter().map(|(_, s)| s.as_str()).collect::<Vec<_>>().join("\n");
    let mut text = without_dates(&event.text);
    if let Some((at, _)) = text.char_indices().nth(MAX_TEXT) {
        text.truncate(at);
        text.push('…');
    }
    made.with_text(&if is_blank(&text) { dates } else { format!("{dates}\n{text}") })
}

/// A date in the description isn't a date of the event, so make it inactive.
fn without_dates(text: &str) -> String {
    static DATE: LazyLock<Regex> = LazyLock::new(|| compile(r"<([0-9]{4}-[0-9]{2}-[0-9]{2}[^<>\n]*)>"));
    if TimeRange::find_active(text).is_empty() { text.to_owned() } else { DATE.replace_all(text, "[$1]").into_owned() }
}
