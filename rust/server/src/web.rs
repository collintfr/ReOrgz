//! What the app can ask over the network. Every request needs the token.

use std::convert::Infallible;
use std::sync::Arc;
use std::time::Duration;

use anyhow::Result;
use axum::extract::{Path, Request, State as Shared};
use axum::http::{HeaderMap, StatusCode, header};
use axum::middleware::{Next, from_fn_with_state};
use axum::response::sse::{Event, KeepAlive, Sse};
use axum::response::{IntoResponse, Response};
use axum::routing::{get, post, put};
use axum::{Json, Router};
use futures_util::{Stream, stream};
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
        .route("/v1/phone", put(phone))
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

fn answer(result: Result<Arc<ServerState>>) -> Response {
    match result {
        Ok(state) => Json(&*state).into_response(),
        Err(e) => {
            tracing::warn!("{e:#}");
            problem(StatusCode::BAD_GATEWAY, &e.to_string())
        }
    }
}

async fn state(Shared(runner): Shared<Arc<Runner>>) -> Response {
    Json(&*runner.state().await).into_response()
}

async fn act(Shared(runner): Shared<Arc<Runner>>, Json(act): Json<Act>) -> Response {
    // A phone that loses its connection must not stop a commit halfway.
    answer(tokio::spawn(async move { runner.act(act).await }).await.unwrap_or_else(|e| Err(e.into())))
}

async fn phone(Shared(runner): Shared<Arc<Runner>>, Json(phone): Json<Phone>) -> Response {
    answer(runner.set_phone(phone).await)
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
    match phones.add(&given.key, host).await {
        Ok(place) => Json(place).into_response(),
        Err(e) => {
            tracing::warn!("{e:#}");
            problem(StatusCode::BAD_REQUEST, &e.to_string())
        }
    }
}

/// Opens the page where the user signs in to an email account.
async fn sign_in(Shared((runner, sign_ins)): Shared<(Arc<Runner>, SignIns)>, Path(program): Path<MailProgram>) -> Response {
    match sign_ins.open(program, &runner.addresses(program)) {
        Ok(path) => Json(json!({ "path": path })).into_response(),
        Err(e) => problem(StatusCode::NOT_FOUND, &e.to_string()),
    }
}

fn event(news: &News) -> Event {
    let event = match news {
        News::State(state) => Event::default().event("state").json_data(&**state),
        News::Typing(text) => Event::default().event("typing").json_data(text),
    };
    event.expect("the state always fits in JSON")
}

/// The state now, and then each change as it happens.
async fn live(Shared(runner): Shared<Arc<Runner>>) -> Sse<impl Stream<Item = Result<Event, Infallible>>> {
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
    Sse::new(stream).keep_alive(KeepAlive::default())
}
