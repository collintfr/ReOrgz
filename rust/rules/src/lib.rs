//! What ReOrgz decides: the agenda, alarms, links, sync, updates and what Thoughty does.
//!
//! This is the Rust copy of `:core`. Both must give the same results, and the `compare` crate checks that. This code is pure: it never reads
//! files, clocks or random values.

#![forbid(unsafe_code)]

pub mod agenda;
pub mod alarms;
pub mod colors;
pub mod links;
pub mod notebook;
pub mod objects;
pub mod recent;
pub mod recognition;
pub mod ringing;
pub mod sync;
pub mod thoughty;
pub mod updates;

pub use agenda::{AgendaItem, AgendaPage, DateKind, DayPart};
pub use alarms::{AlarmLine, NotifyRule, NotifyStyle, ReminderSettings, Ring, StopMethod};
pub use links::LinkTarget;
pub use notebook::{EntryRef, Found, Notebook};
