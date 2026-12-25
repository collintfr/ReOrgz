//! Turns bytes into a case. Random bytes give random cases. A fuzzer can also change the bytes one
//! at a time to reach new code. When the bytes run out, every choice takes its first option.

mod thoughty;

use crate::answer::{ITEM, PART, show};

pub struct Bytes<'a>(pub &'a [u8]);

/// Characters and words that Java and Rust could treat in different ways, and parts of org's syntax.
const ODD: &[&str] = &[
    " ",
    "\n",
    "\n",
    "\t",
    "\r\n",
    "\r",
    "*",
    ":",
    "-",
    "[",
    "]",
    "<",
    ">",
    "|",
    "/",
    "=",
    "~",
    "\"",
    "\\",
    "(",
    ")",
    "#",
    "@",
    "%",
    "_",
    ".",
    "+",
    "0",
    "9",
    "a",
    "Z",
    "\u{b}",
    "\u{c}",
    "\u{1c}",
    "\u{1f}",
    "\u{85}",
    "\u{a0}",
    "\u{2028}",
    "\u{2029}",
    "\u{202f}",
    "\u{3000}",
    "\u{200b}",
    "\u{180e}",
    "\u{feff}",
    "\u{17f}",
    "\u{212a}",
    "\u{130}",
    "\u{131}",
    "\u{df}",
    "\u{1e9e}",
    "\u{1c5}",
    "\u{3c2}",
    "\u{3a3}",
    "\u{fb01}",
    "\u{1fb3}",
    "\u{390}",
    "e\u{301}",
    "\u{301}",
    "\u{661}",
    "\u{ff11}",
    "\u{1f600}",
    "\u{10428}",
    "\u{10400}",
    "é",
    "日本",
    "\0",
    "\u{fffd}",
    "\u{1d7d8}",
    "\u{ab70}",
    "\u{13a0}",
];

const LINES: &[&str] = &[
    "* ",
    "** ",
    "*** ",
    "* TODO ",
    "** DONE ",
    "* TODO",
    "*",
    "***x",
    " * a",
    "* A thing :x:",
    "* [#A] b :a:b:",
    "* TODO [#Z]",
    "* NEXT x",
    "* WAIT(w) y",
    ":PROPERTIES:",
    ":properties:",
    ":END:",
    ":end:",
    " :END: ",
    ":LOGBOOK:",
    ":a: b",
    ":a:b: c",
    ":ID: 7",
    ":ID:   8",
    ":Effort:   0:30",
    "  :Effort:",
    ":REPEAT_UNTIL: [2026-01-01 Thu]",
    ":REPEAT_UNTIL: 2027-03-01",
    ":REPEAT_TO_STATE: NEXT",
    ":ARCHIVE: ::* Old",
    ":ARCHIVE_TIME: x",
    ":ARCHIVE_OLPATH: a/b\\/c",
    ":CREATED: [2026-01-01 Thu 10:00]",
    ":LAST_REPEAT: [2026-01-01 Thu 10:00]",
    ":CATEGORY: c",
    "SCHEDULED: <2026-02-30 Mon>",
    "DEADLINE: <2026-01-02 Fri 10:00 +1w>",
    "CLOSED: [2026-01-02 Fri 10:00]",
    "SCHEDULED: ",
    "#+TODO: A B | C",
    "#+TODO: NEXT(n) WAIT(w@/!) | DONE(d) DROPPED",
    "#+todo: X",
    "#+SEQ_TODO: TODO | (x) TODO",
    "#+TODO: |",
    "#+TITLE: T",
    "#+title:",
    "#+FILETAGS: :f:g: h",
    "#+ARCHIVE: old.org::* From %s",
    "#+ARCHIVE: ::* Old",
    "#+ARCHIVE: %s::",
    "#+ARCHIVE: ::* DONE tasks",
    "#+ARCHIVE: ::* TODO tasks :x:",
    "#+CATEGORY: k",
    "#+begin_src",
    "#+END_SRC",
    "#+x: y",
    "# comment",
    "#",
    "- [ ] one",
    "  - [X] two",
    "1. [-] three",
    "+ [x] four",
    "- [ ]",
    "* Shop [0/2] [5%] [/] [%]",
    "[[a][b]] [[*c]]",
    "https://a.b/c)",
    "e\u{301}https://a.b/[[c]]",
    "e\u{301}\u{302}DEADLINE:",
    "-\u{301}CLOCK:",
    "a *bold* /it/ =co= ~de~ *x",
    "*a-*-b* =c(=.d= /e'/ f/",
    "(*b*) *b*c =a~ ~a= a*b* *b*",
    "<2026-01-01 Thu>--<2026-01-03 Sat>",
    "<2026-1-1>",
    "[2026-01-01 x",
    "\t",
    "  ",
    "",
    "see ::",
];

