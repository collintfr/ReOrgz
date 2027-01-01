//! When alarms and notifications ring. The phone does the ringing, so that part stays in the app.

use std::collections::{BTreeSet, HashMap};

use itertools::Itertools;
use orgzly::document::stem;
use orgzly::entry::ARCHIVE_TAG;
use orgzly::text::{compare, eq_ignore_case, is_blank, starts_with_ignore_case, trim, utf16_len, whole_number};
use orgzly::{DateTime, Entry, Time, Timestamp};

use serde::de::Error;
use serde::{Deserialize, Deserializer, Serialize, Serializer};

use crate::agenda::DateKind;
use crate::notebook::{self, EntryRef, Found, Notebook, current};
use crate::objects;
use crate::ringing::WaysOut;

/// Tags that ReOrgz acts on.
pub const ALARM: &str = "alarm";
pub const NOTIFY: &str = "notify";
pub const NAG: &str = "nag";
pub const SILENT: &str = "silent";

pub const TAGS: [&str; 4] = [ALARM, NOTIFY, NAG, SILENT];

/// Properties that ReOrgz acts on.
pub const ALARM_AT: &str = "ALARM_AT";
pub const ALARM_LEAD: &str = "ALARM_LEAD";
pub const ALARM_DISMISS: &str = "ALARM_DISMISS";
pub const ALARM_SOUND: &str = "ALARM_SOUND";
pub const ALARM_SNOOZE: &str = "ALARM_SNOOZE";
pub const ALARM_DAYS: &str = "ALARM_DAYS";
/// Turns an alarm off and keeps its settings.
pub const ALARM_OFF: &str = "ALARM_OFF";
/// The times of the rings that the user skipped, such as "2027-01-12T07:00".
pub const ALARM_SKIP: &str = "ALARM_SKIP";
/// How long before a ring the user can no longer get out of it, such as "3h".
pub const ALARM_LOCK: &str = "ALARM_LOCK";
/// A notice before an alarm comes this long before it rings, or before it locks.
const NOTICE_MINUTES: i64 = 60;
const LONGEST_LOCK_MINUTES: i32 = 1440;

pub(crate) const DAYS: [&str; 7] = ["monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday"];
/// An alarm or a scheduled task on chosen weekdays looks this many repeats ahead.
pub(crate) const MOST_TRIES: usize = 400;
const SKIPS_SHOWN: usize = 10;

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize, strum::Display)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
#[strum(serialize_all = "lowercase")]
#[cfg_attr(feature = "phone", derive(uniffi::Enum))]
pub enum NotifyStyle {
    Silent,
    Standard,
    Persistent,
    Nag,
    Alarm,
}

/// How you stop an alarm. In org text: "none", "code:Kitchen", "object:toothbrush", "item:Pills, Vitamins", "slider", "numbers", "reason".
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
// The names in saved files come from the first version of the app, which wrote them in Kotlin.
#[serde(tag = "type")]
#[cfg_attr(feature = "phone", derive(uniffi::Enum))]
pub enum StopMethod {
    #[serde(rename = "com.collintfr.reorgz.core.StopMethod.Button")]
    Button,
    #[serde(rename = "com.collintfr.reorgz.core.StopMethod.Code")]
    Code { name: String },
    #[serde(rename = "com.collintfr.reorgz.core.StopMethod.Thing")]
    Thing { category: String },
    #[serde(rename = "com.collintfr.reorgz.core.StopMethod.Items")]
    Items { names: Vec<String> },
    /// These three need no camera, so they are also the ways out when you can't scan.
    #[serde(rename = "com.collintfr.reorgz.core.StopMethod.Slider")]
    Slider,
    #[serde(rename = "com.collintfr.reorgz.core.StopMethod.Numbers")]
    Numbers,
    #[serde(rename = "com.collintfr.reorgz.core.StopMethod.WrittenReason")]
    WrittenReason,
}

impl StopMethod {
    /// Returns `None` if the text isn't valid.
    pub fn parse(text: Option<&str>) -> Option<StopMethod> {
        let Some(text) = text else { return Some(StopMethod::Button) };
        let (kind, value) = text.split_once(':').unwrap_or((text, ""));
        let value = trim(value);
        match trim(kind).to_lowercase().as_str() {
            "" | "none" => Some(StopMethod::Button),
            "slider" => Some(StopMethod::Slider),
            "numbers" => Some(StopMethod::Numbers),
            "reason" => Some(StopMethod::WrittenReason),
            "code" if !value.is_empty() => Some(StopMethod::Code { name: value.to_owned() }),
            "object" => objects::IDS.into_iter().find(|id| eq_ignore_case(id, value)).map(|id| StopMethod::Thing { category: id.to_owned() }),
            "item" => {
                let names: Vec<String> = value.split(',').map(trim).filter(|n| !n.is_empty()).map(str::to_owned).collect();
                (!names.is_empty()).then_some(StopMethod::Items { names })
            }
            _ => None,
        }
    }
}

