//! What the app on the phone can call, together with every type and method that has a `phone`
//! mark. UniFFI turns this into Kotlin code, in the package `com.collintfr.reorgz.core`.
//! `uniffi.toml` gives some names their Kotlin form.

use std::collections::{BTreeMap, BTreeSet, HashMap};
use std::sync::Mutex;

use orgzly::query::Target;
use orgzly::{Date, DateTime, Document, Entry, Query, Timestamp};

use crate::agenda::{self, AgendaDay, AgendaPage, Scope};
use crate::alarms::{self, AlarmLine, ReminderSettings, Ring, StopMethod};
use crate::colors::{self, Shade};
use crate::links::{self, LinkTarget};
use crate::notebook::{self, EntryRef, Notebook};
use crate::recognition::confirmation::{self, COCO};
use crate::recognition::label_text::{self, Rules, Verdict};
use crate::recognition::written_reason;
use crate::ringing::{AlarmEffect, AlarmEvent, AlarmState, WaysOut};
use crate::sync::{self, FileAction, Health, Shared};
use crate::thoughty::prose::{self, Block};
use crate::thoughty::wire::{self, Collector};
use crate::thoughty::{
    self, Change, Chat, ChatEffect, ChatEvent, Effect, Message, Preview, Reply, ScheduledTask, SentReminder, Settings, Setup, TaskChange, Thoughty, Turn,
};
use crate::updates::{self, Update};
use crate::{objects, recent};

type Weekdays = BTreeSet<usize>;
type Documents = BTreeMap<String, Document>;

uniffi::custom_type!(usize, i32, { remote, try_lift: |n| Ok(n.try_into()?), lower: |n| i32::try_from(n).unwrap_or(i32::MAX) });
uniffi::custom_type!(char, String, { remote, try_lift: |c| c.chars().next().ok_or_else(|| uniffi::deps::anyhow::anyhow!("no letter")), lower: |c| c.to_string() });
uniffi::custom_type!(Weekdays, Vec<i32>, { remote, try_lift: |days| Ok(days.into_iter().map(usize::try_from).collect::<Result<_, _>>()?), lower: |days| days.into_iter().map(|d| d as i32).collect() });
uniffi::custom_type!(Documents, HashMap<String, Document>, { remote, try_lift: |all| Ok(all.into_iter().collect()), lower: |all| all.into_iter().collect() });

/// The tags and settings in org files that mean something to the app.
#[derive(uniffi::Record)]
pub struct OrgNames {
    pub alarm: String,
    pub notify: String,
    pub nag: String,
    pub silent: String,
    /// The four tags above.
    pub tags: Vec<String>,
    pub alarm_at: String,
    pub alarm_lead: String,
    pub alarm_dismiss: String,
    pub alarm_sound: String,
    pub alarm_snooze: String,
    pub alarm_days: String,
    pub alarm_off: String,
    pub color: String,
    pub icon: String,
    pub archive_ending: String,
}

#[uniffi::export]
pub fn org_names() -> OrgNames {
    let own = str::to_owned;
    OrgNames {
        alarm: own(alarms::ALARM),
        notify: own(alarms::NOTIFY),
        nag: own(alarms::NAG),
        silent: own(alarms::SILENT),
        tags: alarms::TAGS.map(own).to_vec(),
        alarm_at: own(alarms::ALARM_AT),
        alarm_lead: own(alarms::ALARM_LEAD),
        alarm_dismiss: own(alarms::ALARM_DISMISS),
        alarm_sound: own(alarms::ALARM_SOUND),
        alarm_snooze: own(alarms::ALARM_SNOOZE),
        alarm_days: own(alarms::ALARM_DAYS),
        alarm_off: own(alarms::ALARM_OFF),
        color: own(notebook::COLOR),
        icon: own(notebook::ICON),
        archive_ending: own(notebook::ARCHIVE_ENDING),
    }
}

// Notebooks

