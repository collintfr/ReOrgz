use orgzly::{Date, Document};
use proptest::prelude::*;
use rules::Notebook;
use rules::calendar::{is_due, is_link, new_notebook, read_link, refresh};

const LINK: &str = "https://school.example/calendar.ics?key=1";

fn calendar(events: &str) -> String {
    let zone = "BEGIN:VTIMEZONE\nTZID:Eastern Standard Time\nBEGIN:STANDARD\nDTSTART:16010101T020000\nTZOFFSETFROM:-0400\nTZOFFSETTO:-0500\nRRULE:FREQ=YEARLY;BYDAY=1SU;BYMONTH=11\nEND:STANDARD\nBEGIN:DAYLIGHT\nDTSTART:16010101T020000\nTZOFFSETFROM:-0500\nTZOFFSETTO:-0400\nRRULE:FREQ=YEARLY;BYDAY=2SU;BYMONTH=3\nEND:DAYLIGHT\nEND:VTIMEZONE\n";
    format!("BEGIN:VCALENDAR\nVERSION:2.0\nPRODID:x\n{zone}{events}END:VCALENDAR\n").replace('\n', "\r\n")
}

fn event(lines: &str) -> String {
    format!("BEGIN:VEVENT\nDTSTAMP:20260101T000000Z\n{lines}\nEND:VEVENT\n")
}

fn filled(ics: &str, day: &str) -> Document {
    refresh(&new_notebook("School", LINK), ics, Date::parse(day).unwrap(), "America/New_York").unwrap()
}

#[test]
fn a_calendar_becomes_a_notebook_with_its_dates_in_your_own_time() {
    let ics = calendar(
        &[
            // Outlook uses its own names for time zones. The class moves once, with another version number, and is off once.
            "UID:math\nSUMMARY:Algebra\nLOCATION:Room 5\\, Main\nDTSTART;TZID=Eastern Standard Time:20270108T100000\nDTEND;TZID=Eastern Standard Time:20270108T110000\nRRULE:FREQ=WEEKLY;COUNT=4\nEXDATE;TZID=Eastern Standard Time:20270115T100000",
            "UID:math\nSEQUENCE:3\nSUMMARY:Algebra\nLOCATION:Room 5\\, Main\nRECURRENCE-ID;TZID=Eastern Standard Time:20270122T100000\nDTSTART;TZID=Eastern Standard Time:20270122T140000\nDTEND;TZID=Eastern Standard Time:20270122T150000",
            "UID:math\nSTATUS:CANCELLED\nSUMMARY:Algebra\nRECURRENCE-ID;TZID=Eastern Standard Time:20270129T100000\nDTSTART;TZID=Eastern Standard Time:20270129T100000",
            // Another class at the same time keeps all of its dates.
            "UID:art\nSUMMARY:TODO art :fun:\nDTSTART;TZID=Eastern Standard Time:20270108T100000\nDURATION:PT30M\nRRULE:FREQ=WEEKLY;UNTIL=20270122T235959Z",
            "UID:break\nSUMMARY:Break\nDTSTART;VALUE=DATE:20270313\nDTEND;VALUE=DATE:20270316\nDESCRIPTION:* Bring <2027-01-01 Fri>\\nkeys",
            "UID:day\nSUMMARY:Holiday\nDTSTART;VALUE=DATE:20261225",
            "UID:night\nSUMMARY:Night train\nDTSTART:20270201T020000Z\nDTEND:20270201T100000Z",
            "UID:old\nSUMMARY:Old\nDTSTART:20260901T020000Z",
        ]
        .map(event)
        .concat(),
    );
    let doc = filled(&ics, "2026-12-26");
    let expected = "\
#+TITLE: School
#+REORGZ_ICON: calendar
#+REORGZ_CALENDAR: https://school.example/calendar.ics?key=1
# ReOrgz writes the entries below again at each refresh. Change them in the calendar, not here.
* Holiday
:PROPERTIES:
:ID:       day
:END:
<2026-12-25 Fri>
* Algebra
:PROPERTIES:
:ID:       math
:LOCATION: Room 5, Main
:END:
<2027-01-08 Fri 10:00-11:00>
<2027-01-22 Fri 14:00-15:00>
* \u{200b}TODO art :fun:\u{200b}
:PROPERTIES:
:ID:       art
:END:
<2027-01-08 Fri 10:00-10:30>
<2027-01-15 Fri 10:00-10:30>
<2027-01-22 Fri 10:00-10:30>
* Night train
:PROPERTIES:
:ID:       night
:END:
<2027-01-31 Sun 21:00>--<2027-02-01 Mon 05:00>
* Break
:PROPERTIES:
:ID:       break
:END:
<2027-03-13 Sat>--<2027-03-15 Mon>
 * Bring [2027-01-01 Fri]
keys
";
    assert_eq!(doc.text(), expected);
    // The look that you picked stays, and the rest of the month gives the same text.
    let mine = doc.with_setting("REORGZ_COLOR", Some("blue"));
    assert_eq!(refresh(&mine, &ics, Date::parse("2026-12-31").unwrap(), "America/New_York").unwrap(), mine);

    let book = Notebook { name: "school.org".to_owned(), doc: doc.clone() };
    assert!(!book.is_locked(&mine) && book.is_locked(&doc.remove(0)));
    let half = &ics[..ics.len() / 2];
    for bad in ["", "<html>Sign in</html>", half, "BEGIN:VCARD\nEND:VCARD"] {
        assert!(refresh(&doc, bad, Date::parse("2026-12-26").unwrap(), "UTC").is_err(), "{bad}");
    }
    assert!(filled(&calendar(""), "2026-12-26").entries().is_empty(), "an empty calendar is fine");
}

