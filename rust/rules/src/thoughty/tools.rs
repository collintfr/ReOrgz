//! The tools that Thoughty can call: what the model reads about each one, and what it does.

use std::collections::BTreeMap;
use std::fmt::Write;
use std::sync::LazyLock;

use itertools::Itertools;
use orgzly::document::stem;
use orgzly::editing::links;
use orgzly::entry::clean_tag;
use orgzly::text::{byte_at, eq_ignore_case, is_blank, one_line, pattern, shorten, trim, upper, utf16_len};
use orgzly::{Date, DateTime, Document, Entry, Heading, Plan, Query, Time, Timestamp};
use regex::RegexBuilder;
use serde_json::{Map, Value, json};

use super::agent::stamp;
use super::change::{Change, ChangeKind};
use super::guide::{self, REMINDERS, SOUNDS, STOPS, Setup, TOPICS, reminder_names};
use super::ids::{IdBook, bare, hash};
use super::mail::{Draft, Email, MailChange};
use super::tasks::{ScheduledTask, TaskChange};
use super::wire::{ToolCall, object, text};
use super::{when, zones};
use crate::agenda::{self, AgendaDay, Scope};
use crate::alarms::{
    self, ALARM, ALARM_AT, ALARM_DAYS, ALARM_DISMISS, ALARM_LEAD, ALARM_LOCK, ALARM_OFF, ALARM_SKIP, ALARM_SNOOZE, ALARM_SOUND, DAYS, NotifyStyle, StopMethod,
    TAGS,
};
use crate::links::{self, LinkTarget};
use crate::notebook::{self, ALWAYS, ARCHIVE_ENDING, BRAIN, EntryRef, Found, Notebook, brain_place, current, find};
use crate::objects;

const MAX_RESULT: usize = 12_000;
const MAX_RELATED: usize = 6;
/// The characters that grep shows of one line.
const MOST_LINE: usize = 200;
const WHEN: &str =
    "A date such as '2026-12-24' or '2026-12-24 10:00', or a time from now such as 'in 5 min' or 'in 2h'. Add a repeat with ' +1w', ' ++1m' or ' .+3d'. ";

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Param {
    pub name: &'static str,
    pub about: String,
    pub required: bool,
    /// The JSON type, such as "string".
    pub kind: &'static str,
}

fn param(name: &'static str, about: impl Into<String>) -> Param {
    Param { name, about: about.into(), required: false, kind: "string" }
}

impl Param {
    fn required(self) -> Param {
        Param { required: true, ..self }
    }

