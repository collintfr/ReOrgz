//! Rules that must always hold, and the problems that the comparison with Kotlin found.
//! These need no Kotlin, so they stay useful after the Kotlin copy is gone.

use std::collections::HashMap;
use std::sync::Arc;

use compare::make::Bytes;
use orgzly::{Date, Document, Keep, Plan, Property, Side, Time, Timestamp, diff, editing, merge};
use rules::Notebook;
use rules::thoughty::{Chat, ChatEffect, ChatEvent, Reply, Settings, Setup, Thoughty, ToolCall};

/// Runs a test on many texts. A failure names the seed that repeats it.
fn each(runs: u32, test: impl Fn(&mut Bytes)) {
    for seed in 0..runs {
        let mut state = u64::from(seed) << 8 | 1;
        let bytes: Vec<u8> = (0..900)
            .map(|_| {
                state = state.wrapping_mul(6_364_136_223_846_793_005).wrapping_add(1_442_695_040_888_963_407);
                (state >> 56) as u8
            })
            .collect();
        let result = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| test(&mut Bytes(&bytes))));
        assert!(result.is_ok(), "seed {seed} fails");
    }
}

fn raws(doc: &Document) -> Vec<String> {
    doc.entries().iter().map(|e| e.terminated().raw().to_owned()).collect()
}

fn at(year: i64, month: u32, day: u32, hour: u32) -> orgzly::DateTime {
    Date::new(year, month, day).unwrap().at(Time::new(hour, 0).unwrap())
}

#[test]
fn saving_an_unchanged_file_gives_the_same_bytes() {
    each(3000, |b| {
        let text = b.text();
        assert_eq!(Document::parse(&text).text(), text);
    });
}

#[test]
fn an_edit_changes_only_its_own_entry() {
    each(3000, |b| {
        let doc = Document::parse(&b.text());
        if doc.entries().is_empty() {
            return;
        }
        let i = b.below(doc.entries().len());
        let e = &doc.entries()[i];
        let body = b.text();
        let edited = e.with_title("New").with_plan(Plan::Scheduled, Some(&Timestamp::on(Date::EPOCH))).with_property("Kind", Some("a b")).with_text(&body);
        let after = Document::parse(&doc.replace(i, edited).text());
        assert_eq!(after.preamble().trim_end(), doc.preamble().trim_end());
        let (before, now) = (raws(&doc), raws(&after));
        assert_eq!(before.len(), now.len());
        assert!((0..now.len()).all(|j| j == i || before[j] == now[j]));
        assert_eq!(after.entries()[i].title(), "New");
        assert!(after.entries()[i].properties().contains(&Property { name: "Kind".to_owned(), value: "a b".to_owned() }));
    });
}

#[test]
fn both_sides_of_a_merge_see_the_same_conflicts() {
    each(3000, |b| {
        let case = b.merge_case();
        let (base, mine, theirs) = (case[2].strip_prefix('='), &case[3], &case[4]);
        let (none, words) = (HashMap::new(), Arc::default());
        let ab = merge(base, mine, theirs, &none, &words);
        let ba = merge(base, theirs, mine, &none, &words);
        assert_eq!(ab.conflicts.len(), ba.conflicts.len());
        assert_eq!(merge(base, mine, mine, &none, &words).text, **mine);
    });
}

#[test]
fn a_diff_rebuilds_both_texts() {
    each(1000, |b| {
        let (before, after) = (b.text(), b.text());
        let lines = diff::lines(&before, &after);
        let side = |skip: Side| lines.iter().filter(|l| l.side != skip).map(|l| l.text.clone()).collect::<Vec<_>>();
        let plain = |t: &str| t.split_inclusive('\n').map(|l| l.trim_end_matches(['\r', '\n']).to_owned()).collect::<Vec<_>>();
        assert_eq!((side(Side::Added), side(Side::Removed)), (plain(&before), plain(&after)));
    });
}

#[test]
fn colors_stay_inside_their_line() {
    each(2000, |b| {
        let text = b.text();
        assert!(editing::spans(&text, &Arc::default()).iter().all(|s| !text[s.range.clone()].contains('\n')));
    });
}

/// The app used to hang when you finished such a task.
#[test]
fn an_hourly_repeat_without_a_time_stops_at_today() {
    let stamp = Timestamp::parse("<2026-12-20 Sun ++1h>").unwrap();
    assert_eq!(stamp.after_done(at(2026, 12, 23, 10)).to_string(), "<2026-12-23 Wed ++1h>");
}

