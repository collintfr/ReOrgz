//! Real tasks from start to end, with real Git repositories and a made-up model.

use std::collections::{BTreeMap, VecDeque};
use std::path::Path;
use std::process::Command;
use std::sync::{Arc, Mutex};
use std::time::Duration;

use axum::extract::State as Shared;
use axum::routing::post;
use axum::{Json, Router};
use rules::Notebook;
use rules::link::{Act, Phone, ServerState};
use rules::thoughty::{Approval, CardStatus, ChatKind, Phase, Role};
use serde_json::{Value, json};
use tempfile::TempDir;
use tokio::net::TcpListener;

use crate::check;
use crate::config::{Config, Git};
use crate::notes::{Notes, Saved};
use crate::phone_git::Phones;
use crate::runner::Runner;
use crate::setup::{self, Answers};
use crate::web;

mod mail;

const TOKEN: &str = "a-token-that-is-long-enough";
const NOTES: &str = "* Home\r\n** TODO Call Ana\n* Café\n";

fn git(dir: &Path, args: &[&str]) -> String {
    let mut command = Command::new("git");
    command.current_dir(dir).args(["-c", "user.name=Phone", "-c", "user.email=phone@localhost", "-c", "init.defaultBranch=main"]).args(args);
    let output = command.env("GIT_CONFIG_NOSYSTEM", "1").env("GIT_CONFIG_GLOBAL", "/dev/null").output().unwrap();
    assert!(output.status.success(), "git {args:?}: {}", String::from_utf8_lossy(&output.stderr));
    String::from_utf8(output.stdout).unwrap()
}

type Replies = Arc<Mutex<(VecDeque<Value>, Vec<Value>)>>;

async fn serve(routes: Router) -> String {
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let address = format!("http://{}", listener.local_addr().unwrap());
    tokio::spawn(async move { axum::serve(listener, routes).await.unwrap() });
    address
}

/// A server, a model, a Git repository and a phone with its own copy of the notes.
struct World {
    dir: TempDir,
    replies: Replies,
    config: String,
    address: String,
    runner: Arc<Runner>,
}

impl World {
    async fn new() -> World {
        World::with(|_| String::new()).await
    }

    /// `more` adds to the settings. It gets the folder where the settings may name files.
    async fn with(more: impl Fn(&Path) -> String) -> World {
        let dir = tempfile::tempdir().unwrap();
        git(dir.path(), &["init", "--quiet", "--bare", "remote.git"]);
        git(dir.path(), &["clone", "--quiet", "remote.git", "phone"]);
        // The phone's Git keeps every byte too.
        std::fs::write(dir.path().join("phone/.git/info/attributes"), "* -text\n").unwrap();
        let replies = Replies::default();
        let model = Router::new().route("/v1/chat/completions", post(reply)).with_state(replies.clone());
        let model = serve(model).await;
        let at = dir.path().display();
        std::fs::write(dir.path().join("token"), format!("{TOKEN}\n")).unwrap();
        let config = format!(
            "data = '{at}/data'\ntokenFile = '{at}/token'\ngit.url = '{at}/remote.git'\nthoughty = {{ url = '{model}/v1/', model = 'test', maxSteps = 4 }}\n{}",
            more(dir.path())
        );
        let (address, runner) = start(&config).await;
        let world = World { dir, replies, config, address, runner };
        world.phone_saves("home.org", NOTES.as_bytes());
        world
    }

    fn phone_saves(&self, name: &str, bytes: &[u8]) {
        let phone = self.dir.path().join("phone");
        if !git(&phone, &["ls-remote", "origin", "main"]).is_empty() {
            git(&phone, &["pull", "--quiet", "--ff-only", "origin", "main"]);
        }
        std::fs::write(phone.join(name), bytes).unwrap();
        git(&phone, &["add", "."]);
        git(&phone, &["commit", "--quiet", "-m", "From the phone"]);
        git(&phone, &["push", "--quiet", "origin", "HEAD:main"]);
    }

    /// What the Git repository holds now.
    fn remote(&self, name: &str) -> Vec<u8> {
        let args = ["show", &format!("main:{name}")];
        Command::new("git").current_dir(self.dir.path().join("remote.git")).args(args).output().unwrap().stdout
    }

