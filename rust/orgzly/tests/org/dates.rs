use std::sync::Arc;

use orgzly::{Entry, Plan, RepeatKind, TimeRange, TimeUnit, Timestamp};

use crate::make::{at, day, each};

fn stamp(text: &str) -> Timestamp {
    Timestamp::parse(text).unwrap()
}

#[test]
fn a_printed_date_reads_back_the_same() {
    each(1000, |m| {
        let mut s = m.stamp(40);
        s.active = m.chance(50);
        if s.time.is_some() && m.chance(40) {
            s.end_time = Some(m.time());
        }
        assert_eq!(Timestamp::parse(&s.to_string()), Some(s));
    });
}

#[test]
fn finishing_a_task_moves_its_date_by_the_rule() {
    each(2000, |m| {
        let (s, now) = (m.stamp(100), m.moment());
        let Some(repeater) = &s.repeater else { return };
        let next = s.after_done(now);
        if repeater.kind == RepeatKind::FromDate {
            assert_eq!(next, s.shift(1));
        } else if repeater.unit != TimeUnit::Hour || repeater.kind == RepeatKind::NextFuture {
            assert!(next.start() > now);
        }
        assert!(repeater.kind == RepeatKind::FromDone || next.start() > s.start());
        assert_eq!((&next.repeater, next.time.is_none()), (&s.repeater, s.time.is_none()));

        let mut later = s.clone();
        while later.start() <= now {
            later = later.shift(1);
        }
        assert_eq!(s.next_after(now), if s.start() > now { s } else { later });
    });
}

#[test]
fn a_repeat_stops_at_its_end_date() {
    each(1000, |m| {
        let (s, now, until) = (m.stamp(100), m.moment(), m.date());
        if s.repeater.is_none() {
            return;
        }
        let entry = Entry::parse("* TODO Rent\n", &Arc::default()).with_plan(Plan::Scheduled, Some(&s)).with_repeat_until(Some(until));
        assert_eq!(entry.repeat_until(), Some(until));
        let done = entry.change_state(Some("DONE"), now);
        assert_eq!(done.repeated, done.entry.is_open());
        assert_eq!(done.repeated, s.after_done(now).date <= until);
        assert!(!done.repeated || done.entry.scheduled().unwrap().date <= until);
    });
}

#[test]
fn finishing_and_reopening_a_plain_task() {
    let now = at(day(2026, 12, 23), 10, 0);
    let e = Entry::parse("* TODO A\nDEADLINE: <2026-12-20 Sun>\n", &Arc::default());
    let done = e.change_state(Some("DONE"), now).entry;
    assert_eq!(done.raw(), "* DONE A\nCLOSED: [2026-12-23 Wed 10:00] DEADLINE: <2026-12-20 Sun>\n");
    assert_eq!(done.change_state(Some("TODO"), now).entry.raw(), e.raw());
}

#[test]
fn dates_that_do_not_exist_are_not_dates() {
    assert_eq!(Timestamp::parse("<2026-02-30 Mon>"), None);
    assert_eq!(Timestamp::parse("<2026-02-20 Fri 25:00>"), None);
    assert_eq!(stamp("<2026-02-01>").date, day(2026, 2, 1));
    assert_eq!(stamp("<2026-02-01 dim. 9:05>").to_string(), "<2026-02-01 Sun 09:05>");
}

#[test]
fn finds_dates_and_ranges_in_text() {
    let found = TimeRange::find_active("a <2026-01-01 Thu>--<2026-01-03 Sat> b [2026-01-02 Fri] c <2026-01-05 Mon>");
    assert_eq!(found.len(), 2);
    assert!(found[0].contains(day(2026, 1, 2)) && !found[0].contains(day(2026, 1, 4)));
}

/// The app used to hang when you finished the first of these tasks.
#[test]
fn repeats_at_the_edge() {
    let now = at(day(2026, 12, 23), 10, 0);
    assert_eq!(stamp("<2026-12-20 Sun ++1h>").after_done(now).to_string(), "<2026-12-23 Wed ++1h>");
    assert_eq!(stamp("<2026-01-01 Thu 10:00-11:30 +2h>").shift(1).to_string(), "<2026-01-01 Thu 12:00-13:30 +2h>");
    // The next date would be past the last year that the app knows.
    let far = stamp("<2026-12-20 Sun +2147483647y>");
    assert_eq!(far.after_done(now), far);
}

#[test]
fn a_warning_starts_before_the_date() {
    assert_eq!(stamp("<2026-01-15 Thu>").warning_date(14), day(2026, 1, 1));
    assert_eq!(stamp("<2026-01-15 Thu -3d>").warning_date(14), day(2026, 1, 12));
    assert_eq!(stamp("<2026-01-15 Thu -1m>").warning_date(14), day(2025, 12, 15));
}