    fn of(self, kind: &'static str) -> Param {
        Param { kind, ..self }
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Tool {
    pub name: &'static str,
    pub about: &'static str,
    pub params: Vec<Param>,
}

fn tool(name: &'static str, about: &'static str, params: Vec<Param>) -> Tool {
    Tool { name, about, params }
}

impl Tool {
    pub fn schema(&self) -> Value {
        let mut properties = Map::new();
        for p in &self.params {
            let schema = match p.kind {
                "array" => json!({ "type": "array", "items": { "type": "string" }, "description": p.about }),
                kind => json!({ "type": kind, "description": p.about }),
            };
            properties.insert(p.name.to_owned(), schema);
        }
        let required: Vec<&str> = self.params.iter().filter(|p| p.required).map(|p| p.name).collect();
        json!({ "type": "object", "properties": properties, "required": required })
    }
}

fn fields() -> Vec<Param> {
    let (reminders, sounds) = (reminder_names(), SOUNDS.join(", "));
    vec![
        param("title", "The title."),
        param("state", "A task word such as TODO or DONE. Use an empty string for a plain note."),
        param("priority", "A, B or C. Use an empty string for none."),
        param("tags", "The user's own tags. This replaces the old ones. For alarms and reminders, use 'reminder' instead.").of("array"),
        param("scheduled", format!("The day to start. {WHEN}Use an empty string to remove it.")),
        param("deadline", format!("The day it is due. {WHEN}Use an empty string to remove it.")),
        param("repeat_until", "The last day a repeating task may fall on, such as '2027-06-30'. Use an empty string to remove it."),
        param("body", "The text under the title. This replaces the old text."),
        param("reminder", format!("How to remind the user: {reminders}. An alarm rings at the deadline, or else at the scheduled time.")),
        param("remind_before", "How early to remind, such as '10min', '1h' or '1d 1h'. Use '0' for on time."),
        param("remind_days", "The only weekdays to remind on, such as 'mon tue wed thu fri'. Use an empty string for every day."),
        param(
            "alarm_stop",
            format!("What the user must do to stop the alarm: {STOPS}. For example object:toothbrush makes the user take a photo of a toothbrush."),
        ),
        param("alarm_sound", format!("One of: {sounds}.")),
        param("alarm_snooze", "Minutes to snooze, from 0 to 120. 0 turns snooze off.").of("integer"),
        param("alarm_lock", "How long before it rings the user can no longer skip or change the alarm, such as '3h'. Use an empty string for no lock."),
        param("alarm_skip", "Use 'next' to skip only the next ring. Use an empty string to ring again at the times that were skipped."),
        param("alarm_at", "Which date rings: deadline, scheduled, event or all."),
    ]
}

pub static TOOLS: LazyLock<Vec<Tool>> = LazyLock::new(|| {
    let topics = TOPICS.join(", ");
    let mut create = fields();
    create[0].required = true;
    create.splice(0..0, [param("notebook", "The notebook name.").required(), param("parent_id", "The id of the entry to put it under.")]);
    let mut update = fields();
    update.insert(0, param("id", "The entry id.").required());
    vec![
        tool("app_help", "Learn how a part of ReOrgz works.", vec![param("topic", format!("One of: {topics}.")).required()]),
        tool(
            "find_alarm_stop",
            "Find what the user can scan or show to the camera to stop an alarm. It searches every common thing, and the saved codes and items.",
            vec![param("query", "Words for the thing, its kind or its place, such as 'mug', 'fruit' or 'something in the kitchen'.").required()],
        ),
        tool("list_notebooks", "List the notebooks and archives, and how many entries each one has.", vec![]),
        tool(
            "read_notebook",
            "Show the outline of a notebook or an archive, with the id of each entry.",
            vec![
                param("notebook", "The name of the notebook or archive, such as home.org or home.org_archive.").required(),
                param("skip", "How many entries to skip, to read on in a long one.").of("integer"),
            ],
        ),
        tool("read_entry", "Show the full text of an entry and the entries under it.", vec![param("id", "The entry id.").required()]),
        tool(
            "search",
            "Find entries by words or with a search such as 'it.todo t.work' or 's.today'.",
            vec![param("query", "The search.").required(), param("archives", "true to look in the archives too, for finished and older notes.").of("boolean")],
        ),
        tool(
            "grep",
            "Find the lines that hold an exact text or fit a regular expression. It looks at everything in the files, also at tags, dates and properties. Use it if search is too loose.",
            vec![
                param("pattern", "The text, or a regular expression such as 'invoice [0-9]+'. Small and capital letters are the same. For only the exact ones, start with (?-i).").required(),
                param("notebook", "Only this notebook or archive."),
                param("archives", "true to look in the archives too.").of("boolean"),
            ],
        ),
        tool("links_to", "Find the entries that link to an entry.", vec![param("id", "The entry id.").required()]),
        tool(
            "note_history",
            "Show older versions of an entry, newest first, with the time of each change. Use it if the user asks what an entry said before, or when it changed.",
            vec![param("id", "The entry id.").required(), param("before", "Only versions from before this day, such as '2026-12-24'.")],
        ),
        tool(
            "agenda",
            "List tasks and events by day. Late tasks appear on today.",
            vec![
                param("from", "The first day, such as '2026-12-24'. The default is today."),
                param("days", "How many days, from 1 to 60. The default is 7.").of("integer"),
            ],
        ),
        tool(
            "convert_time",
            "Convert a time from one time zone to another.",
            vec![
                param(
                    "time",
                    "The date and time with its zone, such as '2026-12-24 15:00 GMT' or '2026-12-24 15:00 Asia/Tokyo'. Without a zone, it's the user's own.",
                )
                .required(),
                param("to", "The time zone that you want. The default is the user's own."),
            ],
        ),
        tool(
            "sync_calendars",
            "Get the newest events from the user's calendar links. The app does this about every hour, so call it only if the user asks for the latest, or before you plan around events.",
            vec![],
        ),
        tool(
            "find_mail",
            "Find emails in the user's mailboxes, newest first. Each one says whether the user has read it. For older email, give dates. You don't need words then.",
            vec![
                param("query", "Words in the email, or a sender. Leave it out for all emails."),
                param("person", "Only emails from or to this address, such as ana@example.com."),
                param("from_date", "Only emails from this day on, such as 2026-03-01."),
                param("to_date", "Only emails up to this day, and on it."),
                param("account", "Only this account."),
                param("unread", "true for only the emails that the user hasn't read.").of("boolean"),
            ],
        ),
        tool("find_contact", "Find people that the user knows: their addresses, phone numbers, and the note about them.", vec![param("query", "A name, an address or a number.").required()]),
        tool("read_mail", "Show one email.", vec![param("id", "The email's id, such as m1a2b3c4d.").required()]),
        tool(
            "draft_mail",
            "Write an email. It becomes a draft in the user's mailbox at once, and only the user can send it.",
            vec![
                param("text", "The whole email, as the user would write it.").required(),
                param("reply_to", "The id of the email to answer. Then leave out the rest."),
                param("to", "The address, for a new email."),
                param("subject", "The subject, for a new email."),
                param("account", "The account to write from, for a new email."),
            ],
        ),
        tool("mail_folders", "List the folders in the user's mailboxes.", vec![param("account", "Only this account.")]),
        tool(
            "change_mail",
            "Suggest to mark emails as read or unread, or to move them to a folder. The user approves or rejects it. Put emails with the same change in one call. The folder Trash suggests that they go away, and Archive keeps them out of sight.",
            vec![
                param("emails", "The ids of the emails, from find_mail.").required().of("array"),
                param("read", "true to mark them as read, false for unread.").of("boolean"),
                param(
                    "folder",
                    "The folder to move them to. Look at mail_folders first. A new name makes a new folder, and a slash puts it inside another one.",
                ),
            ],
        ),
        tool(
            "create_notebook",
            "Suggest a new notebook. The user approves or rejects it. Put its first entries in the same call, because create_entry can't use the notebook until the user approves it.",
            vec![
                param("name", "Its name, such as Garden. A slash puts it in a folder: Work/Garden.").required(),
                param(
                    "entries",
                    "Its first entries. Each is a title, or org text such as '* TODO Buy seeds\nDEADLINE: <2026-12-24>\nTomatoes and beans'. Use '**' for an entry under the one before it.",
                )
                .of("array"),
            ],
        ),
        tool("create_entry", "Suggest a new entry. The user approves or rejects it.", create),
        tool("update_entry", "Suggest a change to an entry. Give only the fields that change.", update),
        tool(
            "move_entry",
            "Suggest moving one or more entries, with everything under them.",
            vec![
                param("ids", "The ids of all the entries, in one call.").required().of("array"),
                param("notebook", "The new notebook.").required(),
                param("parent_id", "The id of the new parent."),
            ],
        ),
        tool(
            "archive_entry",
            "Suggest moving one or more entries to their notebook's archive.",
            vec![param("ids", "The ids of all the entries, in one call.").required().of("array")],
        ),
        tool(
            "delete_entry",
            "Suggest deleting one or more entries for good. Prefer archive_entry.",
            vec![param("ids", "The ids of all the entries, in one call.").required().of("array")],
        ),
        tool(
            "send_reminder",
            "Send the user a notification.",
            vec![param("text", "The message.").required(), param("at", "When, such as '2026-12-24 10:00' or 'in 20 min'. The default is now.")],
        ),
        tool(
            "schedule_task",
            "Suggest something for you to do at set times, each time in a new chat. The same name changes an old one.",
            vec![
                param("name", "A short name, such as Morning plan.").required(),
                param("prompt", "What to do each time, in words that make sense on their own.").required(),
                param("at", "The first time, and a repeat if there is one: '2026-12-25 07:00 ++1d' for every day, ' ++1w' for every week.").required(),
                param("days", "The only weekdays to run on, such as 'mon tue wed thu fri'."),
            ],
        ),
        tool("remove_task", "Suggest removing a scheduled task.", vec![param("name", "Its name.").required()]),
        tool(
            "ask_user",
            "Ask the user one question that you need answered. Never use it to get approval, because every suggestion already waits for that.",
            vec![param("question", "The question.").required(), param("choices", "Up to four short answers to pick from.").of("array")],
        ),
    ]
});

/// The text, or `other` if it is empty.
fn or(text: String, other: &str) -> String {
    if text.is_empty() { other.to_owned() } else { text }
}

pub(super) fn or_none(text: String) -> String {
    or(text, "none")
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum ToolResult {
    Draft(Draft),
    Mail(MailChange),
    /// Text for the model.
    Info(String),
    Propose(Change),
    /// `exact` means that the user counted from now, so quiet hours don't apply.
    Remind {
        text: String,
        at: DateTime,
        exact: bool,
    },
    Schedule(TaskChange),
    Ask {
        question: String,
        choices: Vec<String>,
    },
}

/// The arguments of one call.
struct Args(Map<String, Value>);

impl Args {
    fn get(&self, name: &str) -> Option<String> {
        text(self.0.get(name)?)
    }

    /// The text without spaces around it.
    fn trimmed(&self, name: &str) -> Option<String> {
        self.get(name).map(|t| trim(&t).to_owned())
    }

    /// The text, if it isn't blank.
    fn filled(&self, name: &str) -> Option<String> {
        self.get(name).filter(|t| !is_blank(t))
    }

    fn list(&self, name: &str) -> Vec<String> {
        let found: Vec<String> = match self.0.get(name) {
            Some(Value::Array(list)) => list.iter().filter_map(text).collect(),
            Some(value) => {
                let whole = text(value).unwrap_or_default();
                whole.trim_matches(['[', ']']).split([',', ':']).map(|t| t.trim_matches([' ', '"']).to_owned()).collect()
            }
            None => Vec::new(),
        };
        found.into_iter().filter(|t| !is_blank(t)).collect()
    }

    fn number(&self, name: &str) -> Option<i32> {
        whole(&self.get(name)?)
    }

    fn is_timer(&self) -> bool {
        ["scheduled", "deadline"].iter().any(|n| self.get(n).is_some_and(|t| when::is_from_now(&t)))
    }
}

/// Reads a number and drops the part after the point.
fn whole(text: &str) -> Option<i32> {
    trim(text).parse::<f64>().ok().map(|n| n as i32)
}

/// Splits a call about several entries into one call for each, so each one gets its own card.
pub fn split(call: &ToolCall) -> Vec<ToolCall> {
    let takes_many = TOOLS.iter().any(|t| t.name == call.name && t.params.iter().any(|p| p.name == "ids"));
    let Some(mut args) = object(&call.arguments).filter(|_| takes_many).map(Args) else { return vec![call.clone()] };
    let given = args.list("ids").into_iter().chain(args.list("id"));
    let ids: Vec<String> = given.map(|id| id.trim_matches([' ', '[', ']']).to_owned()).filter(|id| !id.is_empty()).unique().collect();
    if ids.is_empty() {
        return vec![call.clone()];
    }
    args.0.shift_remove("id");
    let one = |id: String| {
        args.0.insert("ids".to_owned(), id.into());
        ToolCall { arguments: Value::Object(args.0.clone()).to_string(), ..call.clone() }
    };
    ids.into_iter().map(one).collect()
}

/// What a tool needs besides its arguments.
#[derive(Clone, Copy, Debug)]
pub struct Context<'a> {
    /// Leave out every notebook that the user hides from Thoughty.
    pub notebooks: &'a [Notebook],
    pub now: DateTime,
    pub setup: &'a Setup,
    /// When the user sent the message.
    pub asked: DateTime,
    pub outside: &'a BTreeMap<String, String>,
}

/// The tools that need the network or Git. The server runs them first, and puts each answer in [`super::Reply::outside`].
pub const OUTSIDE: [&str; 6] = ["sync_calendars", "find_contact", "find_mail", "read_mail", "mail_folders", "note_history"];

/// The tools that Thoughty has while it sorts email. They only read.
pub const LOOK: [&str; 12] = [
    "list_notebooks",
    "read_notebook",
    "read_entry",
    "search",
    "grep",
    "links_to",
    "note_history",
    "agenda",
    "convert_time",
    "find_contact",
    "find_mail",
    "read_mail",
];

/// Runs a tool.
pub fn run<'a>(call: &ToolCall, context: &Context<'a>, ids: &mut IdBook<'a>) -> ToolResult {
    let result = match object(&call.arguments) {
        // The server did this one already, because it needs the network or Git.
        Some(_) if OUTSIDE.contains(&call.name.as_str()) => {
            Ok(ToolResult::Info(context.outside.get(&call.id).cloned().unwrap_or_else(|| "Error: this didn't work. Try again.".to_owned())))
        }
        Some(args) => context.run(&call.name, &Args(args), ids).and_then(|r| context.allow(r)),
        None => Err("the arguments aren't valid JSON.".to_owned()),
    };
    result.unwrap_or_else(|problem| ToolResult::Info(format!("Error: {problem}")))
}

const NO_ENTRY: &str = "no entry has this id. It may be deleted. Use search to find the entry.";

pub(super) fn names<'n>(notebooks: impl IntoIterator<Item = &'n Notebook>) -> String {
    notebooks.into_iter().map(|n| &n.name).join(", ")
}

