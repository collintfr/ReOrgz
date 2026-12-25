//! Finishing, repeating and archiving entries.

use std::collections::BTreeMap;

use crate::document::Document;
use crate::entry::{Entry, Heading, Plan};
use crate::text::{is_space, pad_end, pattern, split_lines, trim};
use crate::time::{Date, DateTime};
use crate::timestamp::{Timestamp, replace_active};

/// ReOrgz's own property names. Emacs keeps them and ignores them.
pub const REPEAT_UNTIL: &str = "REPEAT_UNTIL";
pub const LAST_REPEAT: &str = "LAST_REPEAT";

const ARCHIVE_TIME: &str = "ARCHIVE_TIME";
const ARCHIVE_FILE: &str = "ARCHIVE_FILE";
const ARCHIVE_OLPATH: &str = "ARCHIVE_OLPATH";
const ARCHIVE_PROPS: [&str; 6] = [ARCHIVE_TIME, ARCHIVE_FILE, ARCHIVE_OLPATH, "ARCHIVE_CATEGORY", "ARCHIVE_TODO", "ARCHIVE_ITAGS"];

pattern!(COUNT_COOKIE, r"\[(?:[0-9]*/[0-9]*|[0-9]*%)\]");
pattern!(CHECKBOX, r"(?s)\A({S}*(?:[-+*]|[0-9]+[.)]){S}+\[)([ xX\-])(\].*)\z");

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct StateChange {
    pub entry: Entry,
    pub repeated: bool,
}

impl Entry {
    /// The last day a repeating task may land on. Accepts a date with or without brackets.
    pub fn repeat_until(&self) -> Option<Date> {
        let value = self.property(REPEAT_UNTIL)?;
        match Timestamp::parse(value) {
            Some(t) => Some(t.date),
            None => Date::parse(&trim(value).chars().take(10).collect::<String>()),
        }
    }

    pub fn with_repeat_until(&self, date: Option<Date>) -> Entry {
        self.with_property(REPEAT_UNTIL, date.map(|d| Timestamp { active: false, ..Timestamp::on(d) }.to_string()).as_deref())
    }

    /// Every date in the entry that repeats.
    pub fn repeats(&self) -> Vec<Timestamp> {
        let plans = [self.scheduled(), self.deadline()].into_iter().flatten();
        plans.chain(self.events().into_iter().map(|e| e.from)).filter(Timestamp::repeats).collect()
    }

    /// The notebook file named in an archived entry.
    pub fn archived_from(&self) -> Option<&str> {
        self.property(ARCHIVE_FILE)
    }

    /// Changes the state of a task. Finishing a repeating task moves its dates and opens it again,
    /// unless the next date is past [`Entry::repeat_until`]. Follows Emacs' org-todo and org-auto-repeat-task.
    pub fn change_state(&self, state: Option<&str>, now: DateTime) -> StateChange {
        if state == self.state() {
            return StateChange { entry: self.clone(), repeated: false };
        }
        let finished = self.keywords().is_done(state);
        let finishing = finished && !self.is_done();
        let stamp = Timestamp::inactive(now);
        if let Some(state) = state.filter(|_| finishing && !self.repeats().is_empty()) {
            let next = self.shift_repeats(now);
            if self.repeat_until().is_none_or(|until| next.repeats().iter().any(|r| r.date <= until)) {
                // Org takes the first task word when a task repeats, unless the entry names another.
                let reopened = self
                    .property("REPEAT_TO_STATE")
                    .filter(|w| self.keywords().all().any(|k| k == w))
                    .or(self.keywords().todo.first().map(String::as_str))
                    .filter(|_| self.state().is_some());
                let from = self.state().map(|s| format!("\"{s}\"")).unwrap_or_default();
                let log = format!("- State {} from {} {stamp}", pad_end(&format!("\"{state}\""), 12), pad_end(&from, 12));
                let entry = next.with_state(reopened).with_plan(Plan::Closed, None).with_property(LAST_REPEAT, Some(&stamp.to_string())).with_log(&log);
                return StateChange { entry, repeated: true };
            }
        }
        let moved = self.with_state(state);
        let entry = if finishing {
            moved.with_plan(Plan::Closed, Some(&stamp))
        } else if finished {
            moved
        } else {
            moved.with_plan(Plan::Closed, None)
        };
        StateChange { entry, repeated: false }
    }

    /// Moves every repeating date. A scheduled date that doesn't repeat no longer applies, so it goes.
    fn shift_repeats(&self, now: DateTime) -> Entry {
        let shift = |t: Timestamp| t.repeater.is_some().then(|| t.after_done(now));
        let mut result = self.clone();
        if let Some(scheduled) = self.scheduled() {
            result = result.with_plan(Plan::Scheduled, shift(scheduled).as_ref());
        }
        if let Some(next) = self.deadline().and_then(shift) {
            result = result.with_plan(Plan::Deadline, Some(&next));
        }
        let body = replace_active(result.body(), shift);
        result.with_title(&replace_active(self.title(), shift)).with_body(&body)
    }

