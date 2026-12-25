//! Carries out what the rules decide: calls the model, commits approved changes and runs scheduled tasks.

use std::collections::BTreeMap;
use std::path::PathBuf;
use std::pin::Pin;
use std::sync::{Arc, Mutex as Shared, MutexGuard, PoisonError};
use std::time::Duration;

use anyhow::{Context, Result, anyhow};
use futures_util::future::join_all;
use orgzly::{DateTime, Document};
use rules::Notebook;
use rules::calendar::refresh;
use rules::link::{Act, Phone, Plans, ServerState};
use rules::thoughty::{
    Chat, ChatEffect, ChatEvent, Message, Phase, ScheduledTask, SentReminder, Settings, Thoughty, reminder_chat, review_chat, task_chat, with,
};
use tokio::sync::{Mutex, broadcast};
use tokio::task::AbortHandle;

use crate::calendars;
use crate::config::Config;
use crate::files::{self, Chats};
use crate::model::{Answer, Call, Model};
use crate::notes::{Notes, Saved};

const PUSH_TRIES: usize = 4;
/// How often the server looks for work that is due.
const TICK: Duration = Duration::from_secs(15);

/// What the app gets while it is open.
#[derive(Clone, Debug)]
pub enum News {
    State(Arc<ServerState>),
    Typing(String),
}

pub struct Runner {
    settings: Settings,
    model: Model,
    data: PathBuf,
    inner: Mutex<Inner>,
    typing: Shared<String>,
    news: broadcast::Sender<News>,
}

struct Inner {
    chat: Chat,
    chats: Chats,
    plans: Plans,
    notes: Notes,
    request: Option<AbortHandle>,
    commit: String,
    problem: String,
    /// How many tasks and reviews run right now.
    running: usize,
}

fn now() -> DateTime {
    let text = chrono::Local::now().format("%Y-%m-%dT%H:%M:%S%.6f").to_string();
    DateTime::parse(&text).expect("the clock shows a valid time")
}

type Later<T> = Pin<Box<dyn Future<Output = T> + Send>>;

impl Runner {
    pub async fn start(config: &Config) -> Result<Arc<Runner>> {
        let settings = config.thoughty()?;
        let model = config.model()?;
        let data = config.data.clone();
        std::fs::create_dir_all(&data).with_context(|| format!("can't make {}", data.display()))?;
        let mut chat: Chat = files::read(&data.join("chat.json"))?.unwrap_or_default();
        // The server stopped during a request, so let the user try again.
        if chat.phase == Phase::Thinking {
            chat.phase = Phase::Failed;
        }
        let inner = Inner {
            chat,
            chats: Chats::open(data.join("chats"))?,
            plans: files::read(&data.join("plans.json"))?.unwrap_or_default(),
            notes: Notes::open(config.git.clone(), data.join("notes")).await?,
            request: None,
            commit: String::new(),
            problem: String::new(),
            running: 0,
        };
        let runner = Runner { settings, model, data, inner: Mutex::new(inner), typing: Shared::default(), news: broadcast::channel(256).0 };
        // Without the network, the server starts with the notes that it already has.
        runner.pull(&mut *runner.inner.lock().await).await;
        Ok(Arc::new(runner))
    }

