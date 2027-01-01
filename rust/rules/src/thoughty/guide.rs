//! What Thoughty knows about ReOrgz. The model gets a short guide each time, and asks for more by topic.

use itertools::Itertools;
use orgzly::text::trim;

use super::mail::Email;
use super::tasks::ScheduledTask;
use super::tools::or_none;
use crate::alarms::{ALARM, NAG, NOTIFY, NotifyRule, NotifyStyle, ReminderSettings, SILENT, TAGS};
use crate::objects;

/// What the user set up on the phone. The org files hold only the names.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct Setup {
    pub codes: Vec<String>,
    pub items: Vec<String>,
    pub reminders: ReminderSettings,
    pub tasks: Vec<ScheduledTask>,
    /// The headers of the emails that the model knows.
    pub mail: Vec<Email>,
    /// The user's email accounts.
    pub accounts: Vec<String>,
    /// The user's time zone now, such as "Europe/Paris".
    pub zone: String,
}

impl Setup {
    pub fn saved(&self) -> String {
        format!("Saved codes: {}. Saved items: {}.", or_none(self.codes.join(", ")), or_none(self.items.join(", ")))
    }
}

/// Each way to remind the user, and the tag that asks for it.
pub const REMINDERS: [(&str, Option<&str>); 5] =
    [("alarm", Some(ALARM)), ("nag", Some(NAG)), ("notify", Some(NOTIFY)), ("silent", Some(SILENT)), ("usual", None)];
pub const SOUNDS: [&str; 6] = ["gentle_guitar", "kalimba", "classic_alarm", "alarm_clock", "air_horn", "rooster"];
pub const STOPS: &str = "button, code:<saved code>, item:<saved item>, object:<thing>, slider, numbers or reason";
const THINGS: &str = "toothbrush, cup, book, sink, refrigerator and laptop";

pub(super) fn reminder_names() -> String {
    REMINDERS.map(|r| r.0).join(", ")
}

fn usual(s: &ReminderSettings) -> &'static str {
    match s.style {
        NotifyStyle::Silent => "a silent notification",
        NotifyStyle::Standard => "one notification",
        NotifyStyle::Persistent => "a notification that stays until the user acts",
        NotifyStyle::Nag => "a notification that repeats until the user acts",
        NotifyStyle::Alarm => "an alarm",
    }
}

pub fn brief(setup: &Setup) -> String {
    let s = &setup.reminders;
    let (usual, nine, nag, saved) = (usual(s), s.all_day_time, s.nag_minutes, setup.saved());
    let things = objects::IDS.len();
    let tasks = or_none(setup.tasks.iter().map(ScheduledTask::line).join(", "));
    format!(
        "What ReOrgz can do:
- An entry is a note. With a state such as TODO, it is a task. 'scheduled' is the day to start, and 'deadline' is the day it is due.
- Every task with a date reminds the user. The usual way is {usual}. A date with no time reminds at {nine}.
- The 'reminder' field changes that for one entry, and saves it as a tag:
  alarm (:{ALARM}:) rings over the lock screen until the user stops it. Use it for \"wake me\" and \"set an alarm\".
  nag (:{NAG}:) sends a notification every {nag} minutes until the user acts. Use it for \"keep bugging me\".
  notify (:{NOTIFY}:) sends one notification. silent (:{SILENT}:) sends one with no sound. usual removes the special reminder.
- An alarm can make the user prove that they are up: 'alarm_stop' asks for a saved code (code:Name), a photo of a saved item (item:Name) or of a common thing (object:toothbrush), a slider, a number puzzle or a written reason. {saved}
  The camera knows {things} common things without any setup, such as {THINGS}. If the user names another thing, a kind of thing or a place, or asks what is possible, call find_alarm_stop first. It searches all of them.
- Alarms also have an early time, weekdays, a sound and a snooze time. See the fields of create_entry.
- For a time counted from now, such as \"in 5 minutes\" or \"a timer for an hour\", write the length in the date field: 'in 5 min' or 'in 1h 30min'. ReOrgz counts from the user's message and sets the clock time. Never work out that time yourself.
- A repeat goes in the date: ' ++1w' for each week. 'repeat_until' ends it. For weekdays only, use ' ++1d' with remind_days 'mon tue wed thu fri'.
- send_reminder sends one message without a note. When it's due, it opens its own chat, so the user can answer. For anything the user must do or wake up for, use an entry with a reminder.
- schedule_task makes you do something at set times, such as a plan for the day each morning. Each run opens a new chat and sends a notification. Scheduled tasks now: {tasks}.
- Each notebook has an archive for finished notes. You can read it. When the user asks about the past, or something isn't in the notebooks, look in the archives too: use search with archives set to true, or read_notebook with a name such as home.org_archive. The user can undo every change.
- For details, call app_help. Call it before you tell the user that ReOrgz can't do something."
    )
}

pub const TOPICS: [&str; 9] = ["alarms", "reminders", "dates", "tags", "archive", "links", "search", "scheduled tasks", "app"];

