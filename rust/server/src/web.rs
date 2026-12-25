//! What the app can ask over the network. Every request needs the token.

use std::convert::Infallible;
use std::sync::Arc;

use anyhow::Result;
use axum::extract::{Request, State as Shared};
use axum::http::{StatusCode, header};
use axum::middleware::{Next, from_fn_with_state};
use axum::response::sse::{Event, KeepAlive, Sse};
use axum::response::{IntoResponse, Response};
use axum::routing::{get, post, put};
use axum::{Json, Router};
use futures_util::{Stream, stream};
use rules::link::{Act, Phone, ServerState};
use serde_json::json;
use subtle::ConstantTimeEq;
use tokio::sync::broadcast::error::RecvError;

use crate::runner::{News, Runner};

pub fn routes(runner: Arc<Runner>, token: String) -> Router {
    Router::new()
        .route("/v1/state", get(state))
        .route("/v1/live", get(live))
        .route("/v1/act", post(act))
        .route("/v1/phone", put(phone))
        .with_state(runner)
        .layer(from_fn_with_state(Arc::<str>::from(token), check))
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