    fn typing(&self) -> MutexGuard<'_, String> {
        self.typing.lock().unwrap_or_else(PoisonError::into_inner)
    }

    fn show(&self, inner: &Inner) -> Arc<ServerState> {
        let state = Arc::new(ServerState {
            at: chrono::Local::now().timestamp_millis(),
            chat: inner.chat.clone(),
            typing: self.typing().clone(),
            chats: inner.chats.list(&inner.chat),
            tasks: inner.plans.tasks.clone(),
            coming: inner.plans.coming.clone(),
            next_review: inner.plans.last_review.and_then(|last| self.settings.next_review(Some(last), now())),
            running: inner.running,
            commit: inner.commit.clone(),
            problem: inner.problem.clone(),
        });
        // Nobody may be listening, and that's fine.
        _ = self.news.send(News::State(state.clone()));
        state
    }

    /// Saves the open chat and the plans, and tells the app.
    fn save(&self, inner: &Inner) -> Result<Arc<ServerState>> {
        files::write(&self.data.join("chat.json"), &inner.chat)?;
        files::write(&self.data.join("plans.json"), &inner.plans)?;
        Ok(self.show(inner))
    }

    pub async fn state(&self) -> Arc<ServerState> {
        let inner = self.inner.lock().await;
        self.show(&inner)
    }

    /// The state now, and everything after it.
    pub async fn listen(&self) -> (Arc<ServerState>, broadcast::Receiver<News>) {
        let inner = self.inner.lock().await;
        let state = self.show(&inner);
        (state, self.news.subscribe())
    }

    /// Waits until no change is half done.
    pub async fn finish(&self) {
        std::mem::forget(self.inner.lock().await);
    }

    async fn pull(&self, inner: &mut Inner) -> bool {
        let result = inner.notes.pull().await;
        if let Err(e) = &result {
            tracing::warn!("can't get the latest notes: {e:#}");
        }
        inner.problem = result.err().map(|e| format!("{e:#}")).unwrap_or_default();
        inner.commit = inner.notes.commit().await;
        inner.problem.is_empty()
    }

    fn step(&self, chat: &Chat, event: ChatEvent, books: &[Notebook], plans: &Plans) -> (Chat, Vec<ChatEffect>) {
        Thoughty { notebooks: books, settings: &self.settings, now: now(), setup: &plans.setup() }.step(chat, event)
    }

    pub async fn act(self: &Arc<Self>, act: Act) -> Result<Arc<ServerState>> {
        if let Some(event) = act.chat_event() {
            return self.send(event).await;
        }
        let mut inner = self.inner.lock().await;
        match act {
            Act::NewChat => self.open(&mut inner, Chat::default())?,
            Act::OpenChat { id } if id != inner.chat.id => {
                let chat = inner.chats.get(&id)?.context("this chat is gone")?;
                self.open(&mut inner, chat)?;
            }
            Act::DeleteChat { id } if id == inner.chat.id => {
                drop(inner);
                return self.send(ChatEvent::Clear).await;
            }
            Act::DeleteChat { id } => inner.chats.delete(&id)?,
            Act::ChangeTask { change } => inner.plans.tasks = with(std::mem::take(&mut inner.plans.tasks), change),
            Act::RunTask { id } => {
                let task = inner.plans.tasks.iter().find(|t| t.id == id).cloned().context("this task is gone")?;
                self.run_task(&mut inner, task);
            }
            Act::CancelReminder { reminder } => inner.plans.coming.retain(|r| *r != reminder),
            _ => {}
        }
        self.save(&inner)
    }

    pub async fn set_phone(&self, phone: Phone) -> Result<Arc<ServerState>> {
        let mut inner = self.inner.lock().await;
        inner.plans.phone = phone;
        self.save(&inner)
    }

    fn stop(&self, inner: &mut Inner) {
        if let Some(request) = inner.request.take() {
            request.abort();
        }
        self.typing().clear();
    }

    /// Puts the open chat away and shows `next` in its place.
    fn open(&self, inner: &mut Inner, next: Chat) -> Result<()> {
        self.stop(inner);
        let mut old = inner.chat.clone();
        if old.phase == Phase::Thinking {
            old.phase = Phase::Ready;
        }
        if !old.title().is_empty() {
            inner.chats.save(&old)?;
        }
        inner.chats.delete(&next.id)?;
        // These belong to Thoughty as a whole, not to one chat.
        inner.chat = Chat { reminders: old.reminders, native_tools: old.native_tools, per_token: old.per_token, ..next };
        Ok(())
    }

    fn send(self: &Arc<Self>, event: ChatEvent) -> Later<Result<Arc<ServerState>>> {
        let me = self.clone();
        // The box is there because an answer from the model can start the next request.
        Box::pin(async move {
            let mut inner = me.inner.lock().await;
            if matches!(event, ChatEvent::Stop | ChatEvent::Clear) {
                me.stop(&mut inner);
            }
            let effects = match &event {
                ChatEvent::Approve { .. } | ChatEvent::ApproveMany { .. } => me.approve(&mut inner, event).await,
                _ => {
                    if matches!(event, ChatEvent::Said { .. } | ChatEvent::SayAgain(_) | ChatEvent::Retry | ChatEvent::Reject { .. }) {
                        me.pull(&mut inner).await;
                    }
                    let books = inner.notes.books().await?;
                    let (chat, effects) = me.step(&inner.chat, event, &books, &inner.plans);
                    inner.chat = chat;
                    Ok(effects)
                }
            };
            let effects = match effects {
                Ok(effects) => effects,
                Err(e) => {
                    me.show(&inner);
                    return Err(e);
                }
            };
            for effect in effects {
                match effect {
                    ChatEffect::CallModel { system, messages, native_tools } => me.call(&mut inner, system, messages, native_tools),
                    ChatEffect::Remind(reminder) => inner.plans.coming.push(reminder),
                    ChatEffect::Schedule(change) => inner.plans.tasks = with(std::mem::take(&mut inner.plans.tasks), change),
                    ChatEffect::Write(_) => {}
                }
            }
            me.save(&inner)
        })
    }

    /// Commits and pushes what the user approved. The cards stay open if that doesn't work.
    async fn approve(&self, inner: &mut Inner, event: ChatEvent) -> Result<Vec<ChatEffect>> {
        for _ in 0..PUSH_TRIES {
            let is_fresh = self.pull(inner).await;
            let books = inner.notes.books().await?;
            let (chat, effects) = self.step(&inner.chat, event.clone(), &books, &inner.plans);
            let documents: BTreeMap<String, Document> =
                effects.iter().filter_map(|e| if let ChatEffect::Write(d) = e { Some(d.clone()) } else { None }).flatten().collect();
            let saved = if documents.is_empty() {
                Ok(Saved::Done)
            } else if is_fresh {
                inner.notes.save(&documents).await
            } else {
                Err(anyhow!("{}", inner.problem))
            };
            inner.commit = inner.notes.commit().await;
            match saved {
                Ok(Saved::Done) => {
                    inner.chat = chat;
                    return Ok(effects);
                }
                // The notes changed at the last moment, so check the suggestion again.
                Ok(Saved::Behind) => {}
                Err(e) => return Err(e.context("Your server can't save to the Git repository, so nothing changed. Try again.")),
            }
        }
        Err(anyhow!("The Git repository keeps changing, so nothing changed. Try again."))
    }

    fn call(self: &Arc<Self>, inner: &mut Inner, system: String, messages: Vec<Message>, native_tools: bool) {
        self.typing().clear();
        let (me, first_id) = (self.clone(), inner.chat.messages.len());
        let work = async move {
            let on_text = |text: &str| {
                me.typing().push_str(text);
                _ = me.news.send(News::Typing(text.to_owned()));
            };
            let event = me.ask(Call { system: &system, messages: &messages, native_tools, first_id }, on_text).await;
            me.typing().clear();
            if let Err(e) = me.send(event).await {
                tracing::error!("can't take in the model's answer: {e:#}");
            }
        };
        inner.request = Some(tokio::spawn(work).abort_handle());
    }

    async fn ask(&self, call: Call<'_>, on_text: impl Fn(&str)) -> ChatEvent {
        match self.model.ask(&call, on_text).await {
            Answer::Good(reply) => {
                // The rules can't use the network, so do this before they answer the model.
                if reply.calls.iter().any(|c| c.name == "sync_calendars") {
                    let report = self.sync_calendars().await.unwrap_or_else(|e| format!("Error: the calendars didn't sync: {e:#}"));
                    self.inner.lock().await.plans.calendars = report;
                }
                ChatEvent::Replied(reply)
            }
            Answer::NoTools => ChatEvent::NoToolSupport,
            Answer::Bad(problem) => ChatEvent::Failed(problem),
        }
    }

    /// Gets every calendar that Thoughty may see, and saves the ones that changed. Returns a report for the model.
    async fn sync_calendars(&self) -> Result<String> {
        let calendars = |books: &[Notebook], plans: &Plans| -> Vec<Notebook> {
            let visible = Thoughty { notebooks: books, settings: &self.settings, now: now(), setup: &plans.setup() }.visible();
            visible.into_iter().filter(|n| n.calendar_link().is_some()).collect()
        };
        let mut inner = self.inner.lock().await;
        self.pull(&mut inner).await;
        let books = inner.notes.books().await?;
        let found = calendars(&books, &inner.plans);
        // Nobody waits for the lock while the calendars answer.
        drop(inner);
        if found.is_empty() {
            return Ok("The user has no calendar links yet. They can add one in the app, under Settings, Calendars.".to_owned());
        }
        let got = join_all(found.iter().map(|n| calendars::get(n.calendar_link().unwrap_or_default()))).await;
        let texts: BTreeMap<&str, Result<String>> = found.iter().map(|n| n.name.as_str()).zip(got).collect();
        let zone = calendars::zone();
        for _ in 0..PUSH_TRIES {
            let mut inner = self.inner.lock().await;
            if !self.pull(&mut inner).await {
                return Err(anyhow!("{}", inner.problem));
            }
            let books = inner.notes.books().await?;
            let (mut documents, mut problems) = (BTreeMap::new(), Vec::new());
            for n in calendars(&books, &inner.plans) {
                let new = match texts.get(n.name.as_str()) {
                    None => continue,
                    Some(Err(e)) => Err(format!("{e:#}")),
                    Some(Ok(ics)) => refresh(&n.doc, ics, now().date, &zone).map_err(|e| e.to_string()),
                };
                match new {
                    Ok(doc) if doc != n.doc => _ = documents.insert(n.name, doc),
                    Ok(_) => {}
                    Err(e) => problems.push(format!("{} still shows the old events, because {e}.", n.name)),
                }
            }
            let saved = if documents.is_empty() { Saved::Done } else { inner.notes.save(&documents).await? };
            inner.commit = inner.notes.commit().await;
            if matches!(saved, Saved::Done) {
                let names = documents.into_keys().collect::<Vec<_>>().join(", ");
                let news = if names.is_empty() { "Nothing in the calendars changed.".to_owned() } else { format!("These have new events: {names}.") };
                return Ok([vec![news], problems].concat().join("\n"));
            }
        }
        Err(anyhow!("the Git repository keeps changing"))
    }

    fn run_task(self: &Arc<Self>, inner: &mut Inner, task: ScheduledTask) {
        self.alone(inner, move |open, _| (task_chat(&task, open, now()), task.run()));
    }

    /// Runs a review or a task in its own chat, away from the open one.
    fn alone(self: &Arc<Self>, inner: &mut Inner, start: impl FnOnce(&Chat, &Thoughty) -> (Chat, ChatEvent) + Send + 'static) {
        inner.running += 1;
        let me = self.clone();
        tokio::spawn(async move {
            let done = me.run_alone(start).await;
            let mut inner = me.inner.lock().await;
            inner.running -= 1;
            let saved = done.and_then(|chat| {
                // The daily limit on reminders counts the ones from every chat.
                for reminder in &chat.reminders {
                    if !inner.chat.reminders.contains(reminder) {
                        inner.chat.reminders.push(reminder.clone());
                    }
                }
                inner.chats.save(&chat)
            });
            if let Err(e) = saved.and_then(|()| me.save(&inner)) {
                tracing::error!("a scheduled chat stopped: {e:#}");
                me.show(&inner);
            }
        });
    }

    async fn run_alone(&self, start: impl FnOnce(&Chat, &Thoughty) -> (Chat, ChatEvent)) -> Result<Chat> {
        let mut inner = self.inner.lock().await;
        self.pull(&mut inner).await;
        let books = inner.notes.books().await?;
        let (mut chat, first) = start(&inner.chat, &Thoughty { notebooks: &books, settings: &self.settings, now: now(), setup: &inner.plans.setup() });
        let mut event = Some(first);
        while let Some(next) = event.take() {
            let books = inner.notes.books().await?;
            let effects;
            (chat, effects) = self.step(&chat, next, &books, &inner.plans);
            for effect in effects {
                match effect {
                    ChatEffect::Remind(reminder) => inner.plans.coming.push(reminder),
                    ChatEffect::CallModel { system, messages, native_tools } => {
                        // Nobody waits for the lock while the model thinks.
                        drop(inner);
                        event = Some(self.ask(Call { system: &system, messages: &messages, native_tools, first_id: chat.messages.len() }, |_| {}).await);
                        inner = self.inner.lock().await;
                    }
                    // Only an approval gives these, and nobody can approve in here.
                    ChatEffect::Write(_) | ChatEffect::Schedule(_) => {}
                }
            }
        }
        Ok(chat)
    }

    /// Puts a reminder that came due in its own chat, where the user can answer it.
    fn deliver(inner: &mut Inner, reminder: &SentReminder) -> Result<()> {
        let chat = reminder_chat(reminder);
        if chat.id != inner.chat.id && inner.chats.get(&chat.id)?.is_none() { inner.chats.save(&chat) } else { Ok(()) }
    }

    async fn tick(self: &Arc<Self>) -> Result<()> {
        let mut inner = self.inner.lock().await;
        let before = inner.plans.clone();
        let due = inner.plans.take_due(&self.settings, now());
        if inner.plans == before {
            return Ok(());
        }
        for reminder in &due.reminders {
            Runner::deliver(&mut inner, reminder)?;
        }
        // Save first, so that a crash can't run the same task again and again.
        self.save(&inner)?;
        due.tasks.into_iter().for_each(|task| self.run_task(&mut inner, task));
        if due.review {
            self.alone(&mut inner, |open, thoughty| (review_chat(open, now()), thoughty.review()));
        }
        self.show(&inner);
        Ok(())
    }

    /// Runs reminders, reviews and tasks at their times, for as long as the server runs.
    pub async fn keep_time(self: Arc<Self>) {
        loop {
            if let Err(e) = self.tick().await {
                tracing::error!("can't run what is due: {e:#}");
            }
            tokio::time::sleep(TICK).await;
        }
    }
}
