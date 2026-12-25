//! Cases about Thoughty and the smaller rules.

use orgzly::Document;
use rules::Notebook;
use serde_json::{Map, Value, json};

use super::{Bytes, ITEM, ODD, PART, TAGS, show};

const SMALL: &str = "\u{3}";
const LENGTHS: &[&str] = &[
    "in 5 min",
    "3200000000 sec",
    "3200000001 sec",
    "+2h",
    "in 3 days",
    "in 1h 30min",
    "in 1.5 hours",
    "10 sec",
    "in 2 weeks",
    "in 5 min ++1d",
    "in 1 day and 2 hours from now",
    "5 m later",
    "in 90s",
    "2 days, 3 h",
    "in 1.5 days",
    "in 99999999999 h",
    "+ 7d .+2w",
    "IN 5 MIN",
    "in 5 minx",
    "in5min",
    "in 5 min +1d +1d",
    "5min10sec",
    "0 min",
    "in 2.0 d",
    "in 1 d from now ++99999999999d",
    "<in 5 min>",
    "and 5 min",
    "in 5",
    "5 days  ++1w",
];
const DATES: &[&str] = &[
    "2024-01-05",
    "2024-01-05 10:00",
    "2024-02-29 08:00 ++1d",
    "<2024-03-01 Fri 9:30 +1w>",
    "[2024-01-05]",
    "2024-01-05T10:00:00Z",
    "2024-01-05T10:00:00.123",
    "tomorrow",
    "",
    " ",
    "2024-13-40",
    "2026-12-25 07:00 ++1d",
    "2025-06-01 07:00 +1h",
    "2025-06-01 .+3d",
    "2027-06-30",
];
const STOPS: &[&str] = &[
    "button",
    "none",
    "code:Kitchen",
    "code:kitchen",
    "code:Garage",
    "item:pills",
    "item:Pills, Apple",
    "item:cup",
    "item:Keys",
    "object:toothbrush",
    "object:Pills",
    "object:rock",
    "toothbrush",
    "fridge",
    "slider",
    "numbers",
    "reason",
    "",
    "Pills",
    "code:",
    "apple",
    "cup",
];
const MARKDOWN: &[&str] = &[
    "# Title",
    "## A **bold** title",
    "- item",
    "  * [ ] nested",
    "1. first",
    "    12) deep",
    "+ x",
    "• y",
    "```",
    "```kotlin",
    "| a | b |",
    "|---|",
    "**bold** and __more__",
    "`code` *x*",
    "[words](https://a.org)",
    "[[file:a.org][words]]",
    "[[a](b)",
    "[a][b](c d)",
    "[a]([b](c)",
    "**a",
    "",
    "  ",
    "plain text",
    "#no",
    "####### seven",
    "-",
    "****",
    "** **",
    "- ",
    "a\u{85}b",
    "`a\u{2028}`",
];
const SAID: &[&str] =
    &["Prune the roses", "What is late?", "thanks", "Buy milk and call mom tomorrow", "über größe", " ", "Finish the report for work", "bills"];
const REASONS: &[&str] = &[
    "I need to stop this alarm because my child is asleep in the same room",
    "the train leaves at nine and nobody can find the keys",
    "we are in a hospital and the noise is not allowed here",
    "qwrtp sdfgh zxcvb",
    "lorem ipsum dolor sit amet consectetur",
    "aaaa bbbb abababab",
    "Meine Größe ist für alle Übungen zu klein",
    "it's not my phone and I don't know the code",
    "яблоко лежит на большом столе",
    "very very very tired",
    "anana gagaga papapa ananan otto",
    "ottoo abcab strengths rhythm aeiou",
];

const TOOLS: &[&str] = &[
    "create_entry",
    "create_entry",
    "create_entry",
    "update_entry",
    "update_entry",
    "update_entry",
    "update_entry",
    "move_entry",
    "move_entry",
    "archive_entry",
    "delete_entry",
    "read_entry",
    "read_notebook",
    "search",
    "agenda",
    "list_notebooks",
    "app_help",
    "find_alarm_stop",
    "send_reminder",
    "schedule_task",
    "schedule_task",
    "remove_task",
    "remove_task",
    "ask_user",
    "nothing",
];