impl<'a> Context<'a> {
    fn run(&self, tool: &str, a: &Args, ids: &mut IdBook<'a>) -> Result<ToolResult, String> {
        let is_blank = |p: &Param| if p.kind == "array" { a.list(p.name).is_empty() } else { a.filled(p.name).is_none() };
        let missing = |p: &&Param| p.required && is_blank(p);
        if let Some(p) = TOOLS.iter().find(|t| t.name == tool).and_then(|t| t.params.iter().find(missing)) {
            return Err(format!("'{}' is missing.", p.name));
        }
        let arg = |name: &str| a.get(name).unwrap_or_default();
        let entry = |ids: &IdBook<'a>, name: &str| ids.find(bare(&arg(name))).ok_or(NO_ENTRY.to_owned());
        Ok(match tool {
            "app_help" => ToolResult::Info(guide::help(&arg("topic"), self.setup).unwrap_or_else(|| format!("Error: the topics are: {}.", TOPICS.join(", ")))),
            "find_alarm_stop" => ToolResult::Info(find_stops(&arg("query"), self.setup)),
            "list_notebooks" => ToolResult::Info(self.list_notebooks()),
            "read_notebook" => ToolResult::Info(self.read_notebook(self.notebook(a)?, a.number("skip").unwrap_or(0), ids)),
            "read_entry" => ToolResult::Info(show(entry(ids, "id")?, ids)),
            "grep" => {
                let only = if a.filled("notebook").is_some() { Some(self.notebook(a)?) } else { None };
                ToolResult::Info(self.grep(&arg("pattern"), only, eq_ignore_case(&arg("archives"), "true"), ids))
            }
            "links_to" => ToolResult::Info(self.links_to(entry(ids, "id")?, ids)),
            "search" => ToolResult::Info(self.search(&arg("query"), eq_ignore_case(&arg("archives"), "true"), ids)),
            "agenda" => {
                let from = match a.filled("from") {
                    Some(from) => when::parse(&from, None).ok_or("'from' isn't a date.")?.date,
                    None => self.now.date,
                };
                let days = a.number("days").unwrap_or(7).clamp(1, 60) as usize;
                ToolResult::Info(short(agenda_text(self.notebooks, from, days, self.now.date, ids)))
            }
            "convert_time" => ToolResult::Info(zones::answer(&arg("time"), a.filled("to").as_deref(), &self.setup.zone)?),
            "draft_mail" => self.draft(a)?,
            "change_mail" => {
                let emails = a.list("emails").iter().map(|id| self.email(id)).collect::<Result<Vec<_>, _>>()?;
                let read = match a.filled("read").map(|t| trim(&t).to_lowercase()).as_deref() {
                    None => None,
                    Some("true") => Some(true),
                    Some("false") => Some(false),
                    Some(_) => return Err("'read' must be true or false.".to_owned()),
                };
                ToolResult::Mail(MailChange::new(&emails, read, a.filled("folder").as_deref())?)
            }
            "create_notebook" => {
                let name = notebook::file_name(&arg("name"), true).ok_or("'name' can't be the name of a file.")?;
                // Some models write all the entries as one text.
                let entries = match a.0.get("entries") {
                    Some(Value::String(all)) if !trim(all).is_empty() => vec![all.clone()],
                    _ => a.list("entries"),
                };
                ToolResult::Propose(Change {
                    kind: ChangeKind::CreateNotebook,
                    after: new_notebook(&name, &entries),
                    notebook: name,
                    target: None,
                    parent: None,
                    before: String::new(),
                    is_timer: false,
                })
            }
            "create_entry" => {
                let n = self.notebook(a)?;
                let mut parent = self.parent(a, n, ids)?;
                let blank = Entry::create(Heading::titled(""), "").with_keywords(&n.doc.keywords());
                let mut entry = self.edit(&blank, a)?;
                if n.name == BRAIN && parent.is_none() {
                    let is_always = entry.has_tag(ALWAYS);
                    parent = brain_place(&n.doc, is_always).map(|i| n.entry_ref(i));
                    if is_always && parent.is_some() {
                        // The heading above has the tag already.
                        entry = entry.with_tags(entry.tags().iter().filter(|t| *t != ALWAYS).cloned().collect());
                    }
                }
                let after = entry.raw().to_owned();
                ToolResult::Propose(Change {
                    kind: ChangeKind::Create,
                    notebook: n.name.clone(),
                    target: None,
                    parent,
                    before: String::new(),
                    after,
                    is_timer: a.is_timer(),
                })
            }
            "update_entry" => {
                let f = entry(ids, "id")?;
                let after = self.edit(f.entry(), a)?.raw().to_owned();
                if after == f.entry().raw() {
                    return Err("this changes nothing.".to_owned());
                }
                let before = f.entry().raw().to_owned();
                ToolResult::Propose(Change { before, after, is_timer: a.is_timer(), ..change(ChangeKind::Update, f) })
            }
            "move_entry" => {
                let f = entry(ids, "ids")?;
                let n = self.notebook(a)?;
                let parent = self.parent(a, n, ids)?;
                if parent
                    .as_ref()
                    .and_then(|p| find(self.notebooks, p))
                    .is_some_and(|p| p.notebook.name == f.notebook.name && f.notebook.doc.subtree(f.index).contains(&p.index))
                {
                    return Err("an entry can't move into itself.".to_owned());
                }
                ToolResult::Propose(Change { notebook: n.name.clone(), parent, ..change(ChangeKind::Move, f) })
            }
            "archive_entry" | "delete_entry" => {
                let f = entry(ids, "ids")?;
                let archives = tool == "archive_entry";
                if archives && f.notebook.is_archive() {
                    return Err("this entry is already in the archive.".to_owned());
                }
                ToolResult::Propose(change(if archives { ChangeKind::Archive } else { ChangeKind::Delete }, f))
            }
            "send_reminder" => {
                let at = match a.filled("at") {
                    Some(at) => {
                        let at = self.time(&at).ok_or("'at' isn't a time.")?;
                        at.date.at(at.time.or(Time::new(9, 0)).unwrap_or(Time::MIDNIGHT))
                    }
                    None => self.now,
                };
                ToolResult::Remind { text: trim(&arg("text")).to_owned(), at, exact: when::is_from_now(&arg("at")) }
            }
            "schedule_task" => self.schedule(a)?,
            "remove_task" => {
                let tasks = &self.setup.tasks;
                let known = tasks.iter().find(|t| eq_ignore_case(&t.name, trim(&arg("name"))));
                let task = known
                    .cloned()
                    .ok_or_else(|| format!("no scheduled task has this name. The tasks are: {}.", or_none(tasks.iter().map(|t| &t.name).join(", "))))?;
                ToolResult::Schedule(TaskChange { task, removes: true, replaces: false })
            }
            "ask_user" => ToolResult::Ask { question: trim(&arg("question")).to_owned(), choices: a.list("choices").into_iter().take(4).collect() },
            _ => return Err(format!("there is no tool named '{tool}'.")),
        })
    }

