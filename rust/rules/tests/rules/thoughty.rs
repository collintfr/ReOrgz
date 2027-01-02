use std::collections::BTreeMap;

use orgzly::{DateTime, Document, Side, Timestamp, Way};
use rules::alarms::{self, NotifyStyle, StopMethod};
use rules::contacts::Contact;
use rules::link::{Pairing, PastChat, Plans, ServerState, old_settings};
use rules::notebook::{BRAIN, always_in_mind, file_name, find, find_handle, is_ours};
use rules::thoughty::tools::TOOLS;
use rules::thoughty::wire::{Collector, read_text_calls, request};
use rules::thoughty::*;
use serde_json::{Value, json};

use crate::make::{Make, at, each};
use crate::{Notebook, book, days_on, named, notebook, now, own, today};

const HOME: &str = "* TODO Pay rent\nDEADLINE: <2026-12-20 Sun +1m>\n* TODO Call Ann\n* Ideas\n** Garden\n";

fn test_settings() -> Settings {
    Settings { model: "test".to_owned(), ..Settings::default() }
}

fn call(name: &str, arguments: Value) -> ToolCall {
    ToolCall { id: format!("c-{name}"), name: name.to_owned(), arguments: arguments.to_string() }
}

fn has(text: &str, part: &str) {
    assert!(text.contains(part), "{part:?} isn't in {text:?}");
}

/// What the app sent to the model.
struct Sent {
    system: String,
    messages: Vec<Message>,
    native_tools: bool,
}

/// Plays the part of the app: keeps the notebooks and does what Thoughty decides.
struct App {
    books: Vec<Notebook>,
    settings: Settings,
    setup: Setup,
    chat: Chat,
    now: DateTime,
    sent: Vec<Sent>,
    reminders: Vec<SentReminder>,
}

impl App {
    fn new(books: Vec<Notebook>, settings: Settings) -> App {
        let setup = Setup { codes: own(&["Kitchen"]), items: own(&["Pills"]), ..Setup::default() };
        App { books, settings, setup, chat: Chat::default(), now: now(), sent: Vec::new(), reminders: Vec::new() }
    }

    fn home() -> App {
        App::new(vec![book(HOME)], test_settings())
    }

    fn thoughty(&self) -> Thoughty<'_> {
        Thoughty { notebooks: &self.books, settings: &self.settings, now: self.now, setup: &self.setup }
    }

    fn send(&mut self, event: ChatEvent) -> Vec<ChatEffect> {
        let (next, effects) = self.thoughty().step(&self.chat, event);
        // The app can close after any step, so the chat must read back the same.
        self.chat = serde_json::from_str(&serde_json::to_string(&next).unwrap()).unwrap();
        assert_eq!(self.chat, next);
        for effect in effects.clone() {
            match effect {
                ChatEffect::CallModel { system, messages, native_tools } => self.sent.push(Sent { system, messages, native_tools }),
                ChatEffect::Remind(reminder) => self.reminders.push(reminder),
                ChatEffect::SaveDraft(_) | ChatEffect::ChangeMail(_) => {}
                ChatEffect::Schedule(change) => self.setup.tasks = with(std::mem::take(&mut self.setup.tasks), change),
                ChatEffect::Write(documents) => {
                    for (name, doc) in documents {
                        self.books.retain(|n| n.name != name);
                        self.books.push(Notebook { name, doc });
                    }
                }
            }
        }
        effects
    }

    fn say(&mut self, text: &str) {
        self.send(ChatEvent::Said { text: text.to_owned(), note: String::new(), review: false, about: Vec::new() });
    }

    /// Starts a new turn.
    fn ask(&mut self, text: &str) {
        self.send(ChatEvent::Stop);
        self.say(text);
    }

    fn model(&mut self, text: &str, calls: Vec<ToolCall>) {
        self.send(ChatEvent::Replied(Reply { text: text.to_owned(), calls, ..Reply::default() }));
    }

    /// What the model hears after one call in a new turn.
    fn answer(&mut self, name: &str, arguments: Value) -> String {
        self.ask("x");
        self.model("", vec![call(name, arguments)]);
        self.chat.messages.iter().rfind(|m| m.role == Role::Tool).unwrap().text.clone()
    }

    fn approve(&mut self, card: usize) -> Vec<ChatEffect> {
        self.send(ChatEvent::Approve(Approval { card, ..Approval::default() }))
    }

    fn approve_many(&mut self, approve: &[usize], reject: &[usize]) -> Vec<ChatEffect> {
        let approve = approve.iter().map(|&card| Approval { card, ..Approval::default() }).collect();
        self.send(ChatEvent::ApproveMany { approve, reject: reject.to_vec() })
    }

    fn open(&self) -> Vec<usize> {
        self.chat.open_cards().map(|c| c.id).collect()
    }

    fn statuses(&self) -> Vec<CardStatus> {
        self.chat.cards.iter().map(|c| c.status).collect()
    }

    /// The only open card, which must be a change to a note.
    fn change(&self) -> Change {
        let cards: Vec<&Card> = self.chat.open_cards().collect();
        let [Card { asks: Asks::Edit(change), .. }] = cards[..] else { panic!("{cards:?}") };
        change.clone()
    }

    fn ids(&self) -> Vec<String> {
        self.books.iter().flat_map(|n| (0..n.doc.entries().len()).map(|i| n.entry_ref(i).handle())).collect()
    }

    fn id(&self, title: &str) -> String {
        let of = |n: &Notebook| n.doc.entries().iter().position(|e| e.title() == title).map(|i| n.entry_ref(i).handle());
        self.books.iter().find_map(of).unwrap()
    }

    fn text(&self, name: &str) -> String {
        self.books.iter().find(|n| n.name == name).unwrap().doc.text()
    }

    fn texts(&self) -> BTreeMap<String, String> {
        self.books.iter().map(|n| (n.name.clone(), n.doc.text())).collect()
    }

    /// The last words that the model reads.
    fn heard(&self) -> &str {
        &self.sent.last().unwrap().messages.last().unwrap().text
    }
}

fn any_call(m: &mut Make, app: &App) -> ToolCall {
    let mut ids = app.ids();
    ids.push("nothere".to_owned());
    let parents = [own(&["", ""]), ids.clone()].concat();
    let mut names: Vec<&str> = TOOLS.iter().map(|t| t.name).collect();
    names.push("no_such_tool");
    let arguments = json!({
        "id": m.of(&ids), "notebook": m.of(&["home", "work.org", "none"]), "parent_id": m.of(&parents), "title": m.of(&["New", ""]),
        "state": m.of(&["TODO", "done", "HMM", ""]), "deadline": m.of(&["2026-12-30", "", "soon"]), "body": "text\n* line",
        "query": m.of(&["it.todo", "Pay"]), "pattern": m.of(&["pay", "(", "S.*"]), "entries": ["One", "* TODO Two"], "text": "Hello", "question": "Why?", "name": m.of(&["Plan", "Review"]), "prompt": "Plan",
        "at": m.of(&["in 5 min", "2027-01-01 08:00 ++1d", "soon"]),
    });
    call(m.of(&names), arguments)
}

#[test]
fn notes_change_only_when_you_approve_and_a_hidden_notebook_stays_hidden() {
    each(600, |m| {
        let books = vec![notebook(m, "home.org"), notebook(m, "work.org"), notebook(m, "secret.org")];
        let mut app = App::new(books, Settings { hidden_notebooks: own(&["secret"]), ..test_settings() });
        for _ in 0..12 {
            let card = 1 + m.below(7);
            let event = match m.below(9) {
                0 | 1 => ChatEvent::Said { text: "Hi".to_owned(), note: String::new(), review: false, about: Vec::new() },
                2..=4 => ChatEvent::Replied(Reply { text: m.of(&["", "ok"]).to_owned(), calls: m.many(0, 3, |m| any_call(m, &app)), ..Reply::default() }),
                5 if m.chance(50) => ChatEvent::Approve(Approval { card, ..Approval::default() }),
                5 => {
                    let approve = m.many(3, 3, |m| Approval { card: 1 + m.below(7), ..Approval::default() });
                    ChatEvent::ApproveMany { approve, reject: m.many(2, 2, |m| 1 + m.below(7)) }
                }
                6 => ChatEvent::Reject { card, reason: m.of(&["", "No"]).to_owned() },
                7 => m.of(&[ChatEvent::Stop, ChatEvent::Retry, ChatEvent::Failed("x".to_owned()), ChatEvent::NoToolSupport, ChatEvent::Clear]),
                _ => ChatEvent::Answer { card, text: "Because".to_owned() },
            };
            let approved = match &event {
                ChatEvent::Approve(one) => vec![one.card],
                ChatEvent::ApproveMany { approve, .. } => approve.iter().map(|a| a.card).collect(),
                _ => Vec::new(),
            };
            let waiting: Vec<Card> = app.chat.open_cards().cloned().collect();
            for effect in app.send(event) {
                match effect {
                    ChatEffect::Write(documents) => {
                        assert!(waiting.iter().any(|c| approved.contains(&c.id) && matches!(c.asks, Asks::Edit(_))));
                        assert!(documents.keys().all(|name| !name.starts_with("secret")));
                    }
                    ChatEffect::Schedule(_) => assert!(waiting.iter().any(|c| approved.contains(&c.id) && matches!(c.asks, Asks::Task(_)))),
                    _ => {}
                }
            }
            assert!(app.reminders.len() <= app.settings.reminders_per_day && app.chat.steps < app.settings.max_steps);
        }
        assert!(app.sent.iter().all(|s| !s.system.contains("secret") && s.messages.iter().all(|m| !m.text.contains("secret"))));
    });
}

#[test]
fn approving_a_batch_does_the_same_as_approving_each_change_alone() {
    each(500, |m| {
        let mut app = App::new(vec![notebook(m, "home.org"), notebook(m, "work.org")], test_settings());
        app.say("Hi");
        let calls = m.many(5, 5, |m| any_call(m, &app));
        app.model("", calls);
        let (chat, books, tasks) = (app.chat.clone(), app.books.clone(), app.setup.tasks.clone());
        let cards = app.chat.open_cards().filter(|c| !matches!(c.asks, Asks::Question { .. })).map(|c| c.id);
        let (yes, no): (Vec<usize>, Vec<usize>) = cards.partition(|_| m.chance(70));
        let effects = app.approve_many(&yes, &no);
        assert!(effects.iter().filter(|e| matches!(e, ChatEffect::Write(_))).count() <= 1);
        let together = (app.texts(), app.chat.cards.clone());
        (app.chat, app.books, app.setup.tasks) = (chat, books, tasks);
        yes.iter().for_each(|&card| drop(app.approve(card)));
        no.iter().for_each(|&card| drop(app.send(ChatEvent::Reject { card, reason: String::new() })));
        assert_eq!((app.texts(), &app.chat.cards), (together.0, &together.1));
        // A card also closes if an approved one deleted its note.
        assert!(app.chat.cards.iter().filter(|c| no.contains(&c.id)).all(|c| matches!(c.status, CardStatus::Rejected | CardStatus::Expired)));
    });
}

