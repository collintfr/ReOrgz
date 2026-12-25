//! Reads, edits and merges org text. An unchanged file always keeps the same bytes, and an edit
//! changes only the entry that you edit.
//!
//! The app and the server share this code. It is pure: it never reads files, clocks or random
//! values, and it never panics on any text.

// UniFFI writes the unsafe code that Android calls. Nothing else may have any.
#![cfg_attr(not(feature = "phone"), forbid(unsafe_code))]

pub mod actions;
pub mod diff;
pub mod document;
pub mod editing;
pub mod entry;
pub mod merge;
#[cfg(feature = "phone")]
mod phone;
pub mod query;
pub mod text;
pub mod time;
pub mod timestamp;

pub use actions::{ArchiveTarget, Archived, StateChange, Swept};
pub use diff::{DiffLine, Side};
pub use document::{Arranged, Document, Way, relevel};
pub use entry::{Entry, Heading, Keywords, Plan, Property};
pub use merge::{Conflict, Keep, MergeResult, Part, merge};
pub use query::Query;
pub use time::{Date, DateTime, Time};
#[cfg(feature = "phone")]
uniffi::setup_scaffolding!();

pub use timestamp::{Delay, RepeatKind, Repeater, TimeRange, TimeUnit, Timestamp};
