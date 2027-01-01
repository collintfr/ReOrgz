//! Thoughty's rules: chats, suggestions and scheduled tasks. [`Thoughty::step`] is the way in.

mod agent;
mod change;
mod effect;
mod guide;
mod ids;
mod lines;
mod mail;
mod past;
mod preview;
pub mod prose;
mod tasks;
pub mod tools;
mod triage;
mod turn;
pub mod when;
pub mod wire;
pub mod zones;

use std::collections::BTreeMap;

use serde::de::Error;
use serde::{Deserialize, Deserializer, Serialize, Serializer};

use orgzly::{Date, DateTime, Document};

pub use agent::{Thoughty, chat_name, last_words, naming, place_reminder, reminder_chat, review_chat, task_chat};
pub use change::{Change, ChangeKind, Done, Refused};
pub use effect::{Effect, Reminding};
pub use guide::{REMINDERS, SOUNDS, STOPS, Setup, TOPICS, help};
pub use ids::{IdBook, KnownId, Shift, follow, refresh};
pub use lines::{Action, CardPart, Line, Sign, left_out, lines, mail_left_out};
pub use mail::{ARCHIVE, Draft, Email, MailChange, MailName, Mark, Search, TRASH, is_going, remember};
pub use past::Past;
pub use preview::{Face, Preview, PropertyChange, TagChange};
pub use tasks::{ScheduledTask, TaskChange, with};
pub(crate) use triage::mail_words;
pub use triage::{Briefing, EmailPlan, Sorting, is_mail_chat, trash_count};
pub use turn::{Look, Step, Turn, step, turns};
pub use wire::{Message, Reply, Role, ToolCall, Tools};

use crate::notebook::EntryRef;

pub const DEFAULT_INSTRUCTIONS: &str = "Help me plan my days and keep my notes in order. Be brief and practical. \
    Put new entries in the notebook and under the heading that fit best. \
    Suggest a date only if I give one or if it's clear from what I say.";
pub const DEFAULT_REVIEW: &str = "Look at my late tasks, my tasks with no date, and the next two weeks. \
    Suggest new dates for late tasks. Ask me about tasks that look stuck. \
    Suggest archiving tasks that I finished a while ago. Send at most five suggestions.";

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default, rename_all = "camelCase")]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct Settings {
    pub url: String,
    pub model: String,
    pub instructions: String,
    pub review_prompt: String,
    pub hidden_notebooks: Vec<String>,
    pub quiet_from_hour: usize,
    pub quiet_to_hour: usize,
    pub reminders_per_day: usize,
    /// Days between reviews. 0 turns reviews off.
    pub review_every_days: usize,
    pub review_hour: usize,
    /// How often the server sorts new email. 0 turns it off.
    pub mail_every_minutes: usize,
    /// How many times the model may look things up for one request.
    pub max_steps: usize,
    /// The most tokens that the model can hold: the instructions, the chat and its answer.
    pub context_tokens: i32,
    /// The most tokens for one turn: a message, and all that Thoughty reads and writes to answer it.
    pub turn_tokens: i32,
    pub voice_url: String,
    pub voice_model: String,
}

impl Default for Settings {
    fn default() -> Self {
        Settings {
            url: "https://openrouter.ai/api/v1".to_owned(),
            model: String::new(),
            instructions: DEFAULT_INSTRUCTIONS.to_owned(),
            review_prompt: DEFAULT_REVIEW.to_owned(),
            hidden_notebooks: Vec::new(),
            quiet_from_hour: 22,
            quiet_to_hour: 8,
            reminders_per_day: 5,
            review_every_days: 0,
            review_hour: 18,
            mail_every_minutes: 60,
            max_steps: 16,
            context_tokens: 32_768,
            turn_tokens: 16_384,
            voice_url: String::new(),
            voice_model: "whisper-1".to_owned(),
        }
    }
}

impl Settings {
    /// The tokens for a request. The rest of the context is for the answer.
    pub fn room(&self) -> i32 {
        self.context_tokens - (self.context_tokens / 4).min(8192)
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
#[cfg_attr(feature = "phone", derive(uniffi::Enum))]
pub enum CardStatus {
    Open,
    Approved,
    Rejected,
    Expired,
    Canceled,
}

/// What a card asks the user.
#[expect(clippy::large_enum_variant, reason = "UniFFI can't pass a box, and nobody keeps many of these")]
#[derive(Clone, Debug, PartialEq, Eq)]
#[cfg_attr(feature = "phone", derive(uniffi::Enum))]
pub enum Asks {
    Edit(Change),
    Task(TaskChange),
    Draft(Draft),
    Mail(MailChange),
    /// Everything that one new email needs.
    Email(EmailPlan),
    Question {
        text: String,
        choices: Vec<String>,
    },
}

/// A suggestion or a question that waits for the user.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct Card {
    pub id: usize,
    pub call_id: String,
    #[serde(flatten, with = "saved_asks")]
    pub asks: Asks,
    #[serde(default = "open")]
    pub status: CardStatus,
    #[serde(default)]
    pub answer: String,
    pub created: DateTime,
    /// Suggestions from one request share a number, so the user can approve them together.
    #[serde(default)]
    pub request: usize,
    /// Why Thoughty suggests this, if nothing in the chat says so.
    #[serde(default)]
    pub why: String,
}

fn open() -> CardStatus {
    CardStatus::Open
}

/// A saved card has one field for each thing that it can ask.
mod saved_asks {
    use super::*;