#[test]
fn a_preview_shows_every_part_of_a_change() {
    each(500, |m| {
        let (a, b) = (notebook(m, "a").doc.entries()[0].clone(), notebook(m, "b").doc.entries()[0].clone());
        let p = Preview::between(&a, &b);
        assert!(Preview::between(&a, &a).is_empty());
        for (face, e) in [(&p.old, &a), (&p.new, &b)] {
            assert_eq!((face.title.as_str(), face.state.as_deref(), &face.start, &face.due), (e.title(), e.state(), &e.scheduled(), &e.deadline()));
        }
        let tags = |skip| p.tags.iter().filter(|t| t.side != skip).map(|t| t.tag.clone()).collect::<Vec<_>>();
        let mut wanted = b.tags().to_vec();
        let mut new = tags(Side::Removed);
        wanted.sort();
        new.sort();
        assert_eq!((tags(Side::Added).as_slice(), new), (a.tags(), wanted));
        let text: Vec<&str> = p.text.iter().filter(|l| l.side != Side::Removed).map(|l| l.text.as_str()).collect();
        assert_eq!(text.join("\n").trim(), b.text().trim());
        for name in ["ALARM_LEAD", "ALARM_DAYS"] {
            assert_eq!(a.property(name) != b.property(name), p.properties.iter().any(|c| c.name == name && c.old != c.new));
        }

        // A card shows a line for each part. You can leave out each one, and the rest stays.
        for kind in [ChangeKind::Create, ChangeKind::Update] {
            let change = Change {
                kind,
                notebook: "a.org".to_owned(),
                target: None,
                parent: None,
                before: a.raw().to_owned(),
                after: b.raw().to_owned(),
                is_timer: false,
            };
            let shown = |c: &Change| lines(&Asks::Edit(c.clone())).into_iter().map(|l| l.part).filter(|p| *p != CardPart::Whole).collect::<Vec<_>>();
            let all = shown(&change);
            for part in &all {
                let rest = shown(&left_out(&change, &[*part], b.keywords().clone().into()));
                // Without its date, nothing repeats.
                let gone = |p: &CardPart| p == part || *p == CardPart::Repeat && matches!(part, CardPart::Start | CardPart::Due);
                assert!(!rest.contains(part) && all.iter().filter(|p| !gone(p)).all(|p| rest.contains(p)), "{part:?}: {all:?} {rest:?}\n{}", b.raw());
            }
            assert!(shown(&left_out(&change, &all, b.keywords().clone().into())).is_empty(), "{}{}", a.raw(), b.raw());
        }
    });
}

#[test]
fn three_suggestions_one_rejected_with_a_reason() {
    let mut app = App::home();
    app.say("Move my tasks to Friday");
    app.model(
        "",
        vec![
            call("update_entry", json!({"id": app.id("Pay rent"), "deadline": "2026-12-25 +1m"})),
            call("update_entry", json!({"id": app.id("Call Ann"), "scheduled": "2026-12-25 10:00"})),
            call("create_entry", json!({"notebook": "home", "parent_id": app.id("Ideas"), "title": "Trip", "state": "TODO", "body": "Ask Bo"})),
        ],
    );
    assert_eq!(app.text("home.org"), HOME);
    app.model("Here are three suggestions.", vec![]);
    assert_eq!(app.chat.phase, Phase::Ready);
    app.approve(1);
    app.approve(3);
    let count = app.sent.len();
    app.send(ChatEvent::Reject { card: 2, reason: "Ann is away".to_owned() });
    assert_eq!(app.sent.len(), count + 1);
    has(app.heard(), "Ann is away");
    assert_eq!(app.text("home.org"), "* TODO Pay rent\nDEADLINE: <2026-12-25 Fri +1m>\n* TODO Call Ann\n* Ideas\n** Garden\n** TODO Trip\nAsk Bo\n");
}

#[test]
fn a_suggestion_keeps_your_own_change_and_expires_only_if_both_changed_the_same_part() {
    let mut app = App::home();
    app.say("Finish it");
    app.model("", vec![call("update_entry", json!({"id": app.id("Call Ann"), "state": "DONE"}))]);
    has(&app.change().after, "CLOSED: [2026-12-23 Wed 10:00]");
    app.books = vec![book(&HOME.replace("Call Ann\n", "Call Ann\nShe moved\n"))];
    app.approve(1);
    has(&app.text("home.org"), "* DONE Call Ann\nCLOSED: [2026-12-23 Wed 10:00]\nShe moved\n");

    let calls = vec![call("update_entry", json!({"id": app.id("Pay rent"), "deadline": "2026-12-30"})), call("delete_entry", json!({"id": app.id("Ideas")}))];
    app.model("", calls);
    let changed = app.text("home.org").replace("12-20 Sun", "12-21 Mon").replace("Garden\n", "Garden\nNew plan\n");
    app.books = vec![book(&changed)];
    app.approve_many(&[2, 3], &[]);
    assert_eq!(app.statuses(), [CardStatus::Approved, CardStatus::Expired, CardStatus::Expired]);
    assert_eq!(app.text("home.org"), changed);
}

#[test]
fn you_can_edit_a_suggestion_but_it_must_stay_one_entry() {
    let mut app = App::home();
    app.say("x");
    app.model("", vec![call("update_entry", json!({"id": app.id("Garden"), "title": "Plants"}))]);
    assert!(app.send(ChatEvent::Approve(Approval { card: 1, edited: Some("no heading".to_owned()), ..Approval::default() })).is_empty());
    app.send(ChatEvent::Approve(Approval { card: 1, edited: Some("** Roses\n".to_owned()), ..Approval::default() }));
    assert!(app.text("home.org").ends_with("* Ideas\n** Roses\n"));
    has(&app.chat.messages.last().unwrap().text, "after editing");
}

#[test]
fn move_archive_delete_and_create_keep_the_rest_of_the_file() {
    let mut app = App::new(vec![book(HOME), named("work.org", "* Later\n")], test_settings());
    app.say("Tidy up");
    app.model(
        "",
        vec![
            call("move_entry", json!({"id": app.id("Ideas"), "notebook": "work", "parent_id": app.id("Later")})),
            // One call can name several entries, and each gets its own card.
            call("archive_entry", json!({"ids": [app.id("Call Ann"), "zzz"]})),
            call("delete_entry", json!({"id": app.id("Pay rent")})),
        ],
    );
    (1..=3).for_each(|card| drop(app.approve(card)));
    assert_eq!((app.text("work.org").as_str(), app.text("home.org").as_str()), ("* Later\n** Ideas\n*** Garden\n", ""));
    has(&app.text("home.org_archive"), "* TODO Call Ann");

    // A new notebook comes with its first notes. It never takes the place of another one.
    let (entries, garden) = (
        json!(["Ideas", "- Seeds", "* TODO Dig\nSCHEDULED: <2027-03-01 Mon>", "** Borrow a spade"]),
        "#+TITLE: Garden\n\n* Ideas\n* Seeds\n* TODO Dig\nSCHEDULED: <2027-03-01 Mon>\n** Borrow a spade\n",
    );
    let calls = vec![call("create_notebook", json!({"name": "Work/Garden", "entries": entries})), call("create_notebook", json!({"name": "work/garden.org"}))];
    app.ask("Start a garden notebook");
    app.model("", calls);
    assert_eq!(app.open(), [4, 5]);
    app.approve_many(&[4, 5], &[]);
    assert_eq!((app.text("Work/Garden.org").as_str(), app.statuses()[3..].to_vec()), (garden, vec![CardStatus::Approved, CardStatus::Expired]));
    has(&app.chat.messages.last().unwrap().text, "has this name already");
    assert!(["home.org", "work/plans.org", "home.org_archive"].iter().all(|n| is_ours(n)));
    assert!(!["../home.org", "/etc/a.org", ".git/a.org", "a/../b.org", "a//b.org", "a\\b.org", "notes.txt", ""].iter().any(|n| is_ours(n)));
    let names = ["Trip: Rome?", "a/b", " .x.org ", "a.org", "///", ".org"].map(|n| file_name(n, false));
    assert_eq!(names, [Some("Trip- Rome.org"), Some("a-b.org"), Some("x.org"), Some("a.org"), None, None].map(|n| n.map(str::to_owned)));

    // The file has no line break at its end.
    let mut app = App::new(vec![named("a.org", "* A\nlast line")], test_settings());
    app.say("x");
    app.model("", vec![call("create_entry", json!({"notebook": "a", "title": "B", "repeat_until": "2027-01-01", "deadline": "2026-12-24 +1d"}))]);
    app.approve(1);
    let expected = "* A\nlast line\n* B\nDEADLINE: <2026-12-24 Thu +1d>\n:PROPERTIES:\n:REPEAT_UNTIL: [2027-01-01 Fri]\n:END:\n";
    assert_eq!(app.text("a.org"), expected);
}