/// More about one topic, or `None` if there is no such topic.
pub fn help(topic: &str, setup: &Setup) -> Option<String> {
    let s = &setup.reminders;
    let text = match trim(topic).to_lowercase().as_str() {
        "alarms" => {
            let saved = setup.saved();
            let snooze = s.snooze_minutes;
            let sound = &s.sound;
            let sounds = SOUNDS.join(", ");
            let things = objects::IDS.len();
            format!(
                "Set 'reminder' to alarm. The entry needs a date. It rings at the deadline, or else at the scheduled time, or else at the first date in the text. 'alarm_at' chooses another.
remind_before: how early, such as '1h', or '1d 1h' for two alarms.
remind_days: only these weekdays.
alarm_stop: button is the usual way. code:<name> scans a saved barcode or QR code. item:<name>, <name> takes a photo of saved items. object:<thing> takes a photo of a common thing. slider matches a number many times. numbers taps 1 to 25 in order. reason writes a long text. If the user can't scan, the app offers the last three.
Things for object: include {THINGS}. find_alarm_stop searches all {things} of them, and the saved codes and items.
{saved} The user adds more in Settings > Ways to stop alarms. You can't add them.
alarm_sound: {sounds}. The usual one is {sound}.
alarm_snooze: minutes, or 0 for no snooze. The usual time is {snooze}.
alarm_lock: how long before a ring the user can no longer get out of it, such as '3h' for a wake-up alarm. Most alarms need none.
alarm_skip: 'next' skips one ring, and a repeating alarm rings again on its later dates. You can't skip a ring that is locked.
Only the entry's own tag rings, not a tag on its parent. An alarm for a finished task doesn't ring.
The Alarms screen, in the bar at the bottom, lists the alarms from every notebook. The user can turn one off there and keep its settings (ALARM_OFF). They can also skip the next ring there, and undo that. To turn an alarm on again, set 'reminder' to alarm."
            )
        }
        "reminders" => {
            let rule = |r: &NotifyRule| {
                let place = if r.tag.is_empty() { format!("notebook {}", r.notebook) } else { format!("tag {}", r.tag) };
                format!("{place} uses {}", r.style)
            };
            let (usual, rules) = (usual(s), or_none(s.rules.iter().map(rule).join("; ")));
            format!(
                "The usual reminder is {usual}. The user can set rules for a tag or a notebook in Settings > Reminders and alarms. The tags nag, notify and silent also work on a parent, for every entry under it.
Rules now: {rules}."
            )
        }
        "dates" => "Dates look like '2026-12-24' or '2026-12-24 10:00' or '2026-12-24 10:00-11:00'. Add a repeat at the end:
' ++1w' goes to the next date that is still ahead. ' +1w' goes one step on from the old date. ' .+1w' counts from the day the user finishes. Units are h, d, w, m and y.
'in 20 min', 'in 2h' or 'in 3 days' counts from the user's message. 'in 5 min ++1d' also repeats.
'repeat_until' holds the last date. After it, the task is done. When the user finishes a repeating task, it stays open and moves to its next date.
An event is a date in the text, such as <2026-12-24 Thu 12:30>. It shows in the agenda without a state."
            .to_owned(),
        "tags" => {
            let tags = TAGS.join(", ");
            format!(
                "The user can make any tag. Entries get the tags of their parents. These tags do something: {tags}. Set those with 'reminder'.
Tag names hold letters, numbers and _."
            )
        }
        "archive" => "archive_entry moves an entry and everything under it to a file next to the notebook, such as home.org_archive. It leaves the agenda and the app's search, and its alarms stop. You can still read it and search it. The user can restore it. \"Archive all done tasks\" at the top of a notebook does this for every finished task at once."
            .to_owned(),
        "links" => "Write a link in the body as [[address][words]]. [[*Title]] goes to an entry in the same notebook, and [[file:work.org::*Title][words]] to one in another. *bold*, /italic/, =code=, lists with '- ', and checkboxes with '- [ ]' also work."
            .to_owned(),
        "search" => "Words find entries with those words. b.home is a notebook, t.work a tag, i.todo a state, it.todo open tasks, it.done finished tasks. s.today and d.7d find start and due dates up to that day. p.a is a priority, o.d sorts by due date. A dot in front, as in .it.done, means the opposite. 'or' takes either side. This is the search that the user has too. Only you can use grep for an exact text, links_to for what links to an entry, and note_history for older versions of it. They only read."
            .to_owned(),
        "scheduled tasks" => {
            let tasks = or_none(setup.tasks.iter().map(|t| format!("{}: {}", t.line(), t.prompt)).join("; "));
            format!(
                "schedule_task runs a prompt at set times, each time in a new chat. 'at' is the first time, with a repeat if it should run again: '2026-12-25 07:00 ++1d' for every day, ' ++1w' for every week, ' ++3h' for every three hours. 'days' keeps only some weekdays. The prompt must make sense on its own, because the new chat knows nothing about this one. In that chat you can read notes, suggest changes and write to the user. To change a task, call schedule_task with the same name. To remove one, call remove_task. The user sees them all under Thoughty > menu > Scheduled tasks, and can run, change or turn off each one.
Scheduled tasks now: {tasks}"
            )
        }
        "app" => "Agenda shows tasks to come, late tasks, and each day. Calendar shows a month, a week or a day. Both hide finished tasks unless the user ticks \"Show done\". In a notebook, a swipe right deletes a note and a swipe left archives it. Notebooks lists the files, with colors and icons that the user picks. A calendar link, such as an .ics address, becomes a notebook of its own: the user adds it under Settings, Calendars. The Thoughty screen keeps past chats. \"Ask Thoughty\" in the menu of a note or of a card tells you what the next message is about. If the user's server has email accounts, it sorts new email, suggests tasks and follow-ups, and saves drafts in the mailbox. The notebook Thoughty's Brain holds what you know about people and the user's life. What is under the heading Always in mind, or has the tag 'always', is part of every chat. You look up the rest only when you need it. The user can read and change it like any other. ReOrgz syncs with Syncthing, WebDAV or Git, and has home screen widgets. The user changes settings, you can't."
            .to_owned(),
        _ => return None,
    };
    Some(text)
}
