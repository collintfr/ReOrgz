//! Org dates, such as "<2026-12-24 Thu 10:00 +1w>".

use std::fmt;
use std::ops::Range;
use std::sync::LazyLock;

use regex::Regex;

use crate::text::{pattern, trim};
use crate::time::{Date, DateTime, Time};

const DAY_NAMES: [&str; 7] = ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"];

#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
#[cfg_attr(feature = "phone", derive(uniffi::Enum))]
pub enum TimeUnit {
    Hour,
    Day,
    Week,
    Month,
    Year,
}

impl TimeUnit {
    pub fn letter(self) -> char {
        match self {
            TimeUnit::Hour => 'h',
            TimeUnit::Day => 'd',
            TimeUnit::Week => 'w',
            TimeUnit::Month => 'm',
            TimeUnit::Year => 'y',
        }
    }

    pub fn of(letter: &str) -> Option<TimeUnit> {
        [TimeUnit::Hour, TimeUnit::Day, TimeUnit::Week, TimeUnit::Month, TimeUnit::Year].into_iter().find(|u| letter.starts_with(u.letter()))
    }
}

/// What happens to a repeating date when you finish the task.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
#[cfg_attr(feature = "phone", derive(uniffi::Enum))]
pub enum RepeatKind {
    /// "+": move the date by one step, even if the result is in the past.
    FromDate,
    /// "++": move the date by whole steps until it is after today.
    NextFuture,
    /// ".+": count one step from the day you finish.
    FromDone,
}

impl RepeatKind {
    pub fn mark(self) -> &'static str {
        match self {
            RepeatKind::FromDate => "+",
            RepeatKind::NextFuture => "++",
            RepeatKind::FromDone => ".+",
        }
    }
}

/// `habit_limit` keeps the "/3d" part of a habit such as ".+2d/3d".
#[derive(Clone, Debug, PartialEq, Eq, Hash)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct Repeater {
    pub kind: RepeatKind,
    pub value: i32,
    pub unit: TimeUnit,
    pub habit_limit: Option<String>,
}

impl fmt::Display for Repeater {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "{}{}{}", self.kind.mark(), self.value, self.unit.letter())?;
        self.habit_limit.as_ref().map_or(Ok(()), |l| write!(f, "/{l}"))
    }
}

/// "-3d" warns before a deadline or delays a scheduled task. "--3d" does so only the first time.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct Delay {
    pub first_only: bool,
    pub value: i32,
    pub unit: TimeUnit,
}

impl fmt::Display for Delay {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "{}{}{}", if self.first_only { "--" } else { "-" }, self.value, self.unit.letter())
    }
}

#[derive(Clone, Debug, PartialEq, Eq, Hash)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
#[cfg_attr(feature = "phone", uniffi::export(Display))]
pub struct Timestamp {
    pub date: Date,
    pub time: Option<Time>,
    pub end_time: Option<Time>,
    pub active: bool,
    pub repeater: Option<Repeater>,
    pub delay: Option<Delay>,
}

const INNER: &str = r"(\d{4})-(\d{2})-(\d{2})(?: +[^\]\[+0-9<>\r\n \-][^\]\[+0-9<>\r\n \-]*)?(?: +(\d{1,2}):(\d{2})(?:-(\d{1,2}):(\d{2}))?)?((?: +(?:\.\+|\+\+|\+|--|-)\d+[hdwmy](?:/\d+[hdwmy])?)*) *";

/// `\d` means 0 to 9 only, as in Java on a computer.
fn dated(form: &str) -> String {
    form.replace("INNER", INNER).replace(r"\d", "[0-9]")
}

/// Any date, for use inside a longer pattern.
pub(crate) fn any_date() -> String {
    dated(r"<INNER>|\[INNER\]").replace("([0-9]", "(?:[0-9]").replace("((?:", "(?:(?:")
}

pub(crate) static PATTERN: LazyLock<Regex> = LazyLock::new(|| crate::text::compile(&any_date()));
static ACTIVE: LazyLock<Regex> = LazyLock::new(|| crate::text::compile(&dated("<INNER>")));
static PARTS: LazyLock<Regex> = LazyLock::new(|| crate::text::compile(&dated(r"\A[<\[]INNER[>\]]\z")));
pattern!(COOKIE, r"(\.\+|\+\+|\+|--|-)([0-9]+)([hdwmy])(?:/([0-9]+[hdwmy]))?");

