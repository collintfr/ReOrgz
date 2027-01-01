//! Carries out what the rules decide: calls the model, commits approved changes and runs scheduled tasks.

use std::collections::BTreeMap;
use std::path::PathBuf;
use std::pin::Pin;
use std::sync::Arc;
use std::time::Duration;

use anyhow::{Context, Result, anyhow};
use futures_util::StreamExt;
use futures_util::future::join_all;
use itertools::Itertools;
use orgzly::Document;
use parking_lot::Mutex as Shared;
use rules::Notebook;
use rules::calendar::refresh;
use rules::link::{Act, MailState, Phone, Plans, ServerState};
use rules::notebook::{new_brain, with_brain};
use rules::programs::{Download, MailProgram, ProgramState};
use rules::thoughty::tools::{LOOK, OUTSIDE};
use rules::thoughty::{
    Approval, Asks, CardStatus, Chat, ChatEffect, ChatEvent, Draft, Email, KnownId, MailChange, Message, Phase, Reply, ScheduledTask, Search, SentReminder,
    Settings, Setup, Sorting, Thoughty, ToolCall, Tools, batches, chat_name, naming, remember, reminder_chat, task_chat, with,
};
use serde_json::Value;
use tokio::sync::{Mutex, broadcast};
use tokio::task::AbortHandle;

use crate::calendars;
use crate::clock::{self, now};
use crate::config::Config;
use crate::files::{self, Chats};
use crate::mail::{Account, Accounts, Look, MOST_NEW, Programs};
use crate::model::{Answer, Call, Model};
use crate::notes::{MOST_VERSIONS, Notes, Saved};

const PUSH_TRIES: usize = 4;
/// Mail servers allow only a few connections at once.
const READS_AT_ONCE: usize = 4;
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
    /// Every email account now. A new sign-in can change this.
    mail: Shared<Arc<Accounts>>,
    programs: Programs,
    /// The user's own names for accounts, by address.
    names: BTreeMap<String, String>,
    data: PathBuf,
    names_chats: bool,
    inner: Mutex<Inner>,
    typing: Shared<String>,
    /// The last state, for the app while a step waits for Git.
    latest: Shared<Arc<ServerState>>,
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
    /// Why the server can't read an email account, by its name.
    mail_problems: BTreeMap<String, String>,
    is_sorting: bool,
    /// What the email programs said last.
    programs: Vec<ProgramState>,
    /// True if an account changed, so look at its email soon.
    has_new_account: bool,
}

/// Everything that Thoughty needs to decide something.
struct Scene {
    books: Vec<Notebook>,
    settings: Settings,
    setup: Setup,
}

