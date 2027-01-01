//! What a card asks for, line by line. Each kind of action looks the same on every screen, and the user can
//! leave out most lines before they approve a card.

use std::sync::Arc;

use itertools::Itertools;
use orgzly::actions::REPEAT_UNTIL;
use orgzly::{Document, Entry, Heading, Keywords, Plan, Timestamp};
use serde::{Deserialize, Serialize};
use strum::{EnumIter, IntoEnumIterator};

use super::change::{Change, ChangeKind};
use super::preview::Preview;
use super::{ARCHIVE, Asks, MailChange, TRASH};
use crate::alarms::{ALARM, TAGS};
use crate::colors::{NOTEBOOKS, Shade};
use crate::contacts::CONTACTS;

/// What Thoughty can ask for. The words for it always stand next to the sign, so nobody needs the color.
#[derive(Clone, Copy, Debug, PartialEq, Eq, EnumIter)]
#[cfg_attr(feature = "phone", derive(uniffi::Enum))]
pub enum Action {
    NewNotebook,
    NewNote,
    /// The text of a note.
    ChangeNote,
    Title,
    Tags,
    Priority,
    Properties,
    Move,
    Task,
    FollowUp,
    Date,
    Repeat,
    Alarm,
    Reminder,
    Schedule,
    Draft,
    Read,
    Unread,
    Archive,
    Delete,
    Contact,
    Question,
}

/// How an action looks.
#[derive(Clone, Debug, PartialEq, Eq)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct Sign {
    pub action: Action,
    pub emoji: String,
    pub shade: Shade,
}

impl Action {
    pub fn sign(self) -> Sign {
        let (emoji, color) = match self {
            Action::NewNotebook => ("📓", "violet"),
            Action::NewNote => ("📝", "violet"),
            Action::ChangeNote => ("✏️", "blue"),
            Action::Title => ("🔤", "blue"),
            Action::Tags => ("🏷️", "blue"),
            Action::Priority => ("🚩", "red"),
            Action::Properties => ("🔧", "gray"),
            Action::Move => ("📁", "blue"),
            Action::Task => ("✅", "green"),
            Action::FollowUp => ("⏳", "orange"),
            Action::Date => ("📅", "orange"),
            Action::Repeat => ("🔁", "teal"),
            Action::Alarm => ("⏰", "orange"),
            Action::Reminder => ("🔔", "yellow"),
            Action::Schedule => ("🕑", "violet"),
            Action::Draft => ("🖊", "violet"),
            Action::Read => ("👁", "gray"),
            Action::Unread => ("✉️", "gray"),
            Action::Archive => ("📦", "yellow"),
            Action::Delete => ("🗑️", "red"),
            Action::Contact => ("👤", "teal"),
            Action::Question => ("❓", "yellow"),
        };
        let shade = NOTEBOOKS.iter().find(|n| n.0 == color).map_or(NOTEBOOKS[0].1, |n| n.1);
        Sign { action: self, emoji: emoji.to_owned(), shade }
    }

    pub fn signs() -> Vec<Sign> {
        Action::iter().map(Action::sign).collect()
    }
}