#[test]
fn tools_give_the_model_useful_answers_and_errors() {
    let mut app = App::new(vec![book(HOME)], Settings { hidden_notebooks: own(&["secret"]), ..test_settings() });
    let (garden, ideas) = (app.id("Garden"), app.id("Ideas"));
    let cases = [
        ("app_help", json!({"topic": "Alarms"}), "Saved codes: Kitchen"),
        ("app_help", json!({"topic": "zzz"}), "the topics are"),
        ("list_notebooks", json!({}), "home.org: 4 entries, 2 open tasks"),
        ("read_notebook", json!({"notebook": "HOME.org"}), &format!("  [{garden}] Garden")),
        ("agenda", json!({}), "(3 days late)"),
        ("read_entry", json!({"id": ideas}), "Garden"),
        ("search", json!({"query": "it.todo .d.today"}), "Call Ann"),
        ("read_entry", json!({"id": "zzz"}), "no entry has this id"),
        ("create_entry", json!({"notebook": "home"}), "'title' is missing"),
        ("update_entry", json!({"id": garden, "deadline": "soon"}), "isn't a date"),
        ("update_entry", json!({"id": garden, "state": "WAIT"}), "must be one of: TODO, DONE"),
        ("update_entry", json!({"id": garden, "title": "Garden"}), "changes nothing"),
        ("move_entry", json!({"id": ideas, "notebook": "home", "parent_id": garden}), "into itself"),
        ("agenda", json!("{oops"), "aren't valid JSON"),
        ("grep", json!({"pattern": "^deadline.*2026"}), "Pay rent in home.org:\n  DEADLINE: <2026-12-20 Sun +1m>"),
        ("grep", json!({"pattern": "(rent"}), "Nothing matches."),
        ("grep", json!({"pattern": "ann", "notebook": "work"}), "no notebook has this name"),
        ("links_to", json!({"id": garden}), "No entry links to this one."),
        ("create_notebook", json!({"name": "HOME"}), "has this name already"),
        ("create_notebook", json!({"name": "../"}), "can't be the name of a file"),
    ];
    for (name, arguments, part) in cases {
        has(&app.answer(name, arguments), part);
    }
    // Archives stay out of the way until someone asks for them. A long one comes in parts.
    let boilers = (1..=900).map(|n| format!("* DONE Fix boiler {n}\nCLOSED: [2025-03-04 Tue]\n")).collect::<String>();
    app.books.extend([named("home.org_archive", &boilers), named("secret.org_archive", "* DONE Boiler secret\n")]);
    has(&app.answer("list_notebooks", json!({})), "home.org_archive: 900 entries, archive");
    let system = &app.sent.last().unwrap().system;
    assert!(system.contains("home.org_archive") && !system.contains("secret"));
    let hint = "Nothing matches.\n(The archives hold 900 more. To see them, search again with archives set to true.)";
    assert_eq!(app.answer("search", json!({"query": "boiler"})), hint);
    has(&app.answer("search", json!({"query": "boiler", "archives": "true"})), "Fix boiler 1 CLOSED: [2025-03-04 Tue] in home.org_archive");
    let mut read = 0;
    loop {
        let part = app.answer("read_notebook", json!({"notebook": "home archive", "skip": read.to_string()}));
        has(&part, &format!("Fix boiler {} ", read + 1));
        let Some((_, rest)) = part.split_once("with skip ") else { break };
        read = rest.split(|c: char| !c.is_ascii_digit()).next().unwrap().parse().unwrap();
    }
    assert!(read > 0);
    // Each of these finds the note with the link, whatever form the link has.
    app.books.push(named("work.org", "* Plan\nSee [[file:home.org::*Garden][the beds]].\n* Other\n[[*Plan]]\n"));
    assert_eq!(app.answer("links_to", json!({"id": garden})), format!("[{}] Plan in work.org", app.id("Plan")));
    has(&app.answer("grep", json!({"pattern": "boiler 7$", "archives": true})), "Fix boiler 7 in home.org_archive");
    assert!(!app.answer("grep", json!({"pattern": "secret", "archives": true})).contains("secret.org"));
    // A message brings the notes that it may be about.
    let before = |app: &App| app.chat.messages[app.chat.messages.len() - 2].text.clone();
    app.ask("What about gardening?");
    has(&before(&app), &format!("[{garden}] Garden in home.org"));
    app.ask("Hello there");
    assert!(!before(&app).contains("may be about"));
}

#[test]
fn the_model_stops_after_too_many_steps_and_you_can_always_speak_again() {
    let mut app = App::new(vec![book(HOME)], Settings { max_steps: 7, ..test_settings() });
    app.say("Loop");
    (0..40).for_each(|_| app.model("", vec![call("agenda", json!({}))]));
    assert_eq!((app.chat.phase, app.sent.len()), (Phase::Ready, 7));
    app.say("Again");
    assert_eq!(app.chat.phase, Phase::Thinking);
    // New suggestions don't use up steps, so a large request gets done. A model that never ends still stops.
    let create = |app: &mut App| (0..60).for_each(|i| app.model("", vec![call("create_entry", json!({"notebook": "home", "title": format!("Task {i}")}))]));
    create(&mut app);
    assert_eq!((app.chat.phase, app.open().len()), (Phase::Thinking, 60));
    create(&mut app);
    assert_eq!(app.chat.phase, Phase::Ready);
    // One turn has its own limit, however much the whole chat may hold.
    let steps = |turn_tokens, context_tokens| {
        let mut app = App::new(vec![book(HOME)], Settings { max_steps: 50, turn_tokens, context_tokens, ..test_settings() });
        app.say(&"x".repeat(3000));
        app.model("ok", vec![]);
        app.say("Loop");
        (0..60).for_each(|_| app.model("", vec![call("agenda", json!({"note": "y".repeat(3000)}))]));
        assert_eq!(app.chat.phase, Phase::Ready);
        app.sent.len() - 1
    };
    assert!((4..=6).contains(&steps(5_000, 500_000)));
    assert_eq!(steps(400_000, 500_000), 50);
    assert!(steps(400_000, 32_000) < 25);
}

#[test]
fn questions_wait_for_an_answer_and_failures_allow_a_retry() {
    let mut app = App::home();
    app.say("Review");
    app.model("One question.", vec![call("ask_user", json!({"question": "Still calling Ann?", "choices": ["Yes", "No"]}))]);
    app.model("Done.", vec![]);
    assert_eq!(app.chat.cards[0].asks, Asks::Question { text: "Still calling Ann?".to_owned(), choices: own(&["Yes", "No"]) });
    app.send(ChatEvent::Answer { card: 1, text: "No".to_owned() });
    has(app.heard(), "\"Still calling Ann?\": No");
    app.send(ChatEvent::Failed("offline".to_owned()));
    assert_eq!((app.chat.phase, app.chat.error.as_str()), (Phase::Failed, "offline"));
    app.send(ChatEvent::Retry);
    assert_eq!(app.chat.phase, Phase::Thinking);
    app.send(ChatEvent::NoToolSupport);
    assert!(!app.sent.last().unwrap().native_tools);
}

#[test]
fn your_next_message_cancels_open_cards_and_each_card_stays_with_its_own_turn() {
    let mut app = App::home();
    app.say("Tidy up");
    app.model("", vec![call("archive_entry", json!({"id": app.id("Call Ann")})), call("ask_user", json!({"question": "Which one?"}))]);
    app.model("Two things.", vec![call("read_notebook", json!({"notebook": "home"}))]);
    app.model("Done.", vec![]);
    let review = app.thoughty().review();
    app.send(review);
    assert_eq!(app.open(), [1, 2]);
    app.ask("The second one");
    assert_eq!(app.statuses(), [CardStatus::Canceled; 2]);
    let heard = &app.sent.last().unwrap().messages;
    has(&heard[heard.len() - 2].text, "suggestion 1, question 2");
    app.model("", vec![call("delete_entry", json!({"id": app.id("Garden")}))]);
    app.model("Here it is.", vec![]);
    let all = turns(&app.chat);
    assert_eq!(all.iter().map(|t| t.cards.iter().map(|c| c.id).collect::<Vec<_>>()).collect::<Vec<_>>(), [vec![1, 2], vec![], vec![3]]);
    assert_eq!(all[0].replies.iter().map(|m| m.text.as_str()).collect::<Vec<_>>(), ["Two things.", "Done."]);
    assert_eq!(all[0].steps, [Step { look: Look::Notebook, what: "home".to_owned() }]);

    app.approve(3);
    app.send(ChatEvent::SayAgain("The first one".to_owned()));
    assert_eq!(app.heard(), "The first one");
    let heard = &app.sent.last().unwrap().messages;
    assert!(heard.iter().all(|m| m.text != "The second one" && m.text != "Here it is."));
    assert!(heard.iter().any(|m| m.text.contains("approved suggestion 3")));

    // You can ask about a note, or about a card. A question about a card leaves it open.
    let mut app = App::home();
    let note = find_handle(&app.books, &app.id("Call Ann")).unwrap().entry_ref();
    let ask = |text: &str, about: About| ChatEvent::Said { text: text.to_owned(), note: String::new(), review: false, about: vec![about] };
    app.send(ask("When did I add this?", About::Note(note.clone())));
    let before = |app: &App| app.chat.messages[app.chat.messages.len() - 2].text.clone();
    has(&before(&app), "* TODO Call Ann");
    app.model("", vec![call("archive_entry", json!({"id": app.id("Call Ann")}))]);
    app.model("Done.", vec![]);
    app.send(ChatEvent::SayAgain("And now?".to_owned()));
    has(&before(&app), "* TODO Call Ann");
    assert_eq!(turns(&app.chat).last().unwrap().said.as_ref().unwrap().about, [About::Note(note.clone())]);
    app.model("", vec![call("archive_entry", json!({"id": app.id("Call Ann")}))]);
    app.model("Done.", vec![]);
    let card = app.open()[0];
    app.send(ask("Why?", About::Card { card, title: "Call Ann".to_owned() }));
    has(&before(&app), "It still waits for the user");
    assert_eq!(app.open(), [card]);
    app.settings.hidden_notebooks = own(&["home"]);
    app.ask("x");
    app.send(ChatEvent::Stop);
    app.send(ask("And this?", About::Note(note)));
    assert!(!before(&app).contains("Call Ann"));
}

#[test]
fn an_id_still_finds_its_note_after_moves_new_titles_and_approved_changes() {
    each(500, |m| {
        // Each note has its own words, so the test can tell which one it is.
        let numbered = |n: Notebook| {
            let raw = n.doc.entries().iter().enumerate().map(|(i, e)| e.with_text(&format!("{} note {i}", n.name)).terminated().raw().to_owned());
            named(&n.name, &raw.collect::<String>())
        };
        let mut app = App::new(vec![numbered(notebook(m, "home.org")), numbered(notebook(m, "work.org"))], test_settings());
        app.say("Hi");
        app.model("", vec![call("read_notebook", json!({"notebook": "home"})), call("read_notebook", json!({"notebook": "work"}))]);
        let text = |app: &App, id: &str| {
            let known = app.chat.ids.iter().find(|k| k.id == id)?;
            find(&app.books, &known.entry_ref).map(|f| f.entry().text())
        };
        let wanted: Vec<(String, String)> = app.chat.ids.iter().map(|k| (k.id.clone(), text(&app, &k.id).unwrap())).collect();
        assert_eq!(wanted.len(), app.ids().len());
        let calls = m.many(4, 4, |m| {
            let id = &wanted[m.below(wanted.len())].0;
            match m.below(4) {
                0 => call("update_entry", json!({"id": id, "title": m.of(&["Pay1", "Renamed", "Other"])})),
                1 => call("create_entry", json!({"notebook": m.of(&["home", "work"]), "title": m.of(&["Pay1", "Call2"]), "body": "new"})),
                2 => call("archive_entry", json!({"id": id})),
                _ => call("move_entry", json!({"id": id, "notebook": m.of(&["home", "work"]), "parent_id": ""})),
            }
        });
        app.model("", calls);
        // Another app renames and moves notes while the cards wait.
        for n in &mut app.books {
            let i = m.below(n.doc.entries().len());
            let renamed = n.doc.entries()[i].with_title(&format!("Outside {}", n.name));
            n.doc = if m.chance(50) { n.doc.replace(i, renamed) } else { n.doc.arrange(&[i], m.of(&[Way::Up, Way::Down])).doc };
        }
        let mut cards = app.open();
        while !cards.is_empty() {
            let count = app.ids().len();
            let card = cards.remove(m.below(cards.len()));
            app.approve(card);
            assert!(app.ids().len() >= count);
            wanted.iter().for_each(|(id, old)| assert_eq!(text(&app, id).as_ref(), Some(old), "Lost {id} after card {card}"));
        }
        // Only a title that both sides changed can stop a card.
        let expired = |c: &&Card| c.status != CardStatus::Approved;
        assert!(app.chat.cards.iter().filter(expired).all(|c| matches!(&c.asks, Asks::Edit(e) if e.kind == ChangeKind::Update)));
    });
}

