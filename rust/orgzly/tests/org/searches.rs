use orgzly::query::Target;
use orgzly::{Document, Query};

use crate::make::{day, each};

const NOTES: &str = "\
* TODO [#A] Pay rent :home:
DEADLINE: <2026-12-24 Thu>
* DONE Call Ann
CLOSED: [2026-12-22 Tue 10:00]
* Notes :work:
** TODO Write plan
SCHEDULED: <2026-12-20 Sun>
Draft (first)
** Trip <2026-12-30 Wed>--<2027-01-02 Sat>
";

fn search(text: &str) -> Vec<String> {
    let (doc, query) = (Document::parse(NOTES), Query::parse(text));
    let target = |index| Target { doc: &doc, index, notebook: "home.org", today: day(2026, 12, 23) };
    let mut found: Vec<Target> = (0..doc.entries().len()).map(target).filter(|t| query.matches(t)).collect();
    found.sort_by(|a, b| query.compare(a, b));
    found.iter().map(|t| t.entry().title().split(" <").next().unwrap().to_owned()).collect()
}

#[test]
fn finds_entries_by_each_kind_of_rule() {
    let expected: &[(&str, &[&str])] = &[
        ("i.todo", &["Pay rent", "Write plan"]),
        ("it.done", &["Call Ann"]),
        ("it.none", &["Notes", "Trip"]),
        ("p.a", &["Pay rent"]),
        ("t.work", &["Notes", "Write plan", "Trip"]),
        ("tn.work", &["Notes"]),
        ("t.work .tn.work", &["Write plan", "Trip"]),
        ("b.home it.todo", &["Pay rent", "Write plan"]),
        ("b.other", &[]),
        ("s.today", &["Write plan"]),
        ("s.eq.today", &[]),
        ("s.ge.-3d", &["Write plan"]),
        ("s.gt.-3d", &[]),
        ("d.tomorrow", &["Pay rent"]),
        ("d.lt.1d", &[]),
        ("d.ne.1d", &[]),
        ("s.none it.todo", &["Pay rent"]),
        ("s.ne.none", &["Write plan"]),
        ("c.yesterday", &["Call Ann"]),
        ("e.ge.1w", &["Trip"]),
        ("\"(first)\"", &["Write plan"]),
        ("p.a or it.done", &["Pay rent", "Call Ann"]),
        ("(p.a or it.none) t.work", &["Notes", "Trip"]),
        ("it.todo o.s", &["Write plan", "Pay rent"]),
        ("it.todo .o.t", &["Write plan", "Pay rent"]),
        ("x.y", &[]),
    ];
    for (text, titles) in expected {
        assert_eq!(search(text), *titles, "{text}");
    }
    assert_eq!(Query::parse("it.todo ad.7").agenda_days, Some(7));
}

#[test]
fn any_text_is_a_valid_search() {
    each(1000, |m| {
        let parts = m.many(0, 8, |m| m.of(&["(", ")", "or", "and", ".", "s.", "o.", "\"", "t.a", "s.le.9999999999d", "ad.0", "日本"]));
        search(&parts.join(m.of(&[" ", ""])));
    });
}
