use std::collections::BTreeSet;

use orgzly::{Date, DateTime};
use rules::agenda::DateKind;
use rules::alarms::{self, AlarmLine, NotifyRule, NotifyStyle, ReminderSettings, Ring, StopMethod};
use rules::ringing::{AlarmEffect, AlarmEvent, AlarmState, Later, NumbersTask, Proof, SliderTask, WaysOut};

use crate::make::{Make, at, each};
use crate::{book, days_on, named, notebook, now, own, today};

fn plan(text: &str, settings: &ReminderSettings) -> Vec<Ring> {
    alarms::build(&[book(text)], now(), settings, 3)
}

fn planned(text: &str) -> AlarmState {
    AlarmState { planned: plan(text, &ReminderSettings::default()), ..AlarmState::new(now()) }
}

fn step(state: &AlarmState, event: AlarmEvent, at: DateTime) -> (AlarmState, Vec<AlarmEffect>) {
    state.clone().step(event, at, 10, &WaysOut::default())
}

fn minutes(n: i64) -> DateTime {
    now().plus_minutes(n).unwrap()
}

#[test]
fn rings_are_in_the_future_in_order_and_stop_when_the_repeat_ends() {
    each(1000, |m| {
        let settings = ReminderSettings::default();
        let n = notebook(m, "home.org");
        let books = std::slice::from_ref(&n);
        let rings = alarms::build(books, now(), &settings, 3);
        assert!(rings.is_sorted_by_key(|r| r.at));
        for r in &rings {
            let e = &n.doc.entries()[n.find(&r.entry_ref).unwrap()];
            assert!(r.at > now() && !e.is_done());
            let own_date = [e.scheduled(), e.deadline()].into_iter().flatten().any(|s| s.date == r.due.date);
            assert!(own_date || e.repeat_until().is_none_or(|end| r.due.date <= end));
            assert_eq!(e.tags().iter().any(|t| t == "alarm"), r.style == NotifyStyle::Alarm);
            assert!(e.property("ALARM_DAYS").is_none() || [0, 4].contains(&r.due.date.weekday()));
        }
        // The list of alarms shows every open note with an alarm, and the time when each one really rings next.
        let lines = alarms::list(books, now(), &settings);
        assert_eq!(lines.len(), n.doc.entries().iter().filter(|e| !e.is_done() && e.tags().iter().any(|t| t == "alarm")).count());
        for AlarmLine { entry_ref, next, .. } in &lines {
            let first = rings.iter().find(|r| r.style == NotifyStyle::Alarm && r.entry_ref == *entry_ref);
            assert_eq!(next.as_ref().map(|r| r.at), first.map(|r| r.at));
        }
        // Turned off, an alarm keeps its settings and stays quiet.
        let raw = n.doc.entries().iter().map(|e| e.with_property("ALARM_OFF", Some("t")).raw().to_owned()).collect::<String>();
        let off = [named("home.org", &raw)];
        assert!(alarms::build(&off, now(), &settings, 3).iter().all(|r| r.style != NotifyStyle::Alarm));
        let quiet = alarms::list(&off, now(), &settings);
        assert!(quiet.len() == lines.len() && quiet.iter().all(|l| alarms::is_off(&l.entry) && l.next.is_none()));
    });
}

#[test]
fn an_alarm_rings_at_the_deadline_then_the_scheduled_time_then_the_event() {
    let due = |text: &str| plan(text, &ReminderSettings::default()).into_iter().map(|r| (r.kind, r.due)).collect::<Vec<_>>();
    let (s, d, e) = ("SCHEDULED: <2026-12-24 Thu 08:00>", "DEADLINE: <2026-12-25 Fri 09:00>", "<2026-12-26 Sat 10:00>");
    let (scheduled, deadline, event) =
        ((DateKind::Scheduled, at(days_on(1), 8, 0)), (DateKind::Deadline, at(days_on(2), 9, 0)), (DateKind::Event, at(days_on(3), 10, 0)));
    assert_eq!(due(&format!("* TODO A :alarm:\n{s} {d}\n{e}\n")), [deadline]);
    assert_eq!(due(&format!("* TODO A :alarm:\n{s}\n{e}\n")), [scheduled]);
    assert_eq!(due(&format!("* TODO A :alarm:\n{e}\n")), [event]);
    for (place, expected) in [("scheduled", vec![scheduled]), ("deadline", vec![deadline]), ("event", vec![event]), ("all", vec![scheduled, deadline, event])] {
        assert_eq!(due(&format!("* TODO A :alarm:\n{s} {d}\n:PROPERTIES:\n:ALARM_AT: {place}\n:END:\n{e}\n")), expected);
    }
}