    fn model_says(&self, reply: Value) {
        self.replies.lock().unwrap().0.push_back(reply);
    }

    fn model_calls(&self, calls: &[(&str, Value)]) {
        let calls = calls
            .iter()
            .enumerate()
            .map(|(i, (name, given))| json!({ "index": i, "id": format!("c{i}"), "function": { "name": name, "arguments": given.to_string() } }));
        self.model_says(json!({ "tool_calls": calls.collect::<Vec<_>>() }));
        self.model_says(json!({ "content": "Look at the cards." }));
    }

    async fn post(&self, act: Act) -> (u16, String) {
        let client = reqwest::Client::new().post(format!("{}/v1/act", self.address)).bearer_auth(TOKEN);
        let response = client.header("Content-Type", "application/json").body(serde_json::to_string(&act).unwrap()).send().await.unwrap();
        (response.status().as_u16(), response.text().await.unwrap())
    }

    /// Does something in the app, and waits until the model has answered.
    async fn act(&self, act: Act) -> Arc<ServerState> {
        let (status, text) = self.post(act).await;
        assert_eq!(200, status, "{text}");
        self.until("the model answers", |s| s.chat.phase != Phase::Thinking).await
    }

    async fn until(&self, what: &str, check: impl Fn(&ServerState) -> bool) -> Arc<ServerState> {
        for _ in 0..400 {
            let state = self.runner.state().await;
            if check(&state) {
                return state;
            }
            tokio::time::sleep(Duration::from_millis(25)).await;
        }
        panic!("waited too long until {what}: {:?}", self.runner.state().await);
    }

    async fn say(&self, text: &str) -> Arc<ServerState> {
        self.act(Act::Say { text: text.to_owned(), about: Vec::new() }).await
    }

    fn approve(cards: &[usize]) -> Act {
        Act::Approve { approve: cards.iter().map(|&card| Approval { card, ..Approval::default() }).collect(), reject: Vec::new() }
    }
}

async fn start(config: &str) -> (String, Arc<Runner>) {
    let config: Config = toml::from_str(config).unwrap();
    let runner = Runner::start(&config).await.unwrap();
    (serve(web::routes(runner.clone(), config.token().unwrap(), config.sign_ins(), Phones::new(&config))).await, runner)
}

async fn reply(Shared(replies): Shared<Replies>, Json(request): Json<Value>) -> String {
    let mut replies = replies.lock().unwrap();
    // A name for a chat comes at any time, so it must not take an answer that a test wants.
    if request["messages"][0]["content"].as_str().is_some_and(|s| s.starts_with("Name this chat")) {
        let name = json!({ "choices": [{ "delta": { "content": format!("\"About {}.\"", request["messages"][1]["content"].as_str().unwrap().split(['\n', ' ']).nth(2).unwrap()) } }] });
        return format!("data: {name}\n\ndata: [DONE]\n\n");
    }
    replies.1.push(request);
    let reply = replies.0.pop_front().unwrap_or_else(|| json!({ "content": "I have nothing to add." }));
    let line = json!({ "choices": [{ "delta": reply }] });
    format!("data: {line}\n\ndata: [DONE]\n\n")
}

/// Finds the id that the model gets for a note.
fn id_of(world: &World, title: &str) -> String {
    let requests = &world.replies.lock().unwrap().1;
    let text = requests.last().unwrap()["messages"].to_string();
    let line = text.split("\\n").find(|l| l.contains(title) && l.contains('[')).unwrap_or_else(|| panic!("no {title} in {text}"));
    line.split(['[', ']']).nth(1).unwrap().to_owned()
}

