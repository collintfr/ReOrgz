//! Answers the cases about notebooks, the agenda and alarms with the Rust copy. `kotlin/Rules.kt`
//! does the same with `:core`.

use orgzly::{Document, Query, Time, Timestamp};
use rules::agenda::{self, Scope};
use rules::notebook::{find, find_handle, fresh, is_notebook};
use rules::{
    AgendaItem, DateKind, DayPart, EntryRef, LinkTarget, Notebook, NotifyRule, NotifyStyle, ReminderSettings, Ring, StopMethod, alarms, links, objects, recent,
};

use crate::answer::{ITEM, PART, date, list, listed, moment, name, or_null, read, show};

pub(crate) fn notebooks(a: &[String]) -> Vec<Notebook> {
    a.chunks(2).map(|c| Notebook { name: c[0].clone(), doc: Document::parse(&c[1]) }).collect()
}

fn shown(r: &EntryRef) -> String {
    [r.notebook.clone(), r.path.join(PART), r.copy.to_string()].join(ITEM)
}

pub fn books(out: &mut Vec<String>, a: &[String]) {
    let all = notebooks(&a[3..]);
    for n in &all {
        let facts = [n.label().to_owned(), show(n.color()), show(n.icon()), n.is_archive().to_string(), is_notebook(&n.name).to_string()];
        out.push(format!("notebook: {}", facts.join(ITEM)));
        let refs: Vec<EntryRef> = (0..n.doc.entries().len()).map(|i| n.entry_ref(i)).collect();
        out.push(format!("refs: {}", listed(refs.iter().map(|r| format!("{} {}", shown(r), r.handle())))));
        let found = |r: &EntryRef| {
            let by_handle = find_handle(&all, &r.handle()).map(|f| format!("{}{}", f.notebook.name, f.index));
            format!("{} {}", or_null(find(&all, r).map(|f| f.index)), or_null(by_handle))
        };
        out.push(format!("found: {}", listed(refs.iter().map(found))));
        out.push(format!("fresh: {}", listed(fresh(&all[0], n).iter().map(shown))));
    }
    let counts = recent::count_tags(&all);
    let used = list(&a[0]);
    out.push(format!("counts: {}", listed(counts.iter().map(|(tag, n)| format!("{tag} {n}")))));
    out.push(format!("rank: {}", recent::rank(&used, &counts, &a[1]).join(PART)));
    out.push(format!("rank all: {}", recent::rank(&used, &[], &a[1]).join(PART)));
    out.push(format!("recent: {}", recent::use_word(&used, &a[1]).join(PART)));
    for link in list(&a[2]) {
        out.push(match links::resolve(&link, &a[3], &all) {
            None => "link: none".to_owned(),
            Some(LinkTarget::Web(address)) => format!("link: web {address}"),
            Some(LinkTarget::Note(r)) => format!("link: note {}", shown(&r)),
            Some(LinkTarget::Book(name)) => format!("link: book {name}"),
            Some(LinkTarget::File(name)) => format!("link: file {name}"),
        });
    }
}

fn item(i: &AgendaItem) -> String {
    let kind = match i.kind {
        DateKind::Scheduled => "scheduled",
        DateKind::Deadline => "deadline",
        DateKind::Event => "event",
    };
    let numbers = format!("{} {} {} {}", i.repeats, i.is_future, i.days_late(), i.days_left());
    [shown(&i.entry_ref), kind.to_owned(), i.day.to_string(), i.due.to_string(), show(i.time), show(i.end_time), numbers, i.tags.join(PART)].join(ITEM)
}