#[cfg_attr(feature = "phone", uniffi::export)]
impl StopMethod {
    /// The text for the org file.
    pub fn text(&self) -> String {
        match self {
            StopMethod::Button => "none".to_owned(),
            StopMethod::Code { name } => format!("code:{name}"),
            StopMethod::Thing { category: id } => format!("object:{id}"),
            StopMethod::Items { names } => format!("item:{}", names.join(", ")),
            StopMethod::Slider => "slider".to_owned(),
            StopMethod::Numbers => "numbers".to_owned(),
            StopMethod::WrittenReason => "reason".to_owned(),
        }
    }
}

/// How notes with this tag or in this notebook remind you.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct NotifyRule {
    #[serde(default)]
    pub tag: String,
    #[serde(default)]
    pub notebook: String,
    pub style: NotifyStyle,
    #[serde(default = "on_time")]
    pub lead_minutes: Vec<i32>,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default, rename_all = "camelCase")]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct ReminderSettings {
    /// When a date without a time reminds you.
    #[serde(flatten, with = "all_day")]
    pub all_day_time: Time,
    pub remind_scheduled: bool,
    pub remind_deadlines: bool,
    pub remind_events: bool,
    pub style: NotifyStyle,
    pub lead_minutes: Vec<i32>,
    pub rules: Vec<NotifyRule>,
    pub nag_minutes: i32,
    pub snooze_minutes: i32,
    pub sound: String,
    /// When the summary of the day comes, if the user wants one.
    #[serde(flatten, with = "summary")]
    pub summary: Option<Time>,
    pub ways_out: WaysOut,
    /// Shows a quiet notification before each alarm, so the user can skip it in time.
    pub early_notice: bool,
}

impl Default for ReminderSettings {
    fn default() -> Self {
        ReminderSettings {
            all_day_time: Time::new(9, 0).expect("9:00 is a time"),
            remind_scheduled: true,
            remind_deadlines: true,
            remind_events: true,
            style: NotifyStyle::Standard,
            lead_minutes: vec![0],
            rules: Vec::new(),
            nag_minutes: 10,
            snooze_minutes: 10,
            sound: "gentle_guitar".to_owned(),
            summary: None,
            ways_out: WaysOut::default(),
            early_notice: true,
        }
    }
}

/// One alarm or notification at a set time.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct Ring {
    #[serde(rename = "ref")]
    pub entry_ref: EntryRef,
    pub kind: DateKind,
    pub at: DateTime,
    pub due: DateTime,
    pub all_day: bool,
    pub style: NotifyStyle,
    #[serde(default = "button")]
    pub stop: StopMethod,
    #[serde(default)]
    pub sound: String,
    #[serde(default = "ten")]
    pub snooze_minutes: i32,
    #[serde(default)]
    pub has_task: bool,
    /// When the user can no longer get out of this ring. `None` if it never locks.
    #[serde(default)]
    pub locks: Option<DateTime>,
    /// When to tell the user that it will ring.
    #[serde(default)]
    pub notice: Option<DateTime>,
}

#[cfg_attr(feature = "phone", uniffi::export)]
impl Ring {
    /// Two rings of the same date share a key, so a later one replaces the earlier notification.
    pub fn key(&self) -> String {
        format!("{}{}", self.entry_ref.handle(), self.kind as usize)
    }
}

fn on_time() -> Vec<i32> {
    vec![0]
}

fn button() -> StopMethod {
    StopMethod::Button
}

fn ten() -> i32 {
    10
}

/// Saved files keep a time as an hour and a minute.
mod all_day {
    use super::*;

    #[derive(Serialize, Deserialize)]
    #[serde(rename_all = "camelCase")]
    struct Saved {
        #[serde(default = "nine")]
        all_day_hour: u32,
        #[serde(default)]
        all_day_minute: u32,
    }

    fn nine() -> u32 {
        9
    }

    pub fn serialize<S: Serializer>(time: &Time, to: S) -> Result<S::Ok, S::Error> {
        Saved { all_day_hour: time.hour() as u32, all_day_minute: time.minute() as u32 }.serialize(to)
    }