    /// Reads a date in the user's own time zone, or with another one.
    fn time(&self, text: &str) -> Option<Timestamp> {
        zones::parse(text, Some(self.asked), &self.setup.zone)
    }

    fn email(&self, id: &str) -> Result<&'a Email, String> {
        let id = bare(id);
        self.setup.mail.iter().find(|e| e.handle() == id).ok_or_else(|| format!("no email has the id {id}. Use find_mail to find it."))
    }

    fn draft(&self, a: &Args) -> Result<ToolResult, String> {
        let text = a.filled("text").ok_or("'text' is missing.")?;
        if let Some(id) = a.filled("reply_to") {
            return Ok(ToolResult::Draft(Draft::reply(self.email(&id)?, &text)));
        }
        let accounts = &self.setup.accounts;
        let account = match a.filled("account") {
            Some(name) => accounts.iter().find(|n| eq_ignore_case(n, trim(&name))),
            None if accounts.len() == 1 => accounts.first(),
            None => None,
        };
        let account = account.ok_or_else(|| format!("'account' must be one of: {}.", or_none(accounts.join(", "))))?.clone();
        let to = a.trimmed("to").filter(|to| to.contains('@') && !to.contains(['\n', '\r'])).ok_or("'to' must be an email address.")?;
        let subject = one_line(&a.trimmed("subject").unwrap_or_default());
        Ok(ToolResult::Draft(Draft { account, to, subject, text: trim(&text).to_owned(), reply_to: None }))
    }

    /// A calendar writes its own entries, so a change to them would not last.
    fn allow(&self, result: ToolResult) -> Result<ToolResult, String> {
        let ToolResult::Propose(change) = &result else { return Ok(result) };
        let names = [Some(&change.notebook), change.target.as_ref().map(|t| &t.notebook)];
        let is_calendar = |n: &&Notebook| n.calendar_link().is_some() && names.contains(&Some(&n.name));
        match self.notebooks.iter().find(is_calendar) {
            Some(n) => Err(format!(
                "{} comes from a calendar link, so nobody can change it here. To add something about an event, make an entry in another notebook.",
                n.name
            )),
            None => Ok(result),
        }
    }

    fn notebook(&self, a: &Args) -> Result<&'a Notebook, String> {
        pattern!(ARCHIVE_NAME, r"(?i)\A({DOT}+?)(?:\.org)?[ _]archive\z");
        let wanted = a.trimmed("notebook").unwrap_or_default();
        let is = |name: &str, wanted: &str| eq_ignore_case(name, wanted);
        let named = self.notebooks.iter().find(|n| is(&n.name, &wanted) || is(n.stem(), &wanted) || is(&n.label(), &wanted));
        // Small models also write "home archive" or "home_archive".
        let archive = || {
            let name = format!("{}.org{ARCHIVE_ENDING}", &ARCHIVE_NAME.captures(&wanted)?[1]);
            self.notebooks.iter().find(|n| is(&n.name, &name))
        };
        named.or_else(archive).ok_or_else(|| {
            let (archives, current): (Vec<_>, Vec<_>) = self.notebooks.iter().partition(|n| n.is_archive());
            let archives = or_none(names(archives));
            format!("no notebook has this name. The notebooks are: {}. The archives are: {archives}.", names(current))
        })
    }

    fn parent(&self, a: &Args, n: &Notebook, ids: &IdBook) -> Result<Option<EntryRef>, String> {
        let Some(id) = a.filled("parent_id") else { return Ok(None) };
        let parent = ids.find(bare(&id)).ok_or(NO_ENTRY)?;
        if parent.notebook.name != n.name {
            return Err(format!("the parent is in {}, not in {}.", parent.notebook.name, n.name));
        }
        Ok(Some(parent.entry_ref()))
    }

    fn list_notebooks(&self) -> String {
        let (archives, current): (Vec<_>, Vec<_>) = self.notebooks.iter().partition(|n| n.is_archive());
        let line = |n: &Notebook| {
            let entries = n.doc.entries();
            let last = if n.is_archive() {
                "archive".to_owned()
            } else if n.calendar_link().is_some() {
                "from a calendar link, read only".to_owned()
            } else {
                format!("{} open tasks", entries.iter().filter(|e| e.is_open()).count())
            };
            format!("{}: {} entries, {last}", n.name, entries.len())
        };
        or(current.into_iter().chain(archives).map(line).join("\n"), "There are no notebooks yet.")
    }

    fn read_notebook(&self, n: &Notebook, skip: i32, ids: &mut IdBook) -> String {
        let size = n.doc.entries().len();
        if size == 0 {
            return "This notebook is empty.".to_owned();
        }
        let from = usize::try_from(skip).unwrap_or(0).min(size);
        let (mut lines, mut length, mut end) = (Vec::new(), 0, from);
        while end < size && length < MAX_RESULT {
            let line = line(ids, Found { notebook: n, index: end }, true);
            length += utf16_len(&line) + 1;
            lines.push(line);
            end += 1;
        }
        let mut text = lines.join("\n");
        if end < size {
            let first = from + 1;
            let _ =
                write!(text, "\n(These are entries {first} to {end} of {size}. To read on, call this again with skip {end}. To find something, use search.)");
        }
        text
    }

    fn search(&self, query: &str, with_archives: bool, ids: &mut IdBook) -> String {
        let hits = notebook::search(self.notebooks.iter(), &Query::parse(query), self.now.date);
        let (old, mut hits): (Vec<_>, Vec<_>) = hits.into_iter().partition(|f| f.notebook.is_archive());
        let mut more = String::new();
        if with_archives {
            hits.extend(old);
        } else if !old.is_empty() {
            more = format!("\n(The archives hold {} more. To see them, search again with archives set to true.)", old.len());
        }
        short(or(lines_with_place(ids, hits), "Nothing matches.")) + &more
    }

    fn grep(&self, pattern: &str, only: Option<&'a Notebook>, with_archives: bool, ids: &mut IdBook) -> String {
        let build = |source: &str| RegexBuilder::new(source).case_insensitive(true).size_limit(1 << 20).build();
        // Text such as "a (b" isn't a pattern, so look for just that.
        let Ok(pattern) = build(pattern).or_else(|_| build(&regex::escape(pattern))) else { return "Error: this pattern is too long.".to_owned() };
        let lines = |text: &str| text.lines().filter(|l| pattern.is_match(l)).map(|l| format!("\n  {}", shorten(trim(l), MOST_LINE, "…"))).join("");
        let mut found = Vec::new();
        let looks_in = self.notebooks.iter().filter(|n| only.map_or(with_archives || !n.is_archive(), |o| o.name == n.name));
        for n in looks_in {
            let top = lines(n.doc.preamble());
            if !top.is_empty() {
                found.push(format!("The top of {}:{top}", n.name));
            }
            for f in n.places() {
                let lines = lines(f.entry().raw());
                if !lines.is_empty() {
                    found.push(format!("[{}] {} in {}:{lines}", ids.of(f), f.entry().title(), n.name));
                }
            }
        }
        let is_partial = only.is_none() && !with_archives && self.notebooks.iter().any(Notebook::is_archive);
        let more = if is_partial { "\n(This leaves out the archives. To look there too, set archives to true.)" } else { "" };
        short(or(found.join("\n"), "Nothing matches.")) + more
    }

    fn links_to(&self, target: Found, ids: &mut IdBook) -> String {
        let wanted = LinkTarget::Note(target.entry_ref());
        let leads_there = |f: &Found| links(f.entry().raw()).into_iter().any(|l| links::resolve(l, &f.notebook.name, self.notebooks).as_ref() == Some(&wanted));
        let found = self.notebooks.iter().flat_map(Notebook::places).filter(leads_there);
        short(or(lines_with_place(ids, found), "No entry links to this one."))
    }

    fn schedule(&self, a: &Args) -> Result<ToolResult, String> {
        let arg = |name: &str| a.get(name).unwrap_or_default();
        let name = trim(&arg("name")).to_owned();
        let old = self.setup.tasks.iter().find(|t| eq_ignore_case(&t.name, &name));
        let at = self.time(&arg("at")).ok_or("'at' isn't a time. Use a form such as '2026-12-25 07:00 ++1d'.")?;
        let days = alarms::parse_days(&arg("days"));
        if days.is_empty() && a.filled("days").is_some() {
            return Err("'days' must look like 'mon tue wed thu fri'.".to_owned());
        }
        let new_id = || format!("task-{}-{:x}", stamp(self.now).replace('-', ""), hash(&arg("name")));
        let task = ScheduledTask {
            id: old.map_or_else(new_id, |t| t.id.clone()),
            name,
            prompt: trim(&arg("prompt")).to_owned(),
            at: at.to_string().trim_matches(['<', '>']).to_owned(),
            days,
            on: true,
            made: self.now,
            last: None,
        };
        if task.next().is_none() {
            return Err(format!("this time has passed. It's {} now.", self.now));
        }
        Ok(ToolResult::Schedule(TaskChange { task, removes: false, replaces: old.is_some() }))
    }

    /// The entry with the fields that the model gave.
    fn edit(&self, entry: &Entry, a: &Args) -> Result<Entry, String> {
        let date = |name: &str| {
            match a.filled(name) {
            None => Ok(None),
            Some(text) => self.time(&text)
                .map(Some)
                .ok_or_else(|| format!("'{name}' isn't a date. Use a form such as '2026-12-24 10:00 +1w', or 'in 5 min'. A time zone is a place, such as '2026-12-24 10:00 Europe/Paris'.")),
        }
        };
        let is_new = entry.title().is_empty();
        let mut e = entry.clone();
        if let Some(title) = a.get("title") {
            check(!is_blank(&title), "'title' is empty.")?;
            e = e.with_title(&title);
        }
        if let Some(priority) = a.trimmed("priority") {
            let mut letters = priority.chars().map(upper);
            let letter = letters.next();
            check(letter.is_none_or(|l| l.is_ascii_uppercase()) && letters.next().is_none(), "'priority' must be one letter.")?;
            e = e.with_heading(Heading { priority: letter, ..e.heading().clone() });
        }
        if a.0.contains_key("tags") {
            // Only 'reminder' turns a reminder off, so new tags never drop an alarm by accident.
            let kept = entry.tags().iter().filter(|t| TAGS.contains(&t.as_str())).cloned();
            e = e.with_tags(a.list("tags").iter().filter_map(|t| clean_tag(t)).chain(kept).unique().collect());
        }
        for (name, plan) in [("scheduled", Plan::Scheduled), ("deadline", Plan::Deadline)] {
            if a.get(name).is_some() {
                e = e.with_plan(plan, date(name)?.as_ref());
            }
        }
        if a.get("repeat_until").is_some() {
            e = e.with_repeat_until(date("repeat_until")?.map(|t| t.date));
        }
        let mut dates = [e.scheduled(), e.deadline()].into_iter().flatten().chain(e.events().into_iter().map(|r| r.from));
        check(
            a.filled("repeat_until").is_none() || dates.any(|d| d.repeater.is_some()),
            "'repeat_until' needs a date that repeats. Add the repeat to the date, such as '2026-12-24 08:00 ++1d' for every day.",
        )?;
        if let Some(body) = a.get("body") {
            e = e.with_text(&body);
        }
        if let Some(state) = a.trimmed("state") {
            let word = e.keywords().all().find(|k| eq_ignore_case(k, &state)).cloned();
            if word.is_none() && !state.is_empty() {
                return Err(format!("'state' must be one of: {}.", e.keywords().all().join(", ")));
            }
            e = if is_new { e.with_state(word.as_deref()) } else { e.change_state(word.as_deref(), self.now).entry };
        }
        e = self.remind(e, is_new, a)?;
        // A small model often gets the clock wrong, and an alarm in the past would never ring.
        let sets_alarm =
            e.has_tag(ALARM) && !e.is_done() && ["scheduled", "deadline", "reminder", "remind_before", "alarm_at"].iter().any(|n| a.filled(n).is_some());
        let mut due = [e.scheduled(), e.deadline()].into_iter().flatten().filter(|t| t.repeater.is_none());
        if sets_alarm && !a.is_timer() && due.next().is_some() {
            let notebook = Notebook { name: "x.org".to_owned(), doc: Document::parse(e.raw()) };
            if alarms::build(&[notebook], self.now, &self.setup.reminders, 1).is_empty() {
                let (date, time) = (self.now.date, self.now.time);
                return Err(format!(
                    "this alarm would never ring, because its time has passed. It's {date} {time} now. For a time from now, write 'in 5 min'."
                ));
            }
        }
        Ok(e)
    }

    /// Sets the tags and properties that make ReOrgz remind the user.
    fn remind(&self, mut e: Entry, is_new: bool, a: &Args) -> Result<Entry, String> {
        let for_alarm = ["alarm_stop", "alarm_sound", "alarm_snooze", "alarm_lock", "alarm_at"].iter().any(|n| a.trimmed(n).is_some_and(|v| !v.is_empty()));
        let asked = a.trimmed("reminder").map(|r| r.to_lowercase().trim_matches(':').to_owned());
        let style = asked.or_else(|| (for_alarm && !e.has_tag(ALARM)).then(|| "alarm".to_owned()));
        let tag = style.as_ref().and_then(|s| REMINDERS.iter().find(|r| r.0 == s)).and_then(|r| r.1);
        if let Some(style) = &style {
            check(style.is_empty() || REMINDERS.iter().any(|r| r.0 == style), format!("'reminder' must be one of: {}.", reminder_names()))?;
            let tags = e.tags().iter().filter(|t| !TAGS.contains(&t.as_str())).cloned().chain(tag.map(str::to_owned)).collect();
            e = e.with_tags(tags).with_property(ALARM_OFF, None).with_property(ALARM_SKIP, None);
            if tag.is_none() {
                e = [ALARM_AT, ALARM_LEAD, ALARM_DISMISS, ALARM_SOUND, ALARM_SNOOZE, ALARM_DAYS, ALARM_LOCK]
                    .iter()
                    .fold(e, |e, name| e.with_property(name, None));
            }
        }
        if let Some(value) = a.trimmed("remind_before") {
            let lead = alarms::parse_lead(&value);
            check(value.is_empty() || !lead.is_empty(), "'remind_before' must look like '10min', '1h' or '1d 1h'.")?;
            // A new note with no early reminder needs no property.
            let needs_none = lead.is_empty() || is_new && lead == [0];
            e = e.with_property(ALARM_LEAD, if needs_none { None } else { Some(alarms::format_lead(&lead)) }.as_deref());
        }
        if let Some(value) = a.trimmed("remind_days") {
            let days = alarms::parse_days(&value);
            check(value.is_empty() || !days.is_empty(), "'remind_days' must look like 'mon tue wed thu fri'.")?;
            e = e.with_property(ALARM_DAYS, alarms::format_days(&days).as_deref());
        }
        if let Some(value) = a.trimmed("alarm_stop") {
            let stop = stop_from(&value, self.setup)
                .ok_or_else(|| format!("'alarm_stop' must be one of: {STOPS}. To see which things work, call find_alarm_stop."))?;
            let unknown =
                |names: &[String], saved: &[String]| -> Vec<String> { names.iter().filter(|n| !saved.iter().any(|s| eq_ignore_case(s, n))).cloned().collect() };
            let missing = match &stop {
                StopMethod::Code { name } => unknown(std::slice::from_ref(name), &self.setup.codes),
                StopMethod::Items { names } => unknown(names, &self.setup.items),
                _ => Vec::new(),
            };
            if !missing.is_empty() {
                let (missing, saved) = (missing.join(", "), self.setup.saved());
                return Err(format!("the user hasn't saved {missing}. {saved} The user can add one in Settings > Ways to stop alarms."));
            }
            e = e.with_property(ALARM_DISMISS, if stop == StopMethod::Button { None } else { Some(stop.text()) }.as_deref());
        }
        if let Some(value) = a.trimmed("alarm_sound") {
            let sound = value.to_lowercase().replace(' ', "_");
            check(sound.is_empty() || SOUNDS.contains(&sound.as_str()), format!("'alarm_sound' must be one of: {}.", SOUNDS.join(", ")))?;
            e = e.with_property(ALARM_SOUND, Some(sound.as_str()).filter(|s| !s.is_empty()));
        }
        if let Some(value) = a.trimmed("alarm_snooze") {
            let minutes = whole(&value);
            check(value.is_empty() || minutes.is_some_and(|m| (0..=120).contains(&m)), "'alarm_snooze' must be a number from 0 to 120.")?;
            e = e.with_property(ALARM_SNOOZE, minutes.map(|m| m.to_string()).as_deref());
        }
        if let Some(value) = a.trimmed("alarm_lock") {
            let lock = alarms::parse_lead(&value).first().copied();
            check(value.is_empty() || lock.is_some_and(|m| (0..=1440).contains(&m)), "'alarm_lock' must look like '3h' or '30min', and at most '1d'.")?;
            e = e.with_property(ALARM_LOCK, lock.filter(|m| *m > 0).map(|m| alarms::format_lead(&[m])).as_deref());
        }
        if let Some(value) = a.trimmed("alarm_at").map(|v| v.to_lowercase()) {
            let known = ["", "deadline", "scheduled", "event", "all"].contains(&value.as_str());
            check(known, "'alarm_at' must be deadline, scheduled, event or all.")?;
            e = e.with_property(ALARM_AT, Some(value.as_str()).filter(|v| !v.is_empty()));
        }
        let has_date = e.scheduled().is_some() || e.deadline().is_some() || !e.events().is_empty();
        check(tag.is_none() || has_date, "a reminder needs a date. Give 'scheduled' or 'deadline' too.")?;
        match a.trimmed("alarm_skip").map(|v| v.to_lowercase()).as_deref() {
            None => {}
            Some("") => e = e.with_property(ALARM_SKIP, None),
            Some("next") => {
                let notebook = Notebook { name: "x.org".to_owned(), doc: Document::parse(e.raw()) };
                let rings = alarms::build(&[notebook], self.now, &self.setup.reminders, 1);
                let next = rings.iter().find(|r| r.style == NotifyStyle::Alarm).ok_or("this entry has no alarm that rings later.")?;
                e = alarms::skip(&e, next.at, self.now);
            }
            Some(_) => return Err("'alarm_skip' must be 'next' or an empty string.".to_owned()),
        }
        Ok(e)
    }
}

