//! What the app can ask over the network. Every request needs the token.

use std::convert::Infallible;
use std::sync::Arc;
use std::time::Duration;

use anyhow::Result;
use axum::extract::{DefaultBodyLimit, Path, Query, Request, State as Shared};
use axum::http::{HeaderMap, StatusCode, header};
use axum::middleware::{Next, from_fn_with_state};
use axum::response::sse::{Event, KeepAlive, Sse};
use axum::response::{IntoResponse, Response};
use axum::routing::{get, post};
use axum::{Json, Router};
use futures_util::{Stream, stream};
use rules::contacts::{self, ContactChange, PhoneContact};
use rules::link::{Act, Phone, ServerState};
use rules::programs::MailProgram;
use serde::Deserialize;
use serde_json::json;
use subtle::ConstantTimeEq;
use tokio::sync::broadcast::error::RecvError;

use crate::phone_git::Phones;
use crate::runner::{News, Runner};
use crate::sign_in::SignIns;

const SHORT: Duration = Duration::from_secs(3);
const LONG: Duration = Duration::from_secs(60);
/// The most bytes for the phone's whole list of contacts.
const MOST_CONTACTS: usize = 16 << 20;
/// The most contacts for one search in the app.
const MOST_SHOWN: usize = 200;

pub fn routes(runner: Arc<Runner>, token: String, sign_ins: SignIns, phones: Phones) -> Router {
    tokio::spawn(look_after_programs(runner.clone(), sign_ins.clone()));
    let own = Router::new()
        .route("/v1/sign-in/{program}", post(sign_in))
        .with_state((runner.clone(), sign_ins.clone()))
        .merge(Router::new().route("/v1/git", post(git)).with_state(Arc::new(phones)));
    Router::new()
        .route("/v1/state", get(state))
        .route("/v1/live", get(live))
        .route("/v1/act", post(act))
        .route("/v1/phone", get(phone).put(set_phone))
        .route("/v1/contacts", get(find_contacts).post(add_contact).put(phone_contacts).layer(DefaultBodyLimit::max(MOST_CONTACTS)))
        .route("/v1/contacts/{id}", get(contact_mail).post(change_contact))
        .with_state(runner)
        .merge(own)
        .fallback(async || problem(StatusCode::NOT_FOUND, "The server doesn't know this address."))
        .layer(from_fn_with_state(Arc::<str>::from(token), check))
        .merge(sign_ins.routes())
}

/// Lets a request through only with the right token.
async fn check(Shared(token): Shared<Arc<str>>, request: Request, next: Next) -> Response {
    let given = request.headers().get(header::AUTHORIZATION).and_then(|v| v.as_bytes().strip_prefix(b"Bearer ")).unwrap_or_default();
    // This takes as long for a wrong token as for a right one, so the time gives nothing away.
    if bool::from(given.ct_eq(token.as_bytes())) { next.run(request).await } else { problem(StatusCode::UNAUTHORIZED, "The token isn't right.") }
}

fn problem(status: StatusCode, text: &str) -> Response {
    (status, Json(json!({ "problem": text }))).into_response()
}

fn answer(result: Result<impl IntoResponse>, if_not: StatusCode) -> Response {
    result.map_or_else(
        |e| {
            tracing::warn!("{e:#}");
            problem(if_not, &e.to_string())
        },
        IntoResponse::into_response,
    )
}

fn new_state(result: Result<Arc<ServerState>>) -> Response {
    answer(result.map(|state| Json(&*state).into_response()), StatusCode::BAD_GATEWAY)
}

async fn state(Shared(runner): Shared<Arc<Runner>>) -> Response {
    Json(&*runner.state().await).into_response()
}

async fn act(Shared(runner): Shared<Arc<Runner>>, Json(act): Json<Act>) -> Response {
    // A phone that loses its connection must not stop a commit halfway.
    new_state(tokio::spawn(async move { runner.act(act).await }).await.unwrap_or_else(|e| Err(e.into())))
}

async fn phone(Shared(runner): Shared<Arc<Runner>>) -> Response {
    Json(runner.phone().await).into_response()
}

async fn set_phone(Shared(runner): Shared<Arc<Runner>>, Json(phone): Json<Phone>) -> Response {
    new_state(runner.set_phone(phone).await)
}

#[derive(Deserialize)]
struct Wanted {
    #[serde(default)]
    query: String,
}

