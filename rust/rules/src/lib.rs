//! What ReOrgz decides from your notes: the agenda, the alarms and where links lead.
//!
//! This is the Rust copy of the parts of `:core` that the app and the server both need. Both must
//! give the same results, and the `compare` crate checks that. This code is pure: it never reads
//! files, clocks or random values.

#![forbid(unsafe_code)]

pub mod agenda;
pub mod alarms;
pub mod links;
pub mod notebook;
pub mod objects;
pub mod recent;

pub use agenda::{AgendaItem, AgendaPage, DateKind, DayPart};
pub use alarms::{AlarmLine, NotifyRule, NotifyStyle, ReminderSettings, Ring, StopMethod};
pub use links::LinkTarget;
pub use notebook::{EntryRef, Found, Notebook};
