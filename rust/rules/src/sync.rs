//! When to sync, and what to do with each file. The app does the sync itself.

use std::sync::LazyLock;

use orgzly::text::compile;
use regex::Regex;
use serde::{Deserialize, Serialize};

pub const FIRST_WAIT: i64 = 30_000;
pub const LONGEST_WAIT: i64 = 6 * 3_600_000;
pub const NOTICE_AFTER: i64 = 3_600_000;

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
#[cfg_attr(feature = "phone", derive(uniffi::Enum))]
pub enum Failure {
    /// The phone has no connection, or the server can't be reached.
    Unreachable,
    /// The server answers with an error.
    Server,
    /// The name, password or key is wrong. Trying again won't help.
    SignIn,
    /// A setting is wrong, such as a missing folder.
    Setup,
}

impl Failure {
    fn needs_you(self) -> bool {
        matches!(self, Failure::SignIn | Failure::Setup)
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
#[cfg_attr(feature = "phone", derive(uniffi::Enum))]
pub enum Outcome {
    Success,
    Failed { kind: Failure, detail: String, retry_after_seconds: Option<i64> },
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
#[cfg_attr(feature = "phone", derive(uniffi::Enum))]
pub enum Trigger {
    You,
    Edit,
    Timer,
    NetworkBack,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
#[cfg_attr(feature = "phone", derive(uniffi::Enum))]
pub enum Notice {
    None,
    SignIn,
    LongFailure,
}

/// What the app remembers about one sync service. Times are in milliseconds.
#[derive(Clone, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default, rename_all = "camelCase")]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct Health {
    pub failures: i32,
    pub failing_since: Option<i64>,
    pub next_try: i64,
    pub last_success: Option<i64>,
    pub last_failure: Option<Failure>,
    pub detail: String,
}

#[cfg_attr(feature = "phone", uniffi::export)]
impl Health {
    /// Records a result. `jitter` is a random value from 0 to 1, so that devices don't all retry at once.
    pub fn after(&self, outcome: &Outcome, now: i64, jitter: f64) -> Health {
        let Outcome::Failed { kind, detail, retry_after_seconds } = outcome else {
            return Health { last_success: Some(now), ..Health::default() };
        };
        let count = self.failures.saturating_add(1);
        let wait = if kind.needs_you() {
            LONGEST_WAIT
        } else {
            let full = (LONGEST_WAIT as f64).min(FIRST_WAIT as f64 * 2_f64.powi((count - 1).min(30)));
            (full * (0.5 + jitter.clamp(0.0, 1.0) / 2.0)) as i64
        };
        let asked = retry_after_seconds.unwrap_or(0).clamp(0, LONGEST_WAIT / 1000) * 1000;
        let since = self.failing_since.unwrap_or(now);
        // Try once more after an hour, so that the notice comes on time and only if sync still fails.
        let check = Some(since.saturating_add(NOTICE_AFTER)).filter(|c| *c > now && wait < LONGEST_WAIT).unwrap_or(i64::MAX);
        Health {
            failures: count,
            failing_since: Some(since),
            next_try: now.saturating_add(wait).min(check).max(now.saturating_add(asked)),
            last_success: self.last_success,
            last_failure: Some(*kind),
            detail: detail.clone(),
        }
    }

    pub fn may_run(&self, trigger: Trigger, now: i64) -> bool {
        match trigger {
            Trigger::You => true,
            Trigger::NetworkBack => !self.last_failure.is_some_and(Failure::needs_you),
            Trigger::Edit | Trigger::Timer => now >= self.next_try,
        }
    }

    /// The one notification to show, if any.
    pub fn notice(&self, now: i64) -> Notice {
        match self.failing_since {
            None => Notice::None,
            Some(_) if self.last_failure.is_some_and(Failure::needs_you) => Notice::SignIn,
            Some(since) if now.saturating_sub(since) >= NOTICE_AFTER => Notice::LongFailure,
            Some(_) => Notice::None,
        }
    }
}

/// The version of a file that this phone and the server last shared.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct Shared {
    pub hash: String,
    pub revision: String,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
#[cfg_attr(feature = "phone", derive(uniffi::Enum))]
pub enum FileAction {
    Nothing,
    Upload,
    Create,
    Download,
    Merge,
    DeleteThere,
    DeleteHere,
    Forget,
}

/// Decides what to do with one file. `None` means the file isn't there.
pub fn decide(shared: Option<&Shared>, here: Option<&str>, there: Option<&str>) -> FileAction {
    let changed_here = here != shared.map(|s| s.hash.as_str());
    let changed_there = there != shared.map(|s| s.revision.as_str());
    match (shared, here, there) {
        (None, None, None) => FileAction::Nothing,
        (Some(_), None, None) => FileAction::Forget,
        (Some(_), None, Some(_)) if !changed_there => FileAction::DeleteThere,
        (_, None, Some(_)) => FileAction::Download,
        (Some(_), Some(_), None) if !changed_here => FileAction::DeleteHere,
        (_, Some(_), None) => FileAction::Create,
        (None, Some(_), Some(_)) => FileAction::Merge,
        (Some(_), Some(_), Some(_)) => match (changed_here, changed_there) {
            (true, true) => FileAction::Merge,
            (true, false) => FileAction::Upload,
            (false, true) => FileAction::Download,
            (false, false) => FileAction::Nothing,
        },
    }
}

/// True if a sync would remove so many files that something is probably wrong, such as an empty folder.
pub fn looks_like_mistake(actions: &[FileAction]) -> bool {
    let deletes = actions.iter().filter(|a| matches!(a, FileAction::DeleteHere | FileAction::DeleteThere)).count();
    deletes >= 3 && deletes * 2 >= actions.len()
}

/// The notebook that a Syncthing conflict file belongs to.
pub fn conflict_of(name: &str) -> Option<String> {
    static CONFLICT: LazyLock<Regex> = LazyLock::new(|| compile(r"\A({DOT}*)\.sync-conflict-[0-9]{8}-[0-9]{6}(?:-[A-Z0-9]+)?(\.[^./]+)\z"));
    CONFLICT.captures(name).map(|c| c[1].to_owned() + &c[2])
}