fn check(is_fine: bool, problem: impl Into<String>) -> Result<(), String> {
    if is_fine { Ok(()) } else { Err(problem.into()) }
}

/// The whole text of an entry, and a list of what is under it.
pub(super) fn show(f: Found, ids: &mut IdBook) -> String {
    let children = f.notebook.doc.subtree(f.index).skip(1).map(|index| line(ids, Found { index, ..f }, true)).join("\n");
    let below = if children.is_empty() { children } else { format!("\nEntries under it:\n{children}") };
    short(format!("Notebook: {}\n{}{below}", f.notebook.name, f.entry().raw()))
}

/// The text of a new notebook. An entry that is only a title becomes a heading.
fn new_notebook(name: &str, entries: &[String]) -> String {
    pattern!(HEADING, r"\A\*+ ");
    let entry = |e: &String| {
        let text = trim(e);
        if HEADING.is_match(text) { format!("{text}\n") } else { format!("* {}\n", text.trim_start_matches(['-', '*', ' '])) }
    };
    format!("#+TITLE: {}\n\n{}", stem(name.rsplit('/').next().unwrap_or(name)), entries.iter().map(entry).join(""))
}

/// A change to an entry and everything under it.
fn change(kind: ChangeKind, f: Found) -> Change {
    Change {
        kind,
        notebook: f.notebook.name.clone(),
        target: Some(f.entry_ref()),
        parent: None,
        before: f.notebook.doc.subtree_entries(f.index).iter().map(Entry::raw).collect(),
        after: String::new(),
        is_timer: false,
    }
}