impl Timestamp {
    /// An active date with no time and no repeat.
    pub fn on(date: Date) -> Timestamp {
        Timestamp { date, time: None, end_time: None, active: true, repeater: None, delay: None }
    }

    /// An inactive date and time, such as the one that org writes when you finish a task.
    pub fn inactive(at: DateTime) -> Timestamp {
        Timestamp { time: Some(at.time.whole_minute()), active: false, ..Timestamp::on(at.date) }
    }

    pub fn parse(text: &str) -> Option<Timestamp> {
        let text = trim(text);
        let found = PATTERN.find(text)?;
        if found.range() == (0..text.len()) { Timestamp::read(text) } else { None }
    }

    /// Reads text that matched [`PATTERN`]. Returns `None` for dates that don't exist, such as February 30.
    pub(crate) fn read(text: &str) -> Option<Timestamp> {
        let g = PARTS.captures(text)?;
        let get = |i: usize| g.get(i).map(|m| m.as_str());
        let time = |h: usize, m: usize| match (get(h), get(m)) {
            (Some(h), Some(m)) => Time::new(h.parse().ok()?, m.parse().ok()?).map(Some),
            _ => Some(None),
        };
        let mut repeater = None;
        let mut delay = None;
        for c in COOKIE.captures_iter(get(8).unwrap_or_default()) {
            let (value, unit) = (c[2].parse(), TimeUnit::of(&c[3])?);
            match &c[1] {
                mark @ ("-" | "--") => {
                    if delay.is_none() {
                        delay = Some(Delay { first_only: mark == "--", value: value.ok()?, unit });
                    }
                }
                mark => {
                    if repeater.is_none() {
                        let kind = match mark {
                            "+" => RepeatKind::FromDate,
                            "++" => RepeatKind::NextFuture,
                            _ => RepeatKind::FromDone,
                        };
                        repeater = Some(Repeater { kind, value: value.ok()?, unit, habit_limit: c.get(4).map(|l| l.as_str().to_owned()) });
                    }
                }
            }
        }
        Some(Timestamp {
            date: Date::new(g[1].parse().ok()?, g[2].parse().ok()?, g[3].parse().ok()?)?,
            time: time(4, 5)?,
            end_time: time(6, 7)?,
            active: text.starts_with('<'),
            repeater,
            delay,
        })
    }

    /// The start. A date with no time starts at midnight, as in Emacs.
    pub fn start(&self) -> DateTime {
        self.date.at(self.time.unwrap_or(Time::MIDNIGHT))
    }

    pub fn repeats(&self) -> bool {
        self.repeater.as_ref().is_some_and(|r| r.value > 0)
    }

    /// Moves the date by `steps` repeats. Stays the same if it doesn't repeat, or if no such date exists.
    pub fn shift(&self, steps: i64) -> Timestamp {
        self.try_shift(steps).unwrap_or_else(|| self.clone())
    }

    fn try_shift(&self, steps: i64) -> Option<Timestamp> {
        let r = self.repeater.as_ref()?;
        Some(self.move_to(add(self.start(), i64::from(r.value).checked_mul(steps)?, r.unit)?))
    }

    /// The timestamp after you finish the task at `now`. Follows Emacs' org-auto-repeat-task.
    pub fn after_done(&self, now: DateTime) -> Timestamp {
        let Some(r) = self.repeater.as_ref().filter(|r| r.value > 0) else { return self.clone() };
        match r.kind {
            RepeatKind::FromDate => self.shift(1),
            // Emacs moves past the whole of today unless the task repeats by the hour.
            RepeatKind::NextFuture => self.next(if r.unit == TimeUnit::Hour { now } else { now.date.at(Time::LAST) }, true),
            RepeatKind::FromDone if r.unit == TimeUnit::Hour => self.move_to(now.date.at(now.time.whole_minute())).shift(1),
            RepeatKind::FromDone => Timestamp { date: now.date, ..self.clone() }.shift(1),
        }
    }

    /// The first date in this repeat that starts after `now`. Each step starts from the result of
    /// the one before, as in Emacs, so a monthly repeat on the 31st moves the same way in both.
    pub fn next_after(&self, now: DateTime) -> Timestamp {
        self.next(now, false)
    }

