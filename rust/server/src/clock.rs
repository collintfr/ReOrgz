//! The user's own local time, as the rules write it. The phone says which time zone it is in, so this follows the
//! user on a trip. Until then, it is the server's zone.

use anyhow::{Context, Result};
use chrono::{NaiveDateTime, SubsecRound, TimeDelta, Utc};
use chrono_tz::Tz;
use orgzly::DateTime;
use parking_lot::RwLock;

/// The phone's zone. One server has one user, so there is only one.
static PHONE: RwLock<Option<Tz>> = RwLock::new(None);

/// Takes the name of the phone's zone, such as "Europe/Paris".
pub fn follow(zone: &str) {
    if !zone.is_empty() {
        match zone.parse() {
            Ok(zone) => *PHONE.write() = Some(zone),
            Err(_) => tracing::warn!("the phone is in a time zone that this server doesn't know: {zone}"),
        }
    }
}

fn own() -> Tz {
    let set = std::env::var("TZ").ok().and_then(|z| z.parse().ok());
    set.or_else(|| iana_time_zone::get_timezone().ok()?.parse().ok()).unwrap_or(Tz::UTC)
}

/// The user's time zone.
pub fn zone() -> Tz {
    PHONE.read().unwrap_or_else(own)
}

fn read(at: chrono::DateTime<Tz>) -> Option<DateTime> {
    DateTime::parse(&at.format("%Y-%m-%dT%H:%M:%S%.6f").to_string())
}

/// The user's own time for a number of seconds since 1970.
pub fn at(seconds: i64) -> Option<DateTime> {
    read(chrono::DateTime::from_timestamp(seconds, 0)?.with_timezone(&zone()))
}

pub fn now() -> DateTime {
    read(Utc::now().with_timezone(&zone())).expect("the clock shows a valid time")
}

/// The local time of a moment, in whole seconds.
pub fn local(at: chrono::DateTime<Utc>) -> Option<DateTime> {
    read(at.with_timezone(&zone()).trunc_subsecs(0))
}

/// The moment for a local time. A clock change can skip or repeat it, so take the earlier one.
pub fn moment(at: DateTime) -> Result<chrono::DateTime<Tz>> {
    let naive = NaiveDateTime::parse_from_str(&format!("{} {}", at.date, &at.time.to_string()[..5]), "%Y-%m-%d %H:%M")?;
    let earliest = |naive: NaiveDateTime| naive.and_local_timezone(zone()).earliest();
    earliest(naive).or_else(|| earliest(naive - TimeDelta::hours(1))).context("this time doesn't exist")
}