#[uniffi::export]
impl Notebook {
    /// The reference of every entry. One call is much faster than one for each entry.
    pub fn refs(&self) -> Vec<EntryRef> {
        (0..self.doc.entries().len()).map(|i| self.entry_ref(i)).collect()
    }
}

/// A place in the list of notebooks.
#[derive(uniffi::Record)]
pub struct Place {
    pub notebook: Notebook,
    pub index: usize,
    pub entry: Entry,
}

#[uniffi::export]
pub fn find_entry(notebooks: &[Notebook], wanted: &EntryRef) -> Option<Place> {
    notebook::find(notebooks, wanted).map(|f| Place { notebook: f.notebook.clone(), index: f.index, entry: f.entry().clone() })
}

#[uniffi::export]
pub fn find_handle(notebooks: &[Notebook], handle: &str) -> Option<EntryRef> {
    notebook::find_handle(notebooks, handle).map(|f| f.notebook.entry_ref(f.index))
}

#[uniffi::export]
pub fn is_notebook(name: &str) -> bool {
    notebook::is_notebook(name)
}

/// The notes that are new or different after another app or Thoughty changed a notebook.
#[uniffi::export]
pub fn fresh_notes(old: &Notebook, new: &Notebook) -> Vec<EntryRef> {
    notebook::fresh(old, new)
}

#[uniffi::export]
pub fn resolve_link(link: &str, from: &str, notebooks: &[Notebook]) -> Option<LinkTarget> {
    links::resolve(link, from, notebooks)
}

/// A note that a search found.
#[derive(uniffi::Record)]
pub struct Hit {
    pub notebook: Notebook,
    pub entry_ref: EntryRef,
    pub entry: Entry,
}

/// Searches every notebook. It looks in archives only if the search names a notebook.
#[uniffi::export]
pub fn search_notes(notebooks: &[Notebook], text: &str, today: Date) -> Vec<Hit> {
    let query = Query::parse(text);
    let looks_in = |n: &&Notebook| !n.is_archive() || text.contains("b.");
    let targets = |n: &'_ Notebook| (0..n.doc.entries().len()).collect::<Vec<_>>();
    let all = notebooks.iter().filter(looks_in).flat_map(|n| targets(n).into_iter().map(move |index| (n, index)));
    let target = |n: &'_ Notebook, index: usize| -> bool { query.matches(&Target { doc: &n.doc, index, notebook: &n.name, today }) };
    let mut found: Vec<(&Notebook, usize)> = all.filter(|(n, i)| target(n, *i)).collect();
    found.sort_by(|a, b| {
        let [a, b] = [a, b].map(|(n, index)| Target { doc: &n.doc, index: *index, notebook: &n.name, today });
        query.compare(&a, &b)
    });
    found.into_iter().map(|(n, i)| Hit { notebook: n.clone(), entry_ref: n.entry_ref(i), entry: n.doc.entries()[i].clone() }).collect()
}

// Tags

#[uniffi::export]
pub fn use_tag(recent: &[String], tag: &str) -> Vec<String> {
    recent::use_word(recent, tag)
}

/// The tags that match `typed`: recent ones first, then the most common.
#[uniffi::export(default(typed = ""))]
pub fn rank_tags(notebooks: &[Notebook], recent: &[String], typed: &str) -> Vec<String> {
    recent::rank(recent, &recent::count_tags(notebooks), typed)
}

// The agenda

#[uniffi::export(default(query = None, show_done = false))]
pub fn agenda_page(notebooks: &[Notebook], days: usize, today: Date, coming_days: usize, query: Option<String>, show_done: bool) -> AgendaPage {
    agenda::page(notebooks, days, today, coming_days, query.as_deref().map(Query::parse).as_ref(), show_done)
}

