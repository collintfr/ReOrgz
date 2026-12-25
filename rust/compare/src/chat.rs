//! Answers the cases about Thoughty with the Rust copy. `kotlin/Chat.kt` does the same with `:core`.

use orgzly::{DateTime, Document};
use rules::thoughty::prose::{self, Block};
use rules::thoughty::wire::{self, Collector};
use rules::thoughty::{
    self, Asks, Card, Change, Chat, ChatEffect, ChatEvent, Effect, Message, Preview, Reminding, Reply, Role, ScheduledTask, Settings, Setup, Thoughty,
    ToolCall, Values, when,
};
use rules::{EntryRef, Notebook, NotifyRule, ReminderSettings};

use crate::answer::{ITEM, PART, list, listed, moment, name, or_null, read, show};
use crate::rules::{STYLES, notebooks};

const SMALL: &str = "\u{3}";

fn reminding(r: Option<&Reminding>) -> String {
    show(r.map(|r| {
        let facts = [
            name(r.style),
            or_null(r.at),
            or_null(r.due),
            listed(&r.leads),
            or_null(r.repeat.as_ref()),
            or_null(r.until),
            listed(&r.days),
            r.stop.text(),
            r.sound.clone(),
            r.snooze.to_string(),
        ];
        facts.join(" ")
    }))
}

fn place(r: Option<&EntryRef>) -> String {
    show(r.map(|r| format!("{} {} {}", r.notebook, r.path.join(PART), r.copy)))
}

fn task(t: &ScheduledTask) -> String {
    [t.id.clone(), t.prompt.clone(), t.line(), t.made.to_string(), or_null(t.last), or_null(t.next()), or_null(t.stamp())].join(SMALL)
}

fn change(c: &Change) -> String {
    let (target, parent) = (place(c.target.as_ref()), place(c.parent.as_ref()));
    [name(c.kind), c.notebook.clone(), target, parent, c.before.clone(), c.after.clone(), c.is_timer.to_string()].join(SMALL)
}

fn call(c: &ToolCall) -> String {
    format!("{} {} {}", c.id, c.name, c.arguments)
}

fn message(m: &Message) -> String {
    let calls: Vec<String> = m.calls.iter().map(call).collect();
    [name(m.role), format!("{} {}", m.hidden, m.starts), show(m.call_id.as_ref()), m.text.clone(), m.reasoning.clone(), calls.join(", ")].join(SMALL)
}

fn card(c: &Card) -> String {
    let head = format!("{} {} {} {} {}", c.id, c.call_id, name(c.status), c.request, c.created);
    let mut parts = [show(None::<&str>), show(None::<&str>), show(None::<&str>), String::new()];
    match &c.asks {
        Asks::Change(c) => parts[0] = show(Some(change(c))),
        Asks::Task(t) => parts[1] = show(Some(format!("{} {} {}", task(&t.task), t.removes, t.replaces))),
        Asks::Question { text, choices } => {
            parts[2] = show(Some(text));
            parts[3] = choices.join(PART);
        }
    }
    [vec![head, c.answer.clone()], parts.to_vec()].concat().join(SMALL)
}

fn values<T>(v: &Values<T>, show: impl Fn(&T) -> String) -> String {
    format!("{} {}", show(&v.old), show(&v.new))
}

fn preview(p: &Preview) -> String {
    let tags = p.tags.iter().map(|t| format!("{} {}", t.0, name(t.1)));
    let properties = p.properties.iter().map(|q| format!("{} {}", q.0, values(&q.1, |v| or_null(v.as_ref()))));
    let text = p.text.iter().map(|l| format!("{} {}", name(l.side), l.text));
    let facts = [
        values(&p.title, String::clone),
        values(&p.state, |v| or_null(v.as_ref())),
        values(&p.priority, |v| or_null(*v)),
        values(&p.start, |v| or_null(v.as_ref())),
        values(&p.due, |v| or_null(v.as_ref())),
        values(&p.last_date, |v| or_null(*v)),
        listed(tags),
        listed(properties),
        listed(text),
        format!("{} {} {}", p.inside, p.changes_text(), p.is_empty()),
    ];
    facts.join(SMALL)
}

pub fn prose(out: &mut Vec<String>, text: &str) {
    let block = |b: Block| match b {
        Block::Heading(text) => format!("heading {text}"),
        Block::Paragraph(text) => format!("paragraph {text}"),
        Block::Item { mark, depth, text } => format!("item {mark} {depth} {text}"),
        Block::Code(text) => format!("code {text}"),
    };
    out.push(format!("prose: {}", listed(prose::blocks(text).into_iter().map(block))));
}

pub fn whenever(out: &mut Vec<String>, text: &str, now: DateTime) {
    out.push(format!("when: {} {}", or_null(when::parse(text, None)), or_null(when::parse(text, Some(now)))));
}

fn reply(r: &Reply) -> String {
    [r.text.clone(), r.reasoning.clone(), r.tokens.to_string(), listed(r.calls.iter().map(call))].join(SMALL)
}

