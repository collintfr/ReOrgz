use std::collections::BTreeSet;
use std::sync::Arc;

use orgzly::entry::{clean_tag, protect};
use orgzly::{ArchiveTarget, Document, Entry, Heading, Plan, Timestamp, Way};

use crate::make::{at, day, each};

fn now() -> orgzly::DateTime {
    at(day(2026, 12, 23), 10, 0)
}

fn raws(doc: &Document) -> Vec<String> {
    doc.entries().iter().map(|e| e.terminated().raw().to_owned()).collect()
}

fn titles(doc: &Document) -> Vec<&str> {
    doc.entries().iter().map(Entry::title).collect()
}

#[test]
fn saving_an_unchanged_file_gives_the_same_bytes() {
    each(3000, |m| {
        let text = m.text();
        let doc = Document::parse(&text);
        assert_eq!(doc.text(), text);
        let parts = doc.entries().iter().map(|e| [e.headline(), e.planning(), e.drawer(), e.body()].concat());
        assert_eq!(doc.preamble().to_owned() + &parts.collect::<String>(), text);
    });
}

#[test]
fn an_edit_changes_only_its_own_entry_and_reads_back_as_written() {
    each(3000, |m| {
        let doc = Document::parse(&m.org());
        let i = m.below(doc.entries().len());
        let old = &doc.entries()[i];
        let mut tags = m.many(0, 2, |m| m.tag().to_owned());
        tags.dedup();
        let state = m.of(&[None, Some("TODO"), Some("DONE")]).map(str::to_owned);
        let heading = Heading { level: old.level(), state, priority: m.of(&[None, Some('A')]), title: format!("New {}", m.words()), tags };
        let stamp = if m.chance(70) { Some(m.stamp(40)) } else { None };
        let text = if m.chance(80) { format!("{}\n* not a heading\n{}", m.words(), m.words()) } else { String::new() };
        let edited = old.with_heading(heading.clone()).with_plan(Plan::Scheduled, stamp.as_ref()).with_property("Kind", Some("a b")).with_text(&text);

        let after = Document::parse(&doc.replace(i, edited).text());
        let (before, all) = (raws(&doc), raws(&after));
        assert_eq!(before.len(), all.len());
        assert!((0..all.len()).all(|j| j == i || before[j] == all[j]));
        let new = &after.entries()[i];
        assert_eq!(new.heading(), &heading);
        assert_eq!(new.scheduled(), stamp);
        assert_eq!(new.deadline(), old.deadline());
        assert_eq!(new.property("Kind"), Some("a b"));
        assert_eq!(new.property("Effort"), old.property("Effort"));
        assert_eq!(new.text(), protect(&text));
    });
}

#[test]
fn removing_what_you_added_gives_the_old_entry_back() {
    each(500, |m| {
        let text = m.entry(1);
        let e = Entry::parse(&text, &Arc::default());
        assert_eq!(e.with_property("X", Some("1")).with_property("X", None).raw(), text);
        if e.deadline().is_none() && !e.planning().starts_with(' ') {
            assert_eq!(e.with_plan(Plan::Deadline, Some(&Timestamp::on(day(2026, 1, 1)))).with_plan(Plan::Deadline, None).raw(), text);
        }
    });
}

