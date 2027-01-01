//! What ReOrgz decides: the agenda, alarms, links, sync, updates and what Thoughty does.
//!
//! The app and the server share this code. It is pure: it never reads files, clocks or random values.

// UniFFI writes the unsafe code that Android calls. Nothing else may have any.
#![cfg_attr(not(feature = "phone"), forbid(unsafe_code))]

pub mod agenda;
pub mod alarms;
pub mod calendar;
pub mod colors;
pub mod contacts;
pub mod desktop;
pub mod link;
pub mod links;
pub mod notebook;
pub mod objects;
#[cfg(feature = "phone")]
mod phone;
pub mod programs;
pub mod recent;
pub mod recognition;
pub mod ringing;
pub mod sync;
pub mod thoughty;
pub mod updates;

#[cfg(feature = "phone")]
uniffi::setup_scaffolding!();

pub use agenda::{AgendaItem, AgendaPage, DateKind, DayPart};
pub use alarms::{AlarmLine, NotifyRule, NotifyStyle, ReminderSettings, Ring, StopMethod};
pub use links::LinkTarget;
pub use notebook::{EntryRef, Found, Notebook};