pub fn wire(out: &mut Vec<String>, a: &[String]) {
    let mut c = Collector::default();
    for line in &a[1..] {
        let added = c.line(line);
        out.push(format!("line: {added} {}", or_null(c.error.as_ref())));
    }
    out.push(format!("reply: {}", reply(&c.reply(3))));
    out.push(format!("visible: {}", wire::visible(&a[0])));
    out.push(format!("calls: {}", reply(&wire::read_text_calls(&a[0], 7))));
    let messages = [
        Message::new(Role::User, &*a[0]),
        Message { calls: c.reply(3).calls, ..Message::new(Role::Assistant, "b") },
        Message { call_id: Some("c1".to_owned()), ..Message::new(Role::Tool, &*a[0]) },
    ];
    for flags in 0..8 {
        out.push(format!("request: {}", wire::request("m", "s", &messages, flags & 1 != 0, flags & 2 != 0, flags & 4 != 0)));
    }
}

fn event(e: &[&str], open: &[usize]) -> ChatEvent {
    let card = |text: &str| {
        let i: usize = text.parse().unwrap();
        if open.is_empty() { i } else { open[i % open.len()] }
    };
    let text = |i: usize| e[i].to_owned();
    match e[0] {
        "said" => ChatEvent::Said { text: text(2), note: text(3), review: e[4] == "true" },
        "again" => ChatEvent::SayAgain(text(2)),
        "replied" => {
            let call = |(i, c): (usize, &&str)| {
                let (name, arguments) = c.split_once(PART).unwrap();
                ToolCall { id: format!("c{i}-{}", e[1]), name: name.to_owned(), arguments: arguments.to_owned() }
            };
            ChatEvent::Replied(Reply { text: text(2), calls: e[5..].iter().enumerate().map(call).collect(), reasoning: text(3), tokens: e[4].parse().unwrap() })
        }
        "failed" => ChatEvent::Failed(text(2)),
        "no tools" => ChatEvent::NoToolSupport,
        "approve" => ChatEvent::Approve { card: card(e[2]), edited: read(e[3]).map(str::to_owned) },
        "many" => {
            let (approve, rest) = open.split_at(open.len().min(e[2].parse().unwrap()));
            ChatEvent::ApproveMany { approve: approve.iter().map(|c| (*c, None)).collect(), reject: rest.iter().copied().take(1).collect() }
        }
        "reject" => ChatEvent::Reject { card: card(e[2]), reason: text(3) },
        "answer" => ChatEvent::Answer { card: card(e[2]), text: text(3) },
        "stop" => ChatEvent::Stop,
        "retry" => ChatEvent::Retry,
        _ => ChatEvent::Clear,
    }
}

fn settings(s: &[&str]) -> Settings {
    let number = |i: usize| s[i].parse::<u32>().unwrap();
    Settings {
        instructions: s[0].to_owned(),
        hidden_notebooks: list(s[1]),
        quiet_from_hour: number(2),
        quiet_to_hour: number(3),
        reminders_per_day: number(4) as usize,
        max_steps: number(5),
        context_tokens: number(6) as i32,
        turn_tokens: number(7) as i32,
        review_every_days: number(8),
        review_hour: number(9),
        ..Settings::default()
    }
}

fn setup(i: usize) -> Setup {
    let style = |i: usize| STYLES[i % STYLES.len()];
    let rule = |tag: &str, notebook: &str, style| NotifyRule { tag: tag.to_owned(), notebook: notebook.to_owned(), style, lead_minutes: vec![0] };
    let rules = vec![rule("work", "", style(i + 1)), rule("", "home.org", style(i + 3))];
    let words = |w: [&str; 2]| w.map(str::to_owned).to_vec();
    Setup {
        codes: words(["Kitchen", "cup"]),
        items: words(["Pills", "apple"]),
        reminders: ReminderSettings { style: style(i), rules, ..ReminderSettings::default() },
        tasks: Vec::new(),
    }
}

/// Prints an effect, and does what the app would do with it.
fn effect(out: &mut Vec<String>, effect: ChatEffect, books: &mut Vec<Notebook>, setup: &mut Setup) {
    match effect {
        ChatEffect::CallModel { system, messages, native_tools } => {
            out.push(format!("call: {}", [system, messages.len().to_string(), native_tools.to_string()].join(SMALL)));
        }
        ChatEffect::Write(done) => {
            let texts: Vec<String> = done.documents.iter().map(|(name, doc)| format!("{name} {}", doc.text())).collect();
            let s = &done.shift;
            out.push(format!("write: {} {} {}..{} {} {} {}", texts.join(SMALL), s.source, s.from.start, s.from.end, or_null(s.to.as_ref()), s.at, done.added));
            for (name, doc) in done.documents {
                match books.iter().position(|n| n.name == name) {
                    Some(_) => books.iter_mut().filter(|n| n.name == name).for_each(|n| n.doc = doc.clone()),
                    None => books.push(Notebook { name, doc }),
                }
            }
        }
        ChatEffect::Remind(r) => {
            let chat = thoughty::reminder_chat(&r);
            out.push(format!("remind: {} {} {} {}", r.text, r.at, chat.id, chat.title()));
        }
        ChatEffect::Schedule(change) => {
            setup.tasks = thoughty::with(std::mem::take(&mut setup.tasks), change);
            out.push(format!("tasks: {}", setup.tasks.iter().map(task).collect::<Vec<_>>().join(ITEM)));
        }
    }
}

