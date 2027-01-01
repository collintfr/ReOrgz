//! Turns a time in another time zone into the user's own. Org dates have no time zone, so this happens before
//! a date reaches a note. A model gets sums with time zones and summer time wrong, so it never does them itself.

use std::str::FromStr;

use chrono::{NaiveDate, NaiveDateTime, TimeDelta, TimeZone};
use chrono_tz::{TZ_VARIANTS, Tz};
use orgzly::text::{eq_ignore_case, pattern};
use orgzly::{DateTime, Timestamp};

use super::when;
use crate::calendar::local;

/// Short names that people use. Many write "EST" in summer too, so these follow the clocks of the place.
const SHORT: [(&str, &str); 26] = [
    ("Z", "UTC"),
    ("UTC", "UTC"),
    ("GMT", "UTC"),
    ("ET", "America/New_York"),
    ("EST", "America/New_York"),
    ("EDT", "America/New_York"),
    ("CT", "America/Chicago"),
    ("CST", "America/Chicago"),
    ("CDT", "America/Chicago"),
    ("MT", "America/Denver"),
    ("MST", "America/Denver"),
    ("MDT", "America/Denver"),
    ("PT", "America/Los_Angeles"),
    ("PST", "America/Los_Angeles"),
    ("PDT", "America/Los_Angeles"),
    ("BST", "Europe/London"),
    ("WET", "Europe/Lisbon"),
    ("WEST", "Europe/Lisbon"),
    ("CET", "Europe/Paris"),
    ("CEST", "Europe/Paris"),
    ("EET", "Europe/Athens"),
    ("EEST", "Europe/Athens"),
    ("JST", "Asia/Tokyo"),
    ("KST", "Asia/Seoul"),
    ("AEST", "Australia/Sydney"),
    ("AEDT", "Australia/Sydney"),
];

#[derive(Clone, Copy)]
enum Zone {
    Place(Tz),
    /// Minutes ahead of UTC.
    Fixed(i64),
}

impl Zone {
    /// Reads "GMT", "Europe/Paris", "Paris" or "+02:00".
    fn parse(text: &str) -> Option<Zone> {
        pattern!(OFFSET, r"(?i)\A(?:UTC|GMT)?([+-])([0-9]{1,2}):?([0-9]{2})?\z");
        let text = text.trim();
        if let Some(found) = OFFSET.captures(text) {
            let part = |i: usize| found.get(i).map_or(Some(0), |p| p.as_str().parse::<i64>().ok());
            let minutes = part(2)? * 60 + part(3)?;
            return (minutes <= 14 * 60).then_some(Zone::Fixed(if &found[1] == "-" { -minutes } else { minutes }));
        }
        if let Some((_, place)) = SHORT.iter().find(|(name, _)| name.eq_ignore_ascii_case(text)) {
            return Tz::from_str(place).ok().map(Zone::Place);
        }
        let name = text.replace(' ', "_");
        let city = |z: &&Tz| z.name().rsplit_once('/').is_some_and(|(_, city)| eq_ignore_case(city, &name));
        TZ_VARIANTS.iter().find(|z| eq_ignore_case(z.name(), &name)).or_else(|| TZ_VARIANTS.iter().find(city)).map(|z| Zone::Place(*z))
    }

    /// The same moment in UTC. A change of the clocks can skip a time, so take the next one that exists.
    fn to_utc(self, at: NaiveDateTime) -> Option<NaiveDateTime> {
        match self {
            Zone::Fixed(minutes) => at.checked_sub_signed(TimeDelta::minutes(minutes)),
            Zone::Place(zone) => {
                let earliest = |at: NaiveDateTime| zone.from_local_datetime(&at).earliest();
                Some(earliest(at).or_else(|| earliest(at.checked_add_signed(TimeDelta::hours(1))?))?.naive_utc())
            }
        }
    }

    fn of_utc(self, at: NaiveDateTime) -> Option<NaiveDateTime> {
        match self {
            Zone::Fixed(minutes) => at.checked_add_signed(TimeDelta::minutes(minutes)),
            Zone::Place(zone) => Some(zone.from_utc_datetime(&at).naive_local()),
        }
    }
}