#[test]
fn moving_entries_keeps_every_one_their_order_and_what_is_under_them() {
    each(2000, |m| {
        let doc = Document::parse(&m.org());
        let count = doc.entries().len();
        let chosen = m.many(1, 5, |m| m.below(count));
        let way = m.of(&[Way::Up, Way::Down, Way::In, Way::Out]);
        let done = doc.arrange(&chosen, way);
        let place = |old: usize| done.order.iter().position(|&o| o == old).unwrap();
        let parent = |old: usize| done.doc.parent_of(place(old)).map(|p| done.order[p]);

        assert_eq!(done.order.iter().copied().collect::<BTreeSet<_>>(), (0..count).collect());
        let bare = |d: &Document| raws(d).iter().map(|r| r.trim_start_matches('*').to_owned()).collect::<Vec<_>>();
        let (before, after) = (bare(&doc), bare(&done.doc));
        assert!(done.order.iter().enumerate().all(|(i, &old)| after[i] == before[old]));
        let tops = doc.tops(&chosen);
        for &old in &tops {
            assert!(doc.subtree(old).eq(done.doc.subtree(place(old)).map(|i| done.order[i])));
        }
        // Chosen entries with the same parent stay in order, and so do all the others.
        let inside: BTreeSet<usize> = tops.iter().flat_map(|&t| doc.subtree(t)).collect();
        for &top in &tops {
            let group: Vec<usize> = tops.iter().copied().filter(|&t| doc.parent_of(t) == doc.parent_of(top)).collect();
            assert_eq!(done.order.iter().copied().filter(|o| group.contains(o)).collect::<Vec<_>>(), group);
        }
        let others: Vec<usize> = (0..count).filter(|i| !inside.contains(i)).collect();
        assert_eq!(done.order.iter().copied().filter(|o| !inside.contains(o)).collect::<Vec<_>>(), others);
        // Nothing else changes its parent.
        let same = if matches!(way, Way::Up | Way::Down) { (0..count).collect() } else { others };
        assert!(same.iter().all(|&old| doc.parent_of(old) == parent(old)));
    });
}

#[test]
fn the_arrows_move_chosen_entries_together() {
    let moved = |way, chosen: &[usize]| Document::parse("* A\n** B\n** C\n* D\n* E\n").arrange(chosen, way).doc.text().replace('\n', " ").trim().to_owned();
    assert_eq!(moved(Way::Up, &[2]), "* A ** C ** B * D * E");
    assert_eq!(moved(Way::Up, &[3, 4]), "* D * E * A ** B ** C");
    assert_eq!(moved(Way::Down, &[0, 1]), "* D * A ** B ** C * E");
    assert_eq!(moved(Way::Down, &[3, 4]), "* A ** B ** C * D * E");
    assert_eq!(moved(Way::Out, &[1]), "* A ** C * B * D * E");
    assert_eq!(moved(Way::Out, &[1, 2]), "* A * B * C * D * E");
    assert_eq!(moved(Way::In, &[3, 4]), "* A ** B ** C ** D ** E");
    assert_eq!(moved(Way::In, &[0, 1]), "* A ** B ** C * D * E");
}

#[test]
fn archive_then_restore_puts_an_entry_back_under_its_parent() {
    each(1000, |m| {
        let doc = Document::parse(&m.org());
        let i = m.below(doc.entries().len());
        let done = doc.archive(i, "home.org", None, now());
        assert_eq!(doc.entries().len(), done.source.entries().len() + done.archive.entries().len());
        let root = &done.archive.entries()[done.at];
        assert_eq!((root.level(), root.archived_from(), root.property("ARCHIVE_TIME")), (1, Some("home.org"), Some("2026-12-23 Wed 10:00")));
        let back = done.archive.restore(0, &done.source);
        assert!(back.archive.entries().is_empty());
        // Two parents with the same path are the same place.
        let paths = |d: &Document| (0..d.entries().len()).map(|i| d.path(i)).collect::<Vec<_>>();
        if paths(&doc).iter().collect::<BTreeSet<_>>().len() == doc.entries().len() {
            let all = |d: &Document| paths(d).into_iter().zip(raws(d)).collect::<BTreeSet<_>>();
            assert_eq!(all(&doc), all(&back.source));
        }
    });
}

