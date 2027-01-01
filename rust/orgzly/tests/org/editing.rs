use std::sync::Arc;

use orgzly::editing::{Problem, Style, Vocabulary, check, spans, suggest};
use orgzly::{Document, Side, diff};

use crate::make::{day, each};

#[test]
fn colors_stay_inside_their_line() {
    each(2000, |m| {
        let text = m.any_text() + &m.org();
        assert!(spans(&text, &Arc::default()).iter().all(|s| !text[s.range.clone()].contains('\n')));
    });
}

#[test]
fn colors_mark_the_parts_of_an_entry() {
    let text = "* TODO [#A] Pay *now* :x:\nDEADLINE: <2026-01-01 Thu>\n- [ ] [[a][b]]\n#+begin_src\n* no\n";
    let of = |style| spans(text, &Arc::default()).into_iter().filter(|s| s.style == style).map(|s| &text[s.range]).collect::<Vec<_>>();
    assert_eq!(of(Style::StateOpen), ["TODO"]);
    assert_eq!(of(Style::Priority), ["[#A]"]);
    assert_eq!(of(Style::Bold), ["*now*"]);
    assert_eq!(of(Style::Tag), [":x:"]);
    assert_eq!(of(Style::Date), ["<2026-01-01 Thu>"]);
    assert_eq!(of(Style::Checkbox), ["[ ]"]);
    assert_eq!(of(Style::Link), ["[[a][b]]"]);
}

#[test]
fn finds_common_mistakes_and_accepts_good_files() {
    let problems = |text: &str| check(text, &Arc::default()).iter().map(|w| (w.line, w.problem)).collect::<Vec<_>>();
    assert_eq!(problems("* A\nDEADLINE: <2026-02-30 Mon>\n"), [(1, Problem::BadDate)]);
    assert_eq!(problems("* A\ntext\nDEADLINE: <2026-02-20 Fri>\n"), [(2, Problem::DatesNotUnderHeading)]);
    assert_eq!(problems("* A\ntext\n:PROPERTIES:\n:a: b\n:END:\n"), [(2, Problem::PropertiesNotUnderHeading)]);
    assert_eq!(problems("* A\n:LOGBOOK:\n* B\n"), [(1, Problem::OpenDrawer)]);
    assert_eq!(problems("* A\n#+begin_src\nx <2026-99-99>\n"), [(1, Problem::OpenBlock)]);
    assert_eq!(problems("* A\n*** B\n"), [(1, Problem::LevelSkipped)]);
    assert_eq!(problems("* A\n* B\n:PROPERTIES:\n:REPEAT_UNTIL: [2026-01-01 Thu]\n:END:\n"), [(1, Problem::EndWithoutRepeat)]);
    each(500, |m| assert!(problems(&Document::parse(&m.org()).text()).iter().all(|p| p.1 == Problem::LevelSkipped)));
}

#[test]
fn suggests_what_fits_the_cursor() {
    let own = |words: &[&str]| words.iter().map(|w| (*w).to_owned()).collect::<Vec<_>>();
    let words = Vocabulary {
        keywords: Default::default(),
        tags: own(&["alarm", "work"]),
        properties: own(&["ALARM_LEAD", "ALARM_SOUND"]),
        headings: own(&["Shopping list"]),
        today: day(2026, 12, 23),
    };
    let apply = |text: &str| {
        let put = |s: orgzly::editing::Suggestion| {
            let mut new = text.to_owned();
            new.replace_range(s.replace, &s.text);
            new
        };
        suggest(text, text.len(), &words, 8).into_iter().map(put).collect::<Vec<_>>()
    };
    assert_eq!(apply("* TO"), ["* TODO "]);
    assert_eq!(apply("* Buy :al"), ["* Buy :alarm:"]);
    assert_eq!(apply("* Buy :alarm:"), ["* Buy :alarm:work:"]);
    assert_eq!(apply("a\nDEA"), ["a\nDEADLINE: "]);
    assert_eq!(apply("due <tom"), ["due <2026-12-24 Thu>"]);
    assert_eq!(apply(":ALARM_LE"), [":ALARM_LEAD: "]);
    assert_eq!(apply("see [[shop"), ["see [[*Shopping list]]"]);
    assert_eq!(apply("#+ti"), ["#+TITLE: "]);
    assert!(apply("plain text").is_empty());
}

#[test]
fn a_diff_rebuilds_both_texts() {
    each(1000, |m| {
        let (before, after) = (m.any_text(), m.any_text());
        let lines = diff::lines(&before, &after);
        let side = |skip: Side| lines.iter().filter(|l| l.side != skip).map(|l| l.text.clone()).collect::<Vec<_>>();
        let plain = |t: &str| t.split_inclusive('\n').map(|l| l.trim_end_matches(['\r', '\n']).to_owned()).collect::<Vec<_>>();
        assert_eq!((side(Side::Added), side(Side::Removed)), (plain(&before), plain(&after)));
    });
}