/// The words in lower case that have more letters than `longer_than`, without doubles.
fn words(text: &str, longer_than: usize) -> Vec<String> {
    objects::words(&text.to_lowercase(), longer_than).unique().map(str::to_owned).collect()
}

/// True if one word starts with the other, or if both start with the same long part.
fn is_alike(a: &str, b: &str) -> bool {
    let start = a.chars().zip(b.chars()).take_while(|(x, y)| x == y).map(|(x, _)| x.len_utf16()).sum::<usize>();
    let (a, b) = (utf16_len(a), utf16_len(b));
    start == a.min(b) || start >= 4 && start * 3 >= a.max(b)
}

/// Open notes whose titles share most of their words with `text`, such as "Prune the roses" for "pruning roses".
pub fn related(text: &str, notebooks: &[Notebook], ids: &mut IdBook) -> String {
    let said = words(text, 3);
    let score = |f: &Found| {
        let title = words(f.entry().title(), 3);
        let hits = title.iter().filter(|t| said.iter().any(|s| is_alike(s, t))).count();
        if hits * 2 >= title.len() { hits as f64 / title.len() as f64 + hits as f64 } else { 0.0 }
    };
    let open = current(notebooks).flat_map(Notebook::places).filter(|f| !f.entry().is_done());
    let best = open.map(|f| (score(&f), f)).filter(|(score, _)| *score > 0.0).sorted_by(|a, b| b.0.total_cmp(&a.0));
    lines_with_place(ids, best.take(MAX_RELATED).map(|(_, f)| f))
}