#[tokio::test]
async fn you_approve_a_change_and_it_reaches_git_at_once() {
    let world = World::new().await;
    world.model_calls(&[("create_entry", json!({ "notebook": "home.org", "title": "Buy paint", "state": "TODO" })), ("add_task_that_is_not_there", json!({}))]);
    let state = world.say("Remind me to buy paint").await;
    assert_eq!(NOTES.as_bytes(), world.remote("home.org"), "a suggestion must not change a note");
    let card = state.chat.open_cards().next().unwrap().id;

    // The phone adds a note in the meantime. Both changes stay.
    world.phone_saves("home.org", format!("{NOTES}* From the phone\n").as_bytes());
    let state = world.act(World::approve(&[card])).await;
    assert_eq!(format!("{NOTES}* From the phone\n* TODO Buy paint\n").as_bytes(), world.remote("home.org"));
    assert_eq!(git(&world.dir.path().join("remote.git"), &["rev-parse", "main"]).trim(), state.commit);
    assert_eq!("Thoughty: Update home.org", git(&world.dir.path().join("remote.git"), &["log", "-1", "--format=%an: %s", "main"]).trim());

    // A second press does nothing.
    let again = world.act(World::approve(&[card])).await;
    assert_eq!(state.commit, again.commit);

    // The server starts again and still knows the chat.
    let (_, runner) = start(&world.config).await;
    assert_eq!(again.chat, runner.state().await.chat);
}

#[tokio::test]
async fn a_suggestion_expires_if_you_changed_its_note() {
    let world = World::new().await;
    // The server shows notes that may fit the message, so the model already has the id.
    world.say("What about Call Ana?").await;
    let id = id_of(&world, "Call Ana");
    world.model_calls(&[("update_entry", json!({ "id": id, "title": "Call Ana today" })), ("create_entry", json!({ "notebook": "home.org", "title": "New" }))]);
    let state = world.say("Do it today").await;
    let cards: Vec<usize> = state.chat.open_cards().map(|c| c.id).collect();
    assert_eq!(2, cards.len());
    let mine = NOTES.replace("Call Ana", "Call Ana\nAsk about the car.");
    world.phone_saves("home.org", mine.as_bytes());
    let state = world.act(World::approve(&cards)).await;
    let status = |id: usize| state.chat.cards.iter().find(|c| c.id == id).unwrap().status;
    assert_eq!((CardStatus::Expired, CardStatus::Approved), (status(cards[0]), status(cards[1])));
    assert_eq!(format!("{mine}* New\n").as_bytes(), world.remote("home.org"));

    // Git has the older versions, also from before a new title and a move.
    let moved = "* Café\n* DONE Called Ana\nAsk about the car.\n* Home\n* New\n";
    world.phone_saves("home.org", moved.as_bytes());
    world.model_calls(&[
        ("note_history", json!({ "id": id })),
        ("note_history", json!({ "id": id, "before": "2020-01-01" })),
        ("note_history", json!({ "id": "zzz" })),
    ]);
    let state = world.say("What did it say before?").await;
    let heard: Vec<&str> = state.chat.messages.iter().rev().filter(|m| m.role == Role::Tool).take(3).map(|m| m.text.as_str()).collect();
    assert!(heard[0].starts_with("Error: no entry") && heard[1].starts_with("There is no version"), "{heard:?}");
    let places: Vec<_> = ["* DONE Called Ana\nAsk about the car.", "* TODO Call Ana\nAsk about the car.", "* TODO Call Ana\n(This is the first"]
        .iter()
        .map(|p| heard[2].find(p))
        .collect();
    assert!(places.iter().all(Option::is_some) && places.is_sorted(), "{}", heard[2]);
}