#[test]
fn only_real_links_become_calendars() {
    assert_eq!(read_link(" webcal://a.example/x.ics ").as_deref(), Some("https://a.example/x.ics"));
    assert_eq!(read_link("http://nas.local/x").as_deref(), Some("http://nas.local/x"));
    assert!(["", "a.example", "file:///etc/passwd", "https://", "https://a b"].iter().all(|l| read_link(l).is_none()));
    assert!(is_link("webcal://a.example/feed") && is_link("https://a.example/me.ICS?x=1") && !is_link("https://a.example/ics"));
    let minute = 60_000;
    assert!(is_due(None, 0) && !is_due(Some(0), 50 * minute) && is_due(Some(0), 56 * minute) && is_due(Some(10 * minute), 0));
}

proptest! {
    #[test]
    fn any_event_keeps_its_words_and_adds_no_other_entry(title in "[ -~é\u{200b}]{0,30}", text in "[ -~\n]{0,80}", id in "[!-~]{1,20}", hour in 0..24, hours in 0..60) {
        let quote = |t: &str| t.replace('\\', "\\\\").replace(';', "\\;").replace(',', "\\,").replace('\n', "\\n");
        let lines = format!("UID:{}\nSUMMARY:{}\nDESCRIPTION:{}\nDTSTART:20270108T{hour:02}0000Z\nDURATION:PT{hours}H", quote(&id), quote(&title), quote(&text));
        let doc = filled(&calendar(&event(&lines)), "2027-01-01");
        prop_assert_eq!(doc.entries().len(), 1);
        let entry = &doc.entries()[0];
        let words = |t: &str| t.replace('\u{200b}', "").split_whitespace().collect::<Vec<_>>().join(" ");
        prop_assert_eq!(words(entry.title()), words(&title));
        prop_assert!(entry.state().is_none() && entry.tags().is_empty() && entry.scheduled().is_none() && entry.deadline().is_none());
        prop_assert_eq!(entry.events().len(), 1, "{}", entry.raw());
        prop_assert_eq!(refresh(&doc, &calendar(&event(&lines)), Date::parse("2027-01-02").unwrap(), "America/New_York").unwrap(), doc);
    }
}