#[test]
fn a_sweep_moves_finished_entries_and_keeps_those_with_open_tasks_inside() {
    each(1000, |m| {
        let same_file = m.chance(50);
        let doc = Document::parse(&(if same_file { "#+ARCHIVE: ::* Old\n" } else { "" }.to_owned() + &m.org()));
        let swept = doc.sweep("home.org", &Default::default(), now());
        let mut left: Vec<&str> = [&swept.source].into_iter().chain(swept.archives.values()).flat_map(titles).collect();
        if same_file && swept.moved > 0 {
            left.remove(left.iter().position(|t| *t == "Old").unwrap());
        }
        let sorted = |mut all: Vec<&str>| {
            all.sort_unstable();
            all.join("\n")
        };
        assert_eq!(sorted(left), sorted(titles(&doc)));
        let open = |d: &Document| d.entries().iter().filter(|e| e.is_open()).map(|e| e.title().to_owned()).collect::<Vec<_>>();
        assert_eq!(open(&doc), open(&swept.source));
        assert!(swept.archives.values().all(|d| open(d).is_empty()));
        // A second sweep has nothing to do.
        let again = swept.source.sweep("home.org", &swept.archives, now());
        assert_eq!((again.moved, again.stayed), (0, swept.stayed));
        if !same_file {
            let entries = swept.source.entries();
            let done: Vec<usize> = (0..entries.len()).filter(|&i| entries[i].is_done()).collect();
            assert!(done.len() == swept.stayed && done.iter().all(|&i| swept.source.subtree_entries(i).iter().any(Entry::is_open)));
        }
    });
}

/// "Archive done notes" used to hang here, because the new heading also looked finished.
#[test]
fn an_archive_heading_can_start_with_a_finished_word() {
    let doc = Document::parse("#+ARCHIVE: ::* DONE tasks\n* DONE Pay\n* DONE Call\n* Garden\n");
    let swept = doc.sweep("home.org", &Default::default(), now());
    assert_eq!(swept.moved, 2);
    assert_eq!(titles(&swept.source), ["Garden", "tasks", "Pay", "Call"]);
}

#[test]
fn the_archive_setting_chooses_the_file_and_heading() {
    let target = |file: &str, heading: Option<&str>| ArchiveTarget { file_name: file.to_owned(), heading: heading.map(str::to_owned) };
    let doc = Document::parse("#+ARCHIVE: old.org::* From %s\n* A\n* B\n:PROPERTIES:\n:ARCHIVE: ::* Old\n:END:\n");
    assert_eq!(doc.archive_target(0, "x/home.org"), target("x/old.org", Some("From x/home.org")));
    let same = doc.archive(1, "home.org", None, now()).source;
    assert_eq!(titles(&same), ["A", "Old", "B"]);
    assert_eq!(same.path(2), ["Old", "B"]);
    assert_eq!(Document::parse("* A").archive_target(0, "x/home.org"), target("x/home.org_archive", None));
}

#[test]
fn a_file_can_name_its_own_task_words() {
    let doc = Document::parse("#+TODO: NEXT(n) WAIT(w@/!) | DONE(d) DROPPED\n* WAIT Mail\n* TODO Not a state\n");
    assert_eq!((doc.entries()[0].state(), doc.entries()[1].state()), (Some("WAIT"), None));
    assert!(doc.entries()[0].change_state(Some("DROPPED"), now()).entry.is_done());
}

#[test]
fn counts_in_titles_follow_checkboxes_and_child_tasks() {
    let e = Entry::parse("* Shop [0/2]\n- [ ] milk\n  - [ ] oat\n- [ ] eggs\n", &Arc::default()).toggle_checkbox(0);
    assert_eq!(e.raw(), "* Shop [1/2]\n- [X] milk\n  - [ ] oat\n- [ ] eggs\n");
    assert_eq!(e.toggle_checkbox(0).title(), "Shop [0/2]");
    let doc = Document::parse("* Move [0%]\n** TODO a\n** TODO b\n** note\n").change_state(1, Some("DONE"), now());
    assert_eq!(doc.entries()[0].title(), "Move [50%]");
}

#[test]
fn tags_pass_down_from_the_file_and_parents() {
    assert_eq!(Document::parse("#+FILETAGS: :f:\n* A :a:\n** B :b:\n").all_tags(1), ["f", "a", "b"]);
    assert_eq!((clean_tag(" a b! ").as_deref(), clean_tag("--")), (Some("a_b"), None));
}
