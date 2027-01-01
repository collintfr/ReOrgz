//! What the phone and the server say to each other, and what the server does at set times.

use std::collections::BTreeMap;

use itertools::Itertools;
use orgzly::DateTime;
use serde::{Deserialize, Serialize};
use serde_json::Value;

use crate::alarms::ReminderSettings;
use crate::programs::{MailProgram, ProgramState};
use crate::thoughty::{
    About, Approval, Chat, ChatEvent, ChatKind, Email, Mark, Phase, ScheduledTask, SentReminder, Settings, Setup, TaskChange, last_words, mail_words,
    reminder_chat,
};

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
#[cfg_attr(feature = "phone", derive(uniffi::Enum))]
#[serde(tag = "do", rename_all = "camelCase")]
pub enum Act {
    Say {
        text: String,
        /// The notes or cards that the message is about.
        #[serde(default)]
        about: Vec<About>,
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
    RenameChat {
        id: String,
        name: String,
    },
    ChangeTask {
        change: TaskChange,
    },
    /// Runs a scheduled task now.
    RunTask {
        id: String,
    },
    CancelReminder {
        reminder: SentReminder,
    },
    /// Changes how Thoughty works. The server keeps its own values for the model.
    ChangeSettings {
        settings: Settings,
    },
    /// Looks for new email now.
    CheckMail,
    /// Takes an email account off the server.
    SignOut {
        account: String,
    },
}

impl Act {
    /// The step in the open chat, or `None` if this does something else.
    pub fn chat_event(&self) -> Option<ChatEvent> {
        Some(match self.clone() {
            Act::Say { text, about } => ChatEvent::Said { text, note: String::new(), review: false, about },
            Act::SayAgain { text } => ChatEvent::SayAgain(text),
            Act::Approve { approve, reject } => ChatEvent::ApproveMany { approve, reject },
            Act::Reject { card, reason } => ChatEvent::Reject { card, reason },
            Act::Answer { card, text } => ChatEvent::Answer { card, text },
            Act::Stop => ChatEvent::Stop,
            Act::Retry => ChatEvent::Retry,
            Act::Clear => ChatEvent::Clear,
            Act::NewChat
            | Act::OpenChat { .. }
            | Act::DeleteChat { .. }
            | Act::RenameChat { .. }
            | Act::ChangeTask { .. }
            | Act::RunTask { .. }
            | Act::CancelReminder { .. }
            | Act::ChangeSettings { .. }
            | Act::CheckMail
            | Act::SignOut { .. } => {
                return None;
            }
        })
    }
}

/// One line in the list of chats.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct PastChat {
    pub id: String,
    pub title: String,
    pub last: Option<DateTime>,
    pub kind: ChatKind,
    /// How many cards wait for the user.
    pub waiting: usize,
    /// One line for the notification about a chat that ran on its own.
    pub words: String,
    /// True if the model didn't answer.
    #[serde(default)]
    pub failed: bool,
    /// Why the chat needs the user, or empty. See [`Chat::need`].
    #[serde(default)]
    pub need: String,
}

impl PastChat {
    pub fn new(chat: &Chat) -> PastChat {
        let waiting = chat.open_cards().count();
        PastChat {
            id: chat.id.clone(),
            title: chat.title(),
            last: chat.last,
            kind: chat.kind,
            waiting,
            words: if chat.kind == ChatKind::Mail && waiting > 0 { mail_words(chat) } else { last_words(chat).to_owned() },
            failed: chat.phase == Phase::Failed,
            need: chat.need(),
        }
    }
}

/// One email account on the server.
#[derive(Clone, Debug, Default, PartialEq, Serialize, Deserialize)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
#[serde(default)]
pub struct MailState {
    pub name: String,
    /// The last time that the server could read it.
    pub last: Option<DateTime>,
    /// Why the server can't read it, or empty.
    pub problem: String,
    /// The user's own address.
    pub address: String,
    /// Where the user signed in to it, if the server runs that program.
    pub program: Option<MailProgram>,
}

/// Everything that the app shows about Thoughty.
#[derive(Clone, Debug, Default, PartialEq, Serialize, Deserialize)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
#[serde(default)]
pub struct ServerState {
    /// When the server wrote this, in milliseconds. A slow answer must not replace a newer one.
    pub at: i64,
    pub chat: Chat,
    /// The reply so far, while the model writes it.
    pub typing: String,
    /// Every chat with a message, newest first. The open one is in it too.
    pub chats: Vec<PastChat>,
    pub tasks: Vec<ScheduledTask>,
    pub coming: Vec<SentReminder>,
    pub next_review: Option<DateTime>,
    /// How many tasks and reviews run right now.
    pub running: usize,
    /// The server's latest commit. If the phone has another one, it's time to sync.
    pub commit: String,
    pub mail: Vec<MailState>,
    /// The email programs that the server runs.
    pub programs: Vec<ProgramState>,
    /// Why the server can't reach the Git repository, or empty.
    pub problem: String,
    /// How Thoughty works now, or `None` from an older server that the app can't change.
    pub settings: Option<Settings>,
}

