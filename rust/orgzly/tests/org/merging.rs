use std::collections::{BTreeSet, HashMap};
use std::sync::Arc;

use orgzly::{Document, Entry, Heading, Keep, MergeResult, Part, Plan, Way};

use crate::make::{Make, each};

fn merge(base: Option<&str>, mine: &str, theirs: &str) -> MergeResult {
    orgzly::merge(base, mine, theirs, &HashMap::new(), &Arc::default())
}

fn edit(m: &mut Make, doc: &Document) -> Document {
    let i = m.below(doc.entries().len());
    let e = &doc.entries()[i];
    let n = m.below(1000);
    match m.below(8) {
        0 => doc.replace(i, e.with_state(m.of(&[None, Some("TODO"), Some("DONE")]))),
        1 => doc.replace(i, e.with_title(&format!("Title {n}"))),
        2 => doc.replace(i, e.with_text(&format!("text {n}\n{}", e.text()))),
        3 => doc.replace(i, e.with_plan(m.of(&[Plan::Scheduled, Plan::Deadline]), Some(&m.stamp(40)))),
        4 => doc.replace(i, e.with_property(&format!("P{}", n % 3), Some(&format!("v{n}")))),
        5 => {
            let heading = Heading { level: e.level(), state: None, priority: None, title: format!("Added {n}"), tags: Vec::new() };
            doc.insert(i, &[Entry::create(heading, &format!("new {n}"))])
        }
        6 if doc.entries().len() > doc.subtree(i).len() => doc.remove(i),
        6 => doc.clone(),
        _ => doc.arrange(&[i], m.of(&[Way::Up, Way::Down])).doc,
    }
}

/// A file, and what two people make of it.
fn case(m: &mut Make) -> [String; 3] {
    let base = Document::parse(&m.org());
    let mut version = || (0..=m.below(3)).fold(base.clone(), |doc, _| edit(m, &doc)).text();
    let (a, b) = (version(), version());
    [base.text(), a, b]
}

fn words(text: &str) -> BTreeSet<&str> {
    text.split_whitespace().collect()
}

#[test]
fn one_changed_side_always_wins() {
    each(1000, |m| {
        let [base, a, b] = case(m);
        let only = |text: &str| MergeResult { text: text.to_owned(), conflicts: Vec::new() };
        assert_eq!(merge(Some(&base), &a, &base), only(&a));
        assert_eq!(merge(Some(&base), &base, &b), only(&b));
        assert_eq!(merge(None, &a, &a).text, a);
    });
}

#[test]
fn no_text_gets_lost_and_both_sides_see_the_same_conflicts() {
    each(3000, |m| {
        let [base, a, b] = case(m);
        let (ab, ba) = (merge(Some(&base), &a, &b), merge(Some(&base), &b, &a));
        assert_eq!(ab.conflicts.len(), ba.conflicts.len());
        if ab.conflicts.is_empty() {
            assert_eq!(words(&ab.text), words(&ba.text));
        }
        let shown = ab.conflicts.iter().fold(ab.text.clone(), |all, c| format!("{all} {} {} ", c.mine, c.theirs));
        let known = words(&base);
        for word in words(&a).union(&words(&b)).filter(|w| !known.contains(*w) && w.contains(char::is_alphanumeric)) {
            assert!(shown.contains(*word), "Lost {word}\n--base\n{base}\n--a\n{a}\n--b\n{b}\n--merged\n{}", ab.text);
        }
    });
}

#[test]
fn without_a_shared_version_nothing_goes_missing() {
    each(1000, |m| {
        let [_, a, b] = case(m);
        let merged = merge(None, &a, &b);
        let result = Document::parse(&merged.text);
        let shown = |title: &str| result.entries().iter().any(|e| e.title() == title) || merged.conflicts.iter().any(|c| c.theirs.contains(title));
        assert!([&a, &b].iter().all(|text| Document::parse(text).entries().iter().all(|e| shown(e.title()))));
    });
}

#[test]
fn every_conflict_takes_the_side_you_choose() {
    let id = |text: &str| text.replace(":PROPERTIES:\n", ":PROPERTIES:\n:ID: 7\n");
    let base = id("* TODO A\nDEADLINE: <2026-01-01 Thu>\n:PROPERTIES:\n:X: 0\n:END:\none\n* B\nold\n");
    let mine = id("* TODO A1\nDEADLINE: <2026-01-02 Fri>\n:PROPERTIES:\n:X: 1\n:END:\nmine\n");
    let theirs = id("* TODO A2\nDEADLINE: <2026-01-03 Sat>\n:PROPERTIES:\n:X: 2\n:END:\ntheirs\n* B\nnew\n");
    let open = merge(Some(&base), &mine, &theirs);
    let parts: Vec<Part> = open.conflicts.iter().map(|c| c.part).collect();
    assert_eq!(parts, [Part::Heading, Part::Dates, Part::Properties, Part::Text, Part::RemovedHere]);
    assert_eq!(open.text, mine.clone() + "* B\nnew\n");
    let with = |keep: Keep| {
        let choices = open.conflicts.iter().map(|c| (c.id.clone(), keep)).collect();
        orgzly::merge(Some(&base), &mine, &theirs, &choices, &Arc::default())
    };
    assert_eq!(with(Keep::Mine), MergeResult { text: mine.clone(), conflicts: Vec::new() });
    assert_eq!(with(Keep::Theirs), MergeResult { text: theirs.clone(), conflicts: Vec::new() });
    assert!(with(Keep::Both).text.contains("mine\ntheirs\n"));
}

#[test]
fn edits_to_different_parts_of_an_entry_join() {
    let merged = merge(Some("* TODO A\none\ntwo\nthree\n"), "* DONE A\none\ntwo\nthree\n", "* TODO A :x:\nzero\none\ntwo\n");
    assert_eq!((words(&merged.text), merged.conflicts.len()), (words("* DONE A :x: zero one two"), 0));
    assert!(merged.text.ends_with("\nzero\none\ntwo\n"));
}

#[test]
fn a_merged_heading_reads_with_the_task_words_of_its_own_file() {
    let (mine, theirs) = ("#+TODO: A | B\n* DONE x\ny\n", "* DONE z\ny\n");
    let both = merge(None, mine, theirs).conflicts.iter().map(|c| (c.id.clone(), Keep::Both)).collect();
    assert_eq!(orgzly::merge(None, mine, theirs, &both, &Arc::default()).text, "#+TODO: A | B\n* DONE x / z\ny\n");
}