    #[derive(Default, Serialize, Deserialize)]
    #[serde(default)]
    struct Saved {
        #[serde(skip_serializing_if = "Option::is_none")]
        change: Option<Change>,
        #[serde(skip_serializing_if = "Option::is_none")]
        task: Option<TaskChange>,
        #[serde(skip_serializing_if = "Option::is_none")]
        draft: Option<Draft>,
        #[serde(skip_serializing_if = "Option::is_none")]
        mail: Option<MailChange>,
        #[serde(skip_serializing_if = "Option::is_none")]
        email: Option<EmailPlan>,
        #[serde(skip_serializing_if = "Option::is_none")]
        question: Option<String>,
        #[serde(skip_serializing_if = "Vec::is_empty")]
        choices: Vec<String>,
    }

    pub fn serialize<S: Serializer>(asks: &Asks, to: S) -> Result<S::Ok, S::Error> {
        let saved = match asks.clone() {
            Asks::Edit(change) => Saved { change: Some(change), ..Saved::default() },
            Asks::Task(task) => Saved { task: Some(task), ..Saved::default() },
            Asks::Draft(draft) => Saved { draft: Some(draft), ..Saved::default() },
            Asks::Mail(mail) => Saved { mail: Some(mail), ..Saved::default() },
            Asks::Email(plan) => Saved { email: Some(plan), ..Saved::default() },
            Asks::Question { text, choices } => Saved { question: Some(text), choices, ..Saved::default() },
        };
        saved.serialize(to)
    }

    pub fn deserialize<'de, D: Deserializer<'de>>(from: D) -> Result<Asks, D::Error> {
        match Saved::deserialize(from)? {
            Saved { change: Some(change), .. } => Ok(Asks::Edit(change)),
            Saved { task: Some(task), .. } => Ok(Asks::Task(task)),
            Saved { draft: Some(draft), .. } => Ok(Asks::Draft(draft)),
            Saved { mail: Some(mail), .. } => Ok(Asks::Mail(mail)),
            Saved { email: Some(plan), .. } => Ok(Asks::Email(plan)),
            Saved { question: Some(text), choices, .. } => Ok(Asks::Question { text, choices }),
            _ => Err(D::Error::custom("a card that asks nothing")),
        }
    }
}

impl Card {
    fn change(&self) -> Option<&Change> {
        if let Asks::Edit(change) = &self.asks { Some(change) } else { None }
    }

    fn is_question(&self) -> bool {
        matches!(self.asks, Asks::Question { .. })
    }