impl ServerState {
    /// False if this is an answer that another one overtook. A much older one comes from a server
    /// with a new clock, so it counts.
    pub fn replaces(&self, old: &ServerState) -> bool {
        !(1..60_000).contains(&(old.at - self.at))
    }

    /// Decides what the phone tells the user now, and when it looks at the server again.
    /// `told` holds the chats that the phone knows. It is `None` right after the user connects, so
    /// that old chats make no noise. `is_reachable` is false if the last look failed.
    pub fn news(&self, told: Option<&[String]>, is_reachable: bool, now: DateTime) -> News {
        let id = |r: &SentReminder| reminder_chat(r).id;
        // A chat of the user's own matters only when it needs something. Each need counts once.
        let need = |c: &PastChat| format!("{}#{}", c.id, c.need);
        let needs = || self.chats.iter().filter(|c| !c.need.is_empty());
        let own = || self.chats.iter().filter(|c| c.kind != ChatKind::User);
        let is_told = |id: &String| told.map_or_else(|| own().any(|c| c.id == *id), |told| told.contains(id));
        // The phone knows these in advance, so they come on time even without a network.
        let reminders: Vec<SentReminder> = self.coming.iter().filter(|r| r.at <= now && !is_told(&id(r))).cloned().collect();
        let is_new_chat = |c: &PastChat| c.kind != ChatKind::User && !is_told(&c.id) && !(c.kind == ChatKind::Review && c.waiting == 0);
        let is_new_need = |c: &PastChat| !c.need.is_empty() && told.is_some_and(|t| !t.contains(&need(c)));
        let chats = self.chats.iter().filter(|c| is_new_chat(c) || is_new_need(c)).cloned().collect();
        // The one notification about email makes a sound for its first email, and for each new important one.
        let important = |need: &str| need.split_once("#mail-").and_then(|(id, n)| Some((id.to_owned(), n.split('-').next()?.parse::<usize>().ok()?)));
        let is_quiet = |c: &&PastChat| {
            let Some((id, new)) = important(&need(c)) else { return false };
            told.into_iter().flatten().filter_map(|t| important(t)).any(|(old, last)| old == id && new <= last)
        };
        let quiet = self.chats.iter().filter(is_quiet).map(|c| c.id.clone()).collect();
        let is_over = |t: &&String| t.contains('#') && !needs().any(|c| t.starts_with(&format!("{}#", c.id)));
        let over = told.into_iter().flatten().filter(is_over).filter_map(|t| Some(t.split_once('#')?.0.to_owned())).collect();
        let known = self.coming.iter().filter(|r| r.at <= now).map(id);
        let told = own().map(|c| c.id.clone()).chain(needs().map(need)).chain(known).sorted().dedup().collect();

        // Give the server a minute to start.
        let looks: Vec<DateTime> = self.tasks.iter().filter_map(ScheduledTask::next).chain(self.next_review).filter_map(|at| at.plus_minutes(1)).collect();
        let look = self.running > 0 || self.chat.phase == Phase::Thinking || looks.iter().any(|at| *at <= now);
        let again = if look && is_reachable { now.plus_minutes(2) } else { None };
        let next = looks.into_iter().chain(self.coming.iter().map(|r| r.at)).filter(|at| *at > now).chain(again).min();
        News { reminders, chats, quiet, over, told, look, next }
    }
}

/// What the phone does after it looked at the time or at the server.
#[derive(Clone, Debug, PartialEq)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct News {
    pub reminders: Vec<SentReminder>,
    /// Chats that ran on their own, and every chat that needs the user now.
    pub chats: Vec<PastChat>,
    /// The ones of these that change their notification without a sound.
    pub quiet: Vec<String>,
    /// Chats that no longer need the user, so their notifications can go.
    pub over: Vec<String>,
    /// The chats that the phone knows from now on.
    pub told: Vec<String>,
    /// True if the server may have something new.
    pub look: bool,
    /// When to check again.
    pub next: Option<DateTime>,
}

/// The settings that the user had changed in the app, as lines for the server's settings file.
pub fn old_settings(settings: &Settings) -> String {
    let [old, usual] = [settings, &Settings::default()].map(|s| serde_json::to_value(s).unwrap_or_default());
    let is_voice = |name: &str| name.starts_with("voice");
    let changed = old.as_object().into_iter().flatten().filter(|(name, value)| usual[name.as_str()] != **value && !is_voice(name));
    // These values look the same in JSON and in TOML.
    changed.map(|(name, value)| format!("{name} = {value}\n")).collect()
}