#[test]
fn styles_come_from_tags_then_rules_then_the_default() {
    let work = NotifyRule { tag: "work".to_owned(), notebook: String::new(), style: NotifyStyle::Persistent, lead_minutes: vec![30] };
    let home = NotifyRule { tag: String::new(), notebook: "home".to_owned(), style: NotifyStyle::Silent, lead_minutes: vec![0] };
    let settings = ReminderSettings { rules: vec![work, home], ..ReminderSettings::default() };
    let ring = |tags: &str| plan(&format!("* TODO A {tags}\nDEADLINE: <2026-12-24 Thu>\n"), &settings).remove(0);
    assert_eq!(ring(":work:nag:").style, NotifyStyle::Nag);
    assert_eq!((ring(":work:").style, ring(":work:").at), (NotifyStyle::Persistent, at(days_on(1), 8, 30)));
    assert_eq!(ring("").style, NotifyStyle::Silent);
    assert_eq!(ring(":notify:").style, NotifyStyle::Standard);
    let child = plan("* A :alarm:\n** TODO B\nDEADLINE: <2026-12-24 Thu>\n", &ReminderSettings::default());
    assert_eq!(child.iter().map(|r| r.style).collect::<Vec<_>>(), [NotifyStyle::Standard]);
}

#[test]
fn stop_methods_read_back_as_written_and_accept_only_their_own_proof() {
    let all = [
        StopMethod::Button,
        StopMethod::Code { name: "Kitchen".to_owned() },
        StopMethod::Thing { category: "toothbrush".to_owned() },
        StopMethod::Items { names: own(&["Pills", "Tea"]) },
        StopMethod::Slider,
        StopMethod::Numbers,
        StopMethod::WrittenReason,
    ];
    let proofs = [
        Proof::Pressed,
        Proof::Scanned("kitchen".to_owned()),
        Proof::Seen("toothbrush".to_owned()),
        Proof::SeenItems(own(&["pills", "TEA", "x"])),
        Proof::SliderMatched,
        Proof::NumbersTapped,
        Proof::ReasonWritten,
    ];
    let only_numbers = WaysOut { slider: false, reason: false, ..WaysOut::default() };
    let nothing = WaysOut { numbers: false, ..only_numbers.clone() };
    for (i, method) in all.iter().enumerate() {
        assert_eq!(StopMethod::parse(Some(&method.text())).as_ref(), Some(method));
        for (j, proof) in proofs.iter().enumerate() {
            // Only an alarm that needs the camera has another way out, and only one that the user allows.
            assert_eq!(method.accepts(proof, &only_numbers), j == i || method.uses_camera() && j == 5);
            // With no way out allowed, all of them work, so that an alarm can always stop.
            assert_eq!(method.accepts(proof, &nothing), j == i || method.uses_camera() && j >= 4);
        }
    }
    assert!(["code:", "object:spaceship", "item: ,", "magic"].iter().all(|t| StopMethod::parse(Some(t)).is_none()));
    assert!(!all[3].accepts(&Proof::SeenItems(own(&["Pills"])), &WaysOut::default()));
    assert!(all[1].is_on_phone(&own(&["kitchen"]), &[]) && !all[1].is_on_phone(&[], &[]) && !all[3].is_on_phone(&[], &own(&["tea"])));
}