    pub fn deserialize<'de, D: Deserializer<'de>>(from: D) -> Result<Time, D::Error> {
        let saved = Saved::deserialize(from)?;
        Time::new(saved.all_day_hour, saved.all_day_minute).ok_or_else(|| D::Error::custom("no such time"))
    }
}

mod summary {
    use super::*;

    #[derive(Serialize, Deserialize)]
    #[serde(rename_all = "camelCase")]
    struct Saved {
        #[serde(default)]
        summary_hour: Option<u32>,
        #[serde(default)]
        summary_minute: u32,
    }

    pub fn serialize<S: Serializer>(time: &Option<Time>, to: S) -> Result<S::Ok, S::Error> {
        Saved { summary_hour: time.map(|t| t.hour() as u32), summary_minute: time.map_or(0, |t| t.minute() as u32) }.serialize(to)
    }

    pub fn deserialize<'de, D: Deserializer<'de>>(from: D) -> Result<Option<Time>, D::Error> {
        let saved = Saved::deserialize(from)?;
        let time = |hour| Time::new(hour, saved.summary_minute).ok_or_else(|| D::Error::custom("no such time"));
        saved.summary_hour.map(time).transpose()
    }
}

/// Saved files name the weekdays in capitals. In memory, 0 is Monday.
pub(crate) mod saved_days {
    use super::*;

    pub fn serialize<S: Serializer>(days: &BTreeSet<usize>, to: S) -> Result<S::Ok, S::Error> {
        to.collect_seq(days.iter().filter_map(|&day| DAYS.get(day)).map(|d| d.to_uppercase()))
    }

    pub fn deserialize<'de, D: Deserializer<'de>>(from: D) -> Result<BTreeSet<usize>, D::Error> {
        let day = |name: &String| DAYS.iter().position(|d| d.to_uppercase() == *name).ok_or_else(|| D::Error::custom(format!("not a weekday: {name}")));
        Vec::<String>::deserialize(from)?.iter().map(day).collect()
    }
}

/// One line in the list of alarms. `next` is `None` if the alarm is off, or if it has no ring ahead.
#[derive(Clone, Debug, PartialEq, Eq)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct AlarmLine {
    pub entry_ref: EntryRef,
    pub entry: Entry,
    pub next: Option<Ring>,
    /// The rings ahead that the user skipped.
    pub skipped: Vec<DateTime>,
}

pub fn is_off(entry: &Entry) -> bool {
    entry.property(ALARM_OFF).is_some_and(|v| !is_blank(v))
}

fn skips(entry: &Entry) -> Vec<DateTime> {
    entry.property(ALARM_SKIP).map(|v| v.split([' ', ',']).filter_map(DateTime::parse).collect()).unwrap_or_default()
}

/// Skips the ring at `at`, and forgets old skips.
pub fn skip(entry: &Entry, at: DateTime, now: DateTime) -> Entry {
    let all: BTreeSet<DateTime> = skips(entry).into_iter().filter(|s| *s > now).chain([at]).collect();
    entry.with_property(ALARM_SKIP, Some(&all.iter().join(" ")))
}

/// How many minutes before a ring it locks. 0 means never.
pub fn lock_minutes(entry: &Entry) -> i32 {
    let minutes = entry.property(ALARM_LOCK).and_then(|v| parse_lead(v).first().copied());
    minutes.unwrap_or(0).clamp(0, LONGEST_LOCK_MINUTES)
}

/// False if a snoozed ring has nothing left to ring for: its task is done, or its date moved on.
pub fn is_live(notebooks: &[Notebook], ring: &Ring) -> bool {
    // The user can't get out of an alarm with a lock by finishing the task early.
    if ring.locks.is_some() {
        return true;
    }
    let Some(f) = notebook::find(notebooks, &ring.entry_ref) else { return false };
    let e = f.entry();
    let stamps = match ring.kind {
        DateKind::Scheduled => e.scheduled().into_iter().collect_vec(),
        DateKind::Deadline => e.deadline().into_iter().collect(),
        DateKind::Event => e.events().into_iter().map(|r| r.from).collect(),
    };
    !e.is_done() && !(ring.style == NotifyStyle::Alarm && is_off(e)) && stamps.iter().any(|s| s.date <= ring.due.date)
}

/// Reads "10", "10min", "2h", "1d 1h". Returns minutes.
pub fn parse_lead(text: &str) -> Vec<i32> {
    text.split([' ', ',']).filter_map(|part| one_lead(trim(part))).collect()
}