    fn next(&self, now: DateTime, at_least_one_step: bool) -> Timestamp {
        let Some(r) = self.repeater.as_ref().filter(|r| r.value > 0) else { return self.clone() };
        let mut current = if at_least_one_step { self.shift(1) } else { self.clone() };
        if current.start() > now {
            return current;
        }
        // Whole days and hours have a fixed length, so jump straight there.
        let hours = match r.unit {
            TimeUnit::Hour => i64::from(r.value),
            TimeUnit::Day => i64::from(r.value) * 24,
            TimeUnit::Week => i64::from(r.value) * 168,
            _ => 0,
        };
        if hours > 0 {
            current = current.shift(current.start().hours_until(now) / hours);
        }
        while current.start() <= now {
            // A date with no time can't move by one hour, so it would never get past now.
            match current.try_shift(1).filter(|next| next.start() > current.start()) {
                Some(next) => current = next,
                None => return current,
            }
        }
        current
    }

    /// The day a deadline warning starts, or the day a delayed task first shows. A warning that is
    /// too long to count starts on the first day there is.
    pub fn warning_date(&self, default_days: i64) -> Date {
        let found = match self.delay {
            None => self.date.plus_days(-default_days),
            Some(d) if d.unit == TimeUnit::Hour => self.start().plus_hours(-i64::from(d.value)).map(|t| t.date),
            Some(d) => add(self.date.at(Time::MIDNIGHT), -i64::from(d.value), d.unit).map(|t| t.date),
        };
        found.unwrap_or(Date::FIRST)
    }

    fn move_to(&self, target: DateTime) -> Timestamp {
        let end_time = match (self.time, self.end_time) {
            (Some(time), Some(end)) => end.plus_minutes(target.time.minutes_since(time)),
            _ => self.end_time,
        };
        Timestamp { date: target.date, time: self.time.map(|_| target.time), end_time, ..self.clone() }
    }
}

impl fmt::Display for Timestamp {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "{}{} {}", if self.active { '<' } else { '[' }, self.date, DAY_NAMES[self.date.weekday()])?;
        if let Some(t) = self.time {
            write!(f, " {t}")?;
        }
        if let Some(t) = self.end_time {
            write!(f, "-{t}")?;
        }
        if let Some(r) = &self.repeater {
            write!(f, " {r}")?;
        }
        if let Some(d) = self.delay {
            write!(f, " {d}")?;
        }
        write!(f, "{}", if self.active { '>' } else { ']' })
    }
}

/// Two dates joined by "--".
#[derive(Clone, Debug, PartialEq, Eq)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct TimeRange {
    pub from: Timestamp,
    pub to: Option<Timestamp>,
}

impl TimeRange {
    pub fn contains(&self, day: Date) -> bool {
        (self.from.date..=self.to.as_ref().unwrap_or(&self.from).date).contains(&day)
    }

    /// Active dates in free text. A range counts as one item.
    pub fn find_active(text: &str) -> Vec<TimeRange> {
        if !text.contains('<') {
            return Vec::new();
        }
        let found: Vec<(Range<usize>, Timestamp)> = ACTIVE.find_iter(text).filter_map(|m| Timestamp::read(m.as_str()).map(|t| (m.range(), t))).collect();
        let mut result = Vec::new();
        let mut rest = found.into_iter().peekable();
        while let Some((range, from)) = rest.next() {
            let to = rest.next_if(|(r, t)| r.start == range.end + 2 && text[range.end..].starts_with("--") && t.date >= from.date).map(|(_, t)| t);
            result.push(TimeRange { from, to });
        }
        result
    }
}

/// Changes each active date in `text`. `change` returns `None` to leave a date as it is.
pub(crate) fn replace_active(text: &str, change: impl Fn(Timestamp) -> Option<Timestamp>) -> String {
    ACTIVE
        .replace_all(text, |c: &regex::Captures| match Timestamp::read(&c[0]).and_then(&change) {
            Some(t) => t.to_string(),
            None => c[0].to_owned(),
        })
        .into_owned()
}

/// Adds time as Emacs does.
pub fn add(from: DateTime, amount: i64, unit: TimeUnit) -> Option<DateTime> {
    match unit {
        TimeUnit::Hour => from.plus_hours(amount),
        TimeUnit::Day => Some(from.date.plus_days(amount)?.at(from.time)),
        TimeUnit::Week => Some(from.date.plus_days(amount.checked_mul(7)?)?.at(from.time)),
        TimeUnit::Month => from.plus_months(amount),
        TimeUnit::Year => from.plus_months(amount.checked_mul(12)?),
    }
}
