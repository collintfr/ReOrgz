//! What a change does on the phone, beyond the text in the file.

use std::collections::BTreeSet;

use orgzly::{Date, DateTime, Repeater};

use super::change::{Change, ChangeKind};
use crate::alarms::{self, ALARM, ALARM_DAYS, ALARM_LEAD, NotifyStyle, ReminderSettings, StopMethod};
use crate::notebook::{Found, Notebook, find};

/// How the phone reminds the user of one note. It comes from the alarm plan, so it is what really happens.
#[derive(Clone, Debug, PartialEq, Eq)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct Reminding {
    pub style: NotifyStyle,
    pub at: Option<DateTime>,
    pub due: Option<DateTime>,
    pub leads: Vec<i32>,
    pub repeat: Option<Repeater>,
    pub until: Option<Date>,
    pub days: BTreeSet<usize>,
    pub stop: StopMethod,
    pub sound: String,
    pub snooze: i32,
}

/// The reminder before and after a change. `None` means there is no reminder.
#[derive(Clone, Debug, PartialEq, Eq)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct Effect {
    pub old: Option<Reminding>,
    pub new: Option<Reminding>,
}

#[cfg_attr(feature = "phone", uniffi::export)]
impl Effect {
    pub fn is_alarm(&self) -> bool {
        self.new.as_ref().or(self.old.as_ref()).is_some_and(|r| r.style == NotifyStyle::Alarm)
    }
}

impl Effect {
    pub fn of(change: &Change, notebooks: &[Notebook], reminders: &ReminderSettings, now: DateTime) -> Option<Effect> {
        let target = change.target.as_ref().and_then(|t| find(notebooks, t));
        let old = target.and_then(|f| reminding(f, reminders, now));
        let done = change.apply(notebooks, now).ok()?;
        let place = match change.kind {
            ChangeKind::CreateNotebook | ChangeKind::Archive | ChangeKind::Delete => None,
            ChangeKind::Create => Some((change.notebook.clone(), done.shift.at)),
            ChangeKind::Update | ChangeKind::Move => target.and_then(|f| done.shift.place(&f.notebook.name, f.index, done.added)),
        };
        let new = place.and_then(|(name, index)| {
            let doc = done.documents.get(&name)?.clone();
            (index < doc.entries().len()).then_some(())?;
            reminding(Found { notebook: &Notebook { name, doc }, index }, reminders, now)
        });
        (old != new).then_some(Effect { old, new })
    }
}

fn reminding(f: Found, s: &ReminderSettings, now: DateTime) -> Option<Reminding> {
    let (e, entry_ref) = (f.entry(), f.entry_ref());
    let first = alarms::build(std::slice::from_ref(f.notebook), now, s, 1).into_iter().find(|r| r.entry_ref == entry_ref);
    // An alarm that never rings is worth a warning. Other notes just have no reminder.
    if first.is_none() && (e.is_done() || !e.has_tag(ALARM)) {
        return None;
    }
    let (style, stop, sound, snooze) = match &first {
        Some(r) => (r.style, r.stop.clone(), r.sound.clone(), r.snooze_minutes),
        None => (NotifyStyle::Alarm, StopMethod::Button, s.sound.clone(), s.snooze_minutes),
    };
    Some(Reminding {
        style,
        at: first.as_ref().map(|r| r.at),
        due: first.as_ref().map(|r| r.due),
        leads: e.property(ALARM_LEAD).map(alarms::parse_lead).unwrap_or_default(),
        repeat: [e.deadline(), e.scheduled()].into_iter().flatten().find_map(|t| t.repeater),
        until: e.repeat_until(),
        days: e.property(ALARM_DAYS).map(alarms::parse_days).unwrap_or_default(),
        stop,
        sound,
        snooze,
    })
}