fn one_lead(part: &str) -> Option<i32> {
    let digits = part.len() - part.trim_start_matches(|c: char| c.is_ascii_digit()).len();
    let (count, unit) = part.split_at(digits);
    let unit = unit.trim_start_matches([' ', '\t', '\n', '\x0B', '\x0C', '\r']);
    let unit = unit.strip_suffix('\u{85}').unwrap_or(unit);
    let units = [("", 1), ("m", 1), ("min", 1), ("h", 60), ("d", 1440), ("w", 10_080)];
    let minutes = units.iter().find(|u| eq_ignore_case(unit, u.0))?.1;
    count.parse::<i32>().ok().filter(|c| *c <= 100_000).map(|c| c * minutes)
}

pub fn format_lead(minutes: &[i32]) -> String {
    let one = |&m: &i32| match m {
        m if m > 0 && m % 1440 == 0 => format!("{}d", m / 1440),
        m if m > 0 && m % 60 == 0 => format!("{}h", m / 60),
        m => format!("{m}min"),
    };
    minutes.iter().map(one).join(" ")
}

/// Reads "mon fri". 0 is Monday.
pub fn parse_days(text: &str) -> BTreeSet<usize> {
    let one = |word: &str| DAYS.iter().position(|d| utf16_len(word) >= 2 && starts_with_ignore_case(d, trim(word)));
    text.split([' ', ',']).filter_map(one).collect()
}

/// Returns `None` for every day, which needs no property.
pub fn format_days(days: &BTreeSet<usize>) -> Option<String> {
    if days.is_empty() || days.len() == 7 { None } else { Some(day_words(days)) }
}

/// The days in short, such as "mon fri".
pub(crate) fn day_words(days: &BTreeSet<usize>) -> String {
    days.iter().map(|&d| &DAYS[d][..3]).join(" ")
}

fn dates(e: &Entry, has_alarm: bool, s: &ReminderSettings) -> Vec<(DateKind, Timestamp)> {
    let scheduled = e.scheduled().map(|d| (DateKind::Scheduled, d));
    let deadline = e.deadline().map(|d| (DateKind::Deadline, d));
    let events = e.events().into_iter().map(|r| (DateKind::Event, r.from));
    if !has_alarm {
        let tasks = [scheduled.filter(|_| s.remind_scheduled), deadline.filter(|_| s.remind_deadlines)];
        return tasks.into_iter().flatten().chain(events.filter(|_| s.remind_events)).collect();
    }
    match e.property(ALARM_AT).map(|w| trim(w).to_lowercase()).as_deref() {
        Some("deadline") => deadline.into_iter().collect(),
        Some("scheduled") => scheduled.into_iter().collect(),
        Some("event") => events.collect(),
        Some("all") => [scheduled, deadline].into_iter().flatten().chain(events).collect(),
        _ => deadline.or(scheduled).or_else(|| events.min_by_key(|e| e.1.start())).into_iter().collect(),
    }
}

/// True if the entry has a date, but still no settings for its alarm.
pub fn is_plain(e: &Entry) -> bool {
    (e.scheduled().is_some() || e.deadline().is_some()) && e.property(ALARM_DISMISS).is_none()
}

fn has_tag(tags: &[String], tag: &str) -> bool {
    tags.iter().any(|t| t == tag)
}

/// The alarms of every open note in every notebook: the next to ring first, then the ones that won't ring.
pub fn list(notebooks: &[Notebook], now: DateTime, s: &ReminderSettings) -> Vec<AlarmLine> {
    let mut next: HashMap<EntryRef, Ring> = HashMap::new();
    for ring in build(notebooks, now, s, 1).into_iter().filter(|r| r.style == NotifyStyle::Alarm) {
        next.entry(ring.entry_ref.clone()).or_insert(ring);
    }
    let is_alarm = |f: &Found| f.entry().has_tag(ALARM) && !f.entry().is_done() && !has_tag(&f.all_tags(), ARCHIVE_TAG);
    let mut line = |f: Found| {
        let entry_ref = f.entry_ref();
        let skips = skips(f.entry());
        // An old skip can name a time that the alarm no longer has.
        let would_ring = if skips.is_empty() { Vec::new() } else { entry_rings(f, now, s, SKIPS_SHOWN, true) };
        let skipped = would_ring.iter().map(|r| r.at).filter(|at| skips.contains(at)).collect();
        AlarmLine { next: next.remove(&entry_ref), entry_ref, entry: f.entry().clone(), skipped }
    };
    let lines = current(notebooks).flat_map(Notebook::places).filter(is_alarm).map(&mut line);
    lines.sorted_by_key(|l| (l.next.is_none(), l.next.as_ref().map(|r| r.at), is_off(&l.entry))).collect()
}