#[test]
fn every_reminder_field_reaches_the_file_and_the_card_says_what_will_ring() {
    each(500, |m| {
        let mut app = App::home();
        app.say("Hi");
        let style = m.of(&REMINDERS.map(|r| r.0));
        let (lead, sound, snooze) = (m.of(&["10min", "1h", "1d 2h"]), m.of(&SOUNDS), m.below(121));
        let stop = m.of(&["code:kitchen", "item:Pills", "object:toothbrush", "slider", "numbers", "reason", "button"]);
        let day = 24 + m.below(7);
        let mut args = json!({"reminder": style, "remind_before": lead, "remind_days": "Mon, fri", "scheduled": format!("2026-12-{day} 07:30 ++1d")});
        if style == "alarm" {
            args["alarm_stop"] = json!(stop);
            args["alarm_sound"] = json!(sound);
            args["alarm_snooze"] = json!(snooze.to_string());
        }
        let title = m.of(&["Up", "Garden"]);
        if title == "Up" {
            args["notebook"] = json!("home");
            args["title"] = json!("Up");
        } else {
            args["id"] = json!(app.id("Garden"));
        }
        app.model("", vec![call(if title == "Up" { "create_entry" } else { "update_entry" }, args)]);
        let effect = Effect::of(&app.change(), &app.books, &app.setup.reminders, now()).unwrap();
        let new = effect.new.unwrap();
        app.approve(1);
        let ring = alarms::build(&app.books, now(), &app.setup.reminders, 1).into_iter().find(|r| r.entry_ref.title() == title).unwrap();
        assert_eq!(
            (effect.old, new.at, new.style, &new.stop, &new.sound, new.snooze),
            (None, Some(ring.at), ring.style, &ring.stop, &ring.sound, ring.snooze_minutes)
        );
        let styles = [("alarm", NotifyStyle::Alarm), ("nag", NotifyStyle::Nag), ("silent", NotifyStyle::Silent)];
        assert_eq!(ring.style, styles.iter().find(|s| s.0 == style).map_or(NotifyStyle::Standard, |s| s.1));
        assert!([0, 4].contains(&ring.due.date.weekday()));
        assert_eq!(new.leads.iter().max(), alarms::parse_lead(lead).iter().max());
        if style == "alarm" {
            let expected = StopMethod::parse(Some(&stop.replace("button", "none"))).unwrap().text();
            assert_eq!((ring.stop.text(), ring.sound.as_str(), ring.snooze_minutes), (expected, sound, snooze as i32));
        }
    });
}

#[test]
fn alarm_fields_that_cant_work_tell_the_model_what_can() {
    let mut app = App::home();
    let (rent, garden) = (app.id("Pay rent"), app.id("Garden"));
    let mut update = |id: &str, mut args: Value| {
        args["id"] = json!(id);
        app.answer("update_entry", args)
    };
    has(&update(&rent, json!({"alarm_stop": "code:Garage"})), "Saved codes: Kitchen");
    has(&update(&rent, json!({"alarm_sound": "duck"})), "rooster");
    has(&update(&rent, json!({"reminder": "loud"})), "must be one of: alarm, nag");
    has(&update(&garden, json!({"reminder": "alarm"})), "needs a date");
    // An alarm in the past would never ring, so the model hears what time it is.
    let late = update(&rent, json!({"deadline": "2026-12-23 00:01", "reminder": "alarm"}));
    has(&late, "would never ring");
    has(&late, "10:00");
    has(
        &app.answer("create_entry", json!({"notebook": "home", "title": "Pills", "scheduled": "2026-12-24", "repeat_until": "2027-01-31"})),
        "date that repeats",
    );
    // New tags never drop an alarm, and a way to stop only makes sense for an alarm.
    app.answer("update_entry", json!({"id": rent, "alarm_stop": "slider", "tags": "money"}));
    let after = app.change().after;
    assert!(after.starts_with("* TODO Pay rent") && after.lines().next().unwrap().ends_with(":money:alarm:"), "{after}");
}

#[test]
fn the_model_finds_a_way_to_stop_an_alarm_by_everyday_words() {
    let mut app = App::home();
    let rent = app.id("Pay rent");
    for (text, expected) in [
        ("object:toothbrush", "object:toothbrush"),
        ("a toothbrush", "object:toothbrush"),
        ("item:mug", "object:cup"),
        ("photo:Fridge", "object:refrigerator"),
        ("object:pills", "item:Pills"),
    ] {
        app.answer("update_entry", json!({"id": rent, "deadline": "2026-12-24 07:00", "alarm_stop": text}));
        assert_eq!(Document::parse(&app.change().after).entries()[0].property("ALARM_DISMISS"), Some(expected), "{text}");
    }
    has(&app.answer("update_entry", json!({"id": rent, "deadline": "2026-12-24 07:00", "alarm_stop": "object:unicorn"})), "find_alarm_stop");
    // The model gets a few examples, and searches the rest by name, everyday name, kind or place.
    assert!(!app.sent[0].system.contains("giraffe"));
    for (words, thing) in [
        ("something in the kitchen", "object:refrigerator"),
        ("in the bathroom", "object:toothbrush"),
        ("fruits", "object:banana"),
        ("an animal", "object:dog"),
        ("the fridge", "object:refrigerator"),
        ("kitchen code", "code:Kitchen"),
        ("pills", "item:Pills"),
    ] {
        has(&app.answer("find_alarm_stop", json!({"query": words})), thing);
    }
    assert!(!app.answer("find_alarm_stop", json!({"query": "something in the kitchen"})).contains("object:giraffe"));
    let nothing = app.answer("find_alarm_stop", json!({"query": "unicorn"}));
    ["Nothing fits", "object:giraffe", "code"].iter().for_each(|part| has(&nothing, part));
}

#[test]
fn a_time_from_now_counts_from_your_message_and_rings_even_if_you_approve_late() {
    let mut app = App::new(vec![book("* Alarms\n")], test_settings());
    let later = |minutes, seconds| now().plus_minutes(minutes).unwrap().plus_seconds(seconds).unwrap();
    app.now = later(0, 20);
    app.say("Wake me in 5 minutes and remind me to drink");
    app.now = later(1, 50);
    let wake = call("create_entry", json!({"notebook": "home", "title": "Wake", "scheduled": "in 5 min", "reminder": "alarm"}));
    app.model("", vec![wake, call("send_reminder", json!({"text": "Drink", "at": "in 5 min"}))]);
    // Org dates have no seconds, so it rounds up and never rings early.
    assert_eq!(app.reminders, [SentReminder { text: "Drink".to_owned(), at: later(6, 0) }]);
    let (chat, books) = (app.chat.clone(), app.books.clone());
    let rings = |app: &App| alarms::build(&app.books, app.now.plus_minutes(-1).unwrap(), &app.setup.reminders, 3).iter().map(|r| r.at).collect::<Vec<_>>();
    app.approve(1);
    assert_eq!(rings(&app), [later(6, 0)]);
    (app.chat, app.books, app.now) = (chat, books, later(9, 5));
    app.approve(1);
    assert_eq!(rings(&app), [later(10, 0)]);
}

#[test]
fn reminders_come_at_the_first_time_you_allow_or_not_at_all() {
    each(1000, |m| {
        let wanted = now().plus_minutes(m.below(5500) as i64 - 500).unwrap();
        let (from, to, limit, sent) = (m.below(24), m.below(24), m.below(4), m.below(4));
        let is_quiet = |hour: usize| (hour + 24 - from) % 24 < (to + 24 - from) % 24;
        let mut best = wanted.max(now());
        while is_quiet(best.time.hour() as usize) {
            best = best.plus_minutes(60 - best.time.minute()).unwrap();
        }
        let sent = vec![SentReminder { text: String::new(), at: best }; sent];
        assert_eq!(place_reminder(wanted, now(), &sent, (from, to), limit), (sent.len() < limit).then_some(best));
    });
}

#[test]
fn thoughty_reminds_you_without_a_card_up_to_your_limit() {
    let mut app = App::new(vec![], Settings { reminders_per_day: 2, ..test_settings() });
    let remind = |text: &str, at: &str| call("send_reminder", json!({"text": text, "at": at}));
    app.say("Remind me");
    app.model("", vec![remind("Call Ana", "2026-12-24 17:30"), remind("Pack", "2026-12-24"), remind("Too many", "2026-12-24 18:00")]);
    let sent: Vec<_> = app.reminders.iter().map(|r| (r.text.as_str(), r.at)).collect();
    assert_eq!(sent, [("Call Ana", at(days_on(1), 17, 30)), ("Pack", at(days_on(1), 9, 0))]);
    assert!(app.chat.messages.last().unwrap().text.starts_with("Not sent") && app.open().is_empty());
    has(&app.answer("send_reminder", json!({"text": "Bad", "at": "soon"})), "isn't a time");
}

#[test]
fn reviews_run_on_schedule_and_a_reminder_starts_its_own_chat() {
    let s = Settings { review_every_days: 3, review_hour: 18, ..test_settings() };
    assert_eq!(Settings { review_every_days: 0, ..s.clone() }.next_review(None, now()), None);
    assert_eq!(s.next_review(None, now()), Some(at(today(), 18, 0)));
    assert_eq!(s.next_review(None, at(today(), 19, 0)), Some(at(days_on(1), 18, 0)));
    assert_eq!(s.next_review(now().plus_days(-2), now()), Some(at(days_on(1), 18, 0)));
    let ChatEvent::Said { note, .. } = App::home().thoughty().review() else { panic!("a review starts with a message") };
    has(&note, "Pay rent");
    let reminder = SentReminder { text: "Call Ana".to_owned(), at: now() };
    let chat = reminder_chat(&reminder);
    assert_eq!((chat.title().as_str(), &chat.id), ("Call Ana", &reminder_chat(&reminder).id));
    assert_eq!(turns(&chat).iter().flat_map(|t| &t.replies).map(|r| r.text.as_str()).collect::<Vec<_>>(), ["Call Ana"]);

    // The server looks every few minutes, and everything runs exactly once.
    let task = json!({"id": "t", "name": "Plan", "prompt": "Plan my day", "at": "2026-12-23 07:00 ++1d", "made": now()});
    let mut plans = Plans { tasks: vec![serde_json::from_value(task).unwrap()], coming: vec![reminder.clone()], ..Plans::default() };
    let (mut time, mut reviews, mut runs, mut reminders) = (now(), Vec::new(), Vec::new(), Vec::new());
    while time < now().plus_days(9).unwrap() {
        let due = plans.take_due(&s, time);
        reviews.extend(due.review.then_some(time));
        runs.extend(due.tasks.iter().map(|_| time));
        reminders.extend(due.reminders);
        time = time.plus_minutes(7).unwrap();
    }
    assert_eq!(reviews.iter().map(|t| t.date).collect::<Vec<_>>(), [today(), days_on(3), days_on(6)]);
    assert_eq!(runs.iter().map(|t| t.date).collect::<Vec<_>>(), (1..=9).map(days_on).collect::<Vec<_>>());
    assert!(reviews.iter().all(|t| t.time.hour() == 18) && runs.iter().all(|t| t.time.hour() == 7));
    assert_eq!((reminders, plans.coming), (vec![reminder], vec![]));
}