const WORDS: &[&str] = &[
    "Pay", "rent", "call", "Müller", "日本", "plan", "a/b", "TODO", "DONE", "NEXT", "[1/2]", "[50%]", "x:y", "*bold*", "done", "ID", "ſ", "ß", "", " ", ":x:",
    "Old", "🎉",
];
const TAGS: &[&str] =
    &["work", "home", "ARCHIVE", "@shop", "über", "x_1", "WORK", "a:b", "", "a b", "日", "alarm", "alarm", "nag", "silent", "notify", "Alarm"];
/// Lines for the drawer of a note with an alarm.
const ALARM_LINES: &[&str] = &[
    ":ALARM_LEAD: 10",
    ":ALARM_LEAD: 1h 1d",
    ":ALARM_LEAD: soon",
    ":ALARM_LEAD: 0 0 90min",
    ":ALARM_DAYS: mon fri",
    ":ALARM_DAYS: su",
    ":ALARM_DAYS: x",
    ":ALARM_AT: all",
    ":ALARM_AT: Event",
    ":ALARM_AT: deadline",
    ":ALARM_AT: scheduled",
    ":ALARM_OFF: t",
    ":ALARM_OFF:",
    ":ALARM_DISMISS: code:Kitchen",
    ":ALARM_DISMISS: object:Cup",
    ":ALARM_DISMISS: item: a,, b ",
    ":ALARM_DISMISS: slider",
    ":ALARM_DISMISS: code:",
    ":ALARM_SOUND: horn",
    ":ALARM_SNOOZE: 5",
    ":ALARM_SNOOZE: +１٥",
    ":ALARM_SNOOZE: 1+",
    ":ALARM_SNOOZE: +999",
    ":ALARM_SNOOZE: -1",
    ":ALARM_SNOOZE: x",
    ":CUSTOM_ID: c",
    ":ID: 7",
    ":ID: 7",
    ":REPEAT_UNTIL: 2025-06-01",
];
const LINKS: &[&str] = &[
    "https://a.b",
    "HTTPS:x",
    "maılto:x",
    "fİle:home.org",
    "tel:1",
    "id:7",
    "ID: 7 ::x",
    "id:8",
    "Pay",
    "*pay",
    "*Müller",
    "#c",
    "file:home.org",
    "file:home.org::*Pay",
    "file:home.org::#c",
    "./home.org",
    "../home.org",
    "../../x",
    "/a/b/home.org",
    "~/home.org",
    "~/x/home.org::Pay",
    "file:///sdcard/x/home.org",
    "pic.png",
    "file:pic",
    "x/pic.png",
    "nothing",
    "home.org::nothing",
    "b.org",
    "x/../home.org",
    "//home.org",
    "file://",
    "/",
    ".",
    "::",
    "Über.org",
    "über",
    "",
];
const NAMES: &[&str] = &[
    "none",
    "code:Kitchen",
    "CODE: x ",
    "object:TOOTHBRUSH",
    "object:x",
    "item:Pills, Vitamins",
    "item:,",
    "slider",
    "Numbers",
    " reason ",
    "code",
    "fridge",
    "Bananas",
    "the coffee mug",
    "something in the kitchen",
    "living room",
    "my teddy_bear",
    "glasses",
    "bus",
    "10",
    "10min",
    "2h",
    "1d 1h",
    "3 w",
    "10MİN",
    "99999999999m",
    "100001",
    "100000",
    "5\u{85}",
    "mon fri",
    "tu,WE",
    "sunday m",
    "\u{a0}\u{a0}",
    "mon tue wed thu fri sat sun",
    "toys",
    "a an my the cup",
];
const FILES: &[&str] = &["home.org", "x/home.org", "a/b/c", "Über.org", "", ".org", "x/", "%s.org"];

