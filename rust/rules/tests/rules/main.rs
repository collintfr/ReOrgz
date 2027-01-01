//! Tests for every decision that the app and the server make.

#[path = "../../../orgzly/tests/make.rs"]
mod make;

mod agenda;
mod alarms;
mod calendar;
mod desktop;
mod looks;
mod recognition;
mod sync;
mod thoughty;

use make::{Make, at, day};
use orgzly::{Date, DateTime, Document, Entry, Heading, Plan, RepeatKind, Repeater, Time, TimeUnit, Timestamp};
use rules::Notebook;

fn today() -> Date {
    day(2026, 12, 23)
}

fn now() -> DateTime {
    at(today(), 10, 0)
}

fn days_on(days: i64) -> Date {
    today().plus_days(days).unwrap()
}

fn own(words: &[&str]) -> Vec<String> {
    words.iter().map(|w| (*w).to_owned()).collect()
}

fn book(text: &str) -> Notebook {
    named("home.org", text)
}

fn named(name: &str, text: &str) -> Notebook {
    Notebook { name: name.to_owned(), doc: Document::parse(text) }
}

/// A date in the weeks around today.
fn near(m: &mut Make) -> Timestamp {
    let time = if m.chance(60) { Some(Time::new(m.below(24) as u32, m.below(60) as u32).unwrap()) } else { None };
    let kind = m.of(&[RepeatKind::FromDate, RepeatKind::NextFuture, RepeatKind::FromDone]);
    let repeater = Repeater { kind, value: 1 + m.below(3) as i32, unit: m.of(&[TimeUnit::Day, TimeUnit::Week, TimeUnit::Month]), habit_limit: None };
    Timestamp { time, repeater: if m.chance(40) { Some(repeater) } else { None }, ..Timestamp::on(days_on(m.below(80) as i64 - 40)) }
}

fn notebook(m: &mut Make, name: &str) -> Notebook {
    let mut level = 1;
    let entries = m.many(1, 6, |m| {
        let tags = ["alarm", "nag", "silent", "work"].into_iter().filter(|_| m.chance(25)).map(str::to_owned).collect();
        let title = m.of(&["Pay", "Call", "Plan"]).to_owned() + &m.below(4).to_string();
        let state = m.of(&[None, Some("TODO"), Some("TODO"), Some("DONE")]).map(str::to_owned);
        let mut e = Entry::create(Heading { level, state, priority: None, title, tags }, m.of(&["", "Some text"]));
        for plan in [Plan::Scheduled, Plan::Deadline] {
            if m.chance(50) {
                e = e.with_plan(plan, Some(&near(m)));
            }
        }
        if m.chance(20) {
            e = e.with_repeat_until(Some(days_on(m.below(70) as i64 - 10)));
        }
        if m.chance(20) {
            e = e.with_property("ALARM_LEAD", Some(m.of(&["10", "1h 1d", "soon"])));
        }
        if m.chance(15) {
            e = e.with_property("ALARM_DAYS", Some("mon fri"));
        }
        level = 1 + m.below(level + 1);
        e
    });
    named(name, &entries.iter().map(Entry::raw).collect::<String>())
}