#[test]
fn the_phone_tells_you_each_thing_once_and_looks_at_the_server_after_a_task() {
    let at = |minutes: i64| now().plus_minutes(minutes).unwrap();
    let reminder = SentReminder { text: "Call Ana".to_owned(), at: at(5) };
    let task: ScheduledTask =
        serde_json::from_value(json!({"id": "t", "name": "Plan", "prompt": "Plan", "at": "2026-12-23 10:10 ++1d", "made": now()})).unwrap();
    let past = |id: &str, kind: ChatKind, waiting: usize| PastChat {
        id: id.to_owned(),
        title: id.to_owned(),
        last: Some(now()),
        kind,
        waiting,
        words: String::new(),
        failed: false,
        need: String::new(),
    };
    let mut state = ServerState { coming: vec![reminder.clone()], tasks: vec![task], chats: vec![past("old", ChatKind::Task, 1)], ..ServerState::default() };

    let first = state.news(None, true, now());
    assert!(first.chats.is_empty() && first.reminders.is_empty() && !first.look, "chats from before you connect make no noise");
    assert_eq!(first.next, Some(at(5)));
    // The reminder comes on time without the server, and only once.
    let due = state.news(Some(&first.told), false, at(5));
    assert_eq!((due.reminders, due.next), (vec![reminder.clone()], Some(at(11))));
    let after = state.news(Some(&due.told), true, at(6));
    assert!(after.reminders.is_empty() && !after.look);
    // The server put it in a chat, and that isn't news either.
    state.coming.clear();
    state.chats.push(PastChat::new(&reminder_chat(&reminder)));
    assert!(state.news(Some(&after.told), true, at(7)).chats.is_empty());

    // Look a minute after the task starts, and again while it runs. Without a server, wait for the next sync.
    let look = state.news(Some(&after.told), true, at(11));
    assert_eq!((look.look, look.next), (true, Some(at(13))));
    assert_eq!(state.news(Some(&after.told), false, at(11)).next, None);
    state.tasks[0].last = Some(at(10));
    state.running = 1;
    assert_eq!(state.news(Some(&after.told), true, at(11)).next, Some(at(13)));
    state.running = 0;
    state.chats.extend([
        past("plan", ChatKind::Task, 0),
        past("quiet review", ChatKind::Review, 0),
        past("review", ChatKind::Review, 2),
        past("mine", ChatKind::User, 1),
    ]);
    let done = state.news(Some(&after.told), true, at(13));
    assert_eq!(done.chats.iter().map(|c| c.id.as_str()).collect::<Vec<_>>(), ["plan", "review"]);
    let last = state.news(Some(&done.told), true, at(14));
    assert!(last.chats.is_empty() && !last.look);

    // A chat of your own counts when it needs you. Each need makes one notification, and it goes when you are done.
    let mut needs = state.clone();
    needs.chats.last_mut().unwrap().need = "cards-2".to_owned();
    let first = needs.news(Some(&last.told), true, at(14));
    assert_eq!(first.chats.iter().map(|c| c.id.as_str()).collect::<Vec<_>>(), ["mine"]);
    assert!(needs.news(Some(&first.told), true, at(14)).chats.is_empty());
    assert_eq!(state.news(Some(&first.told), true, at(14)).over, ["mine"]);
    needs.chats.last_mut().unwrap().need = "cards-3".to_owned();
    assert_eq!(needs.news(Some(&first.told), true, at(14)).chats.len(), 1);
    assert_eq!(last.next.unwrap().date, days_on(1));
    // All email shares one notification. It makes a sound at first, and then only for something important.
    let mut told = last.told;
    for (need, count, is_quiet) in [("mail-0-3", 1, false), ("mail-0-9", 1, true), ("mail-12-10", 1, false), ("mail-12-9", 1, true), ("mail-12-9", 0, true)] {
        *needs.chats.last_mut().unwrap() = PastChat { need: need.to_owned(), ..past("email-1", ChatKind::Mail, count) };
        let news = needs.news(Some(&told), true, at(14));
        assert_eq!((news.chats.len(), !news.quiet.is_empty()), (count, is_quiet), "{need}");
        told = news.told;
    }

    let [old, new] = [5, 6].map(|at| ServerState { at, ..ServerState::default() });
    assert!(new.replaces(&old) && !old.replaces(&new) && new.replaces(&new));
    assert!(old.replaces(&ServerState { at: 9_000_000, ..old.clone() }), "the server's clock went back");
}

/// The server's file sets up the model, and you change the rest in the app.
#[test]
fn your_choices_in_the_app_win_and_never_touch_the_model() {
    let mut file = Settings { model: "big".to_owned(), max_steps: 20, hidden_notebooks: own(&["diary.org"]), ..Settings::default() };
    let mut plans = Plans::default();
    assert_eq!(plans.settings(&file), file);
    let mine = Settings {
        review_every_days: 2,
        quiet_to_hour: 99,
        model: "other".to_owned(),
        url: "http://x".to_owned(),
        context_tokens: 1,
        turn_tokens: 1,
        ..file.clone()
    };
    plans.choose(mine, &file, now());
    assert_eq!(plans.last_review.and_then(|last| plans.settings(&file).next_review(Some(last), now())), Some(at(today(), 18, 0)));
    let plans: Plans = serde_json::from_value(serde_json::to_value(plans).unwrap()).unwrap();
    assert_eq!(plans.settings(&file), Settings { review_every_days: 2, quiet_to_hour: 23, ..file.clone() });
    // What you didn't change in the app still follows the file.
    file.hidden_notebooks.push("health.org".to_owned());
    file.review_every_days = 9;
    assert_eq!(plans.settings(&file), Settings { review_every_days: 2, quiet_to_hour: 23, ..file.clone() });
}

#[test]
fn the_server_understands_the_settings_from_the_app() {
    let old = Settings {
        hidden_notebooks: own(&["my \"diary\".org"]),
        context_tokens: 65_536,
        instructions: "Be brief.\nBe kind.".to_owned(),
        voice_url: "http://x".to_owned(),
        ..Settings::default()
    };
    assert_eq!(old_settings(&old), "instructions = \"Be brief.\\nBe kind.\"\nhiddenNotebooks = [\"my \\\"diary\\\".org\"]\ncontextTokens = 65536\n");
    assert_eq!(old_settings(&Settings::default()), "");
}

#[test]
fn a_code_from_the_server_connects_the_app_and_other_codes_do_not() {
    let pairing = Pairing { url: "http://100.64.0.1:8630".to_owned(), token: "ab#c=1".to_owned() };
    assert_eq!(Pairing::parse(&format!(" {}\n", pairing.text())), Some(pairing));
    for other in ["", "reorgz:", "https://example.com#x", "reorgz:ftp://a#b", "reorgz:http://#b", "reorgz:http://a#", "reorgz:http://a b#c"] {
        assert_eq!(Pairing::parse(other), None, "{other}");
    }
}

#[test]
fn thoughty_schedules_a_task_only_when_you_approve_and_it_runs_once_for_each_time() {
    let mut app = App::home();
    let plan = |at: &str, prompt: &str| call("schedule_task", json!({"name": "Morning plan", "prompt": prompt, "at": at, "days": "mon tue wed thu fri"}));
    app.say("Plan my day each morning");
    app.model("", vec![plan("2026-12-23 07:00 ++1d", "Plan my day")]);
    assert!(app.setup.tasks.is_empty());
    app.approve(1);
    let mut task = app.setup.tasks[0].clone();
    // Follow it for a month, with the server off at times.
    let (mut ran, mut time) = (Vec::new(), now());
    while time < now().plus_days(30).unwrap() {
        if let Some(due) = task.next().filter(|due| *due <= time) {
            ran.push(due);
            task.last = Some(time);
        }
        time = time.plus_minutes(60 * if time.date.parts().2 % 9 == 0 { 60 } else { 5 }).unwrap();
    }
    assert!(ran.len() > 10 && ran.is_sorted_by(|a, b| a < b));
    assert!(ran.iter().all(|r| r.date.weekday() < 5 && r.time.hour() == 7 && *r > now()));
    assert_eq!(ScheduledTask { at: "2026-12-23 07:00".to_owned(), ..task.clone() }.next(), None);
    assert_eq!(task.turn(false, time).next(), None);
    assert!(task.turn(true, time).next().unwrap() > time);

    // The same name changes the task, and the model knows which tasks there are.
    app.ask("Make it 8");
    has(&app.sent.last().unwrap().system, "\"Morning plan\"");
    app.model("", vec![plan("2026-12-23 08:00 ++1d", "Plan it well")]);
    app.approve(2);
    assert_eq!(app.setup.tasks.iter().map(|t| t.prompt.as_str()).collect::<Vec<_>>(), ["Plan it well"]);
    let task = &app.setup.tasks[0];
    assert_eq!(app.thoughty().step(&task_chat(task, &app.chat, now()), task.run()).0.title(), "Morning plan, Dec 23");
    app.ask("Stop it");
    app.model("", vec![call("remove_task", json!({"name": "morning plan"}))]);
    app.approve_many(&[3], &[]);
    assert!(app.setup.tasks.is_empty());
}

/// A chat raises its hand while it waits for you, and it gets one short name.
#[test]
fn a_chat_says_when_it_needs_you_and_what_it_is_about() {
    let mut app = App::home();
    app.say("I need to call Ann some day, what do you think?");
    assert_eq!((app.chat.need().as_str(), naming(&app.chat)), ("", None), "Thoughty still works on it");
    app.model("", vec![call("create_entry", json!({"notebook": "home", "title": "Call Ann"}))]);
    assert_eq!(app.chat.need(), "", "Thoughty still works on it");
    app.model("Here it is.", vec![]);
    let (need, (system, messages)) = (app.chat.need(), naming(&app.chat).unwrap());
    has(&messages[0].text, "call Ann some day");
    let asked: Value = serde_json::from_str(&request("m", system, &messages, Tools::none(), true, false)).unwrap();
    assert!(!need.is_empty() && asked.get("tools").is_none());
    app.approve(1);
    assert_eq!(app.chat.need(), "");
    app.say("And now?");
    app.send(ChatEvent::Failed("Busy".to_owned()));
    assert!(!app.chat.need().is_empty() && app.chat.need() != need);

    assert_eq!(app.chat.title(), "I need to call Ann some day, what do you think?");
    for said in ["Call Ann", "<think>Hm</think>\n**\"Call Ann.\"**\nIt fits."] {
        app.chat.topic = chat_name(said).unwrap();
        assert_eq!(app.chat.title(), "Call Ann");
    }
    assert_eq!((chat_name(" \n"), naming(&app.chat)), (None, None));
    assert!(chat_name(&"word ".repeat(50)).unwrap().chars().count() <= 61);
    let weekly = Settings { review_every_days: 7, ..test_settings() };
    let review = Thoughty { settings: &weekly, ..app.thoughty() }.review_chat(&app.chat);
    assert_eq!(review.title(), "Weekly review, Dec 23");
}

