//! Lets the user sign in to an email account from the app. The server shows a page with the window of the real
//! Thunderbird, or with the questions of Proton Mail Bridge, and passes on what the user types. It keeps none of it.

use std::path::PathBuf;
use std::sync::{Arc, Mutex, PoisonError};
use std::time::Duration;

use anyhow::{Context, Result, anyhow};
use axum::extract::ws::{Message, WebSocket, WebSocketUpgrade};
use axum::extract::{Path, State};
use axum::http::{StatusCode, header};
use axum::response::{IntoResponse, Response};
use axum::routing::get;
use axum::{Json, Router};
use rules::programs::MailProgram;
use serde_json::json;
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::UnixStream;
use tokio::sync::Notify;
use tokio::time::Instant;
use tower_http::services::ServeDir;

/// A sign-in with a code from another device takes a while.
const OPEN_FOR: Duration = Duration::from_secs(10 * 60);

/// Where the user signs in: a socket file, and what it speaks.
#[derive(Clone, Debug)]
pub enum Way {
    /// A hidden screen, over VNC.
    Screen(PathBuf),
    /// Plain questions and answers.
    Text(PathBuf),
}

/// One sign-in at a time. A new one closes the page of the one before.
struct Open {
    ticket: String,
    /// The address to fill in, or empty.
    address: String,
    way: Way,
    until: Instant,
}

#[derive(Clone)]
pub struct SignIns(Arc<Inner>);

struct Inner {
    ways: Vec<(MailProgram, Way)>,
    /// The addresses that the settings name.
    wanted: Vec<(MailProgram, String)>,
    novnc: PathBuf,
    open: Mutex<Option<Open>>,
    left: Notify,
}

impl SignIns {
    pub fn new(ways: Vec<(MailProgram, Way)>, wanted: Vec<(MailProgram, String)>, novnc: PathBuf) -> SignIns {
        SignIns(Arc::new(Inner { ways, wanted, novnc, open: Mutex::default(), left: Notify::new() }))
    }

    /// Opens the page of a program, and returns its path. The path is a secret that works for a few minutes.
    /// `known` holds the addresses that are signed in already, so the page suggests another one.
    pub fn open(&self, program: MailProgram, known: &[String]) -> Result<String> {
        let way = self.0.ways.iter().find(|(p, _)| *p == program).context("this server doesn't run that email program")?.1.clone();
        let is_new = |address: &String| !known.iter().any(|k| k.eq_ignore_ascii_case(address));
        let address = self.0.wanted.iter().find(|(p, a)| *p == program && is_new(a)).map(|(_, a)| a.clone()).unwrap_or_default();
        let mut bytes = [0; 32];
        getrandom::fill(&mut bytes).map_err(|e| anyhow!("can't make a random address: {e}"))?;
        let ticket: String = bytes.iter().map(|b| format!("{b:02x}")).collect();
        let path = format!("/sign-in/{ticket}/");
        *self.0.open.lock().unwrap_or_else(PoisonError::into_inner) = Some(Open { ticket, address, way, until: Instant::now() + OPEN_FOR });
        Ok(path)
    }

    /// Waits until the user leaves a sign-in page.
    pub async fn left(&self) {
        self.0.left.notified().await;
    }

    fn find(&self, ticket: &str) -> Option<(Way, Instant)> {
        let open = self.0.open.lock().unwrap_or_else(PoisonError::into_inner);
        open.as_ref().filter(|o| o.ticket == ticket && o.until > Instant::now()).map(|o| (o.way.clone(), o.until))
    }

    /// The address to fill in on the page of this ticket.
    fn address(&self, ticket: &str) -> Option<String> {
        self.find(ticket)?;
        self.0.open.lock().unwrap_or_else(PoisonError::into_inner).as_ref().map(|o| o.address.clone())
    }

    /// These need no token, because the ticket in the path is one.
    pub fn routes(&self) -> Router {
        Router::new()
            .route("/sign-in/{ticket}/", get(page))
            .route("/sign-in/{ticket}/{file}", get(part))
            .route("/sign-in/{ticket}/socket", get(socket))
            .route("/sign-in/{ticket}/account", get(account))
            .nest_service("/novnc", ServeDir::new(&self.0.novnc))
            .with_state(self.clone())
    }
}

fn gone() -> Response {
    (StatusCode::NOT_FOUND, "This page has closed. Go back, and choose Sign in again.").into_response()
}

fn file(kind: &'static str, text: &'static str) -> Response {
    let headers = [
        (header::CONTENT_TYPE, kind),
        (header::CACHE_CONTROL, "no-store"),
        (header::REFERRER_POLICY, "no-referrer"),
        // The page runs only its own code, and talks only to this server.
        (
            header::CONTENT_SECURITY_POLICY,
            "default-src 'none'; script-src 'self'; connect-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; frame-ancestors 'none'",
        ),
    ];
    (headers, text).into_response()
}

async fn page(State(all): State<SignIns>, Path(ticket): Path<String>) -> Response {
    match all.find(&ticket) {
        Some((Way::Screen(_), _)) => file("text/html; charset=utf-8", include_str!("../page/screen.html")),
        Some((Way::Text(_), _)) => file("text/html; charset=utf-8", include_str!("../page/text.html")),
        None => gone(),
    }
}

async fn part(State(all): State<SignIns>, Path((ticket, name)): Path<(String, String)>) -> Response {
    match name.as_str() {
        _ if all.find(&ticket).is_none() => gone(),
        "screen.js" => file("text/javascript", include_str!("../page/screen.js")),
        "text.js" => file("text/javascript", include_str!("../page/text.js")),
        "page.css" => file("text/css", include_str!("../page/page.css")),
        _ => gone(),
    }
}

/// What the page fills in for the user.
async fn account(State(all): State<SignIns>, Path(ticket): Path<String>) -> Response {
    all.address(&ticket).map_or_else(gone, |address| Json(json!({ "address": address })).into_response())
}

async fn socket(State(all): State<SignIns>, Path(ticket): Path<String>, upgrade: WebSocketUpgrade) -> Response {
    let Some((Way::Screen(path) | Way::Text(path), until)) = all.find(&ticket) else { return gone() };
    let Ok(stream) = UnixStream::connect(&path).await else {
        tracing::warn!("can't reach {}", path.display());
        return (StatusCode::BAD_GATEWAY, "The email program isn't running.").into_response();
    };
    upgrade.on_upgrade(async move |web| {
        _ = tokio::time::timeout_at(until, pass(&all, &ticket, web, stream)).await;
        all.0.left.notify_one();
    })
}

/// Passes everything on in both directions, until one side stops or another sign-in opens.
async fn pass(all: &SignIns, ticket: &str, mut web: WebSocket, mut stream: UnixStream) -> Result<()> {
    let mut bytes = vec![0; 1 << 16];
    let mut look = tokio::time::interval(Duration::from_secs(1));
    loop {
        tokio::select! {
            message = web.recv() => match message.transpose()? {
                Some(Message::Binary(b)) => stream.write_all(&b).await?,
                Some(Message::Text(t)) => stream.write_all(t.as_bytes()).await?,
                Some(Message::Close(_)) | None => return Ok(()),
                Some(_) => {}
            },
            count = stream.read(&mut bytes) => match count? {
                0 => return Ok(web.send(Message::Close(None)).await?),
                n => web.send(Message::Binary(bytes[..n].to_vec().into())).await?,
            },
            _ = look.tick() => if all.find(ticket).is_none() { return Ok(web.send(Message::Close(None)).await?) },
        }
    }
}