fn naive(at: DateTime) -> Option<NaiveDateTime> {
    let (year, month, day) = at.date.parts();
    NaiveDate::from_ymd_opt(year.try_into().ok()?, month, day)?.and_hms_opt(at.time.hour().try_into().ok()?, at.time.minute().try_into().ok()?, 0)
}

fn convert(at: DateTime, from: Zone, to: Zone) -> Option<DateTime> {
    local(to.of_utc(from.to_utc(naive(at)?)?)?)
}

/// The user's own zone. The server always knows one.
fn home(name: &str) -> Zone {
    Zone::parse(name).unwrap_or(Zone::Fixed(0))
}

/// The time without its zone, and the zone. `None` if the text names no zone.
fn split(text: &str) -> Option<(String, &str)> {
    pattern!(TIME, r"\A(.*?[0-9]{4}-[0-9]{2}-[0-9]{2}.*?[ T][0-9]{1,2}:[0-9]{2})(:[0-9]{2}(?:\.[0-9]+)?)?(-[0-9]{1,2}:[0-9]{2})?(.*)\z");
    pattern!(ZONE, r"(?i)\A *((?:UTC|GMT)?[+-][0-9]{1,2}(?::?[0-9]{2})?|[a-z][a-z_]*(?:/[a-z0-9_+-]+)*)((?:[ >\]].*)?)\z");
    pattern!(ISO, r"[0-9]T[0-9]");
    let found = TIME.captures(text)?;
    let (start, end, rest) = (&found[1], found.get(3).map_or("", |e| e.as_str()), found.get(4)?.as_str());
    if let Some(zone) = ZONE.captures(rest) {
        return Some((format!("{start}{end}{}", &zone[2]), zone.get(1)?.as_str()));
    }
    // "10:00-05:00" is a range in org, but an offset in a date that computers write.
    let is_offset = !end.is_empty() && (found.get(2).is_some() || ISO.is_match(start));
    is_offset.then(|| (format!("{start}{rest}"), end))
}

fn moved(stamp: Timestamp, from: Zone, to: Zone) -> Option<Timestamp> {
    let start = convert(stamp.start(), from, to)?;
    let end = stamp.end_time.and_then(|t| convert(stamp.date.at(t), from, to)).filter(|e| e.date == start.date);
    Some(Timestamp { date: start.date, time: Some(start.time), end_time: end.map(|e| e.time), ..stamp })
}

/// Like [`when::parse`], but a time with a zone, such as "2026-12-24 15:00 GMT", becomes the user's own time.
pub fn parse(text: &str, asked: Option<DateTime>, zone: &str) -> Option<Timestamp> {
    let Some((plain, from)) = split(text) else { return when::parse(text, asked) };
    moved(when::parse(&plain, None)?, Zone::parse(from)?, home(zone))
}

/// Answers the model's question about a time. Without `to`, the answer is in the user's zone.
pub fn answer(text: &str, to: Option<&str>, zone: &str) -> Result<String, String> {
    let known = |name: &str| {
        Zone::parse(name).ok_or_else(|| format!("'{}' isn't one time zone. Use a place, such as 'Asia/Kolkata', or an offset, such as '+05:30'.", name.trim()))
    };
    let (plain, from) = split(text).map_or((text.to_owned(), zone), |(plain, from)| (plain, from));
    let (from, target) = (if from == zone { home(zone) } else { known(from)? }, to.map_or(Ok(home(zone)), known)?);
    let stamp = when::parse(&plain, None).filter(|s| s.time.is_some()).ok_or("'time' isn't a date with a time. Use a form such as '2026-12-24 15:00 GMT'.")?;
    let found = moved(stamp, from, target).ok_or("this time is too far away.")?;
    Ok(format!("{text} is {} in {}.", found.to_string().trim_matches(['<', '>']), to.map_or_else(|| format!("the user's time zone, {zone}"), str::to_owned)))
}

/// Such as "America/Chicago, UTC-06:00".
pub fn about(zone: &str, now: DateTime) -> String {
    let ahead = || {
        let now = naive(now)?;
        Some((now - home(zone).to_utc(now)?).num_minutes())
    };
    let minutes = ahead().unwrap_or(0);
    format!("{zone}, UTC{}{:02}:{:02}", if minutes < 0 { '-' } else { '+' }, minutes.abs() / 60, minutes.abs() % 60)
}