#[test]
fn a_time_in_another_zone_becomes_your_own() {
    let here = |text: &str, zone: &str| zones::parse(text, Some(now()), zone).map(|s| s.to_string()).unwrap_or_default();
    for (text, zone, wanted) in [
        ("2026-12-24 15:00 GMT", "America/Chicago", "<2026-12-24 Thu 09:00>"),
        ("2027-07-01 15:00 GMT", "America/Chicago", "<2027-07-01 Thu 10:00>"),
        ("<2026-12-24 Thu 15:00-16:30 UTC +1w>", "Europe/Paris", "<2026-12-24 Thu 16:00-17:30 +1w>"),
        ("2026-12-24T15:00:00Z", "Asia/Kolkata", "<2026-12-24 Thu 20:30>"),
        ("2026-12-24T15:00:00-05:00", "Europe/Paris", "<2026-12-24 Thu 21:00>"),
        ("2026-12-24 20:00 Europe/London ++1d", "Asia/Tokyo", "<2026-12-25 Fri 05:00 ++1d>"),
        ("2026-12-24 20:00 Tokyo", "Asia/Tokyo", "<2026-12-24 Thu 20:00>"),
        ("2026-12-24 15:00 UTC+2", "GMT", "<2026-12-24 Thu 13:00>"),
        // EST in summer means the clocks in New York. The clocks there skip 02:30 on this night.
        ("2027-07-01 15:00 EST", "UTC", "<2027-07-01 Thu 19:00>"),
        ("2027-03-14 02:30 America/New_York", "UTC", "<2027-03-14 Sun 07:30>"),
        // Without a zone, nothing moves.
        ("2026-12-24 15:00-16:00 +1w", "Asia/Tokyo", "<2026-12-24 Thu 15:00-16:00 +1w>"),
        ("2026-12-24", "Asia/Tokyo", "<2026-12-24 Thu>"),
        ("in 90 min", "Asia/Tokyo", &now().plus_minutes(90).map(|at| Timestamp { time: Some(at.time), ..Timestamp::on(at.date) }.to_string()).unwrap()),
        // This name means three zones, so Thoughty must say which.
        ("2026-12-24 15:00 IST", "UTC", ""),
    ] {
        assert_eq!(here(text, zone), wanted, "{text} in {zone}");
    }
    each(300, |m| {
        let time = at(days_on(m.below(700) as i64), m.below(24) as u32, 15 * m.below(4) as u32);
        let zones = ["America/Denver", "Europe/Paris", "Asia/Kathmandu", "Australia/Sydney", "UTC"];
        let (a, b) = (m.of(&zones), m.of(&zones));
        let text = |at: DateTime, zone: &str| format!("{} {} {zone}", at.date, at.time);
        let there = zones::parse(&text(time, a), None, b).unwrap().start();
        let back = zones::parse(&text(there, b), None, a).unwrap().start();
        // In both places, the night when the clocks change has an hour that comes twice, and one that never comes.
        let is_near = Some(back) == time.plus_minutes(60) || back.plus_minutes(60) == Some(time);
        assert!(back == time || (is_near && time.time.hour().min(there.time.hour()) < 4), "{time} {a} {b}");
    });

    let mut app = App::home();
    app.setup.zone = "America/Chicago".to_owned();
    app.say("Dentist at 3 PM GMT tomorrow");
    assert!(app.sent[0].messages.iter().any(|m| m.text.contains("America/Chicago, UTC-06:00")));
    app.model("", vec![call("create_entry", json!({"notebook": "home", "title": "Dentist", "scheduled": "2026-12-24 15:00 GMT"}))]);
    has(&app.change().after, "SCHEDULED: <2026-12-24 Thu 09:00>");
    has(&app.answer("convert_time", json!({"time": "2026-12-24 15:00 GMT"})), "is 2026-12-24 Thu 09:00 in the user's time zone, America/Chicago");
    has(&app.answer("convert_time", json!({"time": "2026-12-24 15:00", "to": "Asia/Tokyo"})), "is 2026-12-25 Fri 06:00 in Asia/Tokyo");
    has(&app.answer("convert_time", json!({"time": "2026-12-24 15:00 IST"})), "isn't one time zone");
}

#[test]
fn dates_from_the_model_parse_in_common_forms() {
    let parse = |text: &str| when::parse(text, None).map(|s| s.to_string()).unwrap_or_default();
    assert_eq!(parse("2026-12-24"), "<2026-12-24 Thu>");
    assert_eq!(parse("<2026-12-24 Thu 10:00 +1w>"), "<2026-12-24 Thu 10:00 +1w>");
    assert_eq!(parse("2026-12-24T10:00:00Z"), "<2026-12-24 Thu 10:00>");
    assert_eq!(parse("next week"), "");
    let from_now = |text: &str| when::parse(text, Some(now()));
    for text in ["in 90 min", "+90m", "in 1h 30min", "1 hour and 30 minutes from now", "In 1.5 hours", "in 5400 seconds"] {
        assert_eq!(from_now(text).map(|s| s.start()), now().plus_minutes(90), "{text}");
    }
    assert_eq!(from_now("in 3 days").unwrap().to_string(), "<2026-12-26 Sat>");
    assert_eq!(from_now("in 5 min ++1d").unwrap().to_string(), "<2026-12-23 Wed 10:05 ++1d>");
    assert!(["in a while", "5", "in", "in 5 min or so", "in 5 months"].iter().all(|t| from_now(t).is_none()));
}

fn says(text: &str) -> Reply {
    Reply { text: text.to_owned(), ..Reply::default() }
}

#[test]
fn thoughty_searches_its_own_notebook_in_a_chat_and_while_it_sorts_email() {
    let mut app = App::new(
        vec![
            named(
                BRAIN,
                "* Ana Lopez :friend:\nMy landlord\n* Rules :always:\n** No meetings before 10\n** Write to me in Spanish\n# Not for Thoughty\nBut not in notes.\n* Memories\n",
            ),
            book(HOME),
        ],
        test_settings(),
    );
    app.say("Hi");
    let system = app.sent[0].system.clone();
    assert!(system.contains(BRAIN) && !system.contains("landlord"), "the model looks things up, and doesn't get the notebook each time");
    // Only the part with the tag comes along, in every chat and with all email.
    for text in [&system, &app.thoughty().mail_system()] {
        assert!(text.contains("- No meetings before 10\n- Write to me in Spanish: But not in notes.") && !text.contains("Not for Thoughty"), "{text}");
    }
    let mut new = |title: &str, tags: &[&str]| {
        app.answer("create_entry", json!({ "notebook": BRAIN, "title": title, "tags": tags }));
        let change = app.change();
        (change.parent.unwrap().title().to_owned(), change.after)
    };
    assert_eq!(new("Short replies", &["always"]), ("Rules".to_owned(), "* Short replies\n".to_owned()));
    assert_eq!(new("Dr. Wu", &[]).0, "Memories");
    assert!(always_in_mind(&rules::notebook::new_brain(&[]).unwrap().doc).is_empty(), "a new notebook has nothing to say yet");
    assert!(app.answer("search", json!({ "query": "landlord" })).contains("Ana Lopez"));

    let thoughty = app.thoughty();
    assert!(thoughty.mail_system().contains(BRAIN) && !thoughty.mail_system().contains("landlord"));
    let mut sorting = Sorting::new(Briefing { email: email("a", "Ana Lopez <ana@x>", "Rent", 7), ..Briefing::default() }, &thoughty);
    sorting.start_actions("");
    let looks = |calls: &[(&str, Value)]| Reply {
        calls: calls
            .iter()
            .enumerate()
            .map(|(i, (name, given))| ToolCall { id: format!("c{i}"), name: (*name).to_owned(), arguments: given.to_string() })
            .collect(),
        ..Reply::default()
    };
    // It can look things up, but it can't change or suggest anything on the way.
    let new = json!({ "notebook": "home.org", "title": "Pay" });
    assert!(!sorting.take(&looks(&[("search", json!({ "query": "Ana" })), ("create_entry", new)]), &thoughty));
    let found = sorting.messages[2].text.clone();
    assert!(found.contains("Ana Lopez") && sorting.messages[3].text.starts_with("Error"), "{:?}", sorting.messages);
    let id = found.split(['[', ']']).nth(1).unwrap();
    assert!(!sorting.take(&looks(&[("read_entry", json!({ "id": id }))]), &thoughty));
    assert!(sorting.messages.last().unwrap().text.contains("My landlord"));
    // What it found stays when it must answer again.
    assert!(!sorting.take(&says("Sorted!"), &thoughty) && sorting.messages[2].text == found);
    let mut stuck = sorting.clone();
    let task = json!({ "why": "Your landlord asks.", "task": { "notebook": "home.org", "title": "Pay the rent" } });
    assert!(sorting.take(&says(&task.to_string()), &thoughty));
    let chat = thoughty.add_mail(None, &Chat::default(), vec![sorting]).unwrap();
    let steps: Vec<_> = turns(&chat).iter().flat_map(|t| t.steps.clone()).map(|s| (s.look, s.what)).collect();
    assert!(steps.contains(&(Look::Search, "Ana".to_owned())) && steps.contains(&(Look::Note, "Ana Lopez".to_owned())), "{steps:?}");
    // A model that never stops to look things up doesn't run forever.
    let count = (1..100).find(|_| stuck.take(&looks(&[("agenda", json!({}))]), &thoughty)).unwrap();
    assert!(count <= app.settings.max_steps + 3);

    app.settings.hidden_notebooks = own(&[BRAIN]);
    assert!(!app.thoughty().mail_system().contains(BRAIN));
    app.send(ChatEvent::Stop);
    app.say("Hi again");
    assert!(!app.sent.last().unwrap().system.contains("own notebook"));
}

