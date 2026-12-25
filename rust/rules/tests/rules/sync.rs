use rules::sync::{
    FIRST_WAIT, Failure, FileAction, Health, LONGEST_WAIT, NOTICE_AFTER, Notice, Outcome, Shared, Trigger, conflict_of, decide, looks_like_mistake,
};
use rules::updates::{Update, find, is_newer};

use crate::make::each;

fn failed(kind: Failure, retry_after_seconds: Option<i64>) -> Outcome {
    Outcome::Failed { kind, detail: String::new(), retry_after_seconds }
}

#[test]
fn waits_grow_stay_in_range_and_reset_after_a_success() {
    each(300, |m| {
        let (mut health, mut now) = (Health::default(), 0);
        for i in 0..=m.below(40) {
            let (jitter, asked) = (m.below(1000) as f64 / 1000.0, m.below(60_000) as i64 * 2 - 10);
            health = health.after(&failed(Failure::Server, Some(asked)), now, jitter);
            let wait = health.next_try - now;
            let full = LONGEST_WAIT.min(FIRST_WAIT << i.min(20));
            // One try comes early, to check before the notice.
            assert!((full / 2..=LONGEST_WAIT).contains(&wait) || health.next_try == health.failing_since.unwrap() + NOTICE_AFTER);
            assert!(wait >= LONGEST_WAIT.min(asked * 1000));
            assert!([Trigger::Timer, Trigger::Edit].iter().all(|t| !health.may_run(*t, health.next_try - 1)));
            assert!(health.may_run(Trigger::Timer, health.next_try) && health.may_run(Trigger::You, now) && health.may_run(Trigger::NetworkBack, now));
            now = health.next_try;
        }
        assert_eq!(health.after(&Outcome::Success, now, 0.5), Health { last_success: Some(now), ..Health::default() });
    });
}

#[test]
fn a_day_offline_gives_one_kind_of_notice_exactly_one_hour_in() {
    const HOUR: i64 = 3_600_000;
    let (mut health, mut now, mut notices) = (Health::default(), 0, Vec::new());
    while now < 24 * HOUR {
        health = health.after(&failed(Failure::Unreachable, None), now, 1.0);
        notices.push((now, health.notice(now)));
        now = health.next_try;
    }
    assert!(notices.iter().all(|(at, n)| *n == if *at >= HOUR { Notice::LongFailure } else { Notice::None }));
    assert!(notices.iter().any(|n| n.0 == HOUR) && notices.len() < 15);
}

#[test]
fn a_wrong_password_shows_at_once_and_waits_for_you() {
    let health = Health::default().after(&failed(Failure::SignIn, None), 0, 0.0);
    assert_eq!(health.notice(0), Notice::SignIn);
    assert!(!health.may_run(Trigger::NetworkBack, 1) && health.may_run(Trigger::You, 1));
}

#[test]
fn sync_picks_the_safe_action_in_every_case() {
    let shared = Shared { hash: "h".to_owned(), revision: "r".to_owned() };
    let s = Some(&shared);
    for (shared, here, there, action) in [
        (s, Some("h"), Some("r"), FileAction::Nothing),
        (s, Some("h2"), Some("r"), FileAction::Upload),
        (s, Some("h"), Some("r2"), FileAction::Download),
        (s, Some("h2"), Some("r2"), FileAction::Merge),
        (s, None, Some("r"), FileAction::DeleteThere),
        (s, None, Some("r2"), FileAction::Download),
        (s, Some("h"), None, FileAction::DeleteHere),
        (s, Some("h2"), None, FileAction::Create),
        (s, None, None, FileAction::Forget),
        (None, Some("h"), Some("r"), FileAction::Merge),
        (None, Some("h"), None, FileAction::Create),
        (None, None, Some("r"), FileAction::Download),
        (None, None, None, FileAction::Nothing),
    ] {
        assert_eq!(decide(shared, here, there), action, "{here:?} {there:?}");
    }
    // An empty folder must not delete everything.
    let many = |deletes, others| [vec![FileAction::DeleteHere; deletes], vec![FileAction::Nothing; others]].concat();
    assert!(looks_like_mistake(&many(3, 0)) && !looks_like_mistake(&many(2, 0)) && !looks_like_mistake(&many(3, 4)));
}

#[test]
fn finds_the_notebook_of_a_conflict_file() {
    let of = |name| conflict_of(name).unwrap_or_default();
    assert_eq!(of("a/home.sync-conflict-20261223-100000-ABCDEFG.org"), "a/home.org");
    assert_eq!(of("home.sync-conflict-20261223-100000-ABCDEFG.org_archive"), "home.org_archive");
    assert_eq!(conflict_of("home.org"), None);
}

#[test]
fn offers_only_a_newer_finished_release_with_an_app() {
    const GOOD: &str = "https://github.com/a/b/reorgz.apk";
    let answer = |tag: &str, extra: &str, url: &str| {
        let notes = r"## [1.10.0](https://x.example) (2026-12-23)\n\n### Features\n\n* **sync:** show the server ([abcdef1](https://x.example/c))\n* see [the guide](https://x.example)\n";
        let other = r#"{"name":"notes.txt","browser_download_url":"https://github.com/a/b/notes.txt"}"#;
        let app = format!(r#"{{"name":"reorgz.apk","browser_download_url":"{url}","size":9,"digest":"sha256:0a"}}"#);
        format!(r#"{{"tag_name":"{tag}"{extra},"body":"{notes}","assets":[{other},{app}],"other":1}}"#)
    };
    let own = str::to_owned;
    let notes = own("Features\n• sync: show the server\n• see the guide");
    let update = Update { version: own("1.10.0"), notes, url: own(GOOD), size: 9, sha256: own("0a") };
    assert_eq!(find(&answer("v1.10.0", "", GOOD), "1.9.3").unwrap(), Some(update));
    let none = |tag, extra, url, current| assert_eq!(find(&answer(tag, extra, url), current).unwrap(), None);
    ["1.10.0", "1.10.1", "2.0.0"].iter().for_each(|now| none("v1.10.0", "", GOOD, now));
    none("v2.0.0", r#","prerelease":true"#, GOOD, "1.0.0");
    none("v2.0.0", r#","draft":true"#, GOOD, "1.0.0");
    none("nightly", "", GOOD, "1.0.0");
    none("v2.0.0", "", "http://bad.example/reorgz.apk", "1.0.0");
    assert!(find("<html>", "1.0.0").is_err());
    assert!(is_newer("1.10.0", "1.9.9") && !is_newer("1.9.9", "1.10.0"));
}
