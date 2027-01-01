//! What the agenda shows on each day.

use std::cmp::Reverse;
use std::collections::{BTreeMap, HashSet};

use orgzly::entry::ARCHIVE_TAG;
use orgzly::text::compare;
use orgzly::{Date, Entry, Query, Time, TimeUnit, Timestamp};
use serde::{Deserialize, Serialize};

use crate::notebook::{EntryRef, Found, Notebook, current};

pub const WARNING_DAYS: i64 = 14;

#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, Serialize, Deserialize, strum::Display)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
#[strum(serialize_all = "lowercase")]
#[cfg_attr(feature = "phone", derive(uniffi::Enum))]
pub enum DateKind {
    Scheduled,
    Deadline,
    Event,
}

/// One line in the agenda. `due` is the real date, which differs from `day` for late tasks and
/// for deadlines that are coming up.
#[derive(Clone, Debug, PartialEq, Eq)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct AgendaItem {
    pub entry_ref: EntryRef,
    pub entry: Entry,
    pub tags: Vec<String>,
    pub kind: DateKind,
    pub day: Date,
    pub due: Date,
    pub time: Option<Time>,
    pub end_time: Option<Time>,
    pub repeats: bool,
    pub is_future: bool,
    pub days_late: i64,
    pub days_left: i64,
    pub part: DayPart,
}

impl AgendaItem {
    /// Each week or more often. Such a task always has a next date soon, so that is no news.
    fn repeats_often(&self) -> bool {
        self.repeats
            && self.entry.deadline().and_then(|d| d.repeater).is_some_and(|r| match r.unit {
                TimeUnit::Hour => r.value <= 168,
                TimeUnit::Day => r.value <= 7,
                TimeUnit::Week => r.value <= 1,
                TimeUnit::Month | TimeUnit::Year => false,
            })
    }
}

/// The groups inside one day, in the order that they show.
#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord, Hash)]
#[cfg_attr(feature = "phone", derive(uniffi::Enum))]
pub enum DayPart {
    NoTime,
    WithTime,
    Repeating,
}

/// What the agenda shows. Each view leaves out what belongs to another one.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
#[cfg_attr(feature = "phone", derive(uniffi::Enum))]
pub enum AgendaView {
    /// Late tasks, today and the next days, with the tasks that repeat.
    #[default]
    Today,
    /// Only tasks due later, the nearest first.
    Upcoming,
    /// Only tasks that repeat.
    Repeating,
}

/// The whole agenda screen. `coming` and `late` sit above the days.
#[derive(Clone, Debug, PartialEq, Eq)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct AgendaDay {
    pub day: Date,
    pub items: Vec<AgendaItem>,
}

#[derive(Clone, Debug, PartialEq, Eq)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct AgendaPage {
    pub coming: Vec<AgendaItem>,
    pub late: Vec<AgendaItem>,
    /// The items of each day come in the order of their parts.
    pub days: Vec<AgendaDay>,
}

/// Every date in this repeat from `from` to `to`, up to the end date of the repeat. The date
/// in the file always counts, so a wrong end date never hides a task.
pub fn occurrences(stamp: &Timestamp, from: Date, to: Date, until: Option<Date>) -> Vec<Timestamp> {
    if !stamp.repeats() {
        return Some(stamp.clone()).filter(|s| (from..=to).contains(&s.date)).into_iter().collect();
    }
    let last = until.map_or(to, |until| until.max(stamp.date).min(to));
    let first = match from.plus_days(-1) {
        Some(before) if stamp.date < from => stamp.next_after(before.at(Time::LAST)),
        _ => stamp.clone(),
    };
    let mut found: Vec<Timestamp> = first.onward().take_while(|s| s.date <= last).filter(|s| s.date >= from).collect();
    // An hourly repeat shows once for each day.
    if stamp.repeater.as_ref().is_some_and(|r| r.unit == TimeUnit::Hour) {
        found.dedup_by_key(|s| s.date);
    }
    found
}

