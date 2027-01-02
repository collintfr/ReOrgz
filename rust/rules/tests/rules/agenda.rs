use std::collections::HashSet;

use orgzly::{Query, Timestamp};
use rules::agenda::{AgendaDay, AgendaItem, AgendaPage, AgendaView, DayPart, Scope, build, page, preview};
use rules::links::{LinkTarget, address, resolve};
use rules::notebook::{find, find_handle, fresh};
use rules::recent::{count_tags, rank, use_word};

use crate::make::{day, each};
use crate::{book, days_on, named, notebook, own, today};

/// The titles on each day, counted from today.
fn titles(text: &str, scope: Scope) -> Vec<(i64, Vec<String>)> {
    let name = |i: &AgendaItem| i.entry.title().split(" <").next().unwrap().to_owned();
    let days = build(&[book(text)], &scope).into_iter().filter(|d| !d.items.is_empty());
    days.map(|d| (d.day.days_since_epoch() - today().days_since_epoch(), d.items.iter().map(name).collect())).collect()
}

fn three_days() -> Scope<'static> {
    Scope::new(today(), 3, today())
}

#[test]
fn every_open_task_with_a_date_shows_and_none_shows_after_its_repeat_ends() {
    each(1000, |m| {
        let n = notebook(m, "home.org");
        let agenda = build(std::slice::from_ref(&n), &Scope::new(today(), 60, today()));
        let shown: Vec<&AgendaItem> = agenda.iter().flat_map(|d| &d.items).collect();
        for (i, e) in n.doc.entries().iter().enumerate() {
            let soon = [e.scheduled(), e.deadline()].into_iter().flatten().any(|s| s.date <= days_on(59));
            assert_eq!(!e.is_done() && soon, shown.iter().any(|item| item.entry_ref == n.entry_ref(i)));
        }
        assert!(shown.iter().filter(|i| i.is_future).all(|i| i.entry.repeat_until().is_none_or(|end| i.day <= end)));
        for AgendaDay { items, .. } in &agenda {
            assert_eq!(items.iter().map(|i| (&i.entry_ref, i.kind as u8)).collect::<HashSet<_>>().len(), items.len());
        }
    });
}

#[test]
fn each_view_shows_its_own_tasks_and_together_they_lose_none() {
    each(1000, |m| {
        let books = [notebook(m, "home.org"), notebook(m, "work.org")];
        let coming = m.of(&[1, 3, 14, 40]);
        let view = |view| page(&books, view, 7, today(), coming, None, false);
        let page = view(AgendaView::Today);
        let upcoming = view(AgendaView::Upcoming);
        let repeating = view(AgendaView::Repeating);
        let all = build(&books, &Scope { warning_days: coming as i64, ..Scope::new(today(), 7, today()) });
        let key = |i: &AgendaItem| (i.entry_ref.clone(), i.kind as u8, i.day);
        let keys = |items: &[AgendaItem]| items.iter().map(key).collect::<HashSet<_>>();
        let first: Vec<AgendaItem> = [&upcoming.coming, &page.late, &page.days[0].items].into_iter().flatten().cloned().collect();
        assert_eq!(first.iter().map(|i| (&i.entry_ref, i.kind as u8)).collect::<HashSet<_>>().len(), first.len());
        let shown = keys(&first);
        assert!(all[0].items.iter().filter(|i| !shown.contains(&key(i))).all(|i| i.days_left > 0 && i.repeats));
        for (a, b) in all.iter().zip(&page.days).skip(1) {
            assert_eq!((a.day, keys(&a.items)), (b.day, keys(&b.items)));
        }
        assert!(page.late.iter().all(|i| !i.repeats && i.days_late > 0));
        assert!(page.coming.is_empty() && upcoming.late.is_empty() && upcoming.days.iter().all(|d| d.items.is_empty()));
        assert!(upcoming.coming.iter().all(|i| (1..=coming as i64).contains(&i.days_left)) && upcoming.coming.is_sorted_by_key(|i| i.due));

        // Repeating shows what Today shows of the tasks that repeat, and the next date of all the others.
        let only = |page: &AgendaPage| page.days.iter().map(|d| keys(&d.items.iter().filter(|i| i.repeats).cloned().collect::<Vec<_>>())).collect::<Vec<_>>();
        assert!(only(&page) == only(&repeating) && repeating.late.is_empty());
        let in_days: HashSet<_> = repeating.days.iter().flat_map(|d| &d.items).map(|i| i.entry_ref.clone()).collect();
        for n in &books {
            for (i, e) in n.doc.entries().iter().enumerate() {
                let times = repeating.coming.iter().filter(|c| c.entry_ref == n.entry_ref(i)).count() + usize::from(in_days.contains(&n.entry_ref(i)));
                let stamp = [e.scheduled(), e.deadline()].into_iter().flatten().find(|s| s.repeats() && s.date <= days_on(300));
                assert!(times <= 1 && (stamp.is_none() || e.is_done() || times == 1), "{}", e.raw());
            }
        }
        assert!(repeating.coming.iter().all(|i| i.repeats && i.days_left >= 7));
        for d in &page.days {
            assert!(d.items.is_sorted_by_key(|i| i.part as u8));
            assert!(d.items.iter().filter(|i| i.part == DayPart::WithTime).is_sorted_by_key(|i| i.time));
        }
    });
}

