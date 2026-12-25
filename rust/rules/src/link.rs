//! What the phone and the server say to each other, and what the server does at set times.

use orgzly::DateTime;
use serde::{Deserialize, Serialize};

use crate::alarms::ReminderSettings;
use crate::thoughty::{Approval, Chat, ChatEvent, ChatKind, ScheduledTask, SentReminder, Settings, Setup, TaskChange, last_words};

/// What the app needs to reach the server. A QR code holds it as one line of text.
#[derive(Clone, Debug, PartialEq, Eq)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct Pairing {
    /// Such as `http://100.64.0.1:8630`.
    pub url: String,
    pub token: String,
}

impl Pairing {
    /// Reads the text of a QR code, or returns `None` if it isn't one from the server.
    pub fn parse(text: &str) -> Option<Pairing> {
        let (url, token) = text.trim().strip_prefix("reorgz:")?.split_once('#')?;
        let host = url.strip_prefix("http://").or_else(|| url.strip_prefix("https://"))?;
        let is_good = !host.is_empty() && !token.is_empty() && !text.trim().contains(char::is_whitespace);
        is_good.then(|| Pairing { url: url.trim_end_matches('/').to_owned(), token: token.to_owned() })
    }

    pub fn text(&self) -> String {
        format!("reorgz:{}#{}", self.url, self.token)
    }
}

/// What the user does in the app. The server refuses anything else, so only it can speak for the model.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(tag = "do", rename_all = "camelCase")]
pub enum Act {
    Say {
        text: String,
    },
    /// Takes back the last message and its answer, and sends this text in its place.
    SayAgain {
        text: String,
    },
    /// Approves some suggestions and rejects others in one step.
    Approve {
        approve: Vec<Approval>,
        #[serde(default)]
        reject: Vec<usize>,
    },
    Reject {
        card: usize,
        #[serde(default)]
        reason: String,
    },
    Answer {
        card: usize,
        text: String,
    },
    Stop,
    Retry,
    Clear,
    /// Puts the open chat away and starts an empty one.
    NewChat,
    OpenChat {
        id: String,
    },
    DeleteChat {
        id: String,
    },
    ChangeTask {
        change: TaskChange,
    },
    /// Runs a scheduled task now.
    RunTask {
        id: String,
    },
}

impl Act {
    /// The step in the open chat, or `None` if this does something else.
    pub fn chat_event(&self) -> Option<ChatEvent> {
        Some(match self.clone() {
            Act::Say { text } => ChatEvent::Said { text, note: String::new(), review: false },
            Act::SayAgain { text } => ChatEvent::SayAgain(text),
            Act::Approve { approve, reject } => ChatEvent::ApproveMany { approve, reject },
            Act::Reject { card, reason } => ChatEvent::Reject { card, reason },
            Act::Answer { card, text } => ChatEvent::Answer { card, text },
            Act::Stop => ChatEvent::Stop,
            Act::Retry => ChatEvent::Retry,
            Act::Clear => ChatEvent::Clear,
            Act::NewChat | Act::OpenChat { .. } | Act::DeleteChat { .. } | Act::ChangeTask { .. } | Act::RunTask { .. } => return None,
        })
    }
}

/// One line in the list of chats.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct PastChat {
    pub id: String,
    pub title: String,
    pub last: Option<DateTime>,
    pub kind: ChatKind,
    /// How many cards wait for the user.
    pub waiting: usize,
    /// One line for the notification about a chat that ran on its own.
    pub words: String,
}

impl PastChat {
    pub fn new(chat: &Chat) -> PastChat {
        let waiting = chat.open_cards().count();
        PastChat { id: chat.id.clone(), title: chat.title().to_owned(), last: chat.last, kind: chat.kind, waiting, words: last_words(chat).to_owned() }
    }
}

/// Everything that the app shows about Thoughty.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct State {
    pub chat: Chat,
    /// The reply so far, while the model writes it.
    pub typing: String,
    /// Every chat with a message, newest first. The open one is in it too.
    pub chats: Vec<PastChat>,
    pub tasks: Vec<ScheduledTask>,
    pub coming: Vec<SentReminder>,
    /// The server's latest commit. If the phone has another one, it's time to sync.
    pub commit: String,
    /// Why the server can't reach the Git repository, or empty.
    pub problem: String,
}

/// What the user set up on the phone. Thoughty needs only the names of codes and items.
#[derive(Clone, Debug, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct Phone {
    pub codes: Vec<String>,
    pub items: Vec<String>,
    pub reminders: ReminderSettings,
}

/// What Thoughty does at set times.
#[derive(Clone, Debug, Default, PartialEq, Serialize, Deserialize)]
#[serde(default, rename_all = "camelCase")]
pub struct Plans {
    pub phone: Phone,
    pub tasks: Vec<ScheduledTask>,
    /// Reminders that the user hasn't had yet.
    pub coming: Vec<SentReminder>,
    pub last_review: Option<DateTime>,
}

#[derive(Clone, Debug, Default, PartialEq)]
pub struct Due {
    pub reminders: Vec<SentReminder>,
    pub tasks: Vec<ScheduledTask>,
    pub review: bool,
}

impl Plans {
    pub fn setup(&self) -> Setup {
        let Phone { codes, items, reminders } = self.phone.clone();
        Setup { codes, items, reminders, tasks: self.tasks.clone() }
    }

    /// Takes out what is due now, so that it runs once.
    pub fn take_due(&mut self, settings: &Settings, now: DateTime) -> Due {
        let is_due = |t: &ScheduledTask| t.next().is_some_and(|at| at <= now);
        let tasks: Vec<ScheduledTask> = self.tasks.iter().filter(|t| is_due(t)).cloned().collect();
        self.tasks.iter_mut().filter(|t| is_due(t)).for_each(|t| t.last = Some(now));
        let (reminders, coming) = std::mem::take(&mut self.coming).into_iter().partition(|r| r.at <= now);
        self.coming = coming;
        // The first review comes at the next review hour after the user turns reviews on.
        let every = settings.review_every_days as i64;
        self.last_review = if every == 0 { None } else { self.last_review.or_else(|| settings.next_review(None, now)?.plus_days(-every)) };
        let review = self.last_review.and_then(|last| settings.next_review(Some(last), now)).is_some_and(|at| at <= now);
        if review {
            self.last_review = Some(now);
        }
        Due { reminders, tasks, review }
    }
}