fn find_stops(query: &str, setup: &Setup) -> String {
    let (words, lower) = (words(query, 2), query.to_lowercase());
    let fits = |name: &&String| {
        let name = name.to_lowercase();
        words.iter().any(|w| name.contains(w)) || lower.contains(&name)
    };
    let codes = setup.codes.iter().filter(fits).map(|c| format!("code:{c}"));
    let items = setup.items.iter().filter(fits).map(|i| format!("item:{i}"));
    let things = objects::search(query).into_iter().map(|t| format!("object:{t}"));
    let values = codes.chain(items).chain(things).join(", ");
    if values.is_empty() {
        let all = objects::IDS.map(|id| format!("object:{id}")).join(", ");
        return format!("Nothing fits these words. {} Every common thing: {all}.", setup.saved());
    }
    format!("Values for 'alarm_stop', the closest first: {values}. If the user left the choice to you, choose one that they have at home. Don't ask.")
}

/// Models mix up saved items and common things, and leave the first word out. The name says which one it is.
fn stop_from(text: &str, setup: &Setup) -> Option<StopMethod> {
    if eq_ignore_case(text, "button") {
        return Some(StopMethod::Button);
    }
    let (kind, name) = text.split_once(':').unwrap_or((text, text));
    let (kind, name) = (trim(kind).to_lowercase(), trim(name));
    let item = setup.items.iter().find(|i| eq_ignore_case(i, name));
    match (kind.as_str(), item, objects::find(name)) {
        ("object", Some(item), None) => Some(StopMethod::Items { names: vec![item.clone()] }),
        ("item", None, Some(thing)) => Some(StopMethod::Thing { category: thing.to_owned() }),
        ("code" | "item", ..) | (_, _, None) => StopMethod::parse(Some(text)),
        (_, _, Some(thing)) => Some(StopMethod::Thing { category: thing.to_owned() }),
    }
}

