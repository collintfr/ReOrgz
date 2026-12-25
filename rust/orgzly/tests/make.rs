//! Makes random org text for the tests. The tests in `rules` use it too.
//! The choices come from random bytes, so `proptest` can shrink a case that fails.
#![allow(dead_code)]

use orgzly::{Date, DateTime, Delay, RepeatKind, Repeater, Time, TimeUnit, Timestamp};
use proptest::collection::vec;
use proptest::prelude::any;
use proptest::test_runner::{Config, RngSeed, TestRunner};

/// Runs a test on many random cases. They are the same each time, unless you set `PROPTEST_CASES`.
pub fn each(cases: u32, test: impl Fn(&mut Make)) {
    let config =
        if std::env::var_os("PROPTEST_CASES").is_some() { Config::default() } else { Config { cases, rng_seed: RngSeed::Fixed(7), ..Config::default() } };
    let result = TestRunner::new(Config { failure_persistence: None, ..config }).run(&vec(any::<u8>(), 0..2400), |bytes| {
        test(&mut Make(&bytes));
        Ok(())
    });
    if let Err(e) = result {
        panic!("{e}");
    }
}

/// Makes one case from the bytes.
pub fn with<T>(bytes: &[u8], make: impl Fn(&mut Make) -> T) -> T {
    make(&mut Make(bytes))
}

pub fn day(year: i64, month: u32, day: u32) -> Date {
    Date::new(year, month, day).unwrap()
}

pub fn at(date: Date, hour: u32, minute: u32) -> DateTime {
    date.at(Time::new(hour, minute).unwrap())
}

/// When the bytes run out, every choice takes its first option.
pub struct Make<'a>(&'a [u8]);

impl Make<'_> {
    fn next(&mut self) -> usize {
        let Some((first, rest)) = self.0.split_first() else { return 0 };
        self.0 = rest;
        usize::from(*first)
    }

    pub fn below(&mut self, n: usize) -> usize {
        (self.next() << 8 | self.next()) % n
    }

    /// With no bytes left the answer is "no", so that cases stay small.
    pub fn chance(&mut self, percent: usize) -> bool {
        self.below(100) >= 100 - percent
    }

    pub fn of<T: Clone>(&mut self, options: &[T]) -> T {
        options[self.below(options.len())].clone()
    }

    pub fn many<T>(&mut self, least: usize, most: usize, mut make: impl FnMut(&mut Self) -> T) -> Vec<T> {
        (0..least + self.below(most - least + 1)).map(|_| make(self)).collect()
    }

    pub fn date(&mut self) -> Date {
        day(2024, 1, 1).plus_days(self.below(1100) as i64).unwrap()
    }

    pub fn time(&mut self) -> Time {
        Time::new(self.below(24) as u32, self.below(60) as u32).unwrap()
    }

    pub fn moment(&mut self) -> DateTime {
        self.date().at(self.time())
    }

    pub fn repeater(&mut self, hours: bool) -> Repeater {
        let kind = self.of(&[RepeatKind::FromDate, RepeatKind::NextFuture, RepeatKind::FromDone]);
        let unit = if hours && self.chance(20) { TimeUnit::Hour } else { self.of(&[TimeUnit::Day, TimeUnit::Week, TimeUnit::Month, TimeUnit::Year]) };
        Repeater { kind, value: 1 + self.below(5) as i32, unit, habit_limit: None }
    }

    pub fn stamp(&mut self, repeats: usize) -> Timestamp {
        let time = if self.chance(50) { Some(self.time()) } else { None };
        let repeater = if self.chance(repeats) { Some(self.repeater(time.is_some())) } else { None };
        let delay = if self.chance(20) { Some(Delay { first_only: self.chance(30), value: 1 + self.below(8) as i32, unit: TimeUnit::Day }) } else { None };
        Timestamp { time, repeater, delay, ..Timestamp::on(self.date()) }
    }

    pub fn words(&mut self) -> String {
        const WORDS: &[&str] = &["Pay", "rent", "call", "Müller", "日本", "plan", "a/b", "TODO", "[1/2]", "x:y", "*bold*", "done"];
        self.many(1, 4, |m| m.of(WORDS)).join(" ")
    }

    pub fn tag(&mut self) -> &'static str {
        self.of(&["work", "home", "alarm", "@shop", "über", "x_1"])
    }

    /// A valid entry, in many of the shapes that people and Emacs write.
    pub fn entry(&mut self, level: usize) -> String {
        let mut text = "*".repeat(level) + " " + self.of(&["", "TODO ", "DONE ", ""]) + self.of(&["", "", "", "", "[#A] ", "[#C] "]);
        text += &format!("Item {}", self.words());
        if self.chance(40) {
            let tags = self.many(1, 2, |m| m.tag());
            text += &format!("{}:{}:", self.of(&[" ", "        "]), tags.join(":"));
        }
        text += "\n";
        if self.chance(50) {
            let mut dates = vec![format!("SCHEDULED: {}", self.stamp(40)), format!("DEADLINE: {}", self.stamp(40))];
            let first = self.below(2);
            dates.swap(0, first);
            dates.truncate(1 + self.below(2));
            text += &format!("{}{}\n", self.of(&["", "  "]), dates.join(" "));
        }
        if self.chance(30) {
            text += &format!(":PROPERTIES:\n:Effort:   0:30\n:NOTE: {}\n:END:\n", self.words());
        }
        for _ in 0..self.below(4) {
            let line = match self.below(4) {
                0 => String::new(),
                1 => self.words(),
                2 => format!("- [ ] {}", self.words()),
                _ => format!("See {}", self.stamp(0)),
            };
            text += &format!("{}{line}\n", self.of(&["", "  "]));
        }
        text
    }

    /// A valid file with at least one entry.
    pub fn org(&mut self) -> String {
        let mut text = if self.chance(40) { "#+TITLE: Test\n".to_owned() + self.of(&["", "\n", "Intro text\n\n"]) } else { String::new() };
        let mut level = 1;
        for _ in 0..=self.below(6) {
            text += &self.entry(level);
            level = 1 + self.below(level + 1);
        }
        text
    }

    /// Text that may break every rule.
    pub fn any_text(&mut self) -> String {
        const LINES: &[&str] = &[
            "* ",
            "** TODO ",
            "*",
            "***x",
            " * a",
            ":PROPERTIES:",
            ":END:",
            ":a: b",
            "SCHEDULED: <2026-02-30 Mon>",
            "DEADLINE: <2026-01-02 Fri 10:00 +1w>",
            "CLOSED: [2026-01-02 Fri 10:00]",
            "#+TODO: A B | C",
            "#+begin_src",
            "* A thing :x:",
            "\t",
            "[#A]",
            "::",
            "  ",
            "é😀",
            "Pay *rent*",
        ];
        let ends = ["\n", "\n", "\n", "\r\n", "", " "];
        self.many(0, 14, |m| m.of(LINES).to_owned() + m.of(&ends)).concat()
    }

    pub fn text(&mut self) -> String {
        if self.chance(50) { self.any_text() } else { self.org() }
    }
}