/// Each date on its own day, for the calendar.
#[uniffi::export]
pub fn calendar_days(notebooks: &[Notebook], from: Date, days: usize, today: Date, show_done: bool) -> Vec<AgendaDay> {
    agenda::build(notebooks, &Scope { every_date: true, show_done, ..Scope::new(from, days, today) })
}

/// Everything for today, for the summary in the morning.
#[uniffi::export]
pub fn today_items(notebooks: &[Notebook], today: Date) -> Vec<agenda::AgendaItem> {
    agenda::build(notebooks, &Scope::new(today, 1, today)).into_iter().flat_map(|d| d.items).collect()
}

/// The next five dates if you finish each one on its day.
#[uniffi::export]
pub fn next_dates(stamp: &Timestamp, until: Option<Date>) -> Vec<Timestamp> {
    agenda::preview(stamp, until, 5)
}

/// How many days before a due date it shows, if the date itself doesn't say.
#[uniffi::export]
pub fn warning_days() -> usize {
    agenda::WARNING_DAYS as usize
}

// Alarms

#[uniffi::export]
pub fn default_reminders() -> ReminderSettings {
    ReminderSettings::default()
}

#[uniffi::export]
pub fn default_ways_out() -> WaysOut {
    WaysOut::default()
}

/// Reads the text of a stop method. No text means the button. Returns null if the text isn't valid.
#[uniffi::export]
pub fn stop_method(text: Option<String>) -> Option<StopMethod> {
    StopMethod::parse(text.as_deref())
}

/// Reads "10", "2h" or "1d 1h". Returns minutes.
#[uniffi::export]
pub fn parse_lead(text: Option<String>) -> Vec<i32> {
    text.as_deref().map(alarms::parse_lead).unwrap_or_default()
}

#[uniffi::export]
pub fn format_lead(minutes: &[i32]) -> String {
    alarms::format_lead(minutes)
}

#[uniffi::export]
pub fn parse_days(text: Option<String>) -> Weekdays {
    text.as_deref().map(alarms::parse_days).unwrap_or_default()
}

#[uniffi::export]
pub fn format_days(days: Weekdays) -> Option<String> {
    alarms::format_days(&days)
}

/// True if the note has a date, and its alarm needs nothing more than a button to stop.
#[uniffi::export]
pub fn is_plain_alarm(entry: Entry) -> bool {
    alarms::is_plain(&entry)
}

#[uniffi::export]
pub fn is_alarm_off(entry: Entry) -> bool {
    alarms::is_off(&entry)
}

#[uniffi::export]
pub fn alarm_list(notebooks: &[Notebook], now: DateTime, settings: &ReminderSettings) -> Vec<AlarmLine> {
    alarms::list(notebooks, now, settings)
}

/// The next rings of every note after a given time.
#[uniffi::export]
pub fn alarm_plan(notebooks: &[Notebook], after: DateTime, settings: &ReminderSettings) -> Vec<Ring> {
    alarms::build(notebooks, after, settings, 3)
}

#[uniffi::export]
pub fn new_alarm_state(handled: DateTime) -> AlarmState {
    AlarmState::new(handled)
}

#[derive(uniffi::Record)]
pub struct AlarmStep {
    pub state: AlarmState,
    pub effects: Vec<AlarmEffect>,
}

#[uniffi::export]
pub fn step_alarms(state: AlarmState, event: AlarmEvent, now: DateTime, nag_minutes: i32, ways: &WaysOut) -> AlarmStep {
    let (state, effects) = state.step(event, now, nag_minutes, ways);
    AlarmStep { state, effects }
}

/// The next times to wake the phone.
#[derive(uniffi::Record)]
pub struct Wakes {
    pub alarm: Option<DateTime>,
    pub notice: Option<DateTime>,
}

#[uniffi::export]
pub fn next_wakes(state: &AlarmState) -> Wakes {
    let (alarm, notice) = state.next_wake();
    Wakes { alarm, notice }
}

// Ways to stop an alarm