fn lines_with_place<'f>(ids: &mut IdBook, found: impl IntoIterator<Item = Found<'f>>) -> String {
    found.into_iter().map(|f| format!("{} in {}", line(ids, f, false), f.notebook.name)).join("\n")
}

/// One entry in a list, with its id.
fn line(ids: &mut IdBook, f: Found, indent: bool) -> String {
    let e = f.entry();
    let mut line = if indent { "  ".repeat(e.level() - 1) } else { String::new() };
    line += &format!("[{}] ", ids.of(f));
    if let Some(state) = e.state() {
        line += &format!("{state} ");
    }
    if let Some(priority) = e.priority() {
        line += &format!("[#{priority}] ");
    }
    line += e.title();
    if !e.tags().is_empty() {
        line += &format!(" :{}:", e.tags().join(":"));
    }
    let mut add = |label: &str, value: Option<String>| line.extend(value.map(|v| format!(" {label} {v}")));
    add("SCHEDULED:", e.scheduled().map(|t| t.to_string()));
    add("DEADLINE:", e.deadline().map(|t| t.to_string()));
    add("repeats until", e.repeat_until().map(|d| d.to_string()));
    // In an archive, what matters is when something happened.
    if f.notebook.is_archive() {
        add("CLOSED:", e.closed().map(|t| t.to_string()));
        add("archived", e.property("ARCHIVE_TIME").map(str::to_owned));
    }
    line
}

pub fn agenda_text(notebooks: &[Notebook], from: Date, days: usize, today: Date, ids: &mut IdBook) -> String {
    let mut blocks: Vec<String> = Vec::new();
    for AgendaDay { day, items } in agenda::build(notebooks, &Scope::new(from, days, today)) {
        if items.is_empty() {
            continue;
        }
        let mut block = format!("{day} {}{}", DAYS[day.weekday()][..3].to_uppercase(), if day == today { " (today)" } else { "" });
        for i in items {
            let id = ids.of_ref(&i.entry_ref);
            let time = i.time.map_or(String::new(), |t| format!("{t} "));
            let state = i.entry.state().map_or(String::new(), |s| format!("{s} "));
            let late = match (i.days_late, i.days_left) {
                (late, _) if late > 0 => format!(" ({late} days late)"),
                (_, left) if left > 0 => format!(" (due in {left} days)"),
                _ => String::new(),
            };
            block += &format!("\n  [{id}] {time}{}: {state}{}{late} in {}", i.kind, i.entry.title(), i.entry_ref.notebook);
        }
        blocks.push(block);
    }
    or(blocks.join("\n"), "Nothing is planned for these days.")
}

pub(super) fn short(text: String) -> String {
    if utf16_len(&text) <= MAX_RESULT {
        return text;
    }
    format!("{}\n(The rest is cut. Use search or read_entry to see more.)", &text[..byte_at(&text, MAX_RESULT)])
}