impl Scene {
    fn thoughty(&self) -> Thoughty<'_> {
        Thoughty { notebooks: &self.books, settings: &self.settings, now: now(), setup: &self.setup }
    }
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
        let mail = config.mail();
        let mut inner = Inner {
            chat,
            chats: Chats::open(data.join("chats"))?,
            plans: files::read(&data.join("plans.json"))?.unwrap_or_default(),
            notes: Notes::open(config.git.clone(), data.join("notes")).await?,
            request: None,
            commit: String::new(),
            problem: String::new(),
            running: 0,
            mail_problems: BTreeMap::new(),
            is_sorting: false,
            programs: Vec::new(),
            has_new_account: false,
        };
        inner.plans.accounts = mail.names();
        clock::follow(&inner.plans.phone.zone);
        let runner = Runner {
            settings,
            model,
            mail: Shared::new(Arc::new(mail)),
            programs: config.programs.clone(),
            names: config.names(),
            data,
            names_chats: config.name_chats,
            inner: Mutex::new(inner),
            typing: Shared::default(),
            latest: Shared::default(),
            news: broadcast::channel(256).0,
        };
        {
            let inner = &mut *runner.inner.lock().await;
            inner.commit = inner.notes.commit().await;
            runner.show(inner);
        }
        Ok(Arc::new(runner))
    }

    fn mail(&self) -> Arc<Accounts> {
        self.mail.lock().clone()
    }

    /// The addresses that are signed in to a program.
    pub fn addresses(&self, program: MailProgram) -> Vec<String> {
        self.mail().0.iter().filter(|a| a.program == Some(program)).map(|a| a.address.clone()).collect()
    }

    /// The settings file, with what the user changed in the app.
    fn settings(&self, inner: &Inner) -> Settings {
        inner.plans.settings(&self.settings)
    }

    fn show(&self, inner: &Inner) -> Arc<ServerState> {
        let settings = self.settings(inner);
        let state = Arc::new(ServerState {
            at: chrono::Local::now().timestamp_millis(),
            chat: inner.chat.clone(),
            typing: self.typing.lock().clone(),
            chats: inner.chats.list(&inner.chat),
            tasks: inner.plans.tasks.clone(),
            coming: inner.plans.coming.clone(),
            next_review: inner.plans.last_review.and_then(|last| settings.next_review(Some(last), now())),
            running: inner.running,
            commit: inner.commit.clone(),
            mail: self.mail().0.iter().map(|account| self.mail_state(inner, account)).collect(),
            programs: inner.programs.clone(),
            problem: inner.problem.clone(),
            settings: Some(settings),
        });
        *self.latest.lock() = state.clone();
        // Nobody may be listening, and that's fine.
        _ = self.news.send(News::State(state.clone()));
        state
    }

    fn mail_state(&self, inner: &Inner, account: &Account) -> MailState {
        MailState {
            name: account.name.clone(),
            last: inner.plans.marks.get(&account.name).and_then(|m| m.last),
            problem: inner.mail_problems.get(&account.name).cloned().unwrap_or_default(),
            address: account.address.clone(),
            program: account.program,
        }
    }

    /// Saves the open chat and the plans, and tells the app.
    fn save(&self, inner: &Inner) -> Result<Arc<ServerState>> {
        files::write(&self.data.join("chat.json"), &inner.chat)?;
        files::write(&self.data.join("plans.json"), &inner.plans)?;
        Ok(self.show(inner))
    }

    pub async fn state(&self) -> Arc<ServerState> {
        // A slow Git server must not make this one look dead.
        match self.inner.try_lock() {
            Ok(inner) => self.show(&inner),
            Err(_) => self.latest.lock().clone(),
        }
    }

    /// The state now, and everything after it.
    pub async fn listen(&self) -> (Arc<ServerState>, broadcast::Receiver<News>) {
        let news = self.news.subscribe();
        (self.state().await, news)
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
        // In a new repository, the phone's notes come first.
        if inner.problem.is_empty()
            && !inner.commit.is_empty()
            && let Err(e) = Runner::make_brain(inner).await
        {
            tracing::warn!("can't make Thoughty's own notebook: {e:#}");
        }
        inner.problem.is_empty()
    }

    async fn make_brain(inner: &mut Inner) -> Result<()> {
        if let Some(brain) = new_brain(&inner.notes.books().await?) {
            // If someone else pushed first, the next look at the notes tries again.
            inner.notes.save(&BTreeMap::from([(brain.name, brain.doc)])).await?;
            inner.commit = inner.notes.commit().await;
        }
        Ok(())
    }

    fn scene(&self, books: Vec<Notebook>, plans: &Plans) -> Scene {
        Scene { books, settings: plans.settings(&self.settings), setup: Setup { zone: clock::zone().to_string(), ..plans.setup() } }
    }

    /// The notes and the settings as they are now.
    async fn look(&self, inner: &mut Inner) -> Result<Scene> {
        Ok(self.scene(with_brain(inner.notes.books().await?), &inner.plans))
    }

    pub async fn act(self: &Arc<Self>, act: Act) -> Result<Arc<ServerState>> {
        if let Some(event) = act.chat_event() {
            return self.send(event).await;
        }
        if let Act::SignOut { account } = &act {
            return self.sign_out(account).await;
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
            Act::RenameChat { id, name } => Runner::rename(&mut inner, &id, chat_name(&name).context("this name is empty")?)?,
            Act::ChangeTask { change } => inner.plans.tasks = with(std::mem::take(&mut inner.plans.tasks), change),
            Act::RunTask { id } => {
                let task = inner.plans.tasks.iter().find(|t| t.id == id).cloned().context("this task is gone")?;
                self.run_task(&mut inner, task);
            }
            Act::CheckMail => {
                inner.plans.last_mail = Some(now());
                self.sort_mail(&mut inner);
            }
            Act::ChangeSettings { settings } => inner.plans.choose(settings, &self.settings, now()),
            Act::CancelReminder { reminder } => inner.plans.coming.retain(|r| *r != reminder),
            _ => {}
        }
        self.save(&inner)
    }

    pub async fn set_phone(&self, phone: Phone) -> Result<Arc<ServerState>> {
        let mut inner = self.inner.lock().await;
        clock::follow(&phone.zone);
        inner.plans.phone = phone;
        self.save(&inner)
    }

    fn stop(&self, inner: &mut Inner) {
        if let Some(request) = inner.request.take() {
            request.abort();
        }
        self.typing.lock().clear();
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
            // Until now, the app shows what the model typed. The chat takes its place in one step.
            if matches!(event, ChatEvent::Replied(_) | ChatEvent::Failed(_) | ChatEvent::NoToolSupport) {
                me.typing.lock().clear();
            }
            let is_reply = matches!(event, ChatEvent::Replied(_));
            let effects = match &event {
                ChatEvent::Approve(_) | ChatEvent::ApproveMany { .. } => me.approve_all(&mut inner, event).await,
                _ => {
                    if matches!(event, ChatEvent::Said { .. } | ChatEvent::SayAgain(_) | ChatEvent::Retry | ChatEvent::Reject { .. }) {
                        me.pull(&mut inner).await;
                    }
                    let scene = me.look(&mut inner).await?;
                    let before = inner.chat.cards.len();
                    let (chat, effects) = scene.thoughty().step(&inner.chat, event);
                    inner.chat = me.save_drafts(chat, before).await;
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
                    // An approval did these already.
                    ChatEffect::Write(_) | ChatEffect::SaveDraft(_) | ChatEffect::ChangeMail(_) => {}
                }
            }
            if is_reply {
                me.name_chat(&inner.chat);
            }
            me.save(&inner)
        })
    }

    /// Asks the model for a short name, if the chat has none yet. Nobody waits for it.
    fn name_chat(self: &Arc<Self>, chat: &Chat) {
        let Some((system, messages)) = naming(chat).filter(|_| self.names_chats) else { return };
        let (me, id) = (self.clone(), chat.id.clone());
        tokio::spawn(async move {
            let call = Call { system, messages: &messages, tools: Tools::none(), first_id: 0 };
            let Answer::Good(reply) = me.model.ask(&call, |_| {}).await else { return };
            let Some(name) = chat_name(&reply.text) else { return };
            let mut inner = me.inner.lock().await;
            // The user can give it a name or delete it in the meantime.
            let is_named = if inner.chat.id == id { !inner.chat.topic.is_empty() } else { !matches!(inner.chats.get(&id), Ok(Some(c)) if c.topic.is_empty()) };
            if !is_named && let Err(e) = Runner::rename(&mut inner, &id, name).and_then(|()| me.save(&inner)) {
                tracing::warn!("can't name a chat: {e:#}");
            }
        });
    }

    fn rename(inner: &mut Inner, id: &str, name: String) -> Result<()> {
        if inner.chat.id == id {
            inner.chat.topic = name;
            return Ok(());
        }
        let chat = inner.chats.get(id)?.context("this chat is gone")?;
        inner.chats.save(&Chat { topic: name, ..chat })
    }

    /// Saves each new draft in its mailbox. A draft can't do any harm until the user sends it, so nobody
    /// has to approve it first. If one fails, its card stays open, and the user can try again.
    async fn save_drafts(&self, mut chat: Chat, before: usize) -> Chat {
        let new: Vec<_> = chat.cards.iter().skip(before).filter(|c| c.status == CardStatus::Open).map(|c| (c.id, c.asks.clone())).collect();
        let scene = self.scene(Vec::new(), &Plans::default());
        for (card, asks) in new {
            let Asks::Draft(draft) = asks else { continue };
            match self.save_draft(&draft).await {
                Ok(()) => chat = scene.thoughty().step(&chat, ChatEvent::Approve(Approval { card, ..Approval::default() })).0,
                Err(e) => tracing::warn!("can't save a draft in {}: {e:#}", draft.account),
            }
        }
        chat
    }

    async fn change_mail(&self, change: &MailChange) -> Result<()> {
        self.mail().get(&change.account)?.change(change).await
    }

    async fn save_draft(&self, draft: &Draft) -> Result<()> {
        self.mail().get(&draft.account)?.save_draft(draft).await
    }

    /// Saves the notes in one step, and then changes the mailboxes. So a mailbox that doesn't work can't hold up
    /// the notes, and trying again saves no draft twice.
    async fn approve_all(&self, inner: &mut Inner, event: ChatEvent) -> Result<Vec<ChatEffect>> {
        let ChatEvent::ApproveMany { approve, reject } = event else { return self.approve(inner, event).await };
        let is_mail = |a: &Approval| inner.chat.open_cards().any(|c| c.id == a.card && matches!(c.asks, Asks::Draft(_) | Asks::Mail(_)));
        let (mail, notes): (Vec<_>, Vec<_>) = approve.into_iter().partition(is_mail);
        let mut effects = self.approve(inner, ChatEvent::ApproveMany { approve: notes, reject }).await?;
        for one in mail {
            let (chat, more) = self.look(inner).await?.thoughty().step(&inner.chat, ChatEvent::Approve(one));
            for effect in &more {
                let (what, done) = match effect {
                    ChatEffect::SaveDraft(draft) => ("save the draft", self.save_draft(draft).await),
                    ChatEffect::ChangeMail(change) => ("change your mailbox", self.change_mail(change).await),
                    _ => continue,
                };
                if let Err(e) = done {
                    self.save(inner)?;
                    return Err(anyhow!("Your server couldn't {what}, because {e:#}. The card stays open. Everything that you approved before it is done."));
                }
            }
            inner.chat = chat;
            effects.extend(more);
        }
        Ok(effects)
    }

    /// Commits and pushes what the user approved. The cards stay open if that doesn't work.
    async fn approve(&self, inner: &mut Inner, event: ChatEvent) -> Result<Vec<ChatEffect>> {
        for _ in 0..PUSH_TRIES {
            let is_fresh = self.pull(inner).await;
            let (chat, effects) = self.look(inner).await?.thoughty().step(&inner.chat, event.clone());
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
        self.typing.lock().clear();
        let (me, first_id, ids) = (self.clone(), inner.chat.messages.len(), inner.chat.ids.clone());
        let work = async move {
            let on_text = |text: &str| {
                me.typing.lock().push_str(text);
                _ = me.news.send(News::Typing(text.to_owned()));
            };
            let event = me.ask(Call { system: &system, messages: &messages, tools: Tools::of(native_tools), first_id }, &ids, on_text).await;
            if let Err(e) = me.send(event).await {
                tracing::error!("can't take in the model's answer: {e:#}");
            }
        };
        inner.request = Some(tokio::spawn(work).abort_handle());
    }

    async fn ask(&self, call: Call<'_>, ids: &[KnownId], on_text: impl Fn(&str)) -> ChatEvent {
        match self.model.ask(&call, on_text).await {
            Answer::Good(mut reply) => {
                self.reach(&mut reply, ids, |_| true).await;
                ChatEvent::Replied(reply)
            }
            Answer::NoTools => ChatEvent::NoToolSupport,
            Answer::Bad(problem) => ChatEvent::Failed(problem),
        }
    }

    /// The rules can't use the network or Git, so this runs the tools that need it before they answer the model.
    async fn reach(&self, reply: &mut Reply, ids: &[KnownId], may_use: impl Fn(&str) -> bool) {
        for call in reply.calls.iter().filter(|c| OUTSIDE.contains(&c.name.as_str()) && may_use(&c.name)) {
            let answer = self.outside(call, ids).await.unwrap_or_else(|e| format!("Error: {e:#}"));
            reply.outside.insert(call.id.clone(), answer);
        }
    }

    /// Looks up what the model asks for outside of the notes. Nothing here changes a mailbox.
    async fn outside(&self, call: &ToolCall, ids: &[KnownId]) -> Result<String> {
        let given: Value = serde_json::from_str(&call.arguments).context("the arguments aren't valid JSON")?;
        let arg = |name: &str| given[name].as_str().unwrap_or_default().trim().trim_matches(['[', ']']);
        match call.name.as_str() {
            "sync_calendars" => self.sync_calendars().await.context("the calendars didn't sync"),
            "find_mail" => {
                let search = Search::read(&given).map_err(|e| anyhow!(e))?;
                let (found, problems, more) = self.mail().find(&search).await?;
                remember(&mut self.inner.lock().await.plans.known_mail, &found);
                Ok(search.answer(&found, &problems, more))
            }
            "read_mail" => {
                let known = self.inner.lock().await.plans.known_mail.iter().find(|e| e.handle() == arg("id")).cloned();
                let email = known.context("no email has this id. Use find_mail to find it")?;
                Ok(self.mail().get(&email.account)?.read(&email).await?.show())
            }
            "note_history" => self.history(call, ids).await,
            "mail_folders" => self.mail().folders(arg("account")).await,
            _ => Err(anyhow!("there is no such tool")),
        }
    }

    /// Reads older versions of a note from Git.
    async fn history(&self, call: &ToolCall, ids: &[KnownId]) -> Result<String> {
        let mut inner = self.inner.lock().await;
        let mut past = self.look(&mut inner).await?.thoughty().past(call, ids).map_err(|e| anyhow!(e))?;
        let versions = inner.notes.versions(past.notebook()).await?;
        let has_all = versions.len() < MOST_VERSIONS;
        for (seconds, commit) in versions {
            let (Some(at), Some(doc)) = (clock::at(seconds), inner.notes.version(past.notebook(), &commit).await?) else { return Ok(past.show()) };
            if !past.take(at, doc) {
                return Ok(past.show());
            }
        }
        if has_all {
            past.ends();
        }
        Ok(past.show())
    }

    /// Looks for new mail in every account, and lets the model sort it. The results wait in one chat for each account.
    fn sort_mail(self: &Arc<Self>, inner: &mut Inner) {
        if inner.is_sorting || self.mail().0.is_empty() {
            return;
        }
        inner.is_sorting = true;
        inner.running += 1;
        let me = self.clone();
        tokio::spawn(async move {
            let mut done = me.sort_new_mail().await;
            for chat in done.iter_mut().flatten() {
                *chat = me.save_drafts(std::mem::take(chat), 0).await;
            }
            let mut inner = me.inner.lock().await;
            inner.is_sorting = false;
            me.put_away(&mut inner, done, "can't sort the new email");
        });
    }

    /// Puts the chats of work that is done with the others.
    fn put_away(&self, inner: &mut Inner, done: Result<Vec<Chat>>, trouble: &str) {
        inner.running -= 1;
        let saved = done.and_then(|chats| chats.iter().try_for_each(|chat| inner.chats.save(chat)));
        if let Err(e) = saved.and_then(|()| self.save(inner)) {
            tracing::error!("{trouble}: {e:#}");
            self.show(inner);
        }
    }

    /// True if the app is open or something is about to change.
    pub fn is_busy(&self) -> bool {
        self.news.receiver_count() > 0
    }

    /// The user left a sign-in page. What went wrong before may be over.
    pub async fn signed_in(self: &Arc<Self>) {
        let mut inner = self.inner.lock().await;
        inner.mail_problems.clear();
        inner.has_new_account = true;
        self.show(&inner);
    }

    /// Asks the email programs for their accounts, and looks for email if there is a new one.
    pub async fn look_at_programs(self: &Arc<Self>) {
        let looks = self.programs.look(&self.names).await;
        if looks.is_empty() {
            return;
        }
        let mut inner = self.inner.lock().await;
        let old = self.mail();
        let mut all: Vec<Account> = old.0.iter().filter(|a| a.program.is_none()).cloned().collect();
        let mut programs = Vec::new();
        for Look { state, accounts } in looks {
            // A program that starts again still has its accounts.
            all.extend(accounts.unwrap_or_else(|| old.0.iter().filter(|a| a.program == Some(state.program)).cloned().collect()));
            programs.push(state);
        }
        let is_running = |all: &[ProgramState]| all.iter().any(|p| matches!(p.download, Download::Running { .. }));
        let is_done = is_running(&inner.programs) && !is_running(&programs);
        // After a restart of the server, nothing is new.
        let is_new = |a: &Account| old.get(&a.name).is_err() && !inner.plans.marks.contains_key(&a.name);
        inner.has_new_account = inner.has_new_account || all.iter().any(is_new) || is_done;
        let all = Accounts(all);
        let is_same = all.names() == old.names() && programs == inner.programs;
        inner.plans.accounts = all.names();
        inner.programs = programs;
        *self.mail.lock() = Arc::new(all);
        let is_ready = inner.programs.iter().all(|p| p.program != MailProgram::Proton || p.is_ready && p.download.has_newest());
        if inner.has_new_account && is_ready && !inner.is_sorting {
            inner.has_new_account = false;
            inner.plans.last_mail = Some(now());
            self.sort_mail(&mut inner);
        } else if is_same {
            return;
        }
        self.show(&inner);
    }

    async fn sign_out(&self, name: &str) -> Result<Arc<ServerState>> {
        let account = self.mail().get(name)?.clone();
        self.programs.sign_out(&account).await?;
        let mut inner = self.inner.lock().await;
        let is_gone = |a: &Account| a.program == account.program && a.signed_in_as == account.signed_in_as;
        let rest = Accounts(self.mail().0.iter().filter(|a| !is_gone(a)).cloned().collect());
        inner.plans.accounts = rest.names();
        inner.mail_problems.remove(name);
        *self.mail.lock() = Arc::new(rest);
        self.save(&inner)
    }

    async fn new_mail(&self) -> Vec<Email> {
        let (marks, programs) = {
            let inner = self.inner.lock().await;
            (inner.plans.marks.clone(), inner.programs.clone())
        };
        // While a program starts or gets the newest email, a look would find only a part.
        let has_newest = |p: MailProgram| programs.iter().any(|s| s.program == p && s.is_ready && s.download.has_newest());
        let mail = self.mail();
        let accounts: Vec<&Account> = mail.0.iter().filter(|a| a.program.is_none_or(has_newest)).collect();
        let since = |name: &str| marks.get(name).cloned().unwrap_or_default().since(now());
        let looks = join_all(accounts.iter().map(|a| a.since(since(&a.name)))).await;
        let mut inner = self.inner.lock().await;
        let mut new = Vec::new();
        for (account, look) in accounts.iter().zip(looks) {
            match look {
                Ok(found) => {
                    inner.mail_problems.remove(&account.name);
                    new.extend(inner.plans.marks.entry(account.name.clone()).or_default().fresh(found, now()));
                }
                Err(e) => {
                    tracing::warn!("can't read the email account {}: {e:#}", account.name);
                    inner.mail_problems.insert(account.name.clone(), format!("{e:#}"));
                }
            }
        }
        drop(inner);
        // The oldest come first, whatever their account.
        new.sort_by_key(|e| e.date);
        new.truncate(MOST_NEW);
        let reads: Vec<_> = new.iter().map(|e| async move { self.mail().get(&e.account)?.read(e).await }).collect();
        let texts: Vec<_> = futures_util::stream::iter(reads).buffered(READS_AT_ONCE).collect().await;
        let with_text = new.into_iter().zip(texts).filter_map(|(email, read)| {
            // One that can't be read now comes again at the next look.
            read.inspect_err(|e| tracing::warn!("can't read an email in {}: {e:#}", email.account)).ok()
        });
        with_text.collect()
    }

    async fn sort_new_mail(&self) -> Result<Vec<Chat>> {
        let new = self.new_mail().await;
        let mut sorted = Vec::new();
        let (settings, mut native) = {
            let inner = self.inner.lock().await;
            (self.settings(&inner), inner.chat.native_tools)
        };
        for batch in batches(new, &settings) {
            let mut sorting = Sorting::new(batch);
            loop {
                let mut inner = self.inner.lock().await;
                self.pull(&mut inner).await;
                let scene = Scene { settings: settings.clone(), ..self.look(&mut inner).await? };
                drop(inner);
                let thoughty = scene.thoughty();
                let call = Call { system: &thoughty.mail_system(), messages: &sorting.messages, tools: Tools::look(native), first_id: sorting.messages.len() };
                match self.model.ask(&call, |_| {}).await {
                    Answer::Good(mut reply) => {
                        self.reach(&mut reply, sorting.ids(), |name| LOOK.contains(&name)).await;
                        if sorting.take(&reply, &thoughty) {
                            break;
                        }
                    }
                    Answer::NoTools => native = false,
                    // This mail stays new, so it comes again at the next look.
                    Answer::Bad(problem) => {
                        return self.sorted(sorted).await.and_then(|chats| if chats.is_empty() { Err(anyhow!(problem)) } else { Ok(chats) });
                    }
                }
            }
            sorted.push(sorting);
        }
        self.sorted(sorted).await
    }

    /// Marks this mail as done, and makes the chat that shows the results.
    async fn sorted(&self, sorted: Vec<Sorting>) -> Result<Vec<Chat>> {
        let mut inner = self.inner.lock().await;
        for email in sorted.iter().flat_map(Sorting::emails) {
            inner.plans.marks.entry(email.account.clone()).or_default().finish(email, now());
            remember(&mut inner.plans.known_mail, std::slice::from_ref(email));
        }
        let scene = self.look(&mut inner).await?;
        Ok(Sorting::chats(sorted, &inner.chat, &scene.thoughty()))
    }

    /// Gets every calendar that Thoughty may see, and saves the ones that changed. Returns a report for the model.
    async fn sync_calendars(&self) -> Result<String> {
        let calendars = |scene: Scene| scene.thoughty().visible().into_iter().filter(|n| n.calendar_link().is_some()).collect_vec();
        let mut inner = self.inner.lock().await;
        self.pull(&mut inner).await;
        let found = calendars(self.look(&mut inner).await?);
        // Nobody waits for the lock while the calendars answer.
        drop(inner);
        if found.is_empty() {
            return Ok("The user has no calendar links yet. They can add one in the app, under Settings, Calendars.".to_owned());
        }
        let got = join_all(found.iter().map(|n| calendars::get(n.calendar_link().unwrap_or_default()))).await;
        let texts: BTreeMap<&str, Result<String>> = found.iter().map(|n| n.name.as_str()).zip(got).collect();
        let zone = clock::zone().to_string();
        for _ in 0..PUSH_TRIES {
            let mut inner = self.inner.lock().await;
            if !self.pull(&mut inner).await {
                return Err(anyhow!("{}", inner.problem));
            }
            let (mut documents, mut problems) = (BTreeMap::new(), Vec::new());
            for n in calendars(self.look(&mut inner).await?) {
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
                let names = documents.into_keys().join(", ");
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
            // The daily limit on reminders counts the ones from every chat.
            for reminder in done.iter().flat_map(|chat| &chat.reminders) {
                if !inner.chat.reminders.contains(reminder) {
                    inner.chat.reminders.push(reminder.clone());
                }
            }
            me.put_away(&mut inner, done.map(|chat| vec![chat]), "a scheduled chat stopped");
        });
    }

    async fn run_alone(&self, start: impl FnOnce(&Chat, &Thoughty) -> (Chat, ChatEvent)) -> Result<Chat> {
        let mut inner = self.inner.lock().await;
        self.pull(&mut inner).await;
        let scene = self.look(&mut inner).await?;
        let (mut chat, first) = start(&inner.chat, &scene.thoughty());
        let mut event = Some(first);
        while let Some(next) = event.take() {
            let scene = self.look(&mut inner).await?;
            let effects;
            let before = chat.cards.len();
            (chat, effects) = scene.thoughty().step(&chat, next);
            chat = self.save_drafts(chat, before).await;
            for effect in effects {
                match effect {
                    ChatEffect::Remind(reminder) => inner.plans.coming.push(reminder),
                    ChatEffect::CallModel { system, messages, native_tools } => {
                        // Nobody waits for the lock while the model thinks.
                        drop(inner);
                        event = Some(
                            self.ask(
                                Call { system: &system, messages: &messages, tools: Tools::of(native_tools), first_id: chat.messages.len() },
                                &chat.ids,
                                |_| {},
                            )
                            .await,
                        );
                        inner = self.inner.lock().await;
                    }
                    // Only an approval gives these, and nobody can approve in here.
                    ChatEffect::Write(_) | ChatEffect::Schedule(_) | ChatEffect::SaveDraft(_) | ChatEffect::ChangeMail(_) => {}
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
        let due = {
            let settings = self.settings(&inner);
            inner.plans.take_due(&settings, now())
        };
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
            self.alone(&mut inner, |open, thoughty| (thoughty.review_chat(open), thoughty.review()));
        }
        if due.mail {
            self.sort_mail(&mut inner);
        }
        self.show(&inner);
        Ok(())
    }

    /// Runs reminders, reviews and tasks at their times, for as long as the server runs.
    pub async fn keep_time(self: Arc<Self>) {
        // The app can connect before this, because the Git server may be slow or away.
        {
            let mut inner = self.inner.lock().await;
            self.pull(&mut inner).await;
            self.show(&inner);
        }
        loop {
            if let Err(e) = self.tick().await {
                tracing::error!("can't run what is due: {e:#}");
            }
            tokio::time::sleep(TICK).await;
        }
    }
}
