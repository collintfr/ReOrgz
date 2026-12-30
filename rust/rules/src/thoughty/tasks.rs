//! What Thoughty does at set times.

use std::collections::BTreeSet;

use orgzly::{DateTime, Time, Timestamp};
use serde::{Deserialize, Serialize};

use super::when;
use crate::alarms::{MOST_TRIES, day_words};

/// Something that Thoughty does at set times, each time in a new chat. `at` is an org date with an
/// optional repeat, such as "2026-12-25 07:00 ++1d". `days` keeps only some weekdays, where 0 is Monday.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct ScheduledTask {
    pub id: String,
    pub name: String,
    pub prompt: String,
    pub at: String,
    #[serde(default, with = "crate::alarms::saved_days")]
    pub days: BTreeSet<usize>,
    #[serde(default = "yes")]
    pub on: bool,
    pub made: DateTime,
    #[serde(default)]
    pub last: Option<DateTime>,
}

fn yes() -> bool {
    true
}

#[cfg_attr(feature = "phone", uniffi::export)]
impl ScheduledTask {
    pub fn stamp(&self) -> Option<Timestamp> {
        let stamp = when::parse(&self.at, None)?;
        Some(Timestamp { time: stamp.time.or(Time::new(9, 0)), ..stamp })
    }

    /// The first time after the last run. A time that passed while the server was off still counts, but only once.
    pub fn next(&self) -> Option<DateTime> {
        let after = self.last.unwrap_or(self.made);
        let first = self.stamp().filter(|_| self.on)?.next_after(after);
        let coming = first.onward().take(MOST_TRIES).filter(|t| t.start() > after);
        coming.map(|t| t.start()).find(|at| self.days.is_empty() || self.days.contains(&at.date.weekday()))
    }

    /// Turned on again, it doesn't make up for the times that it missed.
    pub fn turn(&self, on: bool, now: DateTime) -> ScheduledTask {
        ScheduledTask { on, last: if on { Some(now) } else { self.last }, ..self.clone() }
    }
}

impl ScheduledTask {
    /// The words that Thoughty reads.
    pub fn line(&self) -> String {
        let days = if self.days.is_empty() { String::new() } else { format!(", only {}", day_words(&self.days)) };
        format!("\"{}\" ({}{days}{})", self.name, self.at.trim_matches(['<', '>']), if self.on { "" } else { ", off" })
    }
}

/// A new, changed or removed scheduled task that waits for approval.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct TaskChange {
    pub task: ScheduledTask,
    #[serde(default)]
    pub removes: bool,
    #[serde(default)]
    pub replaces: bool,
}

/// Puts an approved change into the list. Tasks with the same id are the same task.
pub fn with(mut tasks: Vec<ScheduledTask>, change: TaskChange) -> Vec<ScheduledTask> {
    if change.removes {
        tasks.retain(|t| t.id != change.task.id);
    } else if let Some(old) = tasks.iter_mut().find(|t| t.id == change.task.id) {
        *old = change.task;
    } else {
        tasks.push(change.task);
    }
    tasks
}