/// The common things that the camera knows.
#[uniffi::export]
pub fn camera_things() -> Vec<String> {
    objects::IDS.map(str::to_owned).to_vec()
}

#[uniffi::export]
pub fn find_things(text: &str) -> Vec<String> {
    objects::search(text).into_iter().map(str::to_owned).collect()
}

/// Confirms a thing once enough camera frames show it.
#[derive(uniffi::Object)]
pub struct Confirmation(Mutex<confirmation::Confirmation>);

#[uniffi::export]
impl Confirmation {
    #[uniffi::constructor]
    pub fn of_thing() -> Confirmation {
        Confirmation(Mutex::new(confirmation::Confirmation::new(COCO)))
    }

    #[uniffi::constructor]
    pub fn of_label() -> Confirmation {
        Confirmation(Mutex::new(confirmation::Confirmation::new(confirmation::LABEL_TEXT)))
    }

    /// Takes one frame. Returns true once, when the thing is confirmed.
    pub fn observe(&self, confidence: Option<f32>, at: i64) -> bool {
        self.lock().observe(confidence, at)
    }

    /// From 0 to 1.
    pub fn progress(&self) -> f32 {
        self.lock().progress()
    }
}

impl Confirmation {
    fn lock(&self) -> std::sync::MutexGuard<'_, confirmation::Confirmation> {
        self.0.lock().unwrap_or_else(|e| e.into_inner())
    }
}

/// How sure the camera must be of a thing.
#[uniffi::export]
pub fn least_confidence() -> f32 {
    COCO.min_confidence
}

/// The words on a label that can tell it apart.
#[uniffi::export]
pub fn label_words(lines: &[String]) -> Vec<String> {
    label_text::tokens(lines)
}

/// Picks the words that an item keeps, from several pictures of it. Returns null if they are too few to know the item again.
#[uniffi::export]
pub fn item_words(pictures: &[Vec<String>]) -> Option<Vec<String>> {
    let rules = Rules::default();
    Some(label_text::select_keywords(pictures, &rules)).filter(|words| label_text::is_usable(words, &rules))
}

#[uniffi::export]
pub fn check_label(words: &[String], seen: &[String]) -> Verdict {
    label_text::verify(words, seen, &Rules::default())
}

#[uniffi::export]
pub fn label_matches(word: &str, seen: &[String]) -> bool {
    label_text::matches(word, seen)
}

#[derive(uniffi::Record)]
pub struct ReasonCheck {
    pub words: usize,
    pub most_words: usize,
    pub is_valid: bool,
}

/// Checks the reason that the user writes to stop an alarm.
#[uniffi::export]
pub fn check_reason(text: &str, is_english: bool, least_words: usize) -> ReasonCheck {
    let is_valid = written_reason::check(text, is_english, least_words).is_empty();
    ReasonCheck { words: written_reason::words(text).len(), most_words: least_words + written_reason::EXTRA_WORDS, is_valid }
}

// Sync and updates

#[uniffi::export]
pub fn new_health() -> Health {
    Health::default()
}

/// Decides what to do with one file. Null means that the file isn't there.
#[uniffi::export]
pub fn file_action(shared: Option<Shared>, here: Option<String>, there: Option<String>) -> FileAction {
    sync::decide(shared.as_ref(), here.as_deref(), there.as_deref())
}

/// True if a sync would delete so much that it may be a mistake.
#[uniffi::export]
pub fn looks_like_mistake(actions: &[FileAction]) -> bool {
    sync::looks_like_mistake(actions)
}

/// The notebook that a conflict file from Syncthing belongs to.
#[uniffi::export]
pub fn conflict_of(name: &str) -> Option<String> {
    sync::conflict_of(name)
}

/// The app can't read something. The text says why, for a developer.
#[derive(Debug, uniffi::Error)]
#[uniffi(flat_error)]
pub enum Unreadable {
    Json(serde_json::Error),
}

