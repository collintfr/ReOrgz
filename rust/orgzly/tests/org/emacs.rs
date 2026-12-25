//! Gives the same files to Emacs and to this library, and compares the results.

use std::sync::Arc;

use orgzly::{Date, Document, Entry, RepeatKind, Time, TimeUnit, Timestamp};
use proptest::collection::vec;
use proptest::prelude::any;
use proptest::strategy::{Strategy, ValueTree};
use proptest::test_runner::{Config, RngSeed, TestRunner};

use crate::make::{Make, with};

fn cases<T>(count: usize, make: impl Fn(&mut Make) -> T) -> Vec<T> {
    let mut runner = TestRunner::new(Config { rng_seed: RngSeed::Fixed(2026), failure_persistence: None, ..Config::default() });
    (0..count).map(|_| with(&vec(any::<u8>(), 1200).new_tree(&mut runner).unwrap().current(), &make)).collect()
}

/// Returns `None` without Emacs. The Nix flake has it.
fn emacs(what: &str, cases: &[String]) -> Option<Vec<String>> {
    let folder = tempfile::tempdir().unwrap();
    for (i, text) in cases.iter().enumerate() {
        std::fs::write(folder.path().join(format!("{i:04}.case")), format!("{what}\n{text}")).unwrap();
    }
    let script = concat!(env!("CARGO_MANIFEST_DIR"), "/tests/org/compare.el");
    let run = std::process::Command::new("emacs").args(["--batch", "-Q", "-l", script]).arg(folder.path()).env("LANG", "C.UTF-8").output();
    let run = match run {
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => {
            assert!(std::env::var_os("CI").is_none(), "These tests need Emacs. Run them through the Nix flake.");
            return None;
        }
        run => run.unwrap(),
    };
    assert!(run.status.success(), "{}", String::from_utf8_lossy(&run.stderr));
    Some((0..cases.len()).map(|i| std::fs::read_to_string(folder.path().join(format!("{i:04}.out"))).unwrap()).collect())
}

#[test]
fn reads_entries_as_emacs_does() {
    let texts = cases(150, |m| m.org());
    let Some(theirs) = emacs("parse", &texts) else { return };
    let row = |e: &Entry| {
        let stamp = |s: Option<Timestamp>| s.map(|s| s.to_string()).unwrap_or_default();
        let tags = if e.tags().is_empty() { String::new() } else { format!(":{}:", e.tags().join(":")) };
        let priority = e.priority().map(String::from).unwrap_or_default();
        let (level, state, title, note) = (e.level(), e.state().unwrap_or(""), e.title(), e.property("NOTE").unwrap_or(""));
        format!("{level}\t{state}\t{priority}\t{title}\t{tags}\t{}\t{}\t{note}", stamp(e.scheduled()), stamp(e.deadline()))
    };
    for (text, expected) in texts.iter().zip(theirs) {
        assert_eq!(Document::parse(text).entries().iter().map(row).collect::<Vec<_>>().join("\n"), expected, "{text}");
    }
}

#[test]
fn finishes_tasks_as_emacs_does() {
    // Emacs reads the real clock, so the cases start from the real date.
    let clock = std::process::Command::new("date").arg("+%Y-%m-%d %H %M").output().unwrap().stdout;
    let clock = String::from_utf8(clock).unwrap();
    let [date, hour, minute] = clock.split_whitespace().collect::<Vec<_>>()[..] else { panic!("{clock}") };
    let (today, minute): (Date, u32) = (Date::parse(date).unwrap(), minute.parse().unwrap());
    let now = today.at(Time::new(hour.parse().unwrap(), minute).unwrap());
    let near = |m: &mut Make| {
        let mut s = m.stamp(80);
        s.date = today.plus_days(m.below(45) as i64 - 40).unwrap();
        s.time = s.time.and_then(|t| Time::new(t.hour() as u32, (minute + 30) % 60));
        s.delay = None;
        // The result depends on the minute that Emacs runs, so other tests cover this rule.
        s.repeater = s.repeater.filter(|r| r.kind != RepeatKind::FromDone || r.unit != TimeUnit::Hour);
        s
    };
    let texts = cases(250, |m| {
        let mut dates = vec![format!("DEADLINE: {}", near(m)), format!("SCHEDULED: {}", near(m))];
        let first = m.below(2);
        dates.swap(0, first);
        dates.truncate(1 + m.below(2));
        format!("* TODO Item\n{}\nSome text{}\n", dates.join(" "), m.of(&["", " <2026-01-31 Sat +1m>"]))
    });
    let Some(theirs) = emacs("done", &texts) else { return };
    let facts = |e: &Entry| {
        let last = e.property("LAST_REPEAT").and_then(Timestamp::parse).map(|s| s.date);
        let logged = e.body().contains("State \"DONE\"");
        let state = e.state().map(str::to_owned);
        (state, e.scheduled(), e.deadline(), e.events(), e.closed().map(|c| c.date), last, logged, e.text().ends_with("text"))
    };
    for (text, expected) in texts.iter().zip(theirs) {
        let mine = Entry::parse(text, &Arc::default()).change_state(Some("DONE"), now).entry;
        assert_eq!(facts(&mine), facts(&Entry::parse(&expected, &Arc::default())), "At {now}:\n{text}\nEmacs:\n{expected}\nReOrgz:\n{}", mine.raw());
    }
}