/// Every ring after `after`, in order. Each repeating date gives its next `ahead` rings, so
/// alarms still work after a restart, before the phone unlocks and the app can read notes.
pub fn build(notebooks: &[Notebook], after: DateTime, s: &ReminderSettings, ahead: usize) -> Vec<Ring> {
    let rings = current(notebooks).flat_map(Notebook::places).flat_map(|f| entry_rings(f, after, s, ahead, false));
    let keyed = rings.map(|r| (r.key(), r)).sorted_by(|a, b| a.1.at.cmp(&b.1.at).then_with(|| compare(&a.0, &b.0)));
    keyed.map(|(_, ring)| ring).collect()
}

fn entry_rings(f: Found, after: DateTime, s: &ReminderSettings, ahead: usize, with_skipped: bool) -> Vec<Ring> {
    let e = f.entry();
    // Only the entry's own tag sets an alarm, so tagging a parent never sets off its children.
    let has_alarm = e.has_tag(ALARM);
    if e.is_done() || has_alarm && is_off(e) {
        return Vec::new();
    }
    let dates = dates(e, has_alarm, s);
    let tags = f.all_tags();
    if dates.is_empty() || has_tag(&tags, ARCHIVE_TAG) {
        return Vec::new();
    }
    let rule = s.rules.iter().find(|r| {
        (!r.tag.is_empty() || !r.notebook.is_empty())
            && (r.tag.is_empty() || tags.iter().any(|t| eq_ignore_case(t, &r.tag)))
            && (r.notebook.is_empty() || eq_ignore_case(f.notebook.stem(), stem(&r.notebook)))
    });
    let style = if has_alarm {
        NotifyStyle::Alarm
    } else if has_tag(&tags, NAG) {
        NotifyStyle::Nag
    } else if has_tag(&tags, SILENT) {
        NotifyStyle::Silent
    } else if has_tag(&tags, NOTIFY) {
        NotifyStyle::Standard
    } else {
        rule.map_or(s.style, |r| r.style)
    };
    let mut leads = e.property(ALARM_LEAD).map(parse_lead).unwrap_or_default();
    if leads.is_empty() {
        leads = if has_alarm { vec![0] } else { rule.map_or(&s.lead_minutes, |r| &r.lead_minutes).clone() };
    }
    let weekdays = e.property(ALARM_DAYS).map(parse_days).unwrap_or_default();
    let until = e.repeat_until();
    let skipped = if has_alarm && !with_skipped { skips(e) } else { Vec::new() };
    let lock = if has_alarm { i64::from(lock_minutes(e)) } else { 0 };
    let template = |kind: DateKind, stamp: &Timestamp| Ring {
        entry_ref: f.entry_ref(),
        kind,
        at: stamp.start(),
        due: stamp.start(),
        all_day: stamp.time.is_none(),
        style,
        stop: StopMethod::parse(e.property(ALARM_DISMISS)).unwrap_or(StopMethod::Button),
        sound: e.property(ALARM_SOUND).unwrap_or(&s.sound).to_owned(),
        snooze_minutes: e.property(ALARM_SNOOZE).and_then(|v| whole_number(trim(v))).map_or(s.snooze_minutes, |m| m.clamp(0, 120)),
        has_task: e.is_open(),
        locks: None,
        notice: None,
    };

    let mut rings = Vec::new();
    for (kind, stamp) in dates {
        let template = template(kind, &stamp);
        let timed = Timestamp { time: Some(stamp.time.unwrap_or(s.all_day_time)), ..stamp.clone() };
        for &lead in leads.iter().unique() {
            let lead = i64::from(lead);
            let ring_at = |t: &Timestamp| t.start().plus_minutes(-lead);
            let first =
                if ring_at(&timed).is_some_and(|at| at > after) { Some(timed.clone()) } else { after.plus_minutes(lead).map(|after| timed.next_after(after)) };
            let mut found = 0;
            for next in first.into_iter().flat_map(Timestamp::onward).take(MOST_TRIES) {
                let Some(at) = ring_at(&next).filter(|at| *at > after && found < ahead) else { break };
                if until.is_some_and(|until| next.date > until) && next.date > stamp.date {
                    break;
                }
                if (weekdays.is_empty() || weekdays.contains(&next.date.weekday())) && !skipped.contains(&at) {
                    found += 1;
                    let locks = if lock > 0 { at.plus_minutes(-lock) } else { None };
                    let notice = if has_alarm && s.early_notice { at.plus_minutes(-lock - NOTICE_MINUTES) } else { None };
                    rings.push(Ring { at, due: next.start(), locks, notice, ..template.clone() });
                }
            }
        }
    }
    rings
}