#[test]
fn late_tasks_and_warnings_show_today() {
    let text = "* TODO Late\nSCHEDULED: <2026-12-20 Sun>\n* TODO Soon\nDEADLINE: <2026-12-30 Wed>\n* TODO Far\nDEADLINE: <2027-01-30 Sat>\n\
                * TODO Short warning\nDEADLINE: <2026-12-25 Fri -1d>\n* DONE Finished\nSCHEDULED: <2026-12-23 Wed>\n";
    assert_eq!(titles(text, three_days()), [(0, own(&["Late", "Soon"])), (2, own(&["Short warning"]))]);
    let first = build(&[book(text)], &Scope::new(today(), 1, today())).remove(0).items;
    assert_eq!(first.iter().map(|i| (i.days_late, i.days_left)).collect::<Vec<_>>(), [(3, 0), (0, 7)]);
}

#[test]
fn repeats_events_and_searches() {
    let water = "* TODO Water\nSCHEDULED: <2026-12-21 Mon +2d>";
    let days = |text, scope| titles(text, scope).into_iter().map(|d| d.0).collect::<Vec<_>>();
    assert_eq!(days(water, three_days()), [0, 2]);
    assert_eq!(days(water, Scope { every_date: true, ..Scope::new(days_on(-2), 5, today()) }), [-2, 0, 2]);
    // This used to freeze the agenda.
    assert_eq!(titles("* TODO Stretch\nSCHEDULED: <2026-12-23 +1h>", three_days()), [(0, own(&["Stretch"]))]);

    let events = "* Trip <2026-12-24 Thu>--<2026-12-26 Sat>\n* Party <2026-12-23 Wed 20:00> :fun:\n* Old :ARCHIVE:\n<2026-12-23 Wed>";
    assert_eq!(titles(events, Scope { query: Some(&Query::parse("t.fun")), ..three_days() }), [(0, own(&["Party"]))]);
    assert_eq!(days(events, three_days()), [0, 1, 2]);
}

#[test]
fn the_preview_stops_at_the_end_date() {
    let next = |text: &str, until| preview(&Timestamp::parse(text).unwrap(), until, 5).into_iter().map(|s| s.date.parts().1).collect::<Vec<_>>();
    assert_eq!(next("<2026-12-01 Tue +1m>", Some(day(2027, 2, 1))), [12, 1, 2]);
    assert_eq!(next("<2026-12-01 Tue +1m>", None).len(), 5);
    assert_eq!(next("<2026-12-01 Tue>", None).len(), 1);
    assert_eq!(next("<2026-12-23 +1h>", None).len(), 1);
}