/// The part of a card that a line is about.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
#[cfg_attr(feature = "phone", derive(uniffi::Enum))]
pub enum CardPart {
    /// What the whole card does. The user approves or rejects it, but can't leave it out.
    Whole,
    Title,
    State,
    Start,
    Due,
    Repeat,
    Alarm,
    Priority,
    Tags,
    Properties,
    Text,
    /// The folder to move emails to.
    Folder,
    /// The mark for emails: read or unread.
    Mark,
    /// The draft that answers an email.
    Reply,
    /// The note that an email brings with it: something to do, or something to look at again.
    Task,
    FollowUp,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct Line {
    pub action: Action,
    pub part: CardPart,
}

fn to_folder(folder: &str) -> Action {
    match folder {
        TRASH => Action::Delete,
        ARCHIVE => Action::Archive,
        _ => Action::Move,
    }
}

fn mark(read: bool) -> Action {
    if read { Action::Read } else { Action::Unread }
}

pub fn lines(asks: &Asks) -> Vec<Line> {
    let whole = |action| vec![Line { action, part: CardPart::Whole }];
    match asks {
        Asks::Edit(change) => match change.kind {
            ChangeKind::CreateNotebook => whole(Action::NewNotebook),
            ChangeKind::Move => whole(Action::Move),
            ChangeKind::Archive => whole(Action::Archive),
            ChangeKind::Delete => whole(Action::Delete),
            ChangeKind::Create | ChangeKind::Update => of_note(change),
        },
        Asks::Task(_) => whole(Action::Schedule),
        Asks::Draft(_) => whole(Action::Draft),
        Asks::Question { .. } => whole(Action::Question),
        Asks::Mail(mail) => {
            let folder = mail.folder.as_ref().map(|f| Line { action: to_folder(f), part: CardPart::Folder });
            let mark = mail.read.map(|read| Line { action: mark(read), part: CardPart::Mark });
            folder.into_iter().chain(mark).collect()
        }
        Asks::Email(plan) => {
            let action = |part: CardPart| match part {
                CardPart::Folder => to_folder(plan.folder.as_deref().unwrap_or_default()),
                CardPart::Mark => mark(plan.read != Some(false)),
                CardPart::Reply => Action::Draft,
                CardPart::FollowUp => Action::FollowUp,
                _ => Action::Task,
            };
            plan.parts().into_iter().map(|part| Line { action: action(part), part }).collect()
        }
    }
}

/// The note that a change starts from. A new note starts with nothing but its title and state.
fn base(change: &Change, new: &Entry) -> Entry {
    let bare = || Entry::create(Heading::titled(new.title()), "").with_keywords(&Arc::new(new.keywords().clone())).with_state(new.state());
    if change.kind == ChangeKind::Create {
        return bare();
    }
    let old = Document::parse_with(&change.before, Arc::new(new.keywords().clone()));
    old.entries().first().cloned().unwrap_or_else(bare)
}

fn of_note(change: &Change) -> Vec<Line> {
    let doc = Document::parse(&change.after);
    let Some(new) = doc.entries().first() else { return vec![Line { action: Action::ChangeNote, part: CardPart::Whole }] };
    let old = base(change, new);
    let p = Preview::between(&old, new);
    let (a, b) = (&p.old, &p.new);
    let is_new = change.kind == ChangeKind::Create;
    let day = |t: &Option<Timestamp>| t.as_ref().map(|t| Timestamp { repeater: None, ..t.clone() });
    // Without its date, a repeat goes too, so the line about the date says enough.
    let turns = |a: &Option<Timestamp>, b: &Option<Timestamp>| b.as_ref().is_some_and(|b| a.as_ref().and_then(|a| a.repeater.as_ref()) != b.repeater.as_ref());
    let repeats = turns(&a.start, &b.start) || turns(&a.due, &b.due) || a.last_date != b.last_date;
    let (reminds, tags): (Vec<_>, Vec<_>) = p.tags.iter().filter(|t| t.side != orgzly::diff::Side::Same).partition(|t| is_reminding(&t.tag));
    let (alarms, properties): (Vec<_>, Vec<_>) = p.properties.iter().filter(|x| x.old != x.new).partition(|x| is_alarm(&x.name));
    let rings = [&old, new].iter().any(|e| e.has_tag(ALARM));
    let whole = if change.notebook == CONTACTS {
        Action::Contact
    } else if new.is_open() && new.state().is_some() {
        Action::Task
    } else {
        Action::NewNote
    };
    let found = [
        (is_new, whole, CardPart::Whole),
        (a.title != b.title, Action::Title, CardPart::Title),
        (a.state != b.state, Action::Task, CardPart::State),
        (day(&a.start) != day(&b.start), Action::Date, CardPart::Start),
        (day(&a.due) != day(&b.due), Action::Date, CardPart::Due),
        (repeats, Action::Repeat, CardPart::Repeat),
        (!reminds.is_empty() || !alarms.is_empty(), if rings { Action::Alarm } else { Action::Reminder }, CardPart::Alarm),
        (a.priority != b.priority, Action::Priority, CardPart::Priority),
        (!tags.is_empty(), Action::Tags, CardPart::Tags),
        (!properties.is_empty(), Action::Properties, CardPart::Properties),
        (p.changes_text(), Action::ChangeNote, CardPart::Text),
    ];
    let lines = found.into_iter().filter(|f| f.0).map(|(_, action, part)| Line { action, part }).collect_vec();
    // Only the spacing differs, or nothing does.
    if lines.is_empty() { vec![Line { action: if is_new { Action::NewNote } else { Action::ChangeNote }, part: CardPart::Whole }] } else { lines }
}

fn is_reminding(tag: &str) -> bool {
    TAGS.contains(&tag)
}

fn is_alarm(property: &str) -> bool {
    property.to_uppercase().starts_with("ALARM_")
}

/// The change without the parts that the user left out.
pub fn left_out(change: &Change, parts: &[CardPart], keywords: Arc<Keywords>) -> Change {
    let doc = Document::parse_with(&change.after, keywords);
    let Some(new) = doc.entries().first().filter(|_| !parts.is_empty() && change.kind != ChangeKind::CreateNotebook) else { return change.clone() };
    let old = base(change, new);
    let next = parts.iter().fold(new.clone(), |e, part| without(e, &old, *part));
    Change { after: doc.replace(0, next).text(), ..change.clone() }
}

fn without(e: Entry, old: &Entry, part: CardPart) -> Entry {
    let tags = |reminds: &Entry, others: &Entry| {
        let kept = |t: &&String| if is_reminding(t) { reminds.has_tag(t) } else { others.has_tag(t) };
        e.tags().iter().chain(old.tags()).filter(kept).unique().cloned().collect()
    };
    let properties = |e: Entry, is_mine: &dyn Fn(&str) -> bool| {
        let names = e.properties().iter().chain(&old.properties()).map(|p| p.name.to_uppercase()).filter(|n| is_mine(n)).unique().collect_vec();
        names.iter().fold(e, |e, n| if e.property(n) == old.property(n) { e } else { e.with_property(n, old.property(n)) })
    };
    match part {
        CardPart::Whole | CardPart::Folder | CardPart::Mark | CardPart::Reply | CardPart::Task | CardPart::FollowUp => e,
        CardPart::Title => e.with_title(old.title()),
        CardPart::State => e.with_state(old.state()).with_plan(Plan::Closed, old.closed().as_ref()),
        CardPart::Start => e.with_plan(Plan::Scheduled, old.scheduled().as_ref()),
        CardPart::Due => e.with_plan(Plan::Deadline, old.deadline().as_ref()),
        CardPart::Repeat => {
            let dated = [Plan::Scheduled, Plan::Deadline].into_iter().fold(e, |e, plan| match e.plan(plan) {
                Some(t) => e.with_plan(plan, Some(&Timestamp { repeater: old.plan(plan).and_then(|o| o.repeater), ..t })),
                None => e,
            });
            properties(dated, &|n| n == REPEAT_UNTIL)
        }
        CardPart::Alarm => {
            let quiet = e.with_tags(tags(old, &e));
            properties(quiet, &is_alarm)
        }
        CardPart::Priority => e.with_heading(Heading { priority: old.priority(), ..e.heading().clone() }),
        CardPart::Tags => e.with_tags(tags(&e, old)),
        CardPart::Properties => properties(e, &|n| !is_alarm(n) && n != REPEAT_UNTIL),
        CardPart::Text => e.with_text(&old.text()),
    }
}

/// The same for emails. `None` means that nothing is left to do.
pub fn mail_left_out(change: &MailChange, parts: &[CardPart]) -> Option<MailChange> {
    let folder = change.folder.clone().filter(|_| !parts.contains(&CardPart::Folder));
    let read = change.read.filter(|_| !parts.contains(&CardPart::Mark));
    (folder.is_some() || read.is_some()).then(|| MailChange { folder, read, ..change.clone() })
}