    /// Ticks or clears the checkbox on `line` of the body, and updates the count in the title.
    pub fn toggle_checkbox(&self, line: usize) -> Entry {
        let mut lines: Vec<String> = split_lines(self.body()).into_iter().map(str::to_owned).collect();
        let Some(updated) = lines.get(line).and_then(|l| CHECKBOX.captures(l)).map(|c| format!("{}{}{}", &c[1], if &c[2] == " " { "X" } else { " " }, &c[3]))
        else {
            return self.clone();
        };
        lines[line] = updated;
        // Boxes at the edge count. If there are none, all of them count.
        let boxes: Vec<(bool, bool)> =
            lines.iter().filter_map(|l| CHECKBOX.captures(l)).map(|c| (!c[1].starts_with(is_space), c[2].eq_ignore_ascii_case("x"))).collect();
        let edge = boxes.iter().any(|b| b.0);
        let counted = boxes.iter().filter(|b| b.0 == edge);
        let (done, total) = (counted.clone().filter(|b| b.1).count(), counted.count());
        self.with_body(&lines.concat()).with_title(&with_count(self.title(), done, total))
    }
}

fn with_count(title: &str, done: usize, total: usize) -> String {
    COUNT_COOKIE
        .replace_all(
            title,
            |c: &regex::Captures| {
                if c[0].ends_with("%]") { format!("[{}%]", (done * 100).checked_div(total).unwrap_or(100)) } else { format!("[{done}/{total}]") }
            },
        )
        .into_owned()
}

/// Where archived entries go: a file name, and a heading inside it if the setting names one.
#[derive(Clone, Debug, PartialEq, Eq)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct ArchiveTarget {
    pub file_name: String,
    pub heading: Option<String>,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Archived {
    pub source: Document,
    pub archive: Document,
    /// The new place of the entry, in the file that it moved to.
    pub at: usize,
}

/// `archives` holds each archive file that changed. `stayed` counts finished entries with open tasks inside.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Swept {
    pub source: Document,
    pub archives: BTreeMap<String, Document>,
    pub moved: usize,
    pub stayed: usize,
}

fn split_path(file: &str) -> (&str, &str) {
    file.rsplit_once('/').unwrap_or(("", file))
}

fn is_same_heading(a: &Entry, b: &Entry) -> bool {
    a.state() == b.state() && a.title() == b.title()
}

fn archive_heading(title: &str) -> Entry {
    Entry::create(Heading { level: 1, state: None, priority: None, title: title.to_owned(), tags: Vec::new() }, "")
}

impl Document {
    /// Changes a state and updates the "[1/3]" count in the parent's title.
    pub fn change_state(&self, index: usize, state: Option<&str>, now: DateTime) -> Document {
        let updated = self.replace(index, self.entries()[index].change_state(state, now).entry);
        let Some(parent) = updated.parent_of(index) else { return updated };
        let entry = &updated.entries()[parent];
        if !COUNT_COOKIE.is_match(entry.title()) {
            return updated;
        }
        let children = updated.children_of(parent);
        let tasks = children.iter().map(|&i| &updated.entries()[i]).filter(|e| e.state().is_some());
        let title = with_count(entry.title(), tasks.clone().filter(|e| e.is_done()).count(), tasks.count());
        updated.replace(parent, entry.with_title(&title))
    }

    pub fn archive_target(&self, index: usize, file: &str) -> ArchiveTarget {
        let setting = self.inherited_property(index, "ARCHIVE").or_else(|| self.setting("ARCHIVE")).unwrap_or("%s_archive::");
        let (folder, name) = split_path(file);
        let (target, heading) = setting.split_once("::").unwrap_or((setting, ""));
        let target = target.replace("%s", name);
        let target = trim(&target);
        let heading = heading.replace("%s", file);
        let heading = trim(trim(&heading).trim_start_matches('*'));
        ArchiveTarget {
            // A target without a folder sits beside the notebook.
            file_name: match (target, folder) {
                ("", _) => file.to_owned(),
                (_, "") => target.to_owned(),
                _ => format!("{folder}/{target}"),
            },
            heading: (!heading.is_empty()).then(|| heading.to_owned()),
        }
    }

    /// The heading for archived notes, as this file reads it. In "* DONE tasks", the first word
    /// reads as a state and not as part of the title.
    fn archive_heading(&self, title: &str) -> Entry {
        let made = self.append(None, &[archive_heading(title)]);
        made.entries().last().expect("append adds an entry").clone()
    }