/// What the agenda covers and leaves out.
#[derive(Clone, Copy, Debug)]
pub struct Scope<'a> {
    pub from: Date,
    pub days: usize,
    pub today: Date,
    pub query: Option<&'a Query>,
    /// Set this for the calendar, which shows each date on its own day and no warnings.
    pub every_date: bool,
    pub show_done: bool,
    pub warning_days: i64,
}

impl Scope<'_> {
    pub fn new(from: Date, days: usize, today: Date) -> Self {
        Scope { from, days, today, query: None, every_date: false, show_done: false, warning_days: WARNING_DAYS }
    }

    fn days(&self) -> impl Iterator<Item = Date> {
        let from = self.from;
        (0..self.days as i64).filter_map(move |n| from.plus_days(n))
    }
}

/// The agenda for each day. Late tasks and warnings appear on `today` only.
pub fn build(notebooks: &[Notebook], scope: &Scope) -> Vec<AgendaDay> {
    let Some(to) = scope.days().last() else { return Vec::new() };
    let mut days: BTreeMap<Date, Vec<AgendaItem>> = scope.days().map(|d| (d, Vec::new())).collect();
    for item in current(notebooks).flat_map(Notebook::places).flat_map(|f| items(f, scope, to)) {
        if let Some(day) = days.get_mut(&item.day) {
            day.push(item);
        }
    }
    let key = |i: &AgendaItem| (i.time.unwrap_or(Time::LAST), Reverse(i.days_late), i.days_left, i.entry.priority().unwrap_or('B'));
    for items in days.values_mut() {
        items.sort_by(|a, b| key(a).cmp(&key(b)).then_with(|| compare(a.entry.title(), b.entry.title())));
    }
    days.into_iter().map(|(day, items)| AgendaDay { day, items }).collect()
}

fn items(f: Found, scope: &Scope, to: Date) -> Vec<AgendaItem> {
    let Scope { from, today, .. } = *scope;
    let entry = f.entry();
    let is_done = entry.is_done();
    if is_done && !scope.show_done {
        return Vec::new();
    }
    let events = entry.events();
    let tasks: Vec<(DateKind, Timestamp)> =
        [(DateKind::Scheduled, entry.scheduled()), (DateKind::Deadline, entry.deadline())].into_iter().filter_map(|(kind, s)| Some((kind, s?))).collect();
    if tasks.is_empty() && events.is_empty() {
        return Vec::new();
    }
    let tags = f.all_tags();
    if tags.iter().any(|t| t == ARCHIVE_TAG) || scope.query.is_some_and(|q| !q.matches(&f.target(today))) {
        return Vec::new();
    }
    let until = entry.repeat_until();

    let mut found: Vec<(DateKind, Timestamp, Date, bool)> = Vec::new();
    let pinned = !scope.every_date && !is_done && (from..=to).contains(&today);
    for (kind, stamp) in tasks {
        let late = pinned && stamp.date < today;
        let warned = pinned && stamp.date > today && kind == DateKind::Deadline && stamp.warning_date(scope.warning_days) <= today;
        if late || warned {
            found.push((kind, stamp.clone(), today, false));
        }
        // A repeat that is late shows today, and its next dates still show on their days.
        let shown = if is_done { Timestamp { repeater: None, ..stamp.clone() } } else { stamp.clone() };
        for s in occurrences(&shown, from, to, until) {
            if !(late && s.date == today) {
                let (day, future) = (s.date, s.date > stamp.date);
                found.push((kind, s, day, future));
            }
        }
    }
    for range in events {
        let Some(end) = range.to else {
            found.extend(occurrences(&range.from, from, to, until).into_iter().map(|s| {
                let day = s.date;
                (DateKind::Event, s, day, true)
            }));
            continue;
        };
        let start = range.from;
        let days = std::iter::successors(Some(from.max(start.date)), |d| d.plus_days(1)).take_while(|d| *d <= to.min(end.date));
        found.extend(days.map(|day| {
            let edge = if day == start.date {
                start.clone()
            } else if day == end.date {
                end.clone()
            } else {
                Timestamp { time: None, end_time: None, ..start.clone() }
            };
            (DateKind::Event, Timestamp { date: day, ..edge }, day, true)
        }));
    }
    if found.is_empty() {
        return Vec::new();
    }
    let entry_ref = f.entry_ref();
    let item = |(kind, s, day, is_future): (DateKind, Timestamp, Date, bool)| AgendaItem {
        entry_ref: entry_ref.clone(),
        entry: entry.clone(),
        tags: tags.clone(),
        kind,
        day,
        due: s.date,
        time: s.time,
        end_time: s.end_time,
        is_future,
        days_late: if is_future { 0 } else { (day.days_since_epoch() - s.date.days_since_epoch()).max(0) },
        days_left: (s.date.days_since_epoch() - day.days_since_epoch()).max(0),
        part: match (&s.repeater, s.time) {
            (Some(_), _) => DayPart::Repeating,
            (None, None) => DayPart::NoTime,
            (None, Some(_)) => DayPart::WithTime,
        },
        repeats: s.repeater.is_some(),
    };
    found.into_iter().map(item).collect()
}

