//! Reads the dates and times that a model writes.

use std::sync::LazyLock;

use orgzly::text::{S, compile, trim};
use orgzly::{DateTime, Timestamp};
use regex::Regex;

const PART: &str = r"([0-9]+(?:\.[0-9]+)?){S}*(s|sec|secs|seconds?|m|min|mins|minutes?|h|hr|hrs|hours?|d|days?|w|weeks?)(?![a-z])";
static PARTS: LazyLock<fancy_regex::Regex> = LazyLock::new(|| fancy("PART"));
static FROM_NOW: LazyLock<fancy_regex::Regex> =
    LazyLock::new(|| fancy(r"\A(?:in{S}+|\+{S}*)?((?:(?:,|and)?{S}*PART{S}*)+)(?:from now|later)?({S}(?:\+\+|\.\+|\+)[0-9]+[hdwmy])?\z"));

fn fancy(source: &str) -> fancy_regex::Regex {
    fancy_regex::Regex::new(&source.replace("PART", PART).replace("{S}", S)).expect("the pattern is fixed and valid")
}

/// The length and the repeat in a text such as "in 5 min ++1d".
fn from_now(text: &str) -> Option<(String, String)> {
    let text = trim(trim(text).trim_matches(['<', '>'])).to_lowercase();
    let found = FROM_NOW.captures(&text).ok()??;
    let group = |i: usize| found.get(i).map_or("", |g| g.as_str()).to_owned();
    Some((group(1), group(4)))
}

/// True if the user counted from now, as in "in 5 min".
pub fn is_from_now(text: &str) -> bool {
    from_now(text).is_some()
}

/// The next whole minute, because org dates have no seconds.
pub fn whole_minute(at: DateTime) -> DateTime {
    let start = at.whole_minute();
    if start == at { at } else { start.plus_minutes(1).unwrap_or(at) }
}

/// Accepts dates with or without org brackets and weekday names. With `asked`, the time of the
/// user's message, it also accepts times such as "in 5 min", "+2h" and "in 3 days".
pub fn parse(text: &str, asked: Option<DateTime>) -> Option<Timestamp> {
    static T: LazyLock<Regex> = LazyLock::new(|| compile(r"\A([0-9]{4}-[0-9]{2}-[0-9]{2})T"));
    static SECONDS: LazyLock<Regex> = LazyLock::new(|| compile(r"([0-9]{1,2}:[0-9]{2}):[0-9]{2}(?:\.[0-9]+)?Z?"));
    if let Some((asked, (length, repeat))) = asked.and_then(|asked| Some((asked, from_now(text)?))) {
        return after(asked, &length, trim(&repeat));
    }
    let plain = trim(text).trim_matches(['<', '>', '[', ']']);
    let plain = SECONDS.replace_all(&T.replace(plain, "$1 "), "$1").into_owned();
    Timestamp::parse(&format!("<{plain}>"))
}

fn after(asked: DateTime, length: &str, repeat: &str) -> Option<Timestamp> {
    let (mut seconds, mut is_whole) = (0.0, true);
    for part in PARTS.captures_iter(length) {
        let part = part.ok()?;
        let count: f64 = part[1].parse().ok()?;
        let unit = match part[2].as_bytes()[0] {
            b's' => 1,
            b'm' => 60,
            b'h' => 3600,
            b'd' => 86_400,
            _ => 604_800,
        };
        seconds += count * f64::from(unit);
        is_whole &= unit >= 86_400 && count % 1.0 == 0.0;
    }
    if seconds > 3.2e9 {
        return None;
    }
    let at = whole_minute(asked.plus_seconds(seconds as i64)?);
    let plain = Timestamp { time: if is_whole { None } else { Some(at.time) }, ..Timestamp::on(at.date) };
    if repeat.is_empty() { Some(plain) } else { Timestamp::parse(&format!("{} {repeat}>", plain.to_string().trim_end_matches('>'))) }
}
