//! The people that the user writes to, and the ones in the phone. The server keeps them in a database.

use itertools::Itertools;
use orgzly::DateTime;
use orgzly::text::{is_blank, one_line, trim};
use serde::{Deserialize, Serialize};

use crate::notebook::{Found, Notebook, current};

/// What Thoughty learns about a person goes here, one note for each person.
pub const CONTACTS: &str = "contacts.org";
/// This property connects a note to a person. Other org programs use the same name.
pub const EMAIL: &str = "EMAIL";

#[derive(Clone, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default, rename_all = "camelCase")]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct Contact {
    pub id: i64,
    pub name: String,
    pub addresses: Vec<String>,
    pub phones: Vec<String>,
    /// The org ID of the note about this person, if the user chose one.
    pub note: Option<String>,
    /// True if email from this person is always important.
    pub tells: bool,
    /// How many emails the user wrote to this person in the time that the server knows about.
    pub sent: u32,
    /// When the user last wrote to them.
    pub last: Option<DateTime>,
}

/// A person in the phone's own list.
#[derive(Clone, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct PhoneContact {
    pub name: String,
    pub addresses: Vec<String>,
    pub phones: Vec<String>,
}

/// What the user can change about a contact.
#[derive(Clone, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct ContactChange {
    pub tells: Option<bool>,
    /// An org ID, or an empty text to forget the note.
    pub note: Option<String>,
}

/// One email to or from a contact, for the screen about them.
#[derive(Clone, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default, rename_all = "camelCase")]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct ContactMail {
    pub subject: String,
    pub account: String,
    pub date: Option<DateTime>,
    /// True if the user wrote it.
    pub is_own: bool,
}

/// The address in "Ana Lopez <ana@example.com>", in lower case.
pub fn address_of(from: &str) -> String {
    let inner = from.rsplit_once('<').map_or(from, |(_, rest)| rest.split('>').next().unwrap_or(rest));
    trim(inner).to_lowercase()
}

impl Contact {
    /// What the user calls this person.
    pub fn title(&self) -> &str {
        [&self.name].into_iter().chain(&self.addresses).chain(&self.phones).find(|n| !is_blank(n)).map_or("", |n| n)
    }

    /// The note about this person: the one that the user chose, or else one that has the address.
    pub fn note_in<'a>(&self, notebooks: &'a [Notebook]) -> Option<Found<'a>> {
        let by_id = |id: &String| notebooks.iter().flat_map(Notebook::places).find(|f| f.entry().property("ID").is_some_and(|i| i == *id));
        let is_about = |f: &Found| f.entry().property(EMAIL).is_some_and(|all| all.split([' ', ',', ';']).any(|a| self.addresses.contains(&address_of(a))));
        self.note.as_ref().and_then(by_id).or_else(|| current(notebooks).flat_map(Notebook::places).find(is_about))
    }

    /// What the model sees about this person.
    pub fn line(&self, notebooks: &[Notebook]) -> String {
        let wrote = match (self.sent, self.last) {
            (0, _) | (_, None) => "the user never wrote to them by email".to_owned(),
            (n, Some(at)) => format!("the user wrote to them {n} times, last on {}", at.date),
        };
        let note = self.note_in(notebooks).map(|f| format!("note \"{}\" in {}", one_line(f.entry().title()), f.notebook.name));
        let important = self.tells.then(|| "the user always wants to hear from them".to_owned());
        let places = self.addresses.iter().chain(&self.phones).join(", ");
        [Some(one_line(self.title())), Some(places), Some(wrote), important, note].into_iter().flatten().join(" | ")
    }
}

/// The contacts that fit each word, with the ones that the user wrote to last at the top.
pub fn search(all: &[Contact], words: &str) -> Vec<Contact> {
    let words: Vec<String> = words.to_lowercase().split_whitespace().map(str::to_owned).collect();
    let fits = |c: &&Contact| {
        let text = [&c.name].into_iter().chain(&c.addresses).chain(&c.phones).join("\n").to_lowercase();
        words.iter().all(|w| text.contains(w.as_str()))
    };
    let newest = |c: &Contact| (std::cmp::Reverse(c.last), c.title().to_lowercase());
    all.iter().filter(fits).cloned().sorted_by_cached_key(newest).collect()
}

/// The note for a new entry about this person, as org text. `id` comes from the caller.
pub fn new_note(contact: &Contact, id: &str) -> String {
    let addresses = contact.addresses.join(" ");
    let email = if addresses.is_empty() { addresses } else { format!(":{EMAIL}: {addresses}\n") };
    format!("* {}\n:PROPERTIES:\n:ID: {id}\n{email}:END:\n", one_line(contact.title()))
}