#[tokio::test]
async fn a_setup_works_as_saved_and_a_check_finds_what_is_wrong() {
    let world = World::new().await;
    let old: Config = toml::from_str(&world.config).unwrap();
    let folder = world.dir.path().join("settings");
    std::fs::create_dir(&folder).unwrap();
    let answers = |git: Git| Answers {
        listen: "100.64.0.1:8630".parse().unwrap(),
        data: world.dir.path().join("new"),
        git,
        model_url: old.thoughty().unwrap().url,
        model: "test".to_owned(),
        model_key: "secret-key".to_owned(),
        context_tokens: 65_536,
        mail: toml::from_str("[School]\nkind = 'thunderbird'\naddress = 'me@school.example'").unwrap(),
    };
    let file = setup::save(answers(old.git.clone()), &folder).unwrap();
    let text = std::fs::read_to_string(&file).unwrap();
    let config = Config::read(&file).unwrap();
    let token = config.token().unwrap();
    assert_eq!(vec!["School".to_owned()], config.mail().names());
    assert!(!text.contains("secret-key") && !text.contains(&token), "secrets belong in their own files");
    assert_eq!(64, token.len());
    for secret in ["settings.toml", "token", "model-key"] {
        let mode = std::os::unix::fs::PermissionsExt::mode(&std::fs::metadata(folder.join(secret)).unwrap().permissions());
        assert_eq!(0o600, mode & 0o777, "{secret}");
    }
    assert!(setup::save(answers(old.git.clone()), &folder).is_err(), "a second setup must not replace the first");

    world.model_says(json!({ "tool_calls": [{ "index": 0, "id": "c", "function": { "name": "agenda", "arguments": "{}" } }] }));
    assert!(check::model(&config.model().unwrap()).await.unwrap());
    assert!(!check::model(&config.model().unwrap()).await.unwrap(), "this answer uses no tool");
    let before = git(&world.dir.path().join("remote.git"), &["rev-parse", "main"]);
    assert_eq!(1, check::git(&config.git, &config.data).await.unwrap());
    assert_eq!(before, git(&world.dir.path().join("remote.git"), &["rev-parse", "main"]), "a check must not push");
    let wrong = Git { branch: "other".to_owned(), ..config.git.clone() };
    assert!(format!("{:#}", check::git(&wrong, &config.data).await.unwrap_err()).contains("no branch named"));

    let shown = check::pair(&config, None).unwrap();
    assert!(shown.contains("http://100.64.0.1:8630") && shown.lines().any(|l| l.trim() == format!("reorgz:http://100.64.0.1:8630#{token}")));
    assert!(check::pair(&old, None).unwrap_err().to_string().contains("--address"), "a phone can't reach 127.0.0.1");
    let phone = |listen: &str, tailscale: Option<&str>| check::address(listen.parse().unwrap(), || tailscale.map(|ip| ip.parse().unwrap()));
    assert_eq!(Some("http://100.64.0.7:8630"), phone("0.0.0.0:8630", Some("100.64.0.7")).as_deref());
    assert_eq!(Some("http://192.168.1.5:8630"), phone("192.168.1.5:8630", Some("100.64.0.7")).as_deref());
    assert_eq!((None, None), (phone("0.0.0.0:8630", None), phone("127.0.0.1:8630", Some("100.64.0.7"))));
}

#[tokio::test]
async fn a_push_that_comes_too_late_changes_nothing() {
    let world = World::new().await;
    let config: Config = toml::from_str(&world.config).unwrap();
    let mut notes = Notes::open(config.git, world.dir.path().join("copy")).await.unwrap();
    notes.pull().await.unwrap();
    let change = |books: Vec<Notebook>| BTreeMap::from([("home.org".to_owned(), books[0].doc.remove(0))]);
    let late = change(notes.books().await.unwrap());
    world.phone_saves("home.org", format!("{NOTES}* New\n").as_bytes());
    assert_eq!(Saved::Behind, notes.save(&late).await.unwrap());
    assert_eq!(format!("{NOTES}* New\n").as_bytes(), world.remote("home.org"));
    // The copy already has the phone's note, so the next try keeps it.
    let next = change(notes.books().await.unwrap());
    assert_eq!(Saved::Done, notes.save(&next).await.unwrap());
    assert_eq!("* Café\n* New\n".as_bytes(), world.remote("home.org"));
}