impl std::fmt::Display for Unreadable {
    fn fmt(&self, f: &mut std::fmt::Formatter) -> std::fmt::Result {
        let Unreadable::Json(e) = self;
        e.fmt(f)
    }
}

impl From<serde_json::Error> for Unreadable {
    fn from(e: serde_json::Error) -> Unreadable {
        Unreadable::Json(e)
    }
}

/// Reads GitHub's answer. Returns null if there is no newer version.
#[uniffi::export]
pub fn find_update(answer: &str, current: &str) -> Result<Option<Update>, Unreadable> {
    Ok(updates::find(answer, current)?)
}

#[uniffi::export]
pub fn is_newer(new: &str, current: &str) -> bool {
    updates::is_newer(new, current)
}

// Colors

/// The app's own colors.
#[derive(uniffi::Record)]
pub struct Shades {
    pub todo: Shade,
    pub other_state: Shade,
    pub done: Shade,
    pub late: Shade,
    pub fresh: Shade,
    pub late_back: Shade,
    pub late_row: Shade,
    pub selected: Shade,
    pub alongside: Shade,
    pub delete: i32,
    pub on_delete: i32,
    pub archive: i32,
    pub on_archive: i32,
    pub notebooks: Vec<NotebookShade>,
}

#[derive(Clone, uniffi::Record)]
pub struct NotebookShade {
    pub id: String,
    pub shade: Shade,
}

#[uniffi::export]
pub fn shades() -> Shades {
    Shades {
        todo: colors::TODO,
        other_state: colors::OTHER_STATE,
        done: colors::DONE,
        late: colors::LATE,
        fresh: colors::FRESH,
        late_back: colors::LATE_BACK,
        late_row: colors::LATE_ROW,
        selected: colors::SELECTED,
        alongside: colors::ALONGSIDE,
        delete: colors::DELETE,
        on_delete: colors::ON_DELETE,
        archive: colors::ARCHIVE,
        on_archive: colors::ON_ARCHIVE,
        notebooks: colors::NOTEBOOKS.map(|(id, shade)| NotebookShade { id: id.to_owned(), shade }).to_vec(),
    }
}

/// Thoughty's color, away from the main color of the phone.
#[uniffi::export]
pub fn thoughty_shade(phone: i32) -> Shade {
    colors::thoughty_beside(phone)
}

// Thoughty

#[uniffi::export]
pub fn default_thoughty() -> Settings {
    Settings::default()
}

#[uniffi::export]
pub fn new_chat() -> Chat {
    Chat::default()
}

/// The first thing that the user said, or the reminder that started the chat.
#[uniffi::export]
pub fn chat_title(chat: &Chat) -> String {
    chat.title().to_owned()
}

#[derive(uniffi::Record)]
pub struct ChatStep {
    pub chat: Chat,
    pub effects: Vec<ChatEffect>,
}

#[uniffi::export]
pub fn step_chat(chat: &Chat, event: ChatEvent, notebooks: &[Notebook], settings: &Settings, now: DateTime, setup: &Setup) -> ChatStep {
    let (chat, effects) = Thoughty { notebooks, settings, now, setup }.step(chat, event);
    ChatStep { chat, effects }
}

/// When the next review comes. Returns null if reviews are off.
#[uniffi::export]
pub fn next_review(settings: &Settings, last: Option<DateTime>, now: DateTime) -> Option<DateTime> {
    settings.next_review(last, now)
}

/// The message that starts a review.
#[uniffi::export]
pub fn review_message(notebooks: &[Notebook], settings: &Settings, now: DateTime, setup: &Setup) -> ChatEvent {
    Thoughty { notebooks, settings, now, setup }.review()
}

#[uniffi::export]
pub fn review_chat(open: &Chat, now: DateTime) -> Chat {
    thoughty::review_chat(open, now)
}

#[uniffi::export]
pub fn reminder_chat(reminder: &SentReminder) -> Chat {
    thoughty::reminder_chat(reminder)
}