fn state(out: &mut Vec<String>, chat: &Chat, seen: usize) {
    out.push(format!("messages: {}", chat.messages.iter().skip(seen).map(message).collect::<Vec<_>>().join(ITEM)));
    let reminders = listed(chat.reminders.iter().map(|r| format!("{} {}", r.text, r.at)));
    let facts = [
        name(chat.phase).to_uppercase(),
        chat.error.clone(),
        chat.steps.to_string(),
        chat.next_id.to_string(),
        chat.native_tools.to_string(),
        chat.request.to_string(),
        chat.id.clone(),
        or_null(chat.last),
        chat.from.to_string(),
        (chat.per_token.to_bits() as i64).to_string(),
        chat.messages.len().to_string(),
        chat.title().to_owned(),
        reminders,
    ];
    out.push(format!("chat: {}", facts.join(" ")));
    out.push(format!("cards: {}", chat.cards.iter().map(card).collect::<Vec<_>>().join(ITEM)));
    out.push(format!("ids: {}", listed(chat.ids.iter().map(|k| format!("{} {} {} {}", k.id, place(Some(&k.entry_ref)), k.head, k.rest)))));
}

pub fn chat(out: &mut Vec<String>, a: &[String]) {
    let mut now = moment(&a[0]);
    let s: Vec<&str> = a[1].split(ITEM).collect();
    let settings = settings(&s);
    let mut setup = setup(s[10].parse().unwrap());
    let (texts, events) = a[3..].split_at(a[2].parse().unwrap());
    let mut books = notebooks(texts);
    let mut chat = Chat::default();
    for text in events {
        let e: Vec<&str> = text.split(ITEM).collect();
        now = now.plus_seconds(e[1].parse().unwrap()).unwrap();
        if e[0] == "notes" {
            let i = e[2].parse::<usize>().unwrap() % books.len();
            books[i].doc = Document::parse(e[3]);
            continue;
        }
        if e[0] == "old" {
            // A chat from an app version that didn't mark its turns.
            chat.messages.iter_mut().for_each(|m| m.starts = false);
            continue;
        }
        for card in chat.open_cards() {
            let Asks::Change(c) = &card.asks else { continue };
            let shown =
                Effect::of(c, &books, &setup.reminders, now).map(|e| format!("{} {} {}", reminding(e.old.as_ref()), reminding(e.new.as_ref()), e.is_alarm()));
            out.push(format!("effect: {}", or_null(shown)));
            out.push(format!("preview: {}", or_null(Preview::of(c).as_ref().map(preview))));
        }
        let open: Vec<usize> = chat.open_cards().map(|c| c.id).collect();
        let thoughty = Thoughty { notebooks: &books, settings: &settings, now, setup: &setup };
        let seen = chat.messages.len();
        let (next, effects) = thoughty.step(&chat, if e[0] == "review" { thoughty.review() } else { event(&e, &open) });
        chat = next;
        for e in effects {
            effect(out, e, &mut books, &mut setup);
        }
        state(out, &chat, seen);
    }
    for t in thoughty::turns(&chat) {
        let steps = listed(t.steps.iter().map(|s| format!("{} {}", name(s.look), s.what)));
        let cards = format!("{} {}", listed(t.cards.iter().map(|c| c.id)), t.key);
        let said = or_null(t.said.as_ref().map(|m| &m.text));
        out.push(format!("turn: {}", [said, listed(t.replies.iter().map(|m| &m.text)), steps, cards, t.reasoning()].join(SMALL)));
    }
    out.push(format!("last words: {}", thoughty::last_words(&chat)));
    out.push(format!("next review: {} {}", or_null(settings.next_review(None, now)), or_null(settings.next_review(chat.last, now))));
    let review = thoughty::review_chat(&chat, now);
    out.push(format!("review chat: {} {} {} {}", review.id, name(review.kind).to_uppercase(), review.native_tools, review.reminders.len()));
    if let Some(t) = setup.tasks.first() {
        let run = thoughty::task_chat(t, &chat, now);
        out.push(format!("task chat: {} {} {} {}", run.id, name(run.kind).to_uppercase(), run.name, run.title()));
        if let ChatEvent::Said { text, note, review } = t.run() {
            out.push(format!("task run: {text} {note} {review}"));
        }
        let some_days = ScheduledTask { days: [0, 4].into(), ..t.clone() };
        let next = |t: ScheduledTask| or_null(t.next());
        out.push(format!("turned: {} {} {}", next(t.clone().turn(false, now)), next(t.clone().turn(true, now)), next(some_days)));
    }
    for topic in thoughty::TOPICS {
        out.push(format!("help: {}", or_null(thoughty::help(topic, &setup))));
    }
}