#[test]
fn recent_tags_come_first() {
    let counts = [("work".to_owned(), 9), ("home".to_owned(), 2), ("walk".to_owned(), 1)];
    assert_eq!(rank(&use_word(&own(&["gone"]), "walk"), &counts, ""), ["walk", "work", "home"]);
    assert_eq!(rank(&own(&["walk"]), &counts, "w"), ["walk", "work"]);
    assert_eq!(use_word(&own(&["b", "a"]), "a"), ["a", "b"]);
    let mut counted = count_tags(&[book("#+FILETAGS: :f:\n* A :x:\n* B :x:")]);
    counted.sort();
    assert_eq!(counted, [("f".to_owned(), 1), ("x".to_owned(), 2)]);
}

#[test]
fn a_reference_finds_its_entry_among_copies() {
    each(500, |m| {
        let books = [notebook(m, "home.org")];
        for i in 0..books[0].doc.entries().len() {
            let wanted = books[0].entry_ref(i);
            assert_eq!(find(&books, &wanted).unwrap().index, i);
            assert_eq!(find_handle(&books, &wanted.handle()).unwrap().index, i);
        }
    });
}

#[test]
fn only_new_and_changed_notes_get_a_mark() {
    let old = book("* A\n* B\ntext\n* Same\n* Same\n");
    let new = book("* Same\n* B\nother\n* A\n* Same\n* New\n* Same\n");
    let mut marked: Vec<String> = fresh(&old, &new).iter().map(|r| r.title().to_owned()).collect();
    marked.sort();
    assert_eq!(marked, ["B", "New", "Same"]);
    assert!(fresh(&old, &old).is_empty());
}

#[test]
fn links_open_the_note_notebook_or_file_that_they_name() {
    let home = book("* Bills\n** Pay rent\n:PROPERTIES:\n:ID: abc-1\n:CUSTOM_ID: rent\n:END:\n");
    let books = [home, named("work/plan.org", "* Plan"), named("work/home.org", "* Bills")];
    let go = |link: &str| resolve(link, "home.org", &books);
    let from_plan = |link: &str| resolve(link, "work/plan.org", &books);
    // Thoughty's text shows where a link leads, except to a note.
    assert_eq!(address("https://a.example/?q=1").as_deref(), Some("https://a.example/?q=1"));
    assert!(address("file:~/.ssh/id").is_some() && address("*Pay rent").is_none() && address("id:abc-1").is_none());
    let rent = Some(LinkTarget::Note(books[0].entry_ref(1)));
    for link in ["id:abc-1", "#rent", "*Pay rent", "pay rent", "file:home.org::*Pay rent", "file:./home.org::#rent"] {
        assert_eq!(go(link), rent, "{link}");
    }
    assert_eq!(from_plan("../home.org::#rent"), rent);
    assert_eq!(from_plan("*Plan"), Some(LinkTarget::Note(books[1].entry_ref(0))));
    for link in ["file:work/plan.org", "work/plan.org", "file:~/org/work/plan.org", "file:///storage/emulated/0/org/work/plan.org"] {
        assert_eq!(go(link), Some(LinkTarget::Book("work/plan.org".to_owned())), "{link}");
    }
    assert_eq!(from_plan("file:home.org"), Some(LinkTarget::Book("work/home.org".to_owned())));
    assert_eq!(from_plan("file:photo.jpg"), Some(LinkTarget::File("work/photo.jpg".to_owned())));
    assert_eq!(go("https://a.example/x.org"), Some(LinkTarget::Web("https://a.example/x.org".to_owned())));
    for link in ["id:nope", "*Nothing", "file:gone.org", "file:../../secret.txt", "nothing here"] {
        assert_eq!(go(link), None, "{link}");
    }
}