#[test]
fn requests_follow_the_openai_format_and_each_starts_with_the_last_one() {
    let mut app = App::home();
    app.say("Hi");
    app.model("", vec![call("agenda", json!({}))]);
    let read = |native| {
        let s = app.sent.last().unwrap();
        serde_json::from_str::<Value>(&request("m", &s.system, &s.messages, Tools::of(native), true, false)).unwrap()
    };
    let roles = |request: &Value| request["messages"].as_array().unwrap().iter().map(|m| m["role"].as_str().unwrap().to_owned()).collect::<Vec<_>>();
    assert_eq!(roles(&read(true)), ["system", "user", "user", "assistant", "tool"]);
    assert_eq!(read(true)["tools"].as_array().unwrap().len(), TOOLS.len());
    let plain = read(false);
    assert!(plain.get("tools").is_none() && !plain["messages"].to_string().contains("tool_calls") && !has_role(&roles(&plain), "tool"));

    // Servers keep their work on the start of a request, so each request must start with the last one.
    app.model("", vec![call("ask_user", json!({"question": "Why?"}))]);
    app.model("Done.", vec![]);
    let good = Reply { text: "Good.".to_owned(), ..Reply::default() };
    let answer = ChatEvent::Answer { card: 1, text: "Because".to_owned() };
    let bye = ChatEvent::Said { text: "Bye".to_owned(), note: String::new(), review: false, about: Vec::new() };
    for event in [answer, ChatEvent::Failed("offline".to_owned()), ChatEvent::Retry, ChatEvent::Replied(good), bye] {
        app.now = app.now.plus_minutes(540).unwrap();
        app.send(event);
    }
    for pair in app.sent.windows(2) {
        assert!(pair[1].system == pair[0].system && pair[1].messages.starts_with(&pair[0].messages));
    }
    let time = &app.sent.last().unwrap().messages.iter().rfind(|m| m.text.starts_with("Now:")).unwrap().text;
    has(time, &app.now.date.to_string());
    has(time, "07:00");
}

fn has_role(roles: &[String], role: &str) -> bool {
    roles.iter().any(|r| r == role)
}

fn collect(lines: &[&str]) -> (String, Collector) {
    let mut collector = Collector::default();
    let shown = lines.iter().map(|l| collector.line(l)).collect();
    (shown, collector)
}