#[test]
fn the_slider_and_numbers_end_only_after_every_correct_step() {
    each(300, |m| {
        let value = |m: &mut Make| 1 + m.below(100) as i32;
        let matches = 1 + m.below(11) as i32;
        let mut slider = SliderTask { target: value(m), left: matches };
        let mut numbers = NumbersTask::new((1..=25).rev().collect());
        let (mut good, mut right) = (0, 0);
        for _ in 0..120 {
            let v = if m.chance(50) { slider.target } else { value(m) };
            good += i32::from(v == slider.target && !slider.is_done());
            slider = slider.release(v, value(m));
            assert_eq!(slider.is_done(), good >= matches);
            let n = if m.chance(50) { numbers.next } else { 1 + m.below(25) as i32 };
            right += i32::from(n == right + 1 && right < 25);
            numbers = numbers.tap(n);
            assert_eq!(numbers.is_done(), right == 25);
        }
    });
}

#[test]
fn early_warnings_and_weekdays_read_back_as_written() {
    for lead in [vec![0], vec![10, 60], vec![1440, 90]] {
        assert_eq!(alarms::parse_lead(&alarms::format_lead(&lead)), lead);
    }
    let days = BTreeSet::from([0, 6]);
    assert_eq!(alarms::parse_days(&alarms::format_days(&days).unwrap()), days);
    assert_eq!(alarms::format_days(&(0..7).collect()), None);
}

/// Lives through many days with random events and checks that no alarm is lost.
#[test]
fn every_alarm_rings_once_or_shows_as_missed() {
    each(60, |m| {
        let settings = ReminderSettings::default();
        let books = [notebook(m, "home.org")];
        let end = now().plus_days(20).unwrap();
        let rebuild = |s: &AlarmState| AlarmEvent::Changed(alarms::build(&books, s.handled, &settings, 3), s.snoozed.clone());
        let mut expected = alarms::build(&books, now(), &settings, 500);
        expected.retain(|r| r.style == NotifyStyle::Alarm && r.at <= end);

        let (mut state, mut time, mut seen) = (AlarmState::new(now()), now(), Vec::new());
        state.planned = alarms::build(&books, now(), &settings, 3);
        while time < end {
            let (alarm, notice) = state.next_wake();
            time = [alarm, notice].into_iter().flatten().min().unwrap_or(end).min(end);
            if m.chance(10) {
                time = time.plus_minutes(m.below(200) as i64).unwrap();
            }
            let first = if m.chance(60) { rebuild(&state) } else { AlarmEvent::Tick };
            for i in 0..18 {
                let event = match i {
                    0 => first.clone(),
                    1 => rebuild(&state),
                    i if i % 2 == 0 => AlarmEvent::Stop(Proof::ReasonWritten),
                    _ => AlarmEvent::Stop(Proof::Pressed),
                };
                let (next, effects) = step(&state, event, time);
                // The app can close after any step, so the state must read back the same.
                state = serde_json::from_str(&serde_json::to_string(&next).unwrap()).unwrap();
                assert_eq!(state, next);
                seen.extend(effects.into_iter().filter_map(|e| match e {
                    AlarmEffect::StartRinging(r) | AlarmEffect::ShowMissed(r) if r.at <= end => Some(r),
                    _ => None,
                }));
            }
            assert_eq!(state.ringing, None);
        }
        let sorted = |mut rings: Vec<Ring>| {
            rings.sort_by_key(|r| (r.at, r.key()));
            rings
        };
        assert_eq!(sorted(seen), sorted(expected));
    });
}

const PILLS: &str = "* TODO Pills :alarm:\nDEADLINE: <2026-12-23 Wed 11:00>\n:PROPERTIES:\n:ALARM_DISMISS: code:Kitchen\n:END:\n";

#[test]
fn an_alarm_stops_only_with_the_right_proof_and_snooze_rings_again() {
    let (ringing, _) = step(&planned(PILLS), AlarmEvent::Tick, minutes(60));
    assert_eq!(step(&ringing, AlarmEvent::Stop(Proof::Pressed), now()), (ringing.clone(), vec![]));
    let (after, effects) = step(&ringing, AlarmEvent::Stop(Proof::Scanned("Kitchen".to_owned())), now());
    assert_eq!((after.ringing, effects), (None, vec![AlarmEffect::StopRinging]));

    // Quiet works once for each ring.
    let (quiet, first) = step(&ringing, AlarmEvent::AskQuiet, minutes(60));
    assert_eq!(first.len(), 1);
    assert!(step(&quiet, AlarmEvent::AskQuiet, minutes(60)).1.is_empty());
    let (snoozed, _) = step(&quiet, AlarmEvent::Snooze, minutes(60));
    assert_eq!((&snoozed.ringing, snoozed.next_wake().0), (&None, Some(minutes(70))));
    let (again, effects) = step(&snoozed, AlarmEvent::Tick, minutes(70));
    assert!(matches!(effects[..], [AlarmEffect::StartRinging(_)]) && !again.quiet_used);
}

