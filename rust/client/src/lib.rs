//! Everything behind the screens: files and sync. Both apps share it.
//!
//! Unlike `rules`, this code reads files and uses the network. It asks `rules` for every decision.

pub mod calendars;
pub mod dav;
pub mod files;
pub mod git;
#[cfg(feature = "phone")]
mod phone;
pub mod syncthing;
pub mod trust;
mod web;

#[cfg(feature = "phone")]
uniffi::setup_scaffolding!();

use rules::sync::Failure;

/// Why a sync stopped.
#[derive(Clone, Debug, PartialEq, thiserror::Error)]
#[cfg_attr(feature = "phone", derive(uniffi::Error))]
pub enum SyncError {
    #[error("{detail}")]
    Failed {
        kind: Failure,
        detail: String,
        /// How many seconds the server asks us to wait.
        wait: Option<i64>,
    },
}

impl SyncError {
    pub fn new(kind: Failure, detail: impl Into<String>) -> SyncError {
        SyncError::Failed { kind, detail: detail.into(), wait: None }
    }
    fn setup(detail: impl Into<String>) -> SyncError {
        SyncError::new(Failure::Setup, detail)
    }
    fn unreachable(detail: impl ToString) -> SyncError {
        SyncError::new(Failure::Unreachable, detail.to_string())
    }
}

pub type Synced<T> = Result<T, SyncError>;
