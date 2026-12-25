//! Dates and times with no time zone, from the `chrono` library. These types add the way that Java
//! prints them and the way that Emacs adds months. A step past the last year gives `None`.

use std::borrow::Cow;
use std::fmt;

use chrono::{Datelike, Days, Months, NaiveDate, NaiveDateTime, NaiveTime, TimeDelta, Timelike};
use serde::de::Error;
use serde::{Deserialize, Deserializer, Serialize, Serializer};

#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub struct Date(NaiveDate);

impl Date {
    /// The first day that the library can hold, in the year -262,143.
    pub(crate) const FIRST: Date = Date(NaiveDate::MIN);
    pub const EPOCH: Date = Date(NaiveDate::from_epoch_days(0).expect("1970 is a valid year"));

    /// Returns `None` for a day that doesn't exist, such as February 30.
    pub fn new(year: i64, month: u32, day: u32) -> Option<Date> {
        NaiveDate::from_ymd_opt(year.try_into().ok()?, month, day).map(Date)
    }

    /// Year, month and day.
    pub fn parts(self) -> (i64, u32, u32) {
        (self.0.year().into(), self.0.month(), self.0.day())
    }

    /// 0 is Monday.
    pub fn weekday(self) -> usize {
        self.0.weekday().num_days_from_monday() as usize
    }

    pub fn days_since_epoch(self) -> i64 {
        self.0.to_epoch_days().into()
    }

    pub fn plus_days(self, days: i64) -> Option<Date> {
        self.0.checked_add_signed(TimeDelta::try_days(days)?).map(Date)
    }

    /// Reads "2026-12-24" and nothing else.
    pub fn parse(text: &str) -> Option<Date> {
        let is_plain = text.len() == 10 && text.bytes().enumerate().all(|(i, b)| if i == 4 || i == 7 { b == b'-' } else { b.is_ascii_digit() });
        if is_plain { text.parse().ok().map(Date) } else { None }
    }

    pub fn at(self, time: Time) -> DateTime {
        DateTime { date: self, time }
    }
}

impl fmt::Display for Date {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        self.0.fmt(f)
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub struct Time(NaiveTime);

impl Time {
    pub const MIDNIGHT: Time = Time(NaiveTime::MIN);
    pub const LAST: Time = Time(NaiveTime::from_hms_nano_opt(23, 59, 59, 999_999_999).expect("the last moment of a day is valid"));

    pub fn new(hour: u32, minute: u32) -> Option<Time> {
        NaiveTime::from_hms_opt(hour, minute, 0).map(Time)
    }

    pub fn with_seconds(self, seconds: u32) -> Option<Time> {
        self.whole_minute().0.with_second(seconds).map(Time)
    }

    /// Reads "07:30" or "07:30:15.25".
    pub fn parse(text: &str) -> Option<Time> {
        ["%H:%M", "%H:%M:%S%.f"].iter().find_map(|form| NaiveTime::parse_from_str(text, form).ok()).map(Time)
    }

    /// The time as nanoseconds since midnight, and back.
    #[cfg(feature = "phone")]
    pub(crate) fn nanos(self) -> i64 {
        i64::from(self.0.num_seconds_from_midnight()) * 1_000_000_000 + i64::from(self.0.nanosecond())
    }

    #[cfg(feature = "phone")]
    pub(crate) fn from_nanos(nanos: i64) -> Option<Time> {
        let seconds = u32::try_from(nanos / 1_000_000_000).ok()?;
        NaiveTime::from_num_seconds_from_midnight_opt(seconds, u32::try_from(nanos % 1_000_000_000).ok()?).map(Time)
    }

    pub fn hour(self) -> i64 {
        self.0.hour().into()
    }

    pub fn minute(self) -> i64 {
        self.0.minute().into()
    }

    pub fn whole_minute(self) -> Time {
        Time::new(self.0.hour(), self.0.minute()).expect("the hour and minute come from a valid time")
    }

    /// Whole minutes from `earlier` to this time. Negative if this time comes first.
    pub(crate) fn minutes_since(self, earlier: Time) -> i64 {
        (self.0 - earlier.0).num_minutes()
    }

    /// Goes round at midnight. `None` only for a step that is too long to count.
    pub(crate) fn plus_minutes(self, minutes: i64) -> Option<Time> {
        Some(Time(self.0.overflowing_add_signed(TimeDelta::try_minutes(minutes)?).0))
    }
}

/// Prints "09:05".
impl fmt::Display for Time {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "{}", self.0.format("%H:%M"))
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub struct DateTime {
    pub date: Date,
    pub time: Time,
}

/// Shows seconds only if there are any, as Java does.
impl fmt::Display for DateTime {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        let has_seconds = self.time != self.time.whole_minute();
        write!(f, "{}T{}", self.date, self.time.0.format(if has_seconds { "%H:%M:%S%.f" } else { "%H:%M" }))
    }
}

/// Saved files and the phone hold a time as text, in the form that Java prints.
impl Serialize for DateTime {
    fn serialize<S: Serializer>(&self, to: S) -> Result<S::Ok, S::Error> {
        to.collect_str(self)
    }
}

impl<'de> Deserialize<'de> for DateTime {
    fn deserialize<D: Deserializer<'de>>(from: D) -> Result<Self, D::Error> {
        let text = <Cow<str>>::deserialize(from)?;
        DateTime::parse(&text).ok_or_else(|| D::Error::custom(format!("not a date and time: {text}")))
    }
}

impl DateTime {
    /// Reads "2026-12-24T07:30", also with seconds.
    pub fn parse(text: &str) -> Option<DateTime> {
        let (date, time) = text.split_once('T')?;
        Some(Date::parse(date)?.at(Time::parse(time)?))
    }

    fn plain(self) -> NaiveDateTime {
        self.date.0.and_time(self.time.0)
    }

    fn plus(self, step: Option<TimeDelta>) -> Option<DateTime> {
        let at = self.plain().checked_add_signed(step?)?;
        Some(Date(at.date()).at(Time(at.time())))
    }

    pub(crate) fn hours_until(self, later: DateTime) -> i64 {
        (later.plain() - self.plain()).num_hours()
    }

    pub(crate) fn plus_hours(self, hours: i64) -> Option<DateTime> {
        self.plus(TimeDelta::try_hours(hours))
    }

    pub fn plus_minutes(self, minutes: i64) -> Option<DateTime> {
        self.plus(TimeDelta::try_minutes(minutes))
    }

    pub fn plus_seconds(self, seconds: i64) -> Option<DateTime> {
        self.plus(TimeDelta::try_seconds(seconds))
    }

    pub fn plus_days(self, days: i64) -> Option<DateTime> {
        Some(self.date.plus_days(days)?.at(self.time))
    }

    /// Drops the seconds.
    pub fn whole_minute(self) -> DateTime {
        self.date.at(self.time.whole_minute())
    }

    /// A month step that lands on a missing day rolls into the next month, as in Emacs: January 31
    /// plus one month is March 3, or March 2 in a leap year.
    pub(crate) fn plus_months(self, months: i64) -> Option<DateTime> {
        let first = self.date.0.with_day(1)?;
        let step = Months::new(months.unsigned_abs().try_into().ok()?);
        let start = if months < 0 { first.checked_sub_months(step)? } else { first.checked_add_months(step)? };
        let date = start.checked_add_days(Days::new(u64::from(self.date.0.day0())))?;
        Some(Date(date).at(self.time))
    }
}