async fn find_contacts(Shared(runner): Shared<Arc<Runner>>, Query(wanted): Query<Wanted>) -> Response {
    let found = runner.store.all().map(|all| contacts::search(&all, &wanted.query).into_iter().take(MOST_SHOWN).collect::<Vec<_>>());
    answer(found.map(Json), StatusCode::INTERNAL_SERVER_ERROR)
}

#[derive(Deserialize)]
struct Someone {
    name: String,
    address: String,
}

/// Makes a contact for a sender, or finds the one that is there.
async fn add_contact(Shared(runner): Shared<Arc<Runner>>, Json(someone): Json<Someone>) -> Response {
    if !someone.address.contains('@') {
        return problem(StatusCode::BAD_REQUEST, "This isn't an email address.");
    }
    answer(runner.store.add(&someone.name, &someone.address).map(Json), StatusCode::INTERNAL_SERVER_ERROR)
}

/// Takes the phone's contacts. The user chose this in the app.
async fn phone_contacts(Shared(runner): Shared<Arc<Runner>>, Json(all): Json<Vec<PhoneContact>>) -> Response {
    answer(runner.store.set_phone(&all), StatusCode::INTERNAL_SERVER_ERROR)
}

/// The newest email from and to a contact.
async fn contact_mail(Shared(runner): Shared<Arc<Runner>>, Path(id): Path<i64>) -> Response {
    match runner.store.get(id) {
        Ok(contact) => Json(runner.mail_with(&contact).await).into_response(),
        Err(e) => problem(StatusCode::NOT_FOUND, &e.to_string()),
    }
}

async fn change_contact(Shared(runner): Shared<Arc<Runner>>, Path(id): Path<i64>, Json(change): Json<ContactChange>) -> Response {
    answer(runner.store.change(id, &change).map(Json), StatusCode::NOT_FOUND)
}

/// Keeps up with the accounts in the email programs: often while the app is open, and now and then if not.
async fn look_after_programs(runner: Arc<Runner>, sign_ins: SignIns) {
    let mut waited = LONG;
    loop {
        if waited >= LONG || runner.is_busy() {
            runner.look_at_programs().await;
            waited = Duration::ZERO;
        }
        tokio::select! {
            () = sign_ins.left() => runner.signed_in().await,
            () = tokio::time::sleep(SHORT) => waited += SHORT,
        }
    }
}

#[derive(Deserialize)]
struct Key {
    key: String,
}

/// Lets the app sync its notes with the repository.
async fn git(Shared(phones): Shared<Arc<Phones>>, headers: HeaderMap, Json(given): Json<Key>) -> Response {
    let host = headers.get(header::HOST).and_then(|h| h.to_str().ok()).unwrap_or_default();
    answer(phones.add(&given.key, host).await.map(Json), StatusCode::BAD_REQUEST)
}

/// Opens the page where the user signs in to an email account.
async fn sign_in(Shared((runner, sign_ins)): Shared<(Arc<Runner>, SignIns)>, Path(program): Path<MailProgram>) -> Response {
    let path = sign_ins.open(program, &runner.addresses(program));
    answer(path.map(|path| Json(json!({ "path": path }))), StatusCode::NOT_FOUND)
}

fn event(news: &News) -> Event {
    let event = match news {
        News::State(state) => Event::default().event("state").json_data(&**state),
        News::Typing(text) => Event::default().event("typing").json_data(text),
    };
    event.expect("the state always fits in JSON")
}

/// The state now, and then each change as it happens.
#[derive(Deserialize)]
struct Listener {
    /// True if nobody looks at the app now. Then fewer signs of life save the phone's battery.
    #[serde(default)]
    rests: bool,
}

async fn live(Shared(runner): Shared<Arc<Runner>>, Query(listener): Query<Listener>) -> Sse<impl Stream<Item = Result<Event, Infallible>>> {
    let (first, news) = runner.listen().await;
    let start = (Some(News::State(first)), news, runner);
    let stream = stream::unfold(start, |(first, mut news, runner)| async move {
        let next = match first {
            Some(first) => first,
            None => match news.recv().await {
                Ok(next) => next,
                // A slow connection missed something, so start again from the state now.
                Err(RecvError::Lagged(_)) => {
                    let state;
                    (state, news) = runner.listen().await;
                    News::State(state)
                }
                Err(RecvError::Closed) => return None,
            },
        };
        Some((Ok(event(&next)), (None, news, runner)))
    });
    Sse::new(stream).keep_alive(KeepAlive::new().interval(if listener.rests { 2 * LONG } else { 5 * SHORT }))
}