#[uniffi::export]
pub fn task_chat(task: &ScheduledTask, open: &Chat, now: DateTime) -> Chat {
    thoughty::task_chat(task, open, now)
}

/// The message that runs a scheduled task.
#[uniffi::export]
pub fn task_message(task: &ScheduledTask) -> ChatEvent {
    task.run()
}

/// One line for the notification about a chat that ran on its own.
#[uniffi::export]
pub fn last_words(chat: &Chat) -> String {
    thoughty::last_words(chat).to_owned()
}

/// Puts an approved change into the list. Tasks with the same id are the same task.
#[uniffi::export]
pub fn tasks_with(tasks: Vec<ScheduledTask>, change: TaskChange) -> Vec<ScheduledTask> {
    thoughty::with(tasks, change)
}

#[uniffi::export]
pub fn chat_turns(chat: &Chat) -> Vec<Turn> {
    thoughty::turns(chat)
}

#[uniffi::export]
pub fn preview_of(change: &Change) -> Option<Preview> {
    Preview::of(change)
}

/// What a change does on the phone, such as a new alarm. Null means that it does nothing there.
#[uniffi::export]
pub fn effect_of(change: &Change, notebooks: &[Notebook], reminders: &ReminderSettings, now: DateTime) -> Option<Effect> {
    Effect::of(change, notebooks, reminders, now)
}

#[uniffi::export]
pub fn prose_blocks(text: &str) -> Vec<Block> {
    prose::blocks(text)
}

/// The text for a request to the model.
#[uniffi::export]
pub fn model_request(model: &str, system: &str, messages: &[Message], native_tools: bool, stream: bool, count: bool) -> String {
    wire::request(model, system, messages, native_tools, stream, count)
}

/// The part of an unfinished reply that the user can see.
#[uniffi::export]
pub fn visible_text(text: &str) -> String {
    wire::visible(text)
}

/// The error that a service put in its answer.
#[uniffi::export]
pub fn error_in(answer: &str) -> Option<String> {
    wire::error_in(&serde_json::from_str(answer).ok()?)
}

/// Puts a reply together while its parts arrive.
#[derive(Default, uniffi::Object)]
pub struct ReplyReader(Mutex<Collector>);

#[uniffi::export]
impl ReplyReader {
    #[uniffi::constructor]
    pub fn new() -> ReplyReader {
        ReplyReader::default()
    }

    /// Takes one line. Returns the new text in it.
    pub fn line(&self, line: &str) -> String {
        self.lock().line(line)
    }

    pub fn error(&self) -> Option<String> {
        self.lock().error.clone()
    }

    pub fn reply(&self, first_id: usize) -> Reply {
        self.lock().reply(first_id)
    }
}

impl ReplyReader {
    fn lock(&self) -> std::sync::MutexGuard<'_, Collector> {
        self.0.lock().unwrap_or_else(|e| e.into_inner())
    }
}

/// Makes a function that writes a type as JSON and one that reads it, for the files on the phone.
macro_rules! saved {
    ($($type:ident $write:ident $read:ident)*) => {$(
        #[uniffi::export]
        pub fn $write(value: &$type) -> Result<String, Unreadable> {
            Ok(serde_json::to_string(value)?)
        }

        #[uniffi::export]
        pub fn $read(json: &str) -> Result<$type, Unreadable> {
            Ok(serde_json::from_str(json)?)
        }
    )*};
}

saved! {
    AlarmState write_alarm_state read_alarm_state
    Chat write_chat read_chat
    EntryRef write_entry_ref read_entry_ref
    Health write_health read_health
    ReminderSettings write_reminders read_reminders
    ScheduledTask write_task read_task
    SentReminder write_sent_reminder read_sent_reminder
    Settings write_thoughty read_thoughty
    Shared write_shared read_shared
    Update write_update read_update
    WaysOut write_ways_out read_ways_out
}