impl Bytes<'_> {
    fn next(&mut self) -> usize {
        let Some((first, rest)) = self.0.split_first() else { return 0 };
        self.0 = rest;
        usize::from(*first)
    }

    pub fn below(&mut self, n: usize) -> usize {
        if n <= 256 { self.next() * n / 256 } else { (self.next() << 16 | self.next() << 8 | self.next()) % n }
    }

    fn chance(&mut self, percent: usize) -> bool {
        // With no bytes left the answer is "no", so that cases stay small.
        self.below(100) >= 100 - percent
    }

    fn of<'t>(&mut self, options: &[&'t str]) -> &'t str {
        options[self.below(options.len())]
    }

    fn maybe(&mut self, value: impl Into<String>) -> String {
        if self.chance(70) { show(Some(value.into())) } else { show(None::<&str>) }
    }

    fn words(&mut self) -> String {
        (0..=self.below(4)).map(|_| self.of(WORDS)).collect::<Vec<_>>().join(" ")
    }

    fn day(&mut self) -> i64 {
        match self.below(20) {
            // Dates far away, and the days around a leap day.
            19 => self.below(6_000_000) as i64 - 719_528,
            18 => 19_780 + self.below(6) as i64,
            _ => 19_723 + self.below(1100) as i64,
        }
    }

    fn moment(&mut self) -> String {
        format!("{} {}", self.day(), self.below(86_400))
    }

    fn cookie(&mut self) -> String {
        let value = match self.below(12) {
            0 => 0,
            11 => self.below(16_000_000),
            10 => 2_147_483_647 + self.below(2),
            n => n,
        };
        if self.chance(8) {
            // The longest repeats that still count as often, and the ones just after.
            return self.of(&["+168h", "+169h", "++7d", "++8d", "+1w", "+2w"]).to_owned();
        }
        format!("{}{value}{}", self.of(&["+", "++", ".+", "-", "--"]), self.of(&["d", "w", "m", "y", "h"]))
    }

    fn stamp(&mut self) -> String {
        let (mut open, mut close) = ("<", ">");
        if self.chance(20) {
            (open, close) = ("[", "]");
        }
        let date = match orgzly::Date::EPOCH.plus_days(self.day()) {
            Some(d) if !self.chance(5) => d.to_string(),
            _ => format!("20{:02}-{:02}-{:02}", self.below(100), self.below(15), self.below(33)),
        };
        let mut text = format!("{open}{date}{}", self.of(&[" Mon", " Thu", "", "  dim.", " 日", " a b", "\u{a0}x"]));
        if self.chance(50) {
            text += &format!(" {}:{:02}", self.below(25), self.below(61));
            if self.chance(30) {
                text += &format!("-{}:{:02}", self.below(24), self.below(60));
            }
        }
        for _ in 0..[0, 0, 1, 1, 2, 3][self.below(6)] {
            text += &format!(" {}", self.cookie());
            if self.chance(15) {
                text += &format!("/{}d", self.below(9));
            }
        }
        text + close
    }

    fn entry(&mut self, level: usize, end: &str) -> String {
        let mut text = "*".repeat(level) + " ";
        text += self.of(&["", "", "TODO ", "DONE ", "NEXT "]);
        text += self.of(&["", "", "", "[#A] ", "[#C]"]);
        text += &self.words();
        if self.chance(10) {
            text += &self.stamp();
        }
        if self.chance(30) {
            text += &format!("{}:{}:", self.of(&[" ", "      ", "\t"]), (0..=self.below(2)).map(|_| self.of(TAGS)).collect::<Vec<_>>().join(":"));
        }
        text += end;
        if self.chance(45) {
            text += self.of(&["", "", "  ", "\t"]);
            let dates: Vec<String> = (0..=self.below(3)).map(|_| format!("{}: {}", self.of(&["SCHEDULED", "DEADLINE", "CLOSED"]), self.stamp())).collect();
            text += &(dates.join(" ") + end);
        }
        if self.chance(35) {
            text += &format!(":PROPERTIES:{end}");
            for _ in 0..=self.below(3) {
                text += &match self.below(6) {
                    4 | 5 => self.of(ALARM_LINES).to_owned() + end,
                    0 => format!(":NOTE: {}{end}", self.words()),
                    1 => format!(":ID: {}{end}", self.below(4)),
                    2 => format!(":{}:   {}{end}", self.of(&["X", "x", "Effort", "CREATED", "REPEAT_UNTIL", "LAST_REPEAT"]), self.stamp()),
                    _ => self.of(LINES).to_owned() + end,
                };
            }
            text += &format!(":END:{end}");
        }
        for _ in 0..self.below(5) {
            text += &match self.below(6) {
                0 => self.words(),
                1 => String::new(),
                2 => format!("- [{}] {}", self.of(&[" ", "X", "-"]), self.words()),
                3 => format!("See {}", self.stamp()),
                4 => format!("{}--{}", self.stamp(), self.stamp()),
                _ => self.of(LINES).to_owned(),
            };
            text += end;
        }
        text
    }

    pub fn org(&mut self) -> String {
        let end = self.of(&["\n", "\n", "\n", "\r\n"]);
        let mut text = String::new();
        for _ in 0..self.below(4) {
            text += &(self.of(LINES).to_owned() + end);
        }
        let mut level = 1;
        for _ in 0..self.below(8) {
            text += &self.entry(level, end);
            level = 1 + self.below(level + 2);
        }
        if self.chance(15) {
            text.pop();
        }
        text
    }

    fn lines(&mut self) -> String {
        (0..self.below(16)).map(|_| self.of(LINES).to_owned() + self.of(&["\n", "\n", "\n", "\r\n", "", " "])).collect()
    }

    fn odd(&mut self) -> String {
        (0..self.below(40)).map(|_| self.of(ODD)).collect()
    }

    /// Text straight from the bytes, so that a fuzzer controls each character.
    fn plain(&mut self) -> String {
        let size = self.below(200).min(self.0.len());
        let (text, rest) = self.0.split_at(size);
        self.0 = rest;
        String::from_utf8_lossy(text).replace(['\u{1}', '\u{2}', '\u{3}'], " ")
    }

    /// Small damage: characters that go missing, appear or repeat.
    fn damage(&mut self, text: String) -> String {
        let mut chars: Vec<char> = text.chars().collect();
        for _ in 0..=self.below(6) {
            let at = self.below(chars.len() + 1);
            let end = (at + self.below(12)).min(chars.len());
            match self.below(4) {
                0 => drop(chars.drain(at..end)),
                1 => drop(chars.splice(at..at, self.of(ODD).chars())),
                2 => drop(chars.splice(at..at, self.of(LINES).chars())),
                _ => {
                    let copy = chars[at..end].to_vec();
                    let to = self.below(chars.len() + 1);
                    chars.splice(to..to, copy);
                }
            }
        }
        chars.into_iter().collect()
    }

    pub fn text(&mut self) -> String {
        match self.below(10) {
            0..=3 => self.org(),
            4..=6 => {
                let text = self.org();
                self.damage(text)
            }
            7 => self.lines(),
            8 => self.odd(),
            _ => self.plain(),
        }
    }

    fn short(&mut self) -> String {
        match self.below(6) {
            0 => self.odd(),
            1 => self.of(LINES).to_owned(),
            2 => self.plain(),
            _ => self.words(),
        }
    }

    fn keywords(&mut self) -> String {
        match self.below(4) {
            3 => format!("NEXT{PART}TODO{ITEM}DONE{PART}DROPPED"),
            _ => format!("TODO{ITEM}DONE"),
        }
    }

    fn state(&mut self) -> String {
        let word = self.of(&["TODO", "DONE", "DONE", "NEXT", "DROPPED", "x"]);
        self.maybe(word)
    }

    /// Level, title, state, priority and tags.
    fn heading(&mut self) -> String {
        let title = self.short();
        let state = self.state();
        let priority = self.of(&["~", "=A", "=9"]);
        let tags: Vec<_> = (0..self.below(3)).map(|_| self.of(TAGS)).collect();
        [&self.below(5).to_string(), &title, &state, priority, &tags.join(PART)].join(ITEM)
    }

    fn step(&mut self) -> String {
        const STEPS: &[&str] = &[
            "heading", "plan", "plan", "property", "property", "text", "body", "log", "level", "until", "toggle", "toggle", "change", "change", "change",
            "state", "append", "insert", "remove", "arrange", "arrange", "archive", "archive", "sweep", "restore", "restore", "setting", "preamble",
        ];
        let step = self.of(STEPS);
        let i = self.below(100);
        let rest = match step {
            "heading" => self.heading(),
            "append" | "insert" => [self.heading(), self.short()].join(ITEM),
            "plan" => {
                let stamp = self.stamp();
                [self.of(&["SCHEDULED", "DEADLINE", "CLOSED"]), &self.maybe(stamp)].join(ITEM)
            }
            "property" | "setting" => {
                let name =
                    self.of(&["X", "x", "Effort", "NOTE", "ID", "REPEAT_UNTIL", "END", "PROPERTIES", "ARCHIVE", "TODO", "TITLE", "a:b", "a b", "", "日本"]);
                let value = self.short();
                [name, &self.maybe(value)].join(ITEM)
            }
            "text" | "body" | "preamble" => self.text(),
            "log" => self.short(),
            "level" => self.below(6).to_string(),
            "until" => {
                let day = self.day().to_string();
                self.maybe(day)
            }
            "toggle" => self.below(6).to_string(),
            "change" | "state" => self.state(),
            "arrange" => {
                let way = self.below(4).to_string();
                let chosen: Vec<_> = (0..self.below(5)).map(|_| self.below(100).to_string()).collect();
                [way, chosen.join(PART)].join(ITEM)
            }
            "archive" => [self.of(FILES), self.of(&["new", "old"])].join(ITEM),
            "sweep" => [self.of(FILES), self.of(&["home.org_archive", "old.org", "x/home.org_archive"])].join(ITEM),
            _ => String::new(),
        };
        [step, &i.to_string(), &rest].join(ITEM)
    }

    fn token(&mut self) -> String {
        const FIXED: &[&str] = &[
            "(",
            ")",
            "or",
            "and",
            ".",
            "s.",
            "o.",
            "\"",
            ".o.t",
            "o.p",
            "o.state",
            ".o.e",
            "o.cr",
            "o.pos",
            "o.b",
            "ad.7",
            "ad.0",
            "ad.99999999999",
            "it.TODO",
            "it.none",
            ".it.done",
            "p.a",
            "p.ß",
            "ps.C",
            "p.🎉",
            "i.todo",
            "i.ſ",
            "b.home",
            "b.ÜBER",
            "t.a",
            "tn.WORK",
            "t.ÜBER",
            "\"a \\\" b\"",
            "t.\"a b\"",
            "x.y",
            "s.none",
            "d.ne.no",
            "c.today",
            "e.ge.1w",
            "s.le.9999999999d",
            "s.le.100001d",
        ];
        match self.below(4) {
            0 => {
                let key = self.of(&["s", "d", "c", "cr", "e", ".s", ".d"]);
                let relation = self.of(&["", "eq.", "ne.", "lt.", "le.", "gt.", "ge.", "x."]);
                let sign = self.of(&["", "-", "+"]);
                format!("{key}.{relation}{sign}{}{}", self.below(400), self.of(&["d", "w", "m", "y", "h", ""]))
            }
            1 => self.short(),
            _ => self.of(FIXED).to_owned(),
        }
    }

    /// Two people edit the same file: some lines and entries change, move or go.
    fn version(&mut self, base: &str) -> String {
        let mut lines: Vec<String> = base.split_inclusive('\n').map(str::to_owned).collect();
        for _ in 0..self.below(5) {
            let at = self.below(lines.len() + 1);
            match self.below(8) {
                6 | 7 => {
                    // One digit changes, as when you pick another date.
                    let digits: Vec<usize> = lines.concat().char_indices().filter(|c| c.1.is_ascii_digit()).map(|c| c.0).collect();
                    if !digits.is_empty() {
                        let place = digits[self.below(digits.len())];
                        let mut text = lines.concat();
                        text.replace_range(place..=place, &self.below(10).to_string());
                        lines = text.split_inclusive('\n').map(str::to_owned).collect();
                    }
                }
                0 => lines.insert(at, self.short() + "\n"),
                1 => {
                    let added = self.entry(1, "\n");
                    lines.insert(at, added);
                }
                2 if at < lines.len() => drop(lines.remove(at)),
                3 if at < lines.len() => lines[at] = self.damage(lines[at].clone()),
                4 if at < lines.len() => {
                    let line = lines[at].replacen("TODO", "DONE", 1).replacen("A", "B", 1);
                    lines[at] = line;
                }
                _ => {
                    // Moves a whole entry.
                    let starts: Vec<usize> = (0..lines.len()).filter(|&i| lines[i].starts_with('*')).collect();
                    if starts.len() > 1 {
                        let from = starts[self.below(starts.len())];
                        let end = starts.iter().copied().find(|&s| s > from).unwrap_or(lines.len());
                        let moved: Vec<String> = lines.drain(from..end).collect();
                        let to = starts[0].min(lines.len());
                        lines.splice(to..to, moved);
                    }
                }
            }
        }
        lines.concat()
    }

    /// Words, base, two versions, and the choice for each conflict.
    pub fn merge_case(&mut self) -> Vec<String> {
        let base = self.text();
        let (mine, theirs) = (self.version(&base), self.version(&base));
        let base = if self.chance(80) { show(Some(base)) } else { show(None::<&str>) };
        vec!["merge".to_owned(), self.keywords(), base, mine, theirs, self.of(&["0", "1", "2", "120", "3012", "31"]).to_owned()]
    }

    /// A day close to a date in the text, so that the date matters.
    fn day_near(&mut self, texts: &[String]) -> i64 {
        let all = texts.concat();
        let dates: Vec<i64> = all
            .match_indices("-")
            .filter_map(|(i, _)| orgzly::Date::parse(all.get(i.checked_sub(4)?..i + 6)?))
            .map(|d| d.days_since_epoch())
            // Java can't add days to the first and last years.
            .filter(|d| (-700_000..2_000_000).contains(d))
            .collect();
        if dates.is_empty() { self.day() } else { dates[self.below(dates.len())] + self.below(24) as i64 - 12 }
    }

    fn notebooks(&mut self) -> Vec<String> {
        const NAMES: &[&str] = &["home.org", "x/home.org", "b.org", "a/b.org", "home.org_archive", "Über.org"];
        (0..=self.below(3)).flat_map(|_| [self.of(NAMES).to_owned(), if self.chance(85) { self.org() } else { self.text() }]).collect()
    }

    fn leads(&mut self) -> String {
        (0..self.below(3)).map(|_| self.of(&["0", "10", "60", "1440", "10"])).collect::<Vec<_>>().join(PART)
    }

    fn rules_case(&mut self) -> Vec<String> {
        match self.below(8) {
            0 => {
                let used = (0..self.below(5)).map(|_| self.of(TAGS)).collect::<Vec<_>>().join(PART);
                let typed = self.of(&["", "a", "w", "WO", "ü", "x"]).to_owned();
                let links: Vec<String> = (0..=self.below(8)).map(|_| if self.chance(12) { self.short() } else { self.of(LINKS).to_owned() }).collect();
                [vec!["notebooks".to_owned(), used, typed, links.join(PART)], self.notebooks()].concat()
            }
            1 => {
                vec!["names".to_owned(), if self.chance(25) { self.short() } else { self.of(NAMES).to_owned() + self.of(&["", "", " ", ","]) + self.of(NAMES) }]
            }
            2..=4 => {
                let books = self.notebooks();
                let today = self.day_near(&books);
                let from = if self.chance(40) { today + self.below(30) as i64 - 20 } else { today };
                let query = if self.chance(20) { show(Some(self.token())) } else { show(None::<&str>) };
                let flags = format!("{} {}", self.chance(25), self.chance(30));
                let days = 1 + self.below(40);
                let head =
                    ["agenda".to_owned(), from.to_string(), today.to_string(), days.to_string(), query, flags, self.of(&["0", "3", "14", "400"]).to_owned()];
                [head.to_vec(), books].concat()
            }
            _ => {
                let books = self.notebooks();
                // Often the same minute as a date in the text, because an alarm that is due now doesn't ring again.
                let text = books.concat();
                let times: Vec<usize> = text
                    .match_indices(':')
                    .filter_map(|(i, _)| {
                        let hour: usize = text.get(i.checked_sub(2)?..i)?.trim().parse().ok()?;
                        let minute: usize = text.get(i + 1..i + 3)?.parse().ok()?;
                        (hour < 24 && minute < 60).then_some(hour * 3600 + minute * 60)
                    })
                    .collect();
                let second = if times.is_empty() || self.chance(40) { self.below(86_400) } else { times[self.below(times.len())] };
                let after = format!("{} {second}", self.day_near(&books));
                let rules: Vec<String> = (0..self.below(3))
                    .map(|_| {
                        [self.of(&["", "work", "HOME"]), self.of(&["", "home", "über.org", "x/home.org"]), self.of(&["0", "1", "3"]), &self.leads()]
                            .join("\u{3}")
                    })
                    .collect();
                let mut flag = || (!self.chance(20)).to_string();
                let flags = [flag(), flag(), flag()].join(ITEM);
                let style = self.of(&["0", "1", "2", "3"]);
                let settings =
                    [self.below(24).to_string(), self.below(60).to_string(), flags, style.to_owned(), self.leads(), self.of(&["10", "0"]).to_owned()]
                        .join(ITEM);
                let head = ["alarms".to_owned(), after, self.of(&["1", "3", "3", "8", "1000"]).to_owned(), rules.join(ITEM), settings];
                [head.to_vec(), books].concat()
            }
        }
    }

    pub fn case(&mut self) -> Vec<String> {
        let own = |parts: &[&str]| parts.iter().map(|p| p.to_string()).collect::<Vec<_>>();
        match self.below(36) {
            24.. => self.thoughty_case(),
            16.. => self.rules_case(),
            0..=2 => vec!["document".to_owned(), self.keywords(), self.text()],
            3..=7 => {
                let mut case = vec!["edit".to_owned(), self.keywords(), self.text(), self.moment()];
                case.extend((0..=self.below(7)).map(|_| self.step()));
                case
            }
            8 | 9 => {
                let text = match self.below(5) {
                    0 => format!("{}--{}", self.stamp(), self.stamp()),
                    1 => {
                        let stamp = self.stamp();
                        self.damage(stamp)
                    }
                    _ => self.stamp(),
                };
                vec!["time".to_owned(), text, self.moment()]
            }
            10 => {
                let search = (0..=self.below(6)).map(|_| self.token()).collect::<Vec<_>>().join(self.of(&[" ", " ", ""]));
                own(&["query", &search, &self.day().to_string(), self.of(FILES), &self.text(), "Über.org", &self.org()])
            }
            11..=13 => self.merge_case(),
            14 => {
                let mut text = self.text();
                if self.chance(60) {
                    text += self.of(&[
                        "* ",
                        "* TO",
                        "* a :",
                        "* a :w:",
                        "* a :wo",
                        "[[",
                        "[[*o",
                        "<",
                        "<to",
                        "[in",
                        ":",
                        ":ALARM",
                        "#",
                        "#+t",
                        "S",
                        "DEA",
                        "* [",
                        "* <",
                        "* a :wo\u{85}",
                        "* TO\u{85}",
                        "a <to\u{85}",
                    ]);
                }
                let mut case = own(&[
                    "editor",
                    &text,
                    &self.keywords(),
                    &TAGS[..6].join(PART),
                    "Effort\u{2}ID\u{2}Größe",
                    &WORDS[..18].join(PART),
                    &self.day().to_string(),
                ]);
                case.push(orgzly::text::utf16_len(&text).to_string());
                let places: Vec<usize> = text.char_indices().map(|(i, _)| i).collect();
                case.extend(
                    (0..self.below(5)).filter(|_| !places.is_empty()).map(|_| orgzly::text::utf16_len(&text[..places[self.below(places.len())]]).to_string()),
                );
                case
            }
            _ => match self.below(3) {
                2 => {
                    // Texts that differ only in case, or in one odd letter.
                    let (a, b) = (self.short(), self.short());
                    let near = match self.below(4) {
                        0 => a.to_uppercase(),
                        1 => a.to_lowercase(),
                        2 => a.to_uppercase().to_lowercase() + self.of(ODD),
                        _ => b,
                    };
                    own(&["pair", &a, &near])
                }
                0 => {
                    let a = self.text();
                    own(&["diff", &a, &self.version(&a)])
                }
                _ => own(&["words", &self.text()]),
            },
        }
    }
}