    /// Moves an entry and its children into the archive, and records where they came from.
    pub fn archive(&self, index: usize, file: &str, archive: Option<&Document>, now: DateTime) -> Archived {
        let target = self.archive_target(index, file);
        let root = &self.entries()[index];
        let mut path = self.path(index);
        path.pop();
        let path = path.iter().map(|t| t.replace('/', "\\/")).collect::<Vec<_>>().join("/");
        let mut tags = self.inherited_tags(index);
        tags.retain(|t| !root.tags().contains(t));
        let tags = tags.join(" ");
        let name = split_path(file).1;
        let category = self.inherited_property(index, "CATEGORY").or_else(|| self.setting("CATEGORY")).unwrap_or(name.strip_suffix(".org").unwrap_or(name));
        let some = |text: &'_ str| (!text.is_empty()).then(|| text.to_owned());
        let marked = root
            .with_property(ARCHIVE_TIME, Some(Timestamp::inactive(now).to_string().trim_matches(['[', ']'])))
            .with_property(ARCHIVE_FILE, Some(file))
            .with_property(ARCHIVE_OLPATH, some(&path).as_deref())
            .with_property("ARCHIVE_CATEGORY", Some(category))
            .with_property("ARCHIVE_TODO", root.state())
            .with_property("ARCHIVE_ITAGS", some(&tags).as_deref());
        let mut moved = self.subtree_entries(index).to_vec();
        moved[0] = marked;
        let source = self.remove(index);
        let same_file = target.file_name == file;
        let mut result = match archive {
            _ if same_file => source.clone(),
            Some(archive) => archive.clone(),
            None => Document::parse_with(&format!("#    -*- mode: org -*-\n\n\nArchived entries from file {file}\n\n\n"), self.defaults().clone()),
        };
        let parent = target.heading.map(|title| {
            let made = result.archive_heading(&title);
            result.entries().iter().position(|e| e.title() == title || is_same_heading(&made, e)).unwrap_or_else(|| {
                result = result.append(None, &[archive_heading(&title)]);
                result.entries().len() - 1
            })
        });
        let at = result.end(parent);
        result = result.append(parent, &moved);
        Archived { source: if same_file { result.clone() } else { source }, archive: result, at }
    }

    /// Moves every finished entry into its archive. One that still holds an open task stays.
    pub fn sweep(&self, file: &str, archives: &BTreeMap<String, Document>, now: DateTime) -> Swept {
        let mut swept = Swept { source: self.clone(), archives: BTreeMap::new(), moved: 0, stayed: 0 };
        let mut i = 0;
        while let Some(entry) = swept.source.entries().get(i) {
            let run = swept.source.subtree(i);
            // An archive can be a heading in this same file, so leave what is already there.
            if entry.property(ARCHIVE_TIME).is_some() {
                i = run.end;
                continue;
            }
            if !entry.is_done() || swept.source.entries()[run].iter().any(Entry::is_open) {
                swept.stayed += usize::from(entry.is_done());
                i += 1;
                continue;
            }
            let ArchiveTarget { file_name: target, heading } = swept.source.archive_target(i, file);
            // The heading itself can look finished. Moving it would make a new one each time.
            if target == file && heading.is_some_and(|h| is_same_heading(&swept.source.archive_heading(&h), entry)) {
                i += 1;
                continue;
            }
            let result = swept.source.archive(i, file, swept.archives.get(&target).or_else(|| archives.get(&target)), now);
            swept.source = result.source;
            if target != file {
                swept.archives.insert(target, result.archive);
            }
            swept.moved += 1;
        }
        swept
    }

    /// Moves an archived entry back under its old parent, or to the end of the notebook.
    pub fn restore(&self, index: usize, notebook: &Document) -> Archived {
        let root = &self.entries()[index];
        let wanted = root.property(ARCHIVE_OLPATH).map(split_titles);
        let parent = wanted.and_then(|path| (0..notebook.entries().len()).find(|&i| notebook.path(i) == path));
        let mut moved = self.subtree_entries(index).to_vec();
        moved[0] = ARCHIVE_PROPS.iter().fold(root.clone(), |e, name| e.with_property(name, None));
        Archived { source: notebook.append(parent, &moved), archive: self.remove(index), at: notebook.end(parent) }
    }
}

/// Splits at each "/" that has no "\" before it.
fn split_titles(path: &str) -> Vec<String> {
    let mut result = vec![String::new()];
    for part in path.split_inclusive('/') {
        let last = result.len() - 1;
        match part.strip_suffix('/') {
            Some(start) if start.ends_with('\\') => result[last] += part,
            Some(start) => {
                result[last] += start;
                result.push(String::new());
            }
            None => result[last] += part,
        }
    }
    result.into_iter().map(|t| t.replace("\\/", "/")).collect()
}