#[test]
fn a_date_past_the_last_year_stays_as_it_is() {
    let stamp = Timestamp::parse("<2026-12-20 Sun +2147483647y>").unwrap();
    assert_eq!(stamp.after_done(at(2026, 12, 23, 10)), stamp);
}

#[test]
fn a_merged_heading_reads_with_the_task_words_of_its_own_file() {
    let (mine, theirs) = ("#+TODO: A | B\n* DONE x\ny\n", "* DONE z\ny\n");
    let open = merge(None, mine, theirs, &HashMap::new(), &Arc::default());
    let both = open.conflicts.iter().map(|c| (c.id.clone(), Keep::Both)).collect();
    assert_eq!(merge(None, mine, theirs, &both, &Arc::default()).text, "#+TODO: A | B\n* DONE x / z\ny\n");
}

/// "Archive done notes" used to hang here, because the new heading also looked finished.
#[test]
fn an_archive_heading_can_start_with_a_finished_word() {
    let doc = Document::parse("#+ARCHIVE: ::* DONE tasks\n* DONE Pay\n* DONE Call\n* Garden\n");
    let swept = doc.sweep("home.org", &Default::default(), at(2026, 12, 23, 10));
    assert_eq!(swept.moved, 2);
    assert_eq!(swept.source.entries().iter().map(|e| e.title()).collect::<Vec<_>>(), ["Garden", "tasks", "Pay", "Call"]);
}

#[test]
fn archiving_says_where_the_entry_went() {
    each(3000, |b| {
        let doc = Document::parse(&b.org());
        if doc.entries().is_empty() {
            return;
        }
        let i = b.below(doc.entries().len());
        let done = doc.archive(i, "home.org", None, at(2026, 1, 1, 9));
        assert!(done.archive.entries()[done.at].property("ARCHIVE_TIME").is_some());
        let texts = |d: &Document, i: usize| d.subtree_entries(i).iter().skip(1).map(|e| e.text().trim_end().to_owned()).collect::<Vec<_>>();
        assert_eq!(texts(&done.archive, done.at), texts(&doc, i));
    });
}

/// Lets the model answer once with random calls. Returns the chat and what the app must do next.
fn one_answer(b: &mut Bytes, settings: &Settings, notebooks: &[Notebook]) -> (Chat, Vec<ChatEffect>) {
    let setup = Setup::default();
    let thoughty = Thoughty { notebooks, settings, now: at(2026, 1, 1, 9), setup: &setup };
    let ids: Vec<String> = notebooks.iter().flat_map(|n| (0..n.doc.entries().len()).map(|i| n.entry_ref(i).handle())).collect();
    let names: Vec<String> = notebooks.iter().map(|n| n.name.clone()).collect();
    let calls = (0..5).map(|i| {
        let (name, arguments) = b.call(&ids, &names);
        ToolCall { id: i.to_string(), name, arguments }
    });
    let reply = Reply { calls: calls.collect(), ..Reply::default() };
    let (chat, _) = thoughty.step(&Chat::default(), ChatEvent::Said { text: "Hi".to_owned(), note: String::new(), review: false });
    thoughty.step(&chat, ChatEvent::Replied(reply))
}

#[test]
fn thoughty_changes_nothing_before_you_approve() {
    each(3000, |b| {
        let notebooks = [Notebook { name: "home.org".to_owned(), doc: Document::parse(&b.org()) }];
        let (_, effects) = one_answer(b, &Settings::default(), &notebooks);
        // A reminder without a note changes no file, so it needs no approval.
        assert!(!effects.iter().any(|e| matches!(e, ChatEffect::Write(_) | ChatEffect::Schedule(_))));
    });
}

#[test]
fn the_model_never_sees_a_hidden_notebook() {
    each(3000, |b| {
        let secret = Document::parse("* TODO XYZZY\nSCHEDULED: <2026-01-01 Thu>\n** XYZZY\nXYZZY\n");
        let notebooks = [Notebook { name: "home.org".to_owned(), doc: Document::parse(&b.org()) }, Notebook { name: "secret.org".to_owned(), doc: secret }];
        let settings = Settings { hidden_notebooks: vec!["secret.org".to_owned()], ..Settings::default() };
        let (chat, effects) = one_answer(b, &settings, &notebooks);
        assert!(chat.messages.iter().all(|m| !m.text.contains("XYZZY")));
        assert!(effects.iter().all(|e| !matches!(e, ChatEffect::CallModel { system, .. } if system.contains("secret"))));
    });
}