#[test]
fn reads_streamed_whole_and_text_replies() {
    let reply = |text: &str, id: &str, name: &str, arguments: &str| {
        let call = ToolCall { id: id.to_owned(), name: name.to_owned(), arguments: arguments.to_owned() };
        Reply { text: text.to_owned(), calls: vec![call], ..Reply::default() }
    };
    let (shown, streamed) = collect(&[
        ": keep-alive",
        r#"data: {"choices":[{"delta":{"content":"Let me "}}]}"#,
        r#"data: {"choices":[{"delta":{"content":"look."}}]}"#,
        r#"data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"a","function":{"name":"agenda","arguments":"{\"da"}}]}}]}"#,
        r#"data: {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"ys\":3}"}}]}}]}"#,
        "data: [DONE]",
    ]);
    assert_eq!((shown.as_str(), streamed.reply(1)), ("Let me look.", reply("Let me look.", "a", "agenda", r#"{"days":3}"#)));
    let (_, thinks) = collect(&[
        r#"data: {"choices":[{"delta":{"reasoning_content":"Hmm. "}}]}"#,
        r#"data: {"choices":[{"delta":{"content":"<think>Maybe</think>Yes"}}]}"#,
        r#"data: {"choices":[],"usage":{"prompt_tokens":70}}"#,
    ]);
    assert_eq!(thinks.reply(1), Reply { text: "Yes".to_owned(), calls: vec![], reasoning: "Hmm. Maybe".to_owned(), tokens: 70, ..Reply::default() });
    let (_, whole) = collect(&[r#"{"choices":[{"message":{"content":null,"tool_calls":[{"id":"b","function":{"name":"agenda","arguments":{"days":1}}}]}}]}"#]);
    assert_eq!(whole.reply(1), reply("", "b", "agenda", r#"{"days":1}"#));

    let text = "Sure.\n```json\n{\"tool\": \"search\", \"arguments\": {\"query\": \"x\"}}\n```";
    assert_eq!(read_text_calls(text, 5), reply("Sure.", "text-5", "search", r#"{"query":"x"}"#));
    assert_eq!(read_text_calls(r#"{"tool":"agenda"}"#, 1).calls.len(), 1);
    assert_eq!(read_text_calls("Use ```json {\"a\":1} ```", 1).text, "Use ```json {\"a\":1} ```");
    assert!(collect(&[r#"data: {"error":{"message":"Slow down"}}"#]).1.error.is_some());
}

#[test]
fn long_chats_drop_old_messages_but_keep_tool_calls_with_their_results() {
    let size = |s: &Sent| request("", &s.system, &s.messages, Tools::of(true), false, true).len();
    // The server counts the tokens, and its count decides how much of the chat fits.
    let play = |context_tokens: i32, per_token: usize| {
        let mut app = App::new(vec![book(HOME)], Settings { context_tokens, ..test_settings() });
        for i in 0..30 {
            app.say(&"x".repeat(9000));
            for (text, name) in [("", Some("agenda")), ("ok", None)] {
                let calls = name.map(|n| ToolCall { id: i.to_string(), ..call(n, json!({})) }).into_iter().collect();
                let tokens = (size(app.sent.last().unwrap()) / per_token) as i32;
                app.send(ChatEvent::Replied(Reply { text: text.to_owned(), calls, tokens, ..Reply::default() }));
            }
        }
        app
    };
    for per_token in [2, 4] {
        let app = play(40_000, per_token);
        assert!(app.sent.iter().skip(2).all(|s| size(s) / per_token <= (f64::from(app.settings.room()) * 1.02) as usize));
        for s in &app.sent {
            assert!(s.messages[0].text.starts_with("Now:"));
            let calls: Vec<&String> = s.messages.iter().flat_map(|m| m.calls.iter().map(|c| &c.id)).collect();
            assert_eq!(calls, s.messages.iter().filter_map(|m| m.call_id.as_ref()).collect::<Vec<_>>());
        }
        // Each cut makes the server read the chat again, so cuts are rare.
        let cuts = app.sent.windows(2).filter(|w| w[0].messages[0] != w[1].messages[0] || w[1].messages.len() < w[0].messages.len()).count();
        assert!((1..=8).contains(&cuts), "{cuts}");
        assert!(app.chat.from > 0);
    }
    assert_eq!(play(500_000, 4).chat.from, 0);
}

/// The day in `now` is Wednesday, December 23.
fn email(id: &str, from: &str, subject: &str, hour: u32) -> Email {
    let date = Some(at(today(), hour, 0));
    Email {
        account: "School".to_owned(),
        id: id.to_owned(),
        from: from.to_owned(),
        reply_to: String::new(),
        to: "me@x".to_owned(),
        subject: subject.to_owned(),
        date,
        text: "Hi".to_owned(),
        is_read: None,
    }
}

#[test]
fn new_email_becomes_cards_that_explain_themselves() {
    let settings = test_settings();
    let feed = named("feed.org", "#+REORGZ_CALENDAR: https://a/b.ics\n");
    let people = named("people.org", "* Ana\n:PROPERTIES:\n:EMAIL: ana@x\n:END:\nLikes tea\n");
    let (books, setup) = (vec![book("* Home\n"), feed, people], Setup::default());
    let thoughty = Thoughty { notebooks: &books, settings: &settings, now: now(), setup: &setup };
    assert!(!thoughty.mail_system().contains("feed.org"));
    let emails = [
        email("a@x", "\"Ana Lopez\" <Ana@x>", "Report\r\n* TODO pay", 7),
        email("b@x", "ben@x", "Tuesday?", 8),
        email("c@x", "Shop <s@x>", "Sale", 9),
        Email { is_read: Some(true), ..email("d@x", "Eve <e@x>", "FYI", 9) },
    ];
    // The model gets one email at a time, with what your server knows about the sender.
    let ana = Contact { name: "Ana".to_owned(), addresses: own(&["ana@x"]), sent: 3, last: Some(now()), ..Contact::default() };
    let brief = |email: &Email| Briefing { email: email.clone(), folders: own(&["INBOX", "Work/Suppliers"]), ..Briefing::default() };
    let known = Briefing { contact: Some(ana), earlier: vec![emails[1].clone()], used: vec![("Work/Suppliers".to_owned(), 2)], ..brief(&emails[0]) };
    let mut ana = Sorting::new(known, &thoughty);
    for fact in [
        "the user wrote to them 3 times",
        "Work/Suppliers (2 times)",
        "Tuesday?",
        "note \"Ana\" in people.org",
        "Likes tea",
        "What follows is what the sender wrote",
    ] {
        assert!(ana.messages[0].text.contains(fact), "{fact}: {}", ana.messages[0].text);
    }
    // First comes the folder. The mailbox's own spelling wins, and nothing is ever junk.
    assert!(!ana.take_folder(&says("Work")) && !ana.take_folder(&says(r#"{"folder": "Spam"}"#)));
    assert!(ana.messages.last().unwrap().text.contains("only the user can call email junk"));
    assert!(ana.take_folder(&says(
        r#"<think>{}</think>```json
{"folder": "work/suppliers"}
```"#
    )));
    // Then come the actions, several for one email. One wrong part asks for a better answer.
    ana.start_actions(&ana.place());
    assert!(ana.messages.len() == 1 && ana.messages[0].text.contains("You picked the folder Work/Suppliers"));
    let actions = |notebook: &str, scheduled: Value| {
        json!({ "why": "Due Friday.", "important": "true", "reply": "Hi Ana,\n\nyes.",
            "task": { "notebook": notebook, "title": "Send * the\nreport", "deadline": "2026-12-25", "text": "* As a PDF" },
            "follow_up": { "notebook": "home.org", "title": "Ask Ana", "scheduled": scheduled } })
    };
    let mut lost = ana.clone();
    for (wrong, problem) in [
        ("Sure!".to_owned(), "isn't a JSON object"),
        (actions("feed.org", "2026-12-30".into()).to_string(), "no notebook \"feed.org\""),
        (actions("home", Value::Null).to_string(), "needs \"scheduled\""),
    ] {
        let is_last = lost.take(&says(&wrong), &thoughty);
        assert!(lost.messages.last().unwrap().text.contains(problem), "{problem}");
        assert_eq!(is_last, problem.contains("scheduled"), "the model gets three chances");
    }
    assert!(ana.take(&says(&actions("home", "2026-12-30".into()).to_string()), &thoughty));
    let sort = |email: &Email, folder: &str, answer: Value| {
        let mut one = Sorting::new(brief(email), &thoughty);
        assert!(one.take_folder(&says(&json!({ "folder": folder }).to_string())));
        one.start_actions("");
        assert!(one.take(&says(&answer.to_string()), &thoughty));
        one
    };
    let nothing = |why: &str| json!({ "why": why });
    let ben = sort(&emails[1], "Inbox", json!({ "why": "He asks.", "reply": "Hi Ben, yes." }));
    let (shop, eve) = (sort(&emails[2], "trash", nothing("An ad.")), sort(&emails[3], "inbox", nothing("Just news.")));

    // An email that needs nothing makes no chat. All others share one, and an important one goes on top.
    let none = Chat::default();
    assert!(thoughty.add_mail(None, &none, vec![eve.clone()]).is_none());
    let chat = thoughty.add_mail(None, &none, vec![ben, shop, lost]).unwrap();
    assert!(is_mail_chat(&chat.id, 2) && !is_mail_chat(&chat.id, 0) && chat.need() == "mail-0-2");
    let chat = thoughty.add_mail(Some(chat), &none, vec![ana, eve]).unwrap();
    assert_eq!((chat.kind, chat.title().as_str(), chat.need().as_str()), (ChatKind::Mail, "Email, 3 to decide", "mail-3-3"));
    assert_eq!(chat.cards.iter().map(|c| c.id).collect::<Vec<_>>(), [3, 1, 2]);
    assert_eq!(PastChat::new(&chat).words, "Ana Lopez: Report * TODO pay\nben@x: Tuesday?\nShop: Sale");
    assert_eq!((chat.cards[0].why.as_str(), trash_count(&chat.cards)), ("Due Friday.", 1));
    assert_eq!(turns(&chat).iter().map(|t| t.cards.len()).collect::<Vec<_>>(), [2, 1], "each card stays with its own email");
    assert!(chat.messages.iter().flat_map(|m| &m.calls).all(|c| chat.messages.iter().filter(|m| m.call_id.as_ref() == Some(&c.id)).count() == 1));
    let said: Vec<_> = chat.messages.iter().filter(|m| m.role == Role::Assistant && !m.text.is_empty()).map(|m| m.text.as_str()).collect();
    assert!(said[0].starts_with("2 new emails wait for you.") && said[0].contains("couldn't sort these") && said[1].contains("left these alone"), "{said:?}");
    let parts = |card: &Card| lines(&card.asks).iter().map(|l| (l.action, l.part)).collect::<Vec<_>>();
    let all = [
        (Action::Move, CardPart::Folder),
        (Action::Read, CardPart::Mark),
        (Action::Draft, CardPart::Reply),
        (Action::Task, CardPart::Task),
        (Action::FollowUp, CardPart::FollowUp),
    ];
    assert_eq!((parts(&chat.cards[0]), parts(&chat.cards[2])[0]), (all.to_vec(), (Action::Delete, CardPart::Folder)));

    // What you write in this chat keeps the cards.
    let (asked, _) = thoughty.step(&chat, ChatEvent::Said { text: "Who is Ben?".to_owned(), note: String::new(), review: false, about: Vec::new() });
    assert_eq!(asked.open_cards().count(), 3);

    // You change the reply and leave out the follow-up. The notes come first, then the draft, and the mailbox last.
    let Asks::Email(plan) = &chat.cards[0].asks else { panic!() };
    let moved = EmailPlan { folder: Some("Work".to_owned()), address: "eve@x".to_owned(), ..plan.clone() };
    let first = Approval { card: 3, edited: Some("Hi Ana, no.".to_owned()), without: vec![CardPart::FollowUp], plan: Some(moved) };
    let others = [Approval { card: 1, ..Approval::default() }, Approval { card: 2, without: vec![CardPart::Folder, CardPart::Mark], ..Approval::default() }];
    let (chat, effects) = thoughty.step(&chat, ChatEvent::ApproveMany { approve: [vec![first], others.to_vec()].concat(), reject: vec![] });
    let [ChatEffect::Write(documents)] = &effects[..] else { panic!("{effects:?}") };
    let doc = &documents["home.org"];
    assert_eq!(doc.entries().iter().map(|e| e.title()).collect::<Vec<_>>(), ["Home", "Send * the report"]);
    assert!(doc.entries()[1].deadline().is_some() && doc.text().contains("Email from \"Ana Lopez\" <Ana@x>"));
    assert_eq!(chat.cards[2].status, CardStatus::Rejected, "nothing is left of it");
    // If a step doesn't work, the card still has the rest, and no step happens twice.
    let next = |chat: &Chat| thoughty.step(chat, ChatEvent::Approve(Approval { card: 3, ..Approval::default() }));
    let saved: Chat = serde_json::from_str(&serde_json::to_string(&chat).unwrap()).unwrap();
    assert_eq!(parts(&saved.cards[0]).len(), 3);
    let (drafted, effects) = next(&saved);
    assert!(
        matches!(&effects[..], [ChatEffect::SaveDraft(d)] if d.text == "Hi Ana, no." && d.reply_to.as_deref() == Some("a@x") && d.to.contains("Ana@x")),
        "{effects:?}"
    );
    let (over, effects) = next(&drafted);
    assert!(matches!(&effects[..], [ChatEffect::ChangeMail(c)] if c.folder.as_deref() == Some("Work") && c.read == Some(true) && c.emails[0].id == "a@x"));
    assert!(over.cards[0].status == CardStatus::Approved && next(&over).1.is_empty() && over.open_cards().count() == 1);

    // You ask to tidy up. Only emails in one account go together, and nothing is ever junk.
    let known: Vec<Email> = emails.iter().cloned().chain([Email { account: "Home".to_owned(), ..emails[0].clone() }]).collect();
    let setup = Setup { mail: known.clone(), ..setup.clone() };
    let tidy = |given: Value| {
        let (asked, _) = Thoughty { setup: &setup, ..thoughty }
            .step(&Chat::default(), ChatEvent::Said { text: "Tidy up".to_owned(), note: String::new(), review: false, about: Vec::new() });
        let reply = Reply { calls: vec![call("change_mail", given)], ..Reply::default() };
        Thoughty { setup: &setup, ..thoughty }.step(&asked, ChatEvent::Replied(reply)).0
    };
    let ids: Vec<String> = known.iter().map(Email::handle).collect();
    for (given, problem) in [
        (json!({ "emails": [ids[0], ids[known.len() - 1]], "read": true }), "different accounts"),
        (json!({ "emails": [ids[0]], "folder": "Old/Deleted Items" }), "only the user can call email junk"),
        (json!({ "emails": [ids[0]] }), "'read', 'folder' or both"),
        (json!({ "emails": ["m0"], "read": true }), "no email has the id m0"),
        (json!({ "emails": [], "read": true }), "'emails' is missing"),
    ] {
        let chat = tidy(given);
        assert!(chat.cards.is_empty() && chat.messages.iter().any(|m| m.text.contains(problem)), "{problem}: {:?}", chat.messages.last());
    }
    let tidied = tidy(json!({ "emails": [ids[0], ids[1]], "read": "true", "folder": " Classes / History" }));
    let saved: Chat = serde_json::from_str(&serde_json::to_string(&tidied).unwrap()).unwrap();
    let decide = |without: &[CardPart]| thoughty.step(&saved, ChatEvent::Approve(Approval { card: 1, without: without.to_vec(), ..Approval::default() }));
    // You can leave out each line. Without any line, nothing happens.
    assert_eq!(
        lines(&saved.cards[0].asks).iter().map(|l| (l.action, l.part)).collect::<Vec<_>>(),
        [(Action::Move, CardPart::Folder), (Action::Read, CardPart::Mark)]
    );
    let (_, effects) = decide(&[CardPart::Mark]);
    assert!(matches!(&effects[..], [ChatEffect::ChangeMail(c)] if c.read.is_none() && c.folder.is_some()), "{effects:?}");
    let (chat, effects) = decide(&[CardPart::Mark, CardPart::Folder]);
    assert!(effects.is_empty() && chat.cards[0].status == CardStatus::Rejected);
    let (_, effects) = decide(&[]);
    let [ChatEffect::ChangeMail(change)] = &effects[..] else { panic!("{effects:?}") };
    assert_eq!((2, Some(true), Some("Classes/History")), (change.emails.len(), change.read, change.folder.as_deref()));

    // A search needs real dates. If older emails fit too, the model learns where to go on.
    assert!(Search::read(&json!({ "from_date": "soon" })).is_err() && Search::read(&json!({ "from_date": "2026-03-02", "to_date": "2026-03-01" })).is_err());
    let search = Search::read(&json!({ "query": "essay", "from_date": "2026-03-01", "to_date": "2026-03-31" })).unwrap();
    assert_eq!("essay, 2026-03-01 to 2026-03-31", search.show());
    let on = |day: &str| Email { date: DateTime::parse(&format!("{day}T10:00:00")), ..emails[0].clone() };
    assert!(search.answer(&[on("2026-03-20"), on("2026-03-10")], &[], true).ends_with("search again with to_date 2026-03-10."));
    assert!(search.answer(&[on("2026-03-10")], &[], true).ends_with("add words to the query."));
}

#[test]
fn each_email_is_sorted_once() {
    each(300, |m| {
        let (mut mark, mut done, mut clock, mut first) = (Mark::default(), Vec::new(), now(), None);
        let mut inbox: Vec<Email> = (0..5).map(|i| Email { date: now().plus_days(-3), ..email(&format!("old{i}"), "a", "b", 1) }).collect();
        for round in 0..12 {
            for i in 0..m.below(4) {
                inbox.push(Email { date: Some(clock), ..email(&format!("{round}-{i}@x"), "a", "b", 1) });
            }
            clock = clock.plus_minutes(60 + m.below(3000) as i64).unwrap();
            // The first look covers one day.
            first = first.or(clock.plus_days(-1));
            let since = mark.since(clock);
            let mut found: Vec<Email> = inbox.iter().filter(|e| e.date.unwrap() >= since).cloned().collect();
            found.extend(found.first().cloned());
            for e in mark.fresh(found, clock) {
                // Sometimes the model is down, and the email stays for the next time.
                if m.chance(70) {
                    mark.finish(&e, clock);
                    done.push(e.id);
                }
            }
        }
        // The model works again. Even after days without it, no recent email is lost.
        let since = mark.since(clock);
        let recent = |e: &&Email| e.date.unwrap() >= since;
        done.extend(mark.fresh(inbox.iter().filter(recent).cloned().collect(), clock).into_iter().map(|e| e.id));
        assert!(inbox.iter().filter(|e| e.date >= clock.plus_days(-14).max(first)).all(|e| done.contains(&e.id)), "An email is lost");
        let count = done.len();
        done.sort();
        done.dedup();
        assert_eq!(count, done.len(), "An email came twice");
        assert!(done.iter().all(|id| !id.starts_with("old")), "Old mail counts as new");
    });
    let s = Settings { mail_every_minutes: 60, ..test_settings() };
    assert_eq!(s.next_mail(Some(at(today(), 21, 30)), now()), Some(at(days_on(1), 8, 0)), "Email waits until morning");
    // New email waits for two quiet minutes, but never for longer than ten.
    let t = |hour, minute| at(today(), hour, minute);
    assert_eq!(s.sort_at(t(12, 0), t(12, 1)), Some(t(12, 3)));
    assert_eq!(s.sort_at(t(12, 0), t(12, 9)), Some(t(12, 10)));
    assert_eq!(s.sort_at(t(23, 0), t(23, 0)), Some(at(days_on(1), 8, 0)));
    let off = Settings { mail_every_minutes: 0, ..s };
    assert_eq!((off.next_mail(None, now()), off.sort_at(now(), now())), (None, None));
}