#[test]
fn a_second_alarm_waits_for_the_first() {
    let two = planned(&(PILLS.to_owned() + "* TODO Tea :alarm:\nDEADLINE: <2026-12-23 Wed 11:00>\n"));
    let (state, effects) = step(&two, AlarmEvent::Tick, minutes(60));
    assert_eq!((effects.len(), state.waiting.len()), (1, 1));
    let first = state.ringing.as_ref().unwrap();
    let proof = if first.stop == StopMethod::Button { Proof::Pressed } else { Proof::ReasonWritten };
    let (next, more) = step(&state, AlarmEvent::Stop(proof), minutes(60));
    assert_eq!((next.ringing.as_ref(), more.len()), (state.waiting.first(), 2));
}

#[test]
fn a_repeating_notification_comes_back_until_you_act_or_finish_the_task() {
    let (mut state, _) = step(&planned("* TODO Call :nag:\nDEADLINE: <2026-12-23 Wed 11:00>\n"), AlarmEvent::Tick, minutes(60));
    for i in 1..=3 {
        let (next, effects) = step(&state, AlarmEvent::Tick, minutes(60 + 10 * i));
        assert!(matches!(effects[..], [AlarmEffect::Notify(_)]));
        state = next;
    }
    let key = state.nagging[0].ring.key();
    assert!(step(&state, AlarmEvent::Seen(key.clone()), now()).0.nagging.is_empty());
    let (snoozed, _) = step(&state, AlarmEvent::SnoozeNotification(key, 30), minutes(120));
    assert_eq!((snoozed.next_wake().1, snoozed.nagging.len()), (Some(minutes(150)), 0));
}

#[test]
fn a_date_without_a_time_rings_at_the_time_for_whole_days() {
    let _: Date = today();
    let ring = plan("* TODO A :alarm:\nDEADLINE: <2026-12-24 Thu>\n", &ReminderSettings::default()).remove(0);
    assert_eq!((ring.due, ring.all_day), (at(days_on(1), 9, 0), true));
}

/// What the app does after a change in the notes.
fn replan(state: &AlarmState, text: &str, at: DateTime) -> (AlarmState, Vec<AlarmEffect>) {
    let books = [book(text)];
    let snoozed: Vec<Later> = state.snoozed.iter().filter(|l| alarms::is_live(&books, &l.ring)).cloned().collect();
    step(state, AlarmEvent::Changed(alarms::build(&books, state.handled, &ReminderSettings::default(), 3), snoozed), at)
}