#[tokio::test]
async fn a_card_stays_open_until_git_works_again() {
    let world = World::new().await;
    world.model_calls(&[("create_entry", json!({ "notebook": "home.org", "title": "Buy paint" }))]);
    let card = world.say("Buy paint").await.chat.open_cards().next().unwrap().id;
    let remote = world.dir.path().join("remote.git");

    // The repository refuses the push, and then it is gone.
    let hook = remote.join("hooks/pre-receive");
    std::fs::write(&hook, "#!/bin/sh\nexit 1\n").unwrap();
    std::fs::set_permissions(&hook, std::os::unix::fs::PermissionsExt::from_mode(0o755)).unwrap();
    for is_gone in [false, true] {
        if is_gone {
            std::fs::rename(&remote, world.dir.path().join("away")).unwrap();
        }
        let (status, text) = world.post(World::approve(&[card])).await;
        assert!(status == 502 && text.contains("nothing changed"), "{status} {text}");
        assert_eq!(1, world.runner.state().await.chat.open_cards().count());
        let copy = world.dir.path().join("data/notes");
        assert_eq!(("", NOTES), (git(&copy, &["status", "--porcelain"]).as_str(), std::fs::read_to_string(copy.join("home.org")).unwrap().as_str()));
    }
    std::fs::rename(world.dir.path().join("away"), &remote).unwrap();
    std::fs::remove_file(hook).unwrap();
    let state = world.act(World::approve(&[card])).await;
    assert_eq!((0, ""), (state.chat.open_cards().count(), state.problem.as_str()));
    assert_eq!(format!("{NOTES}* Buy paint\n").as_bytes(), world.remote("home.org"));
}

#[tokio::test]
async fn the_server_keeps_every_byte_and_touches_only_notebooks() {
    let world = World::new().await;
    // Rules in a repository can tell Git to change line ends or to ignore a file.
    world.phone_saves(".gitattributes", b"* text eol=crlf\n");
    world.phone_saves(".gitignore", b"*_archive\n");
    let old = b"* Caf\xe9\r\n* Two\n";
    world.phone_saves("old.org", old);
    std::os::unix::fs::symlink(world.dir.path().join("token"), world.dir.path().join("phone/secret.org")).unwrap();
    world.phone_saves("notes.txt", b"plain");
    world.say("What about Call Ana?").await;
    world.model_calls(&[
        ("create_entry", json!({ "notebook": "old.org", "title": "Thr\u{e9}e" })),
        ("archive_entry", json!({ "ids": [id_of(&world, "Call Ana")] })),
        ("create_entry", json!({ "notebook": "../out.org", "title": "Out" })),
    ]);
    let state = world.say("Add these").await;
    assert!(!world.replies.lock().unwrap().1[0].to_string().contains("secret.org"));
    let cards: Vec<usize> = state.chat.open_cards().map(|c| c.id).collect();
    for card in cards {
        world.post(World::approve(&[card])).await;
    }
    assert_eq!([&old[..], b"* Thr\xe9e\n"].concat(), world.remote("old.org"));
    let archive = String::from_utf8(world.remote("home.org_archive")).unwrap();
    assert!(archive.contains("* TODO Call Ana\n"), "{archive:?}");
    assert_eq!((b"plain", "* Home\r\n* Café\n".as_bytes()), (world.remote("notes.txt")[..].try_into().unwrap(), &world.remote("home.org")[..]));
    assert!(!world.dir.path().join("data/out.org").exists());
}

