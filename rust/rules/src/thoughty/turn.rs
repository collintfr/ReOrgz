//! Groups a chat into turns, the way that the app shows it.

use itertools::Itertools;
use orgzly::text::is_blank;
use serde_json::Value;

use super::ids::{KnownId, bare};
use super::wire::{Message, Role, ToolCall, text};
use super::{Card, Chat, Search};

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
#[cfg_attr(feature = "phone", derive(uniffi::Enum))]
pub enum Look {
    Notebooks,
    Notebook,
    Note,
    Search,
    /// Lines with an exact text.
    Text,
    /// What links to a note.
    Links,
    /// Older versions of a note.
    History,
    Agenda,
    Time,
    Help,
    Stops,
    Calendars,
    Mail,
    /// The newest email in an account.
    Inbox,
    Email,
    Folders,
}

/// Something that Thoughty looked at. `what` is a name, a title or a search.
#[derive(Clone, Debug, PartialEq, Eq)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct Step {
    pub look: Look,
    pub what: String,
}

/// What the user said and everything that Thoughty did about it. The cards belong to the turn that
/// made them, so they always show below its text.
#[derive(Clone, Debug, PartialEq)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct Turn {
    pub said: Option<Message>,
    pub replies: Vec<Message>,
    pub steps: Vec<Step>,
    pub cards: Vec<Card>,
    pub key: usize,
}

#[cfg_attr(feature = "phone", uniffi::export)]
impl Turn {
    pub fn reasoning(&self) -> String {
        self.replies.iter().map(|r| r.reasoning.as_str()).filter(|r| !is_blank(r)).join("\n\n")
    }
}

pub fn turns(chat: &Chat) -> Vec<Turn> {
    let mut groups: Vec<(usize, Vec<&Message>)> = Vec::new();
    let mut fresh = true;
    for (i, m) in chat.messages.iter().enumerate() {
        let is_user = m.role == Role::User;
        if is_user && m.hidden {
            // An answer or a reason starts a new part too, so new cards never land above older text.
            fresh = true;
            continue;
        }
        match groups.last_mut().filter(|_| !is_user && !fresh) {
            Some(group) => group.1.push(m),
            None => groups.push((i, vec![m])),
        }
        fresh = false;
    }
    let mut turns: Vec<Turn> = groups.into_iter().map(|(key, group)| turn(chat, key, &group)).collect();
    // The cards about new email come from no call. They belong to the start of their chat.
    if let Some(first) = turns.first_mut() {
        first.cards.extend(chat.cards.iter().filter(|c| c.call_id.is_empty()).cloned());
    }
    turns.into_iter().filter(|t| t.said.is_some() || t.has_content()).collect()
}

impl Turn {
    fn has_content(&self) -> bool {
        !(self.replies.is_empty() && self.steps.is_empty() && self.cards.is_empty())
    }
}

fn turn(chat: &Chat, key: usize, group: &[&Message]) -> Turn {
    let calls = || group.iter().flat_map(|m| &m.calls);
    let cards = calls().flat_map(|call| chat.cards.iter().filter(|c| c.call_id == call.id)).unique_by(|c| c.id).cloned().collect();
    let speaks = |m: &&&Message| m.role == Role::Assistant && !(is_blank(&m.text) && is_blank(&m.reasoning));
    Turn {
        said: group.first().filter(|m| m.role == Role::User).map(|m| (*m).clone()),
        replies: group.iter().filter(speaks).map(|m| (*m).clone()).collect(),
        steps: calls().filter_map(|c| step(c, &chat.ids)).collect(),
        cards,
        key,
    }
}

pub fn step(call: &ToolCall, ids: &[KnownId]) -> Option<Step> {
    let arguments: Value = serde_json::from_str(&call.arguments).unwrap_or_default();
    let arg = |name: &str| text(&arguments[name]).unwrap_or_default();
    let title = || ids.iter().find(|k| k.id == bare(&arg("id"))).map_or("", |k| k.entry_ref.title()).to_owned();
    let (look, what) = match call.name.as_str() {
        "list_notebooks" => (Look::Notebooks, String::new()),
        "read_notebook" => (Look::Notebook, arg("notebook")),
        "read_entry" => (Look::Note, title()),
        "links_to" => (Look::Links, title()),
        "note_history" => (Look::History, title()),
        "grep" => (Look::Text, arg("pattern")),
        "search" => (Look::Search, arg("query")),
        "agenda" => (Look::Agenda, String::new()),
        "convert_time" => (Look::Time, String::new()),
        "find_alarm_stop" => (Look::Stops, arg("query")),
        "app_help" => (Look::Help, arg("topic")),
        "sync_calendars" => (Look::Calendars, String::new()),
        "find_mail" => match Search::read(&arguments) {
            Ok(search) if !search.is_inbox() => (Look::Mail, search.show()),
            _ => (Look::Inbox, arg("account")),
        },
        "mail_folders" => (Look::Folders, String::new()),
        "read_mail" => (Look::Email, arg("subject")),
        _ => return None,
    };
    Some(Step { look, what })
}
