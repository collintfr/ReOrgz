//! Answers the cases about the smaller rules with the Rust copy. `kotlin/Parts.kt` does the same
//! with `:core`.

use orgzly::DateTime;
use rules::recognition::confirmation::{COCO, Confirmation, LABEL_TEXT};
use rules::recognition::label_text;
use rules::recognition::written_reason::{self, Issue};
use rules::ringing::{AlarmEffect, AlarmEvent, AlarmState, Later, NumbersTask, Proof, SliderTask, WaysOut};
use rules::sync::{self, Failure, FileAction, Health, Outcome, Shared, Trigger};
use rules::{DateKind, EntryRef, Ring, StopMethod, colors, updates};

use crate::answer::{ITEM, PART, list, listed, moment, name, or_null, read, show};
use crate::rules::STYLES;

pub fn colors(out: &mut Vec<String>, a: i32, b: i32) {
    out.push(format!("hue: {}", or_null(colors::hue(a))));
    out.push(format!("contrast: {}", colors::contrast(a, b).to_bits() as i64));
    let beside = colors::thoughty_beside(a);
    out.push(format!("beside: {} {}", beside.on(true), beside.on(false)));
    use colors::*;
    let shades = [TODO, OTHER_STATE, DONE, LATE, THOUGHTY, THOUGHTY_SPARE, FRESH, LATE_BACK, LATE_ROW, SELECTED, ALONGSIDE];
    let shades = shades.into_iter().chain(NOTEBOOKS.map(|n| n.1)).map(|s| format!("{} {}", s.dark, s.light));
    let fixed = [DELETE, ON_DELETE, ARCHIVE, ON_ARCHIVE].map(|c| c.to_string());
    out.push(format!("fixed: {}", listed(shades.chain(fixed).chain(NOTEBOOKS.map(|n| n.0.to_owned())))));
}

const FAILURES: [Failure; 4] = [Failure::Unreachable, Failure::Server, Failure::SignIn, Failure::Setup];
const ACTIONS: [FileAction; 8] = [
    FileAction::Nothing,
    FileAction::Upload,
    FileAction::Create,
    FileAction::Download,
    FileAction::Merge,
    FileAction::DeleteThere,
    FileAction::DeleteHere,
    FileAction::Forget,
];

pub fn sync(out: &mut Vec<String>, a: &[String]) {
    out.push(format!("conflict: {}", show(sync::conflict_of(&a[0]))));
    let known = Shared { hash: "a".to_owned(), revision: "1".to_owned() };
    let mut plan = Vec::new();
    for shared in [None, Some(&known)] {
        for here in [None, Some("a"), Some("b")] {
            plan.extend([None, Some("1"), Some("2")].map(|there| name(sync::decide(shared, here, there))));
        }
    }
    out.push(format!("plan: {}", listed(plan)));
    let chosen: Vec<FileAction> = list(&a[1]).iter().map(|i| ACTIONS[i.parse::<usize>().unwrap()]).collect();
    out.push(format!("mistake: {}", sync::looks_like_mistake(&chosen)));
    let mut health = Health::default();
    let mut now = 1_000_000;
    for step in &a[2..] {
        let s: Vec<&str> = step.split(ITEM).collect();
        now += s[0].parse::<i64>().unwrap();
        let outcome = match s[1] {
            "4" => Outcome::Success,
            i => Outcome::Failed {
                kind: FAILURES[i.parse::<usize>().unwrap()],
                detail: s[2].to_owned(),
                retry_after_seconds: read(s[3]).map(|r| r.parse().unwrap()),
            },
        };
        health = health.after(&outcome, now, s[4].parse::<f64>().unwrap() / 100.0);
        let later = now + s[5].parse::<i64>().unwrap();
        let h = &health;
        let facts = format!("{} {} {} {} {} {}", h.failures, show(h.failing_since), h.next_try, show(h.last_success), show(h.last_failure.map(name)), h.detail);
        let runs = [Trigger::You, Trigger::Edit, Trigger::Timer, Trigger::NetworkBack].map(|t| h.may_run(t, later));
        out.push(format!("health: {}", [facts, listed(runs), name(h.notice(later))].join(ITEM)));
    }
}

