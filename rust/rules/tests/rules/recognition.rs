use rules::objects;
use rules::recognition::confirmation::{COCO, Confirmation, Policy};
use rules::recognition::label_text::{Rules, is_usable, matches, select_keywords, tokens, verify};
use rules::recognition::written_reason::{Issue, check, words};

use crate::make::{Make, each};
use crate::own;

const LABEL: [&str; 7] =
    ["Walgreens", "NON-DROWSY", "Allergy Relief", "24 HOUR ALLERGY", "FEXOFENADINE HYDROCHLORIDE", "TABLETS, 180 mg / ANTIHISTAMINE", "45 TABLETS"];

fn has(all: &[String], word: &str) -> bool {
    all.iter().any(|w| w == word)
}

#[test]
fn an_item_keeps_the_words_that_most_pictures_show() {
    let all = tokens(&LABEL);
    assert!(["WALGREENS", "FEXOFENADINE", "180MG", "24HOUR"].iter().all(|w| has(&all, w)));
    assert!(!has(&all, "TABLETS") && !has(&all, "45"));
    let other = tokens(&["FEXOFENADINE", "ALLERGY", "RELIEF"]);
    let kept = select_keywords(&[all, tokens(&LABEL[1..]), tokens(&[&LABEL[..], &["WOOD"]].concat()), other], &Rules::default());
    assert_eq!(kept[0], "FEXOFENADINE");
    assert!(!has(&kept, "WOOD") && is_usable(&kept, &Rules::default()));
}

#[test]
fn a_label_is_known_despite_misread_letters_and_another_product_is_not() {
    let kept = select_keywords(&[tokens(&LABEL), tokens(&LABEL), tokens(&LABEL)], &Rules::default());
    let is_it = |lines: &[&str]| verify(&kept, &tokens(lines), &Rules::default()).verified;
    assert!(is_it(&["Walgreens", "Alergy Relief", "FEXOFENADlNE", "180 mg"]));
    assert!(!is_it(&["CeraVe", "Hydrating Facial Cleanser", "Normal to Dry Skin", "12 FL OZ"]));
    // The same brand, but another medicine.
    assert!(!is_it(&["Walgreens", "Pain Relief", "IBUPROFEN TABLETS 200 mg", "24 HOUR"]));
    // Short words must match exactly.
    assert!(!matches("24HR", &own(&["24H2"])) && matches("ALLERGY", &own(&["ALERGY"])));
}

/// Shows frames to the camera check: how sure it is, and when. Returns the times when it confirms.
fn confirmed(policy: Policy, frames: &[(f32, i64)]) -> Vec<i64> {
    let mut gate = Confirmation::new(policy);
    frames.iter().filter(|(sure, at)| gate.observe((*sure > 0.0 || sure.is_nan()).then_some(*sure), *at)).map(|f| f.1).collect()
}

#[test]
fn a_thing_counts_once_after_three_good_frames_in_a_row() {
    assert_eq!(confirmed(COCO, &[(0.6, 0), (0.9, 75), (0.7, 150), (0.8, 225)]), [150]);
    // A quick burst of frames isn't enough.
    assert_eq!(confirmed(COCO, &[(0.9, 0), (0.9, 10), (0.9, 20), (0.9, 150)]), [150]);
    for miss in [0.0, 0.599, f32::NAN] {
        assert_eq!(confirmed(COCO, &[(0.8, 0), (0.8, 100), (miss, 200), (0.8, 300), (0.8, 400), (0.8, 500)]), [500]);
    }
    // Old and repeated frames don't count, and neither do frames before a long gap.
    assert_eq!(confirmed(COCO, &[(0.8, 100), (0.8, 100), (0.8, 50), (0.8, 200), (0.8, 300)]), [300]);
    assert_eq!(confirmed(COCO, &[(0.8, 0), (0.8, 100), (0.8, 601), (0.8, 701), (0.8, 801)]), [801]);
}