/// Titles that are like the messages above, and some that are nearly alike.
const TITLES: &[&str] = &[
    "Pruning the roses",
    "Prune roses",
    "roses",
    "Rose garden plan",
    "Buying milk",
    "Call mom",
    "calling tomorrow",
    "Finishing reports",
    "Finish the report",
    "report",
    "Pay the bills",
    "billing",
    "Works",
    "workshop",
    "late",
    "Prunes",
    "GRÖSSE",
    "größer",
    "tomorrows",
    "fini",
];

impl Bytes<'_> {
    fn json(&mut self) -> String {
        let name = self.of(&["read_entry", "search", "nothing", "app_help"]);
        let arguments = match self.below(4) {
            0 => json!({ "query": self.words() }),
            1 => json!("text"),
            2 => json!({ "a": [1, true, null, "\u{8}\"\\/é"], "b": { "c": {} } }),
            _ => Value::Null,
        };
        match self.below(3) {
            0 => json!({ "tool": name }).to_string(),
            1 => json!({ "tool": name, "arguments": arguments }).to_string(),
            _ => json!({ "arguments": arguments, "other": name }).to_string(),
        }
    }

    fn colors_case(&mut self) -> Vec<String> {
        let mut color = || {
            let near = self.below(256);
            [0; 3].map(|_| if self.chance(25) { near } else { self.below(256) }).iter().fold(0, |c, part| c << 8 | part).to_string()
        };
        vec!["colors".to_owned(), color(), color()]
    }

    fn sync_case(&mut self) -> Vec<String> {
        const NAMES: &[&str] = &[
            "home.sync-conflict-20240105-101500-ABCDEFG.org",
            "a/b.sync-conflict-20240105-101500.org",
            "home.org",
            "x.sync-conflict-2024-1.org",
            "a.sync-conflict-20240105-101500-abc.org",
            "a.sync-conflict-20240105-101500-A1.org_archive",
            "a.sync-conflict-20240105-101500-A.b.c",
            "a.sync-conflict-20240105-101500-A.b\n",
        ];
        let actions: Vec<String> = (0..self.below(9)).map(|_| self.below(8).to_string()).collect();
        let mut case = vec!["sync".to_owned(), self.of(NAMES).to_owned(), actions.join(PART)];
        for _ in 0..self.below(9) {
            let gap = self.of(&["0", "30000", "1800000", "3600000", "3599999", "40000000"]);
            let kind = self.of(&["0", "0", "1", "1", "2", "3", "4"]);
            let retry = self.of(&["~", "~", "=120", "=-5", "=99999999", "=0"]);
            let later = self.of(&["0", "30000", "3600000", "21600000"]);
            case.push([gap, kind, "slow", retry, &(self.below(130) as i32 - 15).to_string(), later].join(ITEM));
        }
        case
    }

    fn update_case(&mut self) -> Vec<String> {
        const NOTES: &[&str] = &[
            "# 1.2.0",
            "## [1.2.0](https://x) (2024)",
            "### Features",
            "* new thing ([abc1234](https://github.com/a))",
            "- **bold** [link](x) text",
            "",
            "",
            "a [b] (c)",
            "* * x",
            "([abc123](x))",
        ];
        const VERSIONS: &[&str] = &["1.2.3", "v1.2.3", "v1.10.0", "2.0.0", "1.2", "x", "", " v1.2.4 ", "v1.2.3-beta", "0.9.9"];
        let notes: Vec<&str> = (0..self.below(8)).map(|_| self.of(NOTES)).collect();
        let mut release = Map::new();
        release.insert("tag_name".to_owned(), self.of(VERSIONS).into());
        if self.chance(80) {
            release.insert("body".to_owned(), if self.chance(10) { Value::Null } else { notes.join(self.of(&["\n", "\r\n"])).into() });
        }
        for name in ["draft", "prerelease"] {
            if self.chance(30) {
                release.insert(name.to_owned(), self.chance(20).into());
            }
        }
        let asset = |b: &mut Self| {
            let mut asset = Map::new();
            asset.insert("name".to_owned(), b.of(&["app.apk", "app.apk", "app.aab", "notes.txt"]).into());
            asset.insert("browser_download_url".to_owned(), b.of(&["https://github.com/a/app.apk", "https://example.com/app.apk"]).into());
            if b.chance(70) {
                asset.insert("size".to_owned(), b.below(9_000_000).into());
                asset.insert("digest".to_owned(), if b.chance(20) { Value::Null } else { b.of(&["sha256:abc", "md5:abc", "x sha256:a:b"]).into() });
            }
            asset.insert("other".to_owned(), json!([{ "x": 1.5 }]));
            Value::Object(asset)
        };
        release.insert("assets".to_owned(), (0..self.below(4)).map(|_| asset(self)).collect());
        let answer = match self.below(12) {
            0 => self.of(&["", "null", "{\"tag_name\":", "{\"assets\":{}}"]).to_owned(),
            1 => self.of(VERSIONS).to_owned(),
            _ => Value::Object(release).to_string(),
        };
        vec!["update".to_owned(), answer, self.of(VERSIONS).to_owned()]
    }

    fn ringing_case(&mut self) -> Vec<String> {
        let mut flag = || (!self.chance(35)).to_string();
        let ways = [flag(), flag(), flag()].join(" ") + self.of(&[" 10", " 1", " 0"]);
        let mut case = vec!["ringing".to_owned(), self.moment(), ways, self.words()];
        let titles = &["a", "b", "c"];
        for i in 0..2 + self.below(12) {
            let event =
                if i == 0 { "changed" } else { self.of(&["changed", "tick", "tick", "tick", "snooze", "stop", "stop", "stop", "quiet", "seen", "later"]) };
            let value = match event {
                "changed" => {
                    let rings: Vec<String> = (0..self.below(6))
                        .map(|_| {
                            // Multiples of 5 minutes, so that events and rings often fall on the same time.
                            let at = (self.below(40) * 5).to_string();
                            let stop = self.of(&[
                                "none",
                                "none",
                                "code:Kitchen",
                                "code:x",
                                "object:cup",
                                "item:Pills, vitamins",
                                "item:Pills, keys",
                                "slider",
                                "numbers",
                                "reason",
                            ]);
                            [self.of(titles), self.of(&["0", "1", "2"]), &at, self.of(&["0", "1", "2", "3", "4", "4", "4"]), stop, self.of(&["10", "0", "5"])]
                                .join(SMALL)
                        })
                        .collect();
                    rings.join(PART)
                }
                "stop" => {
                    let proofs = &[
                        "pressed",
                        "pressed",
                        "scanned\u{3}KITCHEN",
                        "seen\u{3}cup",
                        "items\u{3}VITAMINS\u{3}pills\u{3}x",
                        "items\u{3}pills",
                        "items\u{3}cup\u{3}x",
                        "slider",
                        "numbers",
                        "written",
                    ];
                    self.of(proofs).to_owned()
                }
                "later" => self.of(&["10", "60", "1"]).to_owned(),
                _ => String::new(),
            };
            let gap = self.of(&["0", "1", "5", "10", "10", "15", "30", "60", "70"]);
            case.push([event, gap, self.of(titles), self.of(&["0", "1", "2"]), &value].join(ITEM));
        }
        case
    }

    fn label_case(&mut self) -> Vec<String> {
        const LABEL: &[&str] = &[
            "ALLERTEC",
            "Allertee",
            "A11ERTEC",
            "K1RKLAMD",
            "allertec 24 hour",
            "cetirizine",
            "CETIR1ZINE",
            "hydrochloride",
            "180 mg",
            "180MG",
            "5 x",
            "net wt 12 oz",
            "for the",
            "Größe",
            "grösse",
            "tablets",
            "ALL",
            "10%",
            "x1",
            "日本語",
            "Kirkland",
            "ⅷ ⅷⅷⅷ",
            "٣ mg",
        ];
        let mut frame = || (0..self.below(8)).map(|_| if self.chance(10) { self.words() } else { self.of(LABEL).to_owned() }).collect::<Vec<_>>().join(PART);
        let mut case = vec!["label".to_owned(), frame(), frame(), frame()];
        if self.chance(50) {
            case.push(case[1].clone());
        }
        case
    }

    fn confirm_case(&mut self) -> Vec<String> {
        let mut case = vec!["confirm".to_owned(), self.of(&["0", "1"]).to_owned()];
        for _ in 0..self.below(16) {
            let gap = self.of(&["100", "100", "50", "150", "0", "500", "501", "1500", "1501"]);
            case.push([gap, self.of(&["=90", "=90", "=60", "=50", "=49", "=59", "~"])].join(ITEM));
        }
        case
    }

    fn reason_case(&mut self) -> Vec<String> {
        // Java and Unicode split some marks in different ways, so this keeps to plain sentences.
        let text: Vec<String> = (0..self.below(9)).map(|_| self.of(REASONS).to_owned() + self.of(&[". ", "! ", " and ", "? "])).collect();
        vec!["reason".to_owned(), text.concat(), self.chance(60).to_string(), self.of(&["5", "20", "40", "80"]).to_owned()]
    }

    fn prose_case(&mut self) -> Vec<String> {
        let line = |b: &mut Self| match b.below(8) {
            0 => b.short(),
            1 => {
                let line = b.of(MARKDOWN).to_owned();
                b.damage(line)
            }
            2 => b.of(MARKDOWN).to_owned() + b.of(MARKDOWN),
            _ => b.of(MARKDOWN).to_owned(),
        };
        let lines: Vec<String> = (0..self.below(12)).map(|_| line(self)).collect();
        vec!["prose".to_owned(), lines.join(self.of(&["\n", "\n", "\r\n"]))]
    }

    fn time_text(&mut self) -> String {
        match self.below(12) {
            0..=4 => self.of(LENGTHS).to_owned(),
            5..=7 => self.of(DATES).to_owned(),
            8 => {
                let text = self.of(LENGTHS).to_owned();
                self.damage(text)
            }
            9 => format!("{}{}", self.of(LENGTHS), self.of(LENGTHS)),
            _ => self.stamp(),
        }
    }

    fn wire_case(&mut self) -> Vec<String> {
        let mut text = String::new();
        for _ in 0..self.below(6) {
            text += &match self.below(7) {
                0 => format!("```json\n{}\n```", self.json()),
                1 => format!("```{}```", self.json()),
                2 => self.json(),
                3 => "<think>".to_owned(),
                4 => "</think>".to_owned(),
                5 => self.of(ODD).to_owned(),
                _ => self.words() + self.of(&["", "\n", " "]),
            };
        }
        let mut case = vec!["wire".to_owned(), text];
        for _ in 0..self.below(7) {
            let mut part = Map::new();
            if self.chance(70) {
                part.insert("content".to_owned(), self.of(&["Hi ", "<think>", "so</think>", "there", "\n", "```json\n{\"tool\":\"agenda\"}\n```"]).into());
            }
            if self.chance(20) {
                part.insert(self.of(&["reasoning", "reasoning_content"]).to_owned(), self.words().into());
            }
            if self.chance(40) {
                let call = |b: &mut Self| {
                    let arguments = match b.below(4) {
                        0 => json!({ "query": "a" }),
                        1 => json!(null),
                        _ => json!(b.of(&["{\"query\":", "\"x\"}", "{}", ""])),
                    };
                    let mut call = json!({ "function": { "name": b.of(&["search", "", "agenda"]), "arguments": arguments } });
                    if b.chance(50) {
                        call["index"] = b.below(3).into();
                    }
                    if b.chance(50) {
                        call["id"] = b.of(&["x", "y", ""]).into();
                    }
                    call
                };
                part.insert("tool_calls".to_owned(), (0..=self.below(2)).map(|_| call(self)).collect());
            }
            let mut line = json!({ "choices": [{ self.of(&["delta", "delta", "message", "x"]): part }] });
            if self.chance(20) {
                line["usage"] = json!({ "prompt_tokens": self.below(5000) });
            }
            if self.chance(15) {
                let error = match self.below(4) {
                    0 => json!("broken"),
                    1 => json!({ "message": "slow", "metadata": { "raw": "very slow" } }),
                    2 => json!({ "message": "slow" }),
                    _ => json!({ "code": 5 }),
                };
                if self.chance(50) { line["error"] = error } else { line["choices"][0]["error"] = error }
            }
            let line = if self.chance(8) {
                self.of(&["data: [DONE]", ": ping", "", "data: {", "{\"choices\":[]}", "{\"error\":null}"]).to_owned()
            } else {
                line.to_string()
            };
            case.push(self.of(&["data: ", "data:", ""]).to_owned() + &line);
        }
        case
    }

    fn arguments(&mut self, tool: &str, ids: &[String], names: &[String]) -> String {
        let mut a = Map::new();
        let id = |b: &mut Self| if ids.is_empty() || b.chance(5) { "nothing".to_owned() } else { ids[b.below(ids.len())].clone() };
        let notebook = |b: &mut Self| match b.below(8) {
            0 => b.of(&["home", "home archive", "HOME.ORG", "home_archive", "nothing", "b"]).to_owned(),
            _ => names[b.below(names.len())].clone(),
        };
        let mut put = |name: &str, value: Value| drop(a.insert(name.to_owned(), value));
        match tool {
            "app_help" => put("topic", self.of(&["alarms", " Tags ", "x", "scheduled tasks"]).into()),
            "find_alarm_stop" => put("query", self.of(&["mug", "something in the kitchen", "pills", "x", "Kitchen code", "fruit"]).into()),
            "read_notebook" => {
                put("notebook", notebook(self).into());
                if self.chance(40) {
                    put("skip", [json!(2), json!("3"), json!(-1), json!("x"), json!(99)][self.below(5)].clone());
                }
            }
            "read_entry" => put("id", format!("{}{}", self.of(&["", "[", " "]), id(self)).into()),
            "search" => {
                put("query", self.token().into());
                if self.chance(50) {
                    put("archives", [json!(true), json!("True"), json!(false)][self.below(3)].clone());
                }
            }
            "agenda" => {
                if self.chance(70) {
                    put("from", self.of(DATES).into());
                }
                put("days", self.below(70).into());
            }
            "create_entry" | "update_entry" => {
                if tool == "create_entry" {
                    put("notebook", notebook(self).into());
                    if self.chance(30) {
                        put("parent_id", id(self).into());
                    }
                } else {
                    put("id", id(self).into());
                }
                if self.chance(if tool == "create_entry" { 95 } else { 30 }) {
                    put("title", self.words().into());
                }
                for (name, share) in [("scheduled", 40), ("deadline", 30), ("repeat_until", 12)] {
                    if self.chance(share) {
                        put(name, self.time_text().into());
                    }
                }
                let options: &[(&str, usize, &[&str])] = &[
                    ("state", 40, &["TODO", "done", "", "NEXT", "x"]),
                    ("priority", 15, &["a", "B", "", "AB", " c ", "1", "ß"]),
                    ("body", 20, &["Some text", "", "* odd\n** two", "<2024-01-05 Fri 10:00>", "a\n\n"]),
                    ("reminder", 40, &["alarm", "alarm", "nag", "notify", "silent", "usual", "Alarm", ":alarm:", "loud", ""]),
                    ("remind_before", 15, &["10min", "0", "1d 1h", "", "x"]),
                    ("remind_days", 15, &["mon fri", "", "x", "mon tue wed thu fri sat sun"]),
                    ("alarm_stop", 30, STOPS),
                    ("alarm_sound", 10, &["rooster", "Air Horn", "x", ""]),
                    ("alarm_snooze", 10, &["5", "0", "121", "x", "", "7.9"]),
                    ("alarm_at", 10, &["deadline", "ALL", "event", "x", ""]),
                ];
                for (name, share, values) in options {
                    if self.chance(*share) {
                        put(name, self.of(values).into());
                    }
                }
                if self.chance(25) {
                    let tags: Vec<&str> = (0..self.below(4)).map(|_| self.of(TAGS)).collect();
                    put("tags", if self.chance(30) { tags.join(self.of(&[",", ":", ", "])).into() } else { tags.into() });
                }
            }
            "move_entry" | "archive_entry" | "delete_entry" => {
                let chosen: Vec<String> = (0..=self.below(3)).map(|_| id(self)).collect();
                let name = self.of(&["ids", "ids", "ids", "id"]);
                put(name, if self.chance(25) { chosen.join(", ").into() } else { chosen.into() });
                if tool == "move_entry" {
                    put("notebook", notebook(self).into());
                    if self.chance(50) {
                        put("parent_id", id(self).into());
                    }
                }
            }
            "send_reminder" => {
                put("text", self.words().into());
                if self.chance(70) {
                    put("at", self.time_text().into());
                }
            }
            "schedule_task" => {
                put("name", self.of(&["Morning plan", "morning PLAN ", "Review", ""]).into());
                put("prompt", self.words().into());
                put("at", self.time_text().into());
                if self.chance(40) {
                    put("days", self.of(&["mon fri", "sun", "", "x"]).into());
                }
            }
            "remove_task" => put("name", self.of(&["Morning plan", " morning plan", "Review", "review", "x"]).into()),
            "ask_user" => {
                put("question", self.words().into());
                put("choices", json!(["a", "b", "", "c", "d", "e"][..self.below(7)]));
            }
            _ => {}
        }
        if self.chance(3) { self.of(&["", "[1]", "{\"id\":"]).to_owned() } else { Value::Object(a).to_string() }
    }

    /// The name and the arguments of a tool call from the model.
    pub fn call(&mut self, ids: &[String], names: &[String]) -> (String, String) {
        let tool = self.of(TOOLS);
        (tool.to_owned(), self.arguments(tool, ids, names))
    }

    fn event(&mut self, ids: &[String], names: &[String], texts: &[String], last: &str) -> [String; 2] {
        // The model answers after a message, and the user acts after the model.
        let event = match last {
            "said" | "again" | "retry" | "review" if self.chance(85) => "replied",
            "replied" => self.of(&["replied", "replied", "stop", "approve", "approve", "approve", "many", "notes", "reject", "answer"]),
            _ => self.of(&[
                "old", "said", "said", "said", "approve", "approve", "many", "reject", "answer", "notes", "notes", "again", "retry", "failed", "no tools",
                "review", "clear", "stop",
            ]),
        };
        let rest = match event {
            "said" => [self.of(SAID), self.of(&["", "", "extra"]), &self.chance(15).to_string()].join(ITEM),
            "again" => self.of(SAID).to_owned(),
            "replied" => {
                let calls: Vec<String> = (0..self.below(5)).map(|_| self.call(ids, names)).map(|(tool, arguments)| [tool, arguments].join(PART)).collect();
                let tokens = self.of(&["0", "0", "4000", "9000", "90000", "1"]);
                let mut parts = vec![self.of(&["", "Done.", "# Plan\n- a"]).to_owned(), self.of(&["", "Hm."]).to_owned(), tokens.to_owned()];
                parts.extend(calls);
                parts.join(ITEM)
            }
            "failed" => "No connection".to_owned(),
            "approve" => {
                let edited = match self.below(8) {
                    0 => show(Some(self.entry(1, "\n"))),
                    1 => show(Some(self.of(&["", "text", "* a\n* b\n", "* TODO new\n"]))),
                    _ => show(None::<&str>),
                };
                [self.below(6).to_string(), edited].join(ITEM)
            }
            "many" => self.below(5).to_string(),
            "reject" => [self.below(6).to_string(), self.of(&["", "too late", " "]).to_owned()].join(ITEM),
            "answer" => [self.below(6).to_string(), self.of(&["yes", " ", "at 9"]).to_owned()].join(ITEM),
            "notes" => {
                let i = self.below(texts.len());
                [i.to_string(), self.version(&texts[i])].join(ITEM)
            }
            _ => String::new(),
        };
        let gap = self.of(&["0", "20", "300", "4000", "90000"]);
        [event.to_owned(), [event, gap, &rest].join(ITEM)]
    }

    fn chat_case(&mut self) -> Vec<String> {
        // A folder can't hold two files with the same name.
        let mut seen = Vec::new();
        let mut books = Vec::new();
        for book in self.notebooks().chunks(2) {
            if !seen.contains(&book[0]) {
                seen.push(book[0].clone());
                books.extend_from_slice(book);
            }
        }
        let notebook = |c: &[String]| Notebook { name: c[0].clone(), doc: Document::parse(&c[1]) };
        if self.chance(50) {
            let i = self.below(books.len() / 2) * 2 + 1;
            if !books[i].is_empty() && !books[i].ends_with('\n') {
                books[i].push('\n');
            }
            for _ in 0..=self.below(6) {
                let title = self.of(TITLES);
                books[i] += &format!("{} {}{title}\n", self.of(&["*", "*", "**"]), self.of(&["TODO ", "TODO ", "DONE ", ""]));
            }
        }
        if self.chance(6) {
            // A notebook that is too long for one answer.
            books[1] = format!("* TODO {}\nSCHEDULED: <2025-01-05>\n** {}\n", self.words(), "word ".repeat(self.below(40))).repeat(60 + self.below(200));
        }
        if self.chance(6) {
            books[1] += &format!("* long\n{}", "Some 🎉 text.\n".repeat(700 + self.below(900)));
        }
        let ids: Vec<String> =
            books.chunks(2).map(notebook).flat_map(|n| (0..n.doc.entries().len()).map(|i| n.entry_ref(i).handle()).collect::<Vec<_>>()).collect();
        let names: Vec<String> = books.iter().step_by(2).cloned().collect();
        let texts: Vec<String> = books.iter().skip(1).step_by(2).cloned().collect();
        let quiet = self.of(&["22\u{1}8", "0\u{1}0", "9\u{1}17", "23\u{1}0"]);
        let settings = [
            self.of(&["Be brief.", ""]),
            self.of(&["", "", "home.org", "b\u{2}x/HOME"]),
            quiet,
            self.of(&["5", "1", "0", "2"]),
            self.of(&["16", "2", "1", "4"]),
            self.of(&["32768", "32768", "9000", "12000"]),
            self.of(&["16384", "16384", "2000", "300"]),
            self.of(&["0", "1", "7"]),
            self.of(&["18", "0"]),
            self.of(&["1", "0", "2", "3", "4"]),
        ]
        .join(ITEM);
        let day = self.day_near(&books);
        let mut case = vec!["chat".to_owned(), format!("{day} {}", self.below(86_400)), settings, books.len().to_string()];
        case.extend(books);
        let mut last = String::new();
        for i in 0..3 + self.below(9) {
            let [event, text] =
                if i == 0 { ["said".to_owned(), ["said", "0", self.of(SAID), "", "false"].join(ITEM)] } else { self.event(&ids, &names, &texts, &last) };
            last = event;
            case.push(text);
        }
        case
    }

    pub(super) fn thoughty_case(&mut self) -> Vec<String> {
        match self.below(20) {
            0 => self.colors_case(),
            1 => self.sync_case(),
            2 => self.update_case(),
            3 => self.ringing_case(),
            4 => self.ringing_case(),
            5 => self.label_case(),
            6 => self.confirm_case(),
            7 => self.reason_case(),
            8 => self.prose_case(),
            9 => vec!["when".to_owned(), self.time_text(), self.moment()],
            10 | 11 => self.wire_case(),
            _ => self.chat_case(),
        }
    }
}