pub fn update(out: &mut Vec<String>, answer: &str, current: &str) {
    let facts = |u: updates::Update| [u.version, u.notes, u.url, u.size.to_string(), u.sha256].join(ITEM);
    out.push(format!("update: {}", updates::find(answer, current).map_or("unreadable".to_owned(), |u| show(u.map(facts)))));
    out.push(format!("newer: {}", updates::is_newer(answer, current)));
}

fn proof(text: &str) -> Proof {
    let p: Vec<String> = text.split('\u{3}').map(str::to_owned).collect();
    match p[0].as_str() {
        "pressed" => Proof::Pressed,
        "scanned" => Proof::Scanned(p[1].clone()),
        "seen" => Proof::Seen(p[1].clone()),
        "items" => Proof::SeenItems(p[1..].to_vec()),
        "slider" => Proof::SliderMatched,
        "numbers" => Proof::NumbersTapped,
        _ => Proof::ReasonWritten,
    }
}

fn entry_ref(title: &str) -> EntryRef {
    EntryRef { notebook: "a.org".to_owned(), path: vec![title.to_owned()], copy: 0 }
}

fn rings(text: &str, base: DateTime) -> Vec<Ring> {
    let ring = |r: &str| {
        let p: Vec<&str> = r.split('\u{3}').collect();
        let at = base.plus_minutes(p[2].parse().unwrap()).unwrap();
        Ring {
            entry_ref: entry_ref(p[0]),
            kind: [DateKind::Scheduled, DateKind::Deadline, DateKind::Event][p[1].parse::<usize>().unwrap()],
            at,
            due: at,
            all_day: false,
            style: STYLES[p[3].parse::<usize>().unwrap()],
            stop: StopMethod::parse(Some(p[4])).unwrap_or(StopMethod::Button),
            sound: String::new(),
            snooze_minutes: p[5].parse().unwrap(),
            has_task: false,
        }
    };
    text.split(PART).filter(|r| !r.is_empty()).map(ring).collect()
}

fn brief(r: &Ring) -> String {
    format!("{} {} {} {} {}", r.entry_ref.title(), r.kind as usize, r.at, name(r.style), r.stop.text())
}