pub fn agenda(out: &mut Vec<String>, a: &[String]) {
    let (from, today) = (date(&a[0]), date(&a[1]));
    let days: u32 = a[2].parse().unwrap();
    let query = read(&a[3]).map(Query::parse);
    let (every_date, show_done) = a[4].split_once(' ').unwrap();
    let show_done = show_done == "true";
    let coming: u32 = a[5].parse().unwrap();
    let all = notebooks(&a[6..]);
    let query = query.as_ref();
    let scope = Scope { query, every_date: every_date == "true", show_done, warning_days: i64::from(coming), ..Scope::new(from, days, today) };
    let built: Vec<String> = agenda::build(&all, &scope).iter().map(|(day, items)| format!("{day}: {}", listed(items.iter().map(item)))).collect();
    out.push(format!("agenda: {}", built.join("\n")));
    let page = agenda::page(&all, days, today, coming, query, show_done);
    out.push(format!("coming: {}", listed(page.coming.iter().map(item))));
    out.push(format!("late: {}", listed(page.late.iter().map(item))));
    for (day, parts) in page.days {
        let part = |p: &DayPart| match p {
            DayPart::NoTime => "no_time",
            DayPart::WithTime => "with_time",
            DayPart::Repeating => "repeating",
        };
        out.push(format!("{day}: {}", listed(parts.iter().map(|(p, items)| format!("{} {}", part(p), listed(items.iter().map(item)))))));
    }
    let to = from.plus_days(i64::from(days)).unwrap();
    for e in all.iter().flat_map(|n| n.doc.entries()) {
        for s in [e.scheduled(), e.deadline()].into_iter().flatten() {
            out.push(format!("preview: {}", listed::<Timestamp>(agenda::preview(&s, e.repeat_until(), 5))));
            out.push(format!("occurrences: {}", listed::<Timestamp>(agenda::occurrences(&s, from, to, e.repeat_until()))));
        }
    }
}

pub(crate) const STYLES: [NotifyStyle; 5] = [NotifyStyle::Silent, NotifyStyle::Standard, NotifyStyle::Persistent, NotifyStyle::Nag, NotifyStyle::Alarm];

fn ring(r: &Ring) -> String {
    let at = |t: orgzly::DateTime| format!("{}T{}", t.date, t.time);
    let last = format!("{} {} {}", r.snooze_minutes, r.has_task, r.key());
    [shown(&r.entry_ref), name(r.kind), at(r.at), at(r.due), r.all_day.to_string(), name(r.style), r.stop.text(), r.sound.clone(), last].join(ITEM)
}

fn leads(text: &str) -> Vec<i32> {
    list(text).iter().map(|l| l.parse().unwrap()).collect()
}

pub fn rings(out: &mut Vec<String>, a: &[String]) {
    let after = moment(&a[0]);
    let rule = |r: &str| {
        let p: Vec<&str> = r.split('\u{3}').collect();
        NotifyRule { tag: p[0].to_owned(), notebook: p[1].to_owned(), style: STYLES[p[2].parse::<usize>().unwrap()], lead_minutes: leads(p[3]) }
    };
    let p: Vec<&str> = a[3].split(ITEM).collect();
    let settings = ReminderSettings {
        all_day_time: Time::new(p[0].parse().unwrap(), p[1].parse().unwrap()).unwrap(),
        remind_scheduled: p[2] == "true",
        remind_deadlines: p[3] == "true",
        remind_events: p[4] == "true",
        style: STYLES[p[5].parse::<usize>().unwrap()],
        lead_minutes: leads(p[6]),
        rules: a[2].split(ITEM).filter(|r| !r.is_empty()).map(rule).collect(),
        snooze_minutes: p[7].parse().unwrap(),
        sound: "bell".to_owned(),
        ..ReminderSettings::default()
    };
    let all = notebooks(&a[4..]);
    out.push(format!("rings: {}", listed(alarms::build(&all, after, &settings, a[1].parse().unwrap()).iter().map(ring))));
    let line = |l: &rules::AlarmLine| {
        format!("{} {} {} {}", shown(&l.entry_ref), or_null(l.next.as_ref().map(ring)), alarms::is_off(&l.entry), alarms::is_plain(&l.entry))
    };
    out.push(format!("alarms: {}", listed(alarms::list(&all, after, &settings).iter().map(line))));
}

pub fn names(out: &mut Vec<String>, text: &str) {
    out.push(format!("stop: {}", show(StopMethod::parse(Some(text)).map(|s| s.text()))));
    out.push(format!("things: {}", objects::search(text).join(PART)));
    out.push(format!("thing: {}", show(objects::find(text))));
    let leads = alarms::parse_lead(text);
    out.push(format!("leads: {} {}", listed(&leads), alarms::format_lead(&leads)));
    let days = alarms::parse_days(text);
    out.push(format!("days: {} {}", listed(&days), show(alarms::format_days(&days))));
}
