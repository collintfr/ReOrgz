//! Dates and times with no time zone. They follow Java's `LocalDate`, so both copies of the
//! library print and move dates the same way. A step past the last year gives `None`.

use std::fmt;

const MAX_YEAR: i64 = 999_999_999;
pub(crate) const HOUR: i64 = 3_600_000_000_000;
pub(crate) const MINUTE: i64 = 60_000_000_000;
const DAY: i64 = 24 * HOUR;

/// A day, counted from 1970-01-01.
#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub struct Date(i64);

impl Date {
    pub const EPOCH: Date = Date(0);

    /// Returns `None` for a day that doesn't exist, such as February 30.
    pub fn new(year: i64, month: u32, day: u32) -> Option<Date> {
        if !(-MAX_YEAR..=MAX_YEAR).contains(&year) || !(1..=12).contains(&month) || day < 1 {
            return None;
        }
        let date = Date(days_from(year, month, day));
        (date.parts() == (year, month, day)).then_some(date)
    }

    /// Year, month and day.
    pub fn parts(self) -> (i64, u32, u32) {
        // Counts in 400-year steps from March 1 of year 0, so leap days come last.
        let z = self.0 + 719_468;
        let era = z.div_euclid(146_097);
        let doe = z.rem_euclid(146_097);
        let yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365;
        let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
        let mp = (5 * doy + 2) / 153;
        let day = (doy - (153 * mp + 2) / 5 + 1) as u32;
        let month = if mp < 10 { mp + 3 } else { mp - 9 } as u32;
        (yoe + era * 400 + i64::from(month <= 2), month, day)
    }

    /// 0 is Monday.
    pub fn weekday(self) -> usize {
        (self.0 + 3).rem_euclid(7) as usize
    }

    pub fn days_since_epoch(self) -> i64 {
        self.0
    }

    pub fn plus_days(self, days: i64) -> Option<Date> {
        let date = Date(self.0.checked_add(days)?);
        (days_from(-MAX_YEAR, 1, 1)..=days_from(MAX_YEAR, 12, 31)).contains(&date.0).then_some(date)
    }

    /// The first day of the month that is `months` away.
    fn month_start(self, months: i64) -> Option<Date> {
        let (year, month, _) = self.parts();
        let total = year.checked_mul(12)?.checked_add(i64::from(month) - 1)?.checked_add(months)?;
        Date::new(total.div_euclid(12), total.rem_euclid(12) as u32 + 1, 1)
    }

    /// Reads "2026-12-24" and nothing else.
    pub fn parse(text: &str) -> Option<Date> {
        let b = text.as_bytes();
        let digits = |r: std::ops::Range<usize>| b[r].iter().all(u8::is_ascii_digit);
        if b.len() != 10 || b[4] != b'-' || b[7] != b'-' || !digits(0..4) || !digits(5..7) || !digits(8..10) {
            return None;
        }
        Date::new(text[..4].parse().ok()?, text[5..7].parse().ok()?, text[8..].parse().ok()?)
    }

    pub fn at(self, time: Time) -> DateTime {
        DateTime { date: self, time }
    }
}

fn days_from(year: i64, month: u32, day: u32) -> i64 {
    let y = if month <= 2 { year - 1 } else { year };
    let era = y.div_euclid(400);
    let yoe = y.rem_euclid(400);
    let m = i64::from(month);
    let doy = (153 * (if m > 2 { m - 3 } else { m + 9 }) + 2) / 5 + i64::from(day) - 1;
    era * 146_097 + yoe * 365 + yoe / 4 - yoe / 100 + doy - 719_468
}

impl fmt::Display for Date {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        let (year, month, day) = self.parts();
        let sign = if year < 0 {
            "-"
        } else if year > 9999 {
            "+"
        } else {
            ""
        };
        write!(f, "{sign}{:04}-{month:02}-{day:02}", year.abs())
    }
}

/// A time of day, in nanoseconds from midnight.
#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub struct Time(pub(crate) i64);

impl Time {
    pub const MIDNIGHT: Time = Time(0);
    pub const LAST: Time = Time(DAY - 1);

    pub fn new(hour: u32, minute: u32) -> Option<Time> {
        (hour < 24 && minute < 60).then(|| Time(i64::from(hour) * HOUR + i64::from(minute) * MINUTE))
    }

    pub fn with_seconds(self, seconds: u32) -> Option<Time> {
        (seconds < 60).then(|| Time(self.whole_minute().0 + i64::from(seconds) * (MINUTE / 60)))
    }

    pub fn hour(self) -> i64 {
        self.0 / HOUR
    }

    pub fn minute(self) -> i64 {
        self.0 / MINUTE % 60
    }

    pub fn whole_minute(self) -> Time {
        Time(self.0 - self.0 % MINUTE)
    }

    pub(crate) fn plus_minutes(self, minutes: i64) -> Time {
        Time((self.0 + minutes * MINUTE).rem_euclid(DAY))
    }
}

/// Prints "09:05".
impl fmt::Display for Time {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "{:02}:{:02}", self.hour(), self.minute())
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub struct DateTime {
    pub date: Date,
    pub time: Time,
}

impl DateTime {
    pub(crate) fn hours_until(self, later: DateTime) -> i64 {
        let days = i128::from(later.date.0 - self.date.0) * i128::from(DAY);
        ((days + i128::from(later.time.0 - self.time.0)) / i128::from(HOUR)) as i64
    }

    pub(crate) fn plus_hours(self, hours: i64) -> Option<DateTime> {
        self.plus(hours, HOUR)
    }

    pub fn plus_minutes(self, minutes: i64) -> Option<DateTime> {
        self.plus(minutes, MINUTE)
    }

    fn plus(self, count: i64, unit: i64) -> Option<DateTime> {
        let total = i128::from(self.time.0) + i128::from(count) * i128::from(unit);
        let days = i64::try_from(total.div_euclid(i128::from(DAY))).ok()?;
        Some(DateTime { date: self.date.plus_days(days)?, time: Time(total.rem_euclid(i128::from(DAY)) as i64) })
    }

    /// A month step that lands on a missing day rolls into the next month, as in Emacs: January 31
    /// plus one month is March 3, or March 2 in a leap year.
    pub(crate) fn plus_months(self, months: i64) -> Option<DateTime> {
        let day = i64::from(self.date.parts().2);
        Some(self.date.month_start(months)?.plus_days(day - 1)?.at(self.time))
    }
}