    /// Points a suggestion at notes that moved.
    fn point_to(&mut self, place: impl Fn(&EntryRef) -> EntryRef) {
        let Asks::Edit(c) = &mut self.asks else { return };
        c.target = c.target.as_ref().map(&place);
        c.parent = c.parent.as_ref().map(&place);
        let stays = matches!(c.kind, ChangeKind::Update | ChangeKind::Delete | ChangeKind::Archive);
        if let Some(home) = if stays { &c.target } else { &c.parent } {
            c.notebook = home.notebook.clone();
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
#[cfg_attr(feature = "phone", derive(uniffi::Enum))]
pub enum Phase {
    Ready,
    Thinking,
    Failed,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct SentReminder {
    pub text: String,
    pub at: DateTime,
}

/// Who started a chat: the user, a regular review, a reminder that came due, a scheduled task, or new email.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
#[cfg_attr(feature = "phone", derive(uniffi::Enum))]
pub enum ChatKind {
    User,
    Review,
    Scheduled,
    Task,
    Mail,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(default, rename_all = "camelCase")]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct Chat {
    pub messages: Vec<Message>,
    pub cards: Vec<Card>,
    pub phase: Phase,
    pub error: String,
    pub steps: usize,
    pub next_id: usize,
    pub native_tools: bool,
    pub reminders: Vec<SentReminder>,
    pub request: usize,
    /// Names the chat's file. Empty until the first message.
    pub id: String,
    pub last: Option<DateTime>,
    pub ids: Vec<KnownId>,
    pub kind: ChatKind,
    /// What made this chat, such as "Morning plan, Dec 23", if the user didn't start it.
    pub name: String,
    /// The name from Thoughty or from the user. It wins over every other one.
    pub topic: String,
    /// The first message that the model still gets.
    pub from: usize,
    /// Characters in one token. The server's own counts correct this first guess.
    pub per_token: f64,
}

impl Default for Chat {
    fn default() -> Self {
        Chat {
            messages: Vec::new(),
            cards: Vec::new(),
            phase: Phase::Ready,
            error: String::new(),
            steps: 0,
            next_id: 1,
            native_tools: true,
            reminders: Vec::new(),
            request: 0,
            id: String::new(),
            last: None,
            ids: Vec::new(),
            kind: ChatKind::User,
            name: String::new(),
            topic: String::new(),
            from: 0,
            per_token: 3.0,
        }
    }
}

impl Chat {
    pub fn tokens(&self, characters: usize) -> i32 {
        (characters as f64 / self.per_token) as i32
    }

    /// The chat's name in a list. Without one, this is the first thing the user said, or the reminder that started the chat.
    pub fn title(&self) -> String {
        if !self.topic.is_empty() {
            return self.topic.clone();
        }
        let dated = |name: &str| self.last.map_or_else(|| name.to_owned(), |at| format!("{name}, {}", short_day(at.date)));
        match self.kind {
            ChatKind::Mail if self.open_cards().next().is_some() => format!("{}, {} to decide", self.name, self.open_cards().count()),
            ChatKind::Mail => dated(&self.name),
            ChatKind::Review if self.name.is_empty() => dated("Review"),
            _ if !self.name.is_empty() => self.name.clone(),
            kind => {
                let role = if kind == ChatKind::Scheduled { Role::Assistant } else { Role::User };
                self.messages.iter().find(|m| m.role == role && !m.hidden).map_or("", |m| &m.text).to_owned()
            }
        }
    }

    /// Why the chat needs the user, or empty. This one rule decides about the raised hand in the list, the one
    /// on the tab, and the notification. The text changes with each new reason, so the phone tells each one once.
    pub fn need(&self) -> String {
        let has_cards = self.open_cards().next().is_some();
        if self.kind == ChatKind::Mail && self.phase == Phase::Ready && has_cards {
            return self.mail_need();
        }
        match self.phase {
            Phase::Ready if has_cards => format!("cards-{}", self.next_id),
            Phase::Failed => format!("failed-{}", self.messages.len()),
            _ => String::new(),
        }
    }

    /// The newest important email, and how many wait. Only the first part is worth a sound.
    fn mail_need(&self) -> String {
        let important = self.open_cards().filter(|c| matches!(&c.asks, Asks::Email(p) if p.is_important)).map(|c| c.id).max().unwrap_or(0);
        format!("mail-{important}-{}", self.open_cards().count())
    }

    pub fn open_cards(&self) -> impl Iterator<Item = &Card> {
        self.cards.iter().filter(|c| c.status == CardStatus::Open)
    }
}

/// Such as "Jan 12".
fn short_day(day: Date) -> String {
    const MONTHS: [&str; 12] = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"];
    let (_, month, day) = day.parts();
    format!("{} {day}", MONTHS[month as usize - 1])
}

/// A suggestion that the user approves. `edited` replaces the suggested org text.
#[derive(Clone, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct Approval {
    pub card: usize,
    #[serde(default)]
    pub edited: Option<String>,
    /// The lines of the card that the user doesn't want.
    #[serde(default)]
    pub without: Vec<CardPart>,
    /// The plan for an email after the user changed it.
    #[serde(default)]
    pub plan: Option<EmailPlan>,
}

/// What a message is about, if the user held something and pressed "Ask Thoughty".
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
#[cfg_attr(feature = "phone", derive(uniffi::Enum))]
pub enum About {
    Note(EntryRef),
    /// A card in the same chat, by its number. `title` is for the screen.
    Card {
        card: usize,
        title: String,
    },
    /// Someone in the user's contacts. The server may not know them by a note.
    Contact {
        name: String,
        addresses: Vec<String>,
        phones: Vec<String>,
    },
}

#[expect(clippy::large_enum_variant, reason = "UniFFI can't pass a box, and nobody keeps many of these")]
#[derive(Clone, Debug, PartialEq)]
pub enum ChatEvent {
    /// `note` is extra text for the model that doesn't show in the chat. A message from the user
    /// cancels the open cards, but a `review` keeps them.
    Said {
        text: String,
        note: String,
        review: bool,
        about: Vec<About>,
    },
    /// Takes back the last message and its answer, and sends this text in its place.
    SayAgain(String),
    Replied(Reply),
    Failed(String),
    /// The service says that this model can't call tools.
    NoToolSupport,
    Approve(Approval),
    /// Approves several suggestions in one step, each with its edited text, if any.
    ApproveMany {
        approve: Vec<Approval>,
        reject: Vec<usize>,
    },
    Reject {
        card: usize,
        reason: String,
    },
    Answer {
        card: usize,
        text: String,
    },
    Stop,
    Retry,
    Clear,
}

#[derive(Clone, Debug, PartialEq)]
pub enum ChatEffect {
    CallModel {
        system: String,
        messages: Vec<Message>,
        native_tools: bool,
    },
    /// The only effect that writes notes. It comes only after the user approves.
    Write(BTreeMap<String, Document>),
    Remind(SentReminder),
    Schedule(TaskChange),
    /// Comes only after the user approves. If it fails, the card must stay open.
    SaveDraft(Draft),
    /// Comes only after the user approves. If it fails, the card must stay open.
    ChangeMail(MailChange),
}
