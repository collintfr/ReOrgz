//! The server's own local time, as the rules write it.

use anyhow::{Context, Result};
use chrono::{Local, NaiveDateTime, SubsecRound, TimeDelta, Utc};
use orgzly::DateTime;

fn read(at: chrono::DateTime<Local>) -> Option<DateTime> {
    DateTime::parse(&at.format("%Y-%m-%dT%H:%M:%S%.6f").to_string())
}

pub fn now() -> DateTime {
    read(Local::now()).expect("the clock shows a valid time")
}

/// The local time of a moment, in whole seconds.
pub fn local(at: chrono::DateTime<Utc>) -> Option<DateTime> {
    read(at.with_timezone(&Local).trunc_subsecs(0))
}

/// The moment for a local time. A clock change can skip or repeat it, so take the earlier one.
pub fn moment(at: DateTime) -> Result<chrono::DateTime<Local>> {
    let naive = NaiveDateTime::parse_from_str(&format!("{} {}", at.date, &at.time.to_string()[..5]), "%Y-%m-%d %H:%M")?;
    let earliest = |naive: NaiveDateTime| naive.and_local_timezone(Local).earliest();
    earliest(naive).or_else(|| earliest(naive - TimeDelta::hours(1))).context("this time doesn't exist")
}
