// Copied from QRAlarm (GPLv3), https://github.com/sweakpl/qralarm-android, and its fork by collintfr.
//! Things that the camera can recognize, to stop an alarm.

use std::cmp::Reverse;
use std::sync::LazyLock;

use orgzly::text::{trim, utf16_len};
use regex::Regex;

/// The names from the label map of the camera model, in order. Never save the text that a screen shows.
pub const IDS: [&str; 80] = [
    "airplane",
    "apple",
    "backpack",
    "banana",
    "baseball bat",
    "baseball glove",
    "bear",
    "bed",
    "bench",
    "bicycle",
    "bird",
    "boat",
    "book",
    "bottle",
    "bowl",
    "broccoli",
    "bus",
    "cake",
    "car",
    "carrot",
    "cat",
    "cell phone",
    "chair",
    "clock",
    "couch",
    "cow",
    "cup",
    "dining table",
    "dog",
    "donut",
    "elephant",
    "fire hydrant",
    "fork",
    "frisbee",
    "giraffe",
    "hair drier",
    "handbag",
    "horse",
    "hot dog",
    "keyboard",
    "kite",
    "knife",
    "laptop",
    "microwave",
    "motorcycle",
    "mouse",
    "orange",
    "oven",
    "parking meter",
    "person",
    "pizza",
    "potted plant",
    "refrigerator",
    "remote",
    "sandwich",
    "scissors",
    "sheep",
    "sink",
    "skateboard",
    "skis",
    "snowboard",
    "spoon",
    "sports ball",
    "stop sign",
    "suitcase",
    "surfboard",
    "teddy bear",
    "tennis racket",
    "tie",
    "toaster",
    "toilet",
    "toothbrush",
    "traffic light",
    "train",
    "truck",
    "tv",
    "umbrella",
    "vase",
    "wine glass",
    "zebra",
];

/// Everyday names for the same things.
const OTHER_NAMES: [(&str, &str); 35] = [
    ("mug", "cup"),
    ("coffee mug", "cup"),
    ("coffee cup", "cup"),
    ("glass", "wine glass"),
    ("phone", "cell phone"),
    ("mobile phone", "cell phone"),
    ("smartphone", "cell phone"),
    ("fridge", "refrigerator"),
    ("television", "tv"),
    ("plant", "potted plant"),
    ("houseplant", "potted plant"),
    ("flower pot", "potted plant"),
    ("sofa", "couch"),
    ("hair dryer", "hair drier"),
    ("hairdryer", "hair drier"),
    ("blow dryer", "hair drier"),
    ("table", "dining table"),
    ("computer", "laptop"),
    ("remote control", "remote"),
    ("computer mouse", "mouse"),
    ("bike", "bicycle"),
    ("motorbike", "motorcycle"),
    ("plane", "airplane"),
    ("ball", "sports ball"),
    ("purse", "handbag"),
    ("bag", "handbag"),
    ("doughnut", "donut"),
    ("teddy", "teddy bear"),
    ("stuffed animal", "teddy bear"),
    ("faucet", "sink"),
    ("tap", "sink"),
    ("stove", "oven"),
    ("water bottle", "bottle"),
    ("rucksack", "backpack"),
    ("tooth brush", "toothbrush"),
];

/// Where each thing is, or what kind of thing it is. A person asks for "something in the kitchen".
const KINDS: [(&str, &str); 15] = [
    ("kitchen food drink cooking", "bottle, wine glass, cup, fork, knife, spoon, bowl, microwave, oven, toaster, sink, refrigerator, dining table"),
    ("food fruit vegetable snack kitchen eat", "banana, apple, sandwich, orange, broccoli, carrot, hot dog, pizza, donut, cake"),
    ("bathroom", "toilet, sink, hair drier, toothbrush, scissors"),
    ("bedroom", "bed, clock, book, teddy bear, tie, chair, cell phone"),
    ("living room lounge", "couch, chair, tv, remote, potted plant, vase, book, clock"),
    ("furniture", "bench, chair, couch, bed, dining table"),
    ("office desk electronics device work", "laptop, mouse, keyboard, cell phone, tv, remote"),
    ("office desk stationery school", "book, scissors, clock, chair"),
    ("bag luggage travel hallway", "backpack, handbag, suitcase, umbrella"),
    ("clothes clothing wear", "tie, handbag, backpack"),
    ("animal pet", "bird, cat, dog, horse, sheep, cow, elephant, bear, zebra, giraffe"),
    (
        "sport sports exercise game toy",
        "frisbee, skis, snowboard, sports ball, kite, baseball bat, baseball glove, skateboard, surfboard, tennis racket, bicycle",
    ),
    ("vehicle transport street outside outdoors", "bicycle, car, motorcycle, airplane, bus, train, truck, boat"),
    ("street outside outdoors garden", "traffic light, fire hydrant, stop sign, parking meter, bench, potted plant, bird, dog, cat"),
    ("child toy", "teddy bear, kite, frisbee, sports ball"),
];

static WORD: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"[\p{L}\p{N}]+").expect("the pattern is fixed and valid"));

/// The word itself, and the word without a plural ending.
fn forms(word: &str) -> [&str; 3] {
    [word, word.strip_suffix('s').unwrap_or(word), word.strip_suffix("es").unwrap_or(word)]
}

/// Every thing that fits a word in `text`, the closest first. The words can be names, everyday names, places or kinds.
pub fn search(text: &str) -> Vec<&'static str> {
    let lower = text.to_lowercase();
    let mut words: Vec<&str> = Vec::new();
    for word in WORD.find_iter(&lower).map(|m| m.as_str()).filter(|w| utf16_len(w) > 1).flat_map(forms) {
        if !words.contains(&word) {
            words.push(word);
        }
    }
    // "living room" and "coffee mug" are two words, so compare the whole text too.
    let (whole, typed) = (format!(" {} ", words.join(" ")), format!(" {lower} "));
    let named = find(text);
    let score = |id: &str| {
        let names = || std::iter::once(id).chain(OTHER_NAMES.iter().filter(|o| o.1 == id).map(|o| o.0));
        let has = |w: &str| words.contains(&w);
        if named == Some(id) {
            4
        } else if names().any(|n| has(n) || whole.contains(&format!(" {n} ")) || typed.contains(&format!(" {n} "))) {
            3
        } else if names().any(|n| n.split(' ').any(has)) {
            2
        } else {
            i32::from(KINDS.iter().any(|(kind, things)| things.split(", ").any(|t| t == id) && kind.split(' ').any(has)))
        }
    };
    let mut found: Vec<(i32, &str)> = IDS.iter().map(|id| (score(id), *id)).filter(|f| f.0 > 0).collect();
    found.sort_by_key(|f| Reverse(f.0));
    found.into_iter().map(|f| f.1).collect()
}

/// Finds a thing by its name or by an everyday name for it, such as "fridge" or "Bananas".
pub fn find(name: &str) -> Option<&'static str> {
    let lower = trim(name).to_lowercase().replace(['_', '-'], " ");
    let word = ["a ", "an ", "my ", "the "].iter().fold(lower.as_str(), |w, start| w.strip_prefix(start).unwrap_or(w));
    forms(word).into_iter().find_map(|w| IDS.iter().copied().find(|id| *id == w).or_else(|| OTHER_NAMES.iter().find(|o| o.0 == w).map(|o| o.1)))
}