/// What the user set up on the phone. Thoughty needs only the names of codes and items.
#[derive(Clone, Debug, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct Phone {
    pub codes: Vec<String>,
    pub items: Vec<String>,
    pub reminders: ReminderSettings,
    /// The phone's time zone now, such as "Europe/Paris". Empty from an older app.
    pub zone: String,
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
    /// What is done in each email account.
    pub marks: BTreeMap<String, Mark>,
    pub last_mail: Option<DateTime>,
    /// The headers of recent emails, so that the user can talk about them.
    pub known_mail: Vec<Email>,
    #[serde(skip)]
    pub accounts: Vec<String>,
    /// The settings that the user changed in the app. The rest comes from the server's settings file.
    pub chosen: BTreeMap<String, Value>,
}

/// What the user can change in the app: all that they notice. What sets up the model belongs to the server's settings file.
const CHOICES: [&str; 10] = [
    "instructions",
    "reviewPrompt",
    "hiddenNotebooks",
    "quietFromHour",
    "quietToHour",
    "remindersPerDay",
    "reviewEveryDays",
    "reviewHour",
    "mailEveryMinutes",
    "maxSteps",
];

/// Keeps values that make no sense from stopping Thoughty.
fn sensible(s: Settings) -> Settings {
    Settings {
        quiet_from_hour: s.quiet_from_hour.min(23),
        quiet_to_hour: s.quiet_to_hour.min(23),
        review_hour: s.review_hour.min(23),
        review_every_days: s.review_every_days.min(365),
        mail_every_minutes: s.mail_every_minutes.min(7 * 24 * 60),
        reminders_per_day: s.reminders_per_day.min(100),
        max_steps: s.max_steps.clamp(1, 100),
        ..s
    }
}

#[derive(Clone, Debug, Default, PartialEq)]
pub struct Due {
    pub reminders: Vec<SentReminder>,
    pub tasks: Vec<ScheduledTask>,
    pub review: bool,
    pub mail: bool,
}

impl Plans {
    /// The settings in `file`, with the user's own choices over them.
    pub fn settings(&self, file: &Settings) -> Settings {
        let Ok(Value::Object(mut all)) = serde_json::to_value(file) else { return file.clone() };
        all.extend(self.chosen.iter().filter(|(name, _)| CHOICES.contains(&name.as_str())).map(|(n, v)| (n.clone(), v.clone())));
        serde_json::from_value(Value::Object(all)).unwrap_or_else(|_| file.clone())
    }

    /// Keeps only what differs from `file`, so that a later change to the file still counts for the rest.
    pub fn choose(&mut self, new: Settings, file: &Settings, now: DateTime) {
        let [new, old] = [&sensible(new), file].map(|s| serde_json::to_value(s).unwrap_or_default());
        self.chosen = CHOICES.iter().filter(|n| new[**n] != old[**n]).map(|n| ((*n).to_owned(), new[*n].clone())).collect();
        self.plan_reviews(&self.settings(file), now);
    }

    /// The first review comes at the next review hour after the user turns reviews on.
    fn plan_reviews(&mut self, settings: &Settings, now: DateTime) {
        let every = settings.review_every_days as i64;
        self.last_review = if every == 0 { None } else { self.last_review.or_else(|| settings.next_review(None, now)?.plus_days(-every)) };
    }

    pub fn setup(&self) -> Setup {
        let Phone { codes, items, reminders, zone } = self.phone.clone();
        Setup { codes, items, reminders, tasks: self.tasks.clone(), mail: self.known_mail.clone(), accounts: self.accounts.clone(), zone }
    }

    /// Takes out what is due now, so that it runs once.
    pub fn take_due(&mut self, settings: &Settings, now: DateTime) -> Due {
        let is_due = |t: &ScheduledTask| t.next().is_some_and(|at| at <= now);
        let tasks: Vec<ScheduledTask> = self.tasks.iter().filter(|t| is_due(t)).cloned().collect();
        self.tasks.iter_mut().filter(|t| is_due(t)).for_each(|t| t.last = Some(now));
        let (reminders, coming) = std::mem::take(&mut self.coming).into_iter().partition(|r| r.at <= now);
        self.coming = coming;
        self.plan_reviews(settings, now);
        let review = self.last_review.and_then(|last| settings.next_review(Some(last), now)).is_some_and(|at| at <= now);
        if review {
            self.last_review = Some(now);
        }
        // The clock goes back when the user flies west, and email must not wait for it to catch up.
        self.last_mail = self.last_mail.map(|last| last.min(now));
        let mail = !self.accounts.is_empty() && settings.next_mail(self.last_mail, now).is_some_and(|at| at <= now);
        if mail {
            self.last_mail = Some(now);
        }
        Due { reminders, tasks, review, mail }
    }
}