pub fn ringing(out: &mut Vec<String>, a: &[String]) {
    let base = moment(&a[0]);
    let w: Vec<&str> = a[1].split(' ').collect();
    let ways = WaysOut { slider: w[0] == "true", numbers: w[1] == "true", reason: w[2] == "true", ..WaysOut::default() };
    out.push(format!("offered: {}", listed(ways.offered().iter().map(StopMethod::text))));
    let mut state = AlarmState::new(base);
    let mut now = base;
    for event in &a[3..] {
        let e: Vec<&str> = event.split(ITEM).collect();
        now = now.plus_minutes(e[1].parse().unwrap()).unwrap();
        let key = entry_ref(e[2]).handle() + if e[3].is_empty() { "0" } else { e[3] };
        let plan = |after: DateTime| rings(e[4], base).into_iter().filter(|r| r.at > after).collect();
        if let ("stop", Some(r)) = (e[0], &state.ringing) {
            let (codes, items) = (["Kitchen".to_owned()], ["pills".to_owned(), "Vitamins".to_owned()]);
            out.push(format!("stop: {} {}", r.stop.uses_camera(), r.stop.is_on_phone(&codes, &items)));
        }
        let event = match e[0] {
            "changed" => AlarmEvent::Changed(&plan),
            "tick" => AlarmEvent::Tick,
            "snooze" => AlarmEvent::Snooze,
            "stop" => AlarmEvent::Stop(proof(e[4])),
            "quiet" => AlarmEvent::AskQuiet,
            "seen" => AlarmEvent::Seen(key),
            _ => AlarmEvent::SnoozeNotification(key, e[4].parse().unwrap()),
        };
        let (next, effects) = state.step(event, now, w[3].parse().unwrap(), &ways);
        state = next;
        let effect = |e: &AlarmEffect| match e {
            AlarmEffect::StartRinging(r) => format!("start {}", brief(r)),
            AlarmEffect::StopRinging => "stop".to_owned(),
            AlarmEffect::GoQuiet(seconds) => format!("quiet {seconds}"),
            AlarmEffect::Notify(r) => format!("notify {}", brief(r)),
            AlarmEffect::ShowMissed(r) => format!("missed {}", brief(r)),
            AlarmEffect::Remove(key) => format!("remove {key}"),
        };
        out.push(format!("effects: {}", listed(effects.iter().map(effect))));
        let later = |all: &[Later]| listed(all.iter().map(|l| format!("{} {}", l.at, brief(&l.ring))));
        let (alarm, other) = state.next_wake();
        let facts = [
            state.handled.to_string(),
            listed(state.planned.iter().map(brief)),
            later(&state.snoozed),
            later(&state.nagging),
            or_null(state.ringing.as_ref().map(brief)),
            listed(state.waiting.iter().map(brief)),
            state.quiet_used.to_string(),
            format!("({}, {})", or_null(alarm), or_null(other)),
        ];
        out.push(format!("state: {}", facts.join(ITEM)));
    }
    let codes: Vec<i32> = a[2].encode_utf16().map(i32::from).collect();
    let slider = codes.iter().fold(SliderTask { target: codes.len() as i32, left: 3 }, |s, c| s.release(c % 8, c % 5));
    let numbers = codes.iter().fold(NumbersTask::new(vec![2, 1, 3]), |n, c| n.tap(c % 5));
    out.push(format!("tasks: {} {} {} {} {}", slider.target, slider.left, slider.is_done(), numbers.next, numbers.is_done()));
}

pub fn label(out: &mut Vec<String>, a: &[String]) {
    let rules = label_text::Rules::default();
    let frames: Vec<Vec<String>> = a.iter().map(|f| label_text::tokens(&list(f))).collect();
    out.push(format!("tokens: {}", listed(frames.iter().map(listed))));
    let keywords = label_text::select_keywords(&frames, &rules);
    out.push(format!("keywords: {} {}", listed(&keywords), label_text::is_usable(&keywords, &rules)));
    for known in [&keywords, &frames[0]] {
        for frame in &frames {
            let verdict = label_text::verify(known, frame, &rules);
            out.push(format!("verify: {} {}", listed(&verdict.matched), verdict.verified));
        }
    }
}

pub fn confirm(out: &mut Vec<String>, a: &[String]) {
    let mut c = Confirmation::new(if a[0] == "0" { COCO } else { LABEL_TEXT });
    let mut at = 0;
    for step in &a[1..] {
        let (gap, confidence) = step.split_once(ITEM).unwrap();
        at += gap.parse::<i64>().unwrap();
        let seen = c.observe(read(confidence).map(|c| c.parse::<f32>().unwrap() / 100.0), at);
        out.push(format!("seen: {seen} {}", c.progress().to_bits() as i32));
    }
}

pub fn reason(out: &mut Vec<String>, text: &str, is_english: bool, min: usize) {
    let issue = |i: Issue| match i {
        Issue::TooShort(count) => format!("too_short {count}"),
        Issue::TooLong(count) => format!("too_long {count}"),
        Issue::OverusedWord(word) => format!("overused_word {word}"),
        other => name(other),
    };
    let issues = written_reason::check(text, is_english, min).into_iter().map(issue);
    out.push(format!("reason: {} {}", written_reason::words(text).len(), listed(issues)));
}