/// How far ahead to look for the next date of a task that repeats, such as a birthday.
const LONGEST_LOOK: usize = 366;

/// Sorts one view of the agenda from `today` into groups. Upcoming puts tasks due in the next
/// `coming_days` days into `coming`. Repeating puts the next date of each task that isn't in the `days` there.
pub fn page(notebooks: &[Notebook], view: AgendaView, days: usize, today: Date, coming_days: usize, query: Option<&Query>, show_done: bool) -> AgendaPage {
    let scope = Scope { query, show_done, warning_days: coming_days as i64, ..Scope::new(today, days, today) };
    let mut page = AgendaPage { coming: Vec::new(), late: Vec::new(), days: Vec::new() };
    for AgendaDay { day, items } in build(notebooks, &scope) {
        let mut rest = Vec::new();
        for item in items {
            if day == today && item.days_left > 0 {
                if view == AgendaView::Upcoming && !item.repeats_often() {
                    page.coming.push(item);
                }
            } else if view == AgendaView::Upcoming || view == AgendaView::Repeating && !item.repeats {
                // A task that repeats stays with the others that repeat, or daily tasks would fill this group.
            } else if day == today && item.days_late > 0 && !item.repeats {
                page.late.push(item);
            } else {
                rest.push(item);
            }
        }
        rest.sort_by_key(|i| i.part);
        page.days.push(AgendaDay { day, items: rest });
    }
    if view == AgendaView::Repeating {
        page.coming = later_repeats(notebooks, &scope, &page.days);
    }
    page.coming.sort_by_key(|i| i.due);
    page.late.sort_by_key(|i| i.due);
    page
}

/// The next date of each task that repeats and isn't on any of the days.
fn later_repeats(notebooks: &[Notebook], scope: &Scope, days: &[AgendaDay]) -> Vec<AgendaItem> {
    let shown: HashSet<&EntryRef> = days.iter().flat_map(|d| &d.items).map(|i| &i.entry_ref).collect();
    let Some(from) = scope.from.plus_days(scope.days as i64) else { return Vec::new() };
    let Some(to) = from.plus_days(LONGEST_LOOK as i64) else { return Vec::new() };
    let later = Scope { from, days: LONGEST_LOOK, ..*scope };
    let repeats = |f: &Found| {
        let stamps = [f.entry().scheduled(), f.entry().deadline()].into_iter().flatten();
        stamps.chain(f.entry().events().into_iter().map(|e| e.from)).any(|s| s.repeats())
    };
    let places = current(notebooks).flat_map(Notebook::places).filter(|f| repeats(f) && !shown.contains(&f.entry_ref()));
    let next = places.filter_map(|f| items(f, &later, to).into_iter().filter(|i| i.repeats).min_by_key(|i| i.day));
    next.map(|i| AgendaItem { days_left: i.due.days_since_epoch() - scope.today.days_since_epoch(), ..i }).collect()
}

/// The next `count` dates if you finish each one on its day. The "When" screen shows them before you save.
pub fn preview(stamp: &Timestamp, until: Option<Date>, count: usize) -> Vec<Timestamp> {
    if !stamp.repeats() {
        return vec![stamp.clone()];
    }
    stamp.clone().onward().take(count).take_while(|s| until.is_none_or(|until| s.date <= until)).collect()
}