#[test]
fn you_can_skip_one_ring_and_finishing_early_ends_a_snooze() {
    // It rings each day at 13:00, and now is 10:00.
    let daily = "* TODO Pills :alarm:\nDEADLINE: <2026-12-23 Wed 13:00 +1d>\n";
    let (today, tomorrow) = (minutes(180), at(days_on(1), 13, 0));
    let (state, _) = replan(&AlarmState::new(now()), daily, now());
    assert_eq!(state.next_wake(), (Some(today), Some(minutes(120))));
    let (told, effects) = step(&state, AlarmEvent::Tick, minutes(120));
    assert!(matches!(&effects[..], [AlarmEffect::Soon(r)] if r.at == today));
    assert!(step(&told, AlarmEvent::Tick, minutes(121)).1.is_empty());

    // The phone skips at once, also when it can't open the notes yet.
    let (skipped, effects) = step(&told, AlarmEvent::Skip(told.told[0].clone()), minutes(125));
    assert!(matches!(effects[..], [AlarmEffect::RemoveSoon(_)]));
    assert_eq!(skipped.next_wake().0, Some(tomorrow));
    let note = book(daily);
    let once = alarms::skip(&note.doc.entries()[0], today, now());
    let (written, _) = replan(&told, once.raw(), minutes(125));
    assert_eq!((written.next_wake().0, &written.planned[0]), (Some(tomorrow), &skipped.planned[0]));
    let line = alarms::list(&[book(once.raw())], now(), &ReminderSettings::default()).remove(0);
    assert_eq!((line.next.unwrap().at, line.skipped), (tomorrow, vec![today]));
    // A second skip keeps the first one, and old skips go away.
    assert_eq!(alarms::skip(&once, tomorrow, now()).property("ALARM_SKIP"), Some("2026-12-23T13:00 2026-12-24T13:00"));
    assert_eq!(alarms::skip(&once, tomorrow, minutes(200)).property("ALARM_SKIP"), Some("2026-12-24T13:00"));

    // A snoozed alarm rings again only while its task is open for that day.
    let once = "* TODO Tea :alarm:\nDEADLINE: <2026-12-23 Wed 11:00>\n";
    for text in [once, &once.replace(">", " +1d>")] {
        let (ringing, _) = step(&replan(&AlarmState::new(now()), text, now()).0, AlarmEvent::Tick, minutes(60));
        let (snoozed, _) = step(&ringing, AlarmEvent::Snooze, minutes(60));
        assert_eq!(replan(&snoozed, text, minutes(61)).0.snoozed.len(), 1);
        let done = book(text).doc.change_state(0, Some("DONE"), minutes(62)).text();
        assert!(replan(&snoozed, &done, minutes(62)).0.snoozed.is_empty());
    }
}

#[test]
fn a_locked_alarm_rings_whatever_you_change() {
    let wake = "* TODO Wake up :alarm:\nDEADLINE: <2026-12-23 Wed 15:00 ++1d>\n:PROPERTIES:\n:ALARM_DISMISS: numbers\n:ALARM_LOCK: 3h\n:END:\n";
    let (rings, locks) = (minutes(300), minutes(120));
    let done = book(wake).doc.change_state(0, Some("DONE"), minutes(130)).text();
    let skipped = alarms::skip(&book(wake).doc.entries()[0], rings, now()).raw().to_owned();
    let ways_around = [
        String::new(),
        done,
        skipped,
        wake.replace("15:00", "16:30"),
        wake.replace("numbers", "none"),
        wake.replace("3h", "0"),
        wake.replace("Wake up", "Sleep"),
        wake.replace(":END:", ":ALARM_OFF: t\n:END:"),
        wake.replace(" :alarm:", ""),
    ];
    let (state, _) = replan(&AlarmState::new(now()), wake, now());
    // The notice comes an hour before the lock, and goes away when the lock starts.
    assert_eq!(state.next_wake().1, Some(minutes(60)));
    let (told, _) = step(&state, AlarmEvent::Tick, minutes(60));
    assert_eq!(told.next_wake().1, Some(locks));
    assert!(matches!(step(&told, AlarmEvent::Tick, locks).1[..], [AlarmEffect::RemoveSoon(_)]));
    let at_time = |s: &AlarmState| {
        let (s, _) = step(s, AlarmEvent::Tick, rings);
        let same = s.ringing.iter().chain(&s.waiting).filter(|r| r.at == rings).count();
        s.ringing.map(|r| (r.stop, same))
    };
    for text in &ways_around {
        let (later, _) = replan(&replan(&told, text, minutes(130)).0, text, minutes(140));
        let (later, _) = step(&later, AlarmEvent::Skip(told.told[0].clone()), minutes(150));
        assert_eq!(at_time(&later), Some((StopMethod::Numbers, 1)), "{text}");
        // Before the lock starts, the user can still change everything.
        let early = at_time(&replan(&told, text, minutes(110)).0);
        assert!(early.is_none_or(|(stop, _)| stop == StopMethod::Button || text.contains("LOCK: 0") || text.contains("Sleep")), "{text}");
    }
    // A mistake in an alarm from after the start of its lock is easy to fix.
    let (new, _) = replan(&AlarmState::new(locks), wake, minutes(130));
    assert!(new.locked_rings(minutes(140)).is_empty());
    assert_eq!(at_time(&replan(&new, "", minutes(140)).0), None);
}