#[test]
fn a_wider_window_allows_one_missed_frame_and_forgets_old_ones() {
    let policy = || Policy { min_confidence: 0.5, required_matches: 4, min_span_millis: 0, max_frame_gap_millis: 700, window_frames: 6 };
    assert_eq!(confirmed(policy(), &[(1.0, 0), (1.0, 100), (0.0, 200), (1.0, 300), (1.0, 400)]), [400]);
    let mut gate = Confirmation::new(policy());
    for i in 0..10 {
        assert!(!gate.observe((i < 3 || i == 9).then_some(1.0), i * 100));
    }
    assert_eq!(gate.progress(), 0.25);
    gate.reset();
    assert_eq!(gate.progress(), 0.0);
}

/// Real reasons that people wrote.
fn genuine() -> Vec<&'static str> {
    include_str!("genuine_reasons.txt").split("\n---\n").map(str::trim).filter(|t| !t.is_empty()).collect()
}

fn first(text: &str, count: usize) -> String {
    text.split_whitespace().take(count).collect::<Vec<_>>().join(" ")
}

fn is_accepted(text: &str) -> bool {
    check(text, true, 200).is_empty()
}

#[test]
fn a_real_reason_passes_and_every_trick_fails() {
    let real = genuine();
    assert!(real.len() >= 12);
    for text in &real {
        assert_eq!(check(text, true, 200), [], "{text}");
    }
    let lorem = "Lorem ipsum dolor sit amet, consectetur adipiscing elit, sed do eiusmod tempor incididunt ut labore et dolore magna aliqua. \
                 Ut enim ad minim veniam, quis nostrud exercitation ullamco laboris nisi ut aliquip ex ea commodo consequat. ";
    let half = first(real[1], 110);
    let variants = "I am tired. I want sleep. Please stop now. No bottle here. ".repeat(11) + &"Stop it. ".repeat(40);
    let long = format!("{} {}", real[0], real[3]);
    let numbers = (0..220).map(|n| (n * 7).to_string()).collect::<Vec<_>>().join(" ");
    let tricks = [
        first(&lorem.repeat(5), 220),
        "I cannot find the bottle this morning. ".repeat(30),
        format!("{half} {half}"),
        "alarm alarm alarm alarm alarm alarm alarm alarm alarm. ".repeat(24),
        first(&real[2].replace(['.', '!', '?'], ""), 210),
        first(real[0], 199) + ".",
        first(&long, 251) + ".",
        String::new(),
        variants,
        numbers,
    ];
    for text in &tricks {
        assert!(!is_accepted(text), "{text}");
    }
    assert_eq!(check(&tricks[5], true, 200)[0], Issue::TooShort(199));
    assert!(check(&tricks[6], true, 200).contains(&Issue::TooLong(251)));
}

#[test]
fn random_words_and_letters_are_not_a_reason() {
    const NAMES: &[&str] = &[
        "window", "orange", "planet", "guitar", "pencil", "garden", "rocket", "silver", "bottle", "candle", "forest", "button", "pillow", "mirror", "basket",
        "ladder", "jacket", "carpet", "turtle", "bridge", "castle", "rabbit", "violin", "pepper", "monkey", "tomato", "wallet", "kitten", "anchor", "cookie",
        "dragon", "engine", "falcon", "hammer", "island", "jungle", "kettle", "lemon", "magnet", "napkin", "oyster", "parrot", "quartz", "riddle", "saddle",
    ];
    each(50, |m| {
        let text = |m: &mut Make, word: fn(&mut Make) -> String| (0..11).map(|_| m.many(20, 20, word).join(" ") + ". ").collect::<String>();
        assert!(!is_accepted(&text(m, |m| m.of(NAMES).to_owned())));
        assert!(!is_accepted(&text(m, |m| m.many(4, 8, |m| m.of(&['q', 'w', 'r', 't', 'p', 's', 'd', 'f', 'g', 'h', 'k', 'z', 'x'])).into_iter().collect())));
    });
}

#[test]
fn reasons_work_in_other_languages() {
    // Japanese has no spaces between words.
    assert!(words("私は今朝薬を飲みました。").len() > 3);
    assert!(!check(genuine()[0], false, 200).contains(&Issue::NotProse));
}

#[test]
fn the_camera_knows_things_by_their_everyday_names() {
    assert!(objects::IDS.iter().all(|id| objects::search(id)[0] == *id));
    assert_eq!(objects::search("my coffee mug")[0], "cup");
}