#[tokio::test]
async fn only_the_token_opens_the_server_and_the_app_sees_each_change() {
    let world = World::new().await;
    let client = reqwest::Client::new();
    for (path, token) in [("state", "wrong"), ("live", ""), ("act", &TOKEN[1..]), ("nothing", "wrong")] {
        let response = client.get(format!("{}/v1/{path}", world.address)).bearer_auth(token).send().await.unwrap();
        assert_eq!(401, response.status().as_u16(), "{path}");
    }
    // The phone and the desktop both listen, and both hear everything.
    let listen = || async { client.get(format!("{}/v1/live", world.address)).bearer_auth(TOKEN).send().await.unwrap() };
    let both = [listen().await, listen().await];
    world.model_says(json!({ "content": "Hello there" }));
    world.say("Hi").await;
    for mut live in both {
        let mut seen = String::new();
        while !(seen.contains("event: typing\ndata: \"Hello there\"") && seen.contains("\"phase\":\"READY\"") && seen.contains("\"text\":\"Hello there\"")) {
            let piece = tokio::time::timeout(Duration::from_secs(5), live.chunk()).await.expect("the app waits for news").unwrap().unwrap();
            seen += &String::from_utf8_lossy(&piece);
        }
    }
    // The desktop reads what the phone set up.
    let phone = Phone { codes: vec!["Kitchen".to_owned()], ..Phone::default() };
    let at = format!("{}/v1/phone", world.address);
    client.put(&at).bearer_auth(TOKEN).header("Content-Type", "application/json").body(serde_json::to_string(&phone).unwrap()).send().await.unwrap();
    assert_eq!(phone, serde_json::from_str(&client.get(&at).bearer_auth(TOKEN).send().await.unwrap().text().await.unwrap()).unwrap());
    // The app can't speak for the model.
    let bad = client.post(format!("{}/v1/act", world.address)).bearer_auth(TOKEN).header("Content-Type", "application/json");
    assert_eq!(422, bad.body(r#"{"do":"replied","text":"x"}"#).send().await.unwrap().status().as_u16());
}

#[tokio::test]
async fn a_task_runs_at_its_time_in_its_own_chat() {
    let mut world = World::new().await;
    let first = world.say("Hi").await.chat.id.clone();
    // Thoughty gives the chat a name, and you can change it.
    world.until("the chat has a name", |s| s.chats[0].title == "About Hi").await;
    world.act(Act::RenameChat { id: first, name: " My day ".to_owned() }).await;
    let task = json!({ "id": "t1", "name": "Plan my day", "prompt": "What is late?", "at": "2026-01-01 07:00", "made": "2025-12-31T00:00" });
    let plans = json!({ "tasks": [task], "coming": [{ "text": "Drink water", "at": "2026-01-01T09:00" }] });
    std::fs::write(world.dir.path().join("data/plans.json"), plans.to_string()).unwrap();
    (world.address, world.runner) = start(&world.config).await;
    world.model_calls(&[("create_entry", json!({ "notebook": "home.org", "title": "Rest" }))]);
    tokio::spawn(world.runner.clone().keep_time());
    let state = world.until("the task has run", |s| s.chats.iter().any(|c| c.kind == ChatKind::Task)).await;
    let find = |kind: ChatKind| state.chats.iter().find(|c| c.kind == kind).unwrap();
    let task = find(ChatKind::Task);
    assert_eq!(("Plan my day", 1, "Look at the cards."), (task.title.split(',').next().unwrap(), task.waiting, task.words.as_str()));
    assert_eq!("Drink water", find(ChatKind::Scheduled).title);
    assert!(state.coming.is_empty() && state.tasks[0].last.is_some() && state.running == 0);
    assert_eq!("My day", state.chat.title(), "your own chat stays open");

    world.model_says(json!({ "content": "Nothing is late." }));
    assert_eq!(1, {
        let (_, text) = world.post(Act::RunTask { id: "t1".to_owned() }).await;
        serde_json::from_str::<ServerState>(&text).unwrap().running
    });
    world.until("the second run ends", |s| s.running == 0 && s.chats.iter().filter(|c| c.kind == ChatKind::Task).count() == 2).await;

    // You open its chat and approve. Your first chat waits in the list.
    let state = world.act(Act::OpenChat { id: task.id.clone() }).await;
    let card = state.chat.open_cards().next().unwrap().id;
    world.act(World::approve(&[card])).await;
    assert_eq!(format!("{NOTES}* Rest\n").as_bytes(), world.remote("home.org"));
    assert!(state.chats.iter().any(|c| c.title == "My day"));
    assert!(world.post(Act::OpenChat { id: "../plans".to_owned() }).await.1.contains("gone"));
}

#[tokio::test]
async fn thoughty_gets_the_latest_events_and_leaves_them_alone() {
    let world = World::new().await;
    let event = "BEGIN:VCALENDAR\r\nBEGIN:VEVENT\r\nUID:a\r\nSUMMARY:Algebra\r\nDTSTART;VALUE=DATE:TODAY\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n";
    let today = chrono::Local::now().date_naive().format("%Y%m%d").to_string();
    let calendar = serve(Router::new().route("/school.ics", axum::routing::get(event.replace("TODAY", &today)))).await;
    let book = |link: &str| rules::calendar::new_notebook("School", link).text().into_bytes();
    world.phone_saves("school.org", &book(&format!("{calendar}/school.ics")));
    world.phone_saves("gone.org", &book(&format!("{calendar}/secret-key")));
    world.model_calls(&[("sync_calendars", json!({}))]);
    let state = world.say("Any classes today?").await;
    let answer = &state.chat.messages.iter().find(|m| m.call_id.is_some()).unwrap().text;
    assert!(answer.contains("new events: school.org") && answer.contains("gone.org still shows the old events") && !answer.contains("secret-key"), "{answer}");
    assert!(String::from_utf8(world.remote("school.org")).unwrap().contains("* Algebra\n"));

    world.model_calls(&[("create_entry", json!({ "notebook": "school.org", "title": "Homework" }))]);
    let state = world.say("Add homework to school").await;
    assert!(state.chat.cards.is_empty(), "Thoughty can't change a calendar");
}

#[tokio::test]
async fn pairing_lets_a_phone_sync_without_a_rebuild() {
    let world =
        World::with(|dir| format!("phoneGit = {{ address = 'git@HOST:notes.git', keys = '{0}/keys', accepted = '{0}/accepted' }}\n", dir.display())).await;
    let ask = async |key: &str, token: &str| {
        let request = reqwest::Client::new().post(format!("{}/v1/git", world.address)).bearer_auth(token);
        let reply = request.header("Content-Type", "application/json").body(json!({ "key": key }).to_string()).send().await.unwrap();
        (reply.status().as_u16(), serde_json::from_str::<Value>(&reply.text().await.unwrap()).unwrap())
    };
    assert_eq!(401, ask("ssh-ed25519 AAAA", "a guess").await.0);
    assert_eq!(400, ask("command=\"id\" ssh-ed25519 AAAA", TOKEN).await.0);
    // On a real machine, a service with more rights does this.
    let (keys, accepted) = (world.dir.path().join("keys"), world.dir.path().join("accepted"));
    let copy = keys.clone();
    tokio::spawn(async move {
        loop {
            if let Ok(text) = std::fs::read_to_string(&copy) {
                std::fs::write(&accepted, text.lines().map(|l| format!("restrict {l}\n")).collect::<String>()).unwrap();
            }
            tokio::time::sleep(Duration::from_millis(20)).await;
        }
    });
    let good = (200, json!({ "address": "git@127.0.0.1:notes.git", "branch": "main", "ready": true }));
    assert_eq!(good, ask("ssh-ed25519 AAAA phone", TOKEN).await);
    assert_eq!(good, ask("ecdsa-sha2-nistp256 BBBB tablet", TOKEN).await);
    assert_eq!(good, ask("ssh-ed25519 AAAA phone", TOKEN).await);
    assert_eq!("ssh-ed25519 AAAA\necdsa-sha2-nistp256 BBBB\n", std::fs::read_to_string(keys).unwrap());
}

#[tokio::test]
async fn the_app_reaches_the_server_while_git_is_slow() {
    // This Git server takes the connection and then says nothing.
    let silent = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let dir = tempfile::tempdir().unwrap();
    std::fs::write(dir.path().join("token"), TOKEN).unwrap();
    let (at, port) = (dir.path().display(), silent.local_addr().unwrap().port());
    let config = format!("data = '{at}/data'\ntokenFile = '{at}/token'\ngit.url = 'git://127.0.0.1:{port}/notes.git'\nthoughty.model = 'test'\n");
    let (address, runner) = start(&config).await;
    let waits = tokio::spawn(async move { runner.act(Act::Say { text: "Hi".to_owned(), about: Vec::new() }).await });
    _ = silent.accept().await.unwrap();
    let ask = reqwest::Client::new().get(format!("{address}/v1/state")).bearer_auth(TOKEN).timeout(Duration::from_secs(5));
    assert_eq!(200, ask.send().await.unwrap().status());
    let live = reqwest::Client::new().get(format!("{address}/v1/live")).bearer_auth(TOKEN);
    let mut live = tokio::time::timeout(Duration::from_secs(5), live.send()).await.unwrap().unwrap();
    assert!(live.chunk().await.unwrap().unwrap().starts_with(b"event: state"));
    waits.abort();
}
