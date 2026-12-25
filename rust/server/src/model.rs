//! Talks to any service or local server that accepts the OpenAI chat format.

use std::sync::atomic::{AtomicBool, Ordering};
use std::time::Duration;

use anyhow::Result;
use futures_util::StreamExt;
use reqwest::{Client, StatusCode};
use rules::thoughty::wire::{Collector, error_in, request};
use rules::thoughty::{Message, Reply, Tools};

const TRIES: u32 = 3;
/// A longer line than this can't be part of an answer.
const MOST_BYTES: usize = 16 << 20;

pub struct Model {
    http: Client,
    url: String,
    name: String,
    key: String,
    /// False once the service refuses to count tokens.
    counts: AtomicBool,
}

pub struct Call<'a> {
    pub system: &'a str,
    pub messages: &'a [Message],
    pub tools: Tools,
    /// The number for the first tool call that comes without an id.
    pub first_id: usize,
}

pub enum Answer {
    Good(Reply),
    NoTools,
    Bad(String),
}

fn detail(what: &str, detail: &str) -> String {
    if detail.is_empty() { what.to_owned() } else { format!("{what}\n{detail}") }
}

impl Model {
    pub fn new(url: &str, name: &str, key: String) -> Result<Model> {
        // A local model can take minutes before its first word.
        let http = Client::builder().connect_timeout(Duration::from_secs(20)).read_timeout(Duration::from_secs(300)).build()?;
        Ok(Model { http, url: format!("{}/chat/completions", url.trim().trim_end_matches('/')), name: name.to_owned(), key, counts: AtomicBool::new(true) })
    }

    /// Asks the model, and gives each new piece of text to `on_text`.
    pub async fn ask(&self, call: &Call<'_>, on_text: impl Fn(&str)) -> Answer {
        let mut last = String::new();
        let mut wait = None;
        for attempt in 0..TRIES {
            if attempt > 0 {
                tokio::time::sleep(Duration::from_secs(wait.take().unwrap_or(2 << attempt).clamp(1, 30))).await;
            }
            let counts = self.counts.load(Ordering::Relaxed);
            let mut post = self.http.post(&self.url).header("Content-Type", "application/json");
            if !self.key.is_empty() {
                post = post.bearer_auth(&self.key);
            }
            let response = match post.body(request(&self.name, call.system, call.messages, call.tools, true, counts)).send().await {
                Ok(response) => response,
                Err(e) => {
                    last = detail("The server can't reach the model. Check that it runs, and check its address.", &e.without_url().to_string());
                    continue;
                }
            };
            let status = response.status();
            if status.is_success() {
                match read(response, call.first_id, &on_text).await {
                    Ok(reply) => return Answer::Good(reply),
                    Err(problem) => last = detail("The model stopped before it finished. Try again.", &problem),
                }
                continue;
            }
            let after = response.headers().get("Retry-After").and_then(|v| v.to_str().ok()?.parse().ok());
            let text = response.text().await.unwrap_or_default();
            let why = serde_json::from_str(&text).ok().and_then(|v| error_in(&v)).unwrap_or_else(|| text.chars().take(200).collect());
            let is_refused = matches!(status.as_u16(), 400 | 404 | 422 | 501);
            if is_refused && counts && text.contains("stream_options") {
                self.counts.store(false, Ordering::Relaxed);
                wait = Some(0);
            } else if is_refused && call.tools == Tools::Native && why.to_lowercase().contains("tool") {
                return Answer::NoTools;
            } else if status == StatusCode::TOO_MANY_REQUESTS || status.is_server_error() {
                wait = after;
                last = detail("The model's service is busy. Try again soon.", &why);
            } else {
                let what = match status.as_u16() {
                    401 | 403 => "The model's service refused the key. Check the key on your server.",
                    404 => "The model's service doesn't know this model. Check its name on your server.",
                    _ => "The model's service refused the request.",
                };
                return Answer::Bad(detail(what, &why));
            }
        }
        Answer::Bad(last)
    }
}

async fn read(response: reqwest::Response, first_id: usize, on_text: &impl Fn(&str)) -> Result<Reply, String> {
    let mut collector = Collector::default();
    // Some servers ignore the request to stream and answer in one piece.
    let mut whole = String::new();
    let mut take = |line: &[u8]| {
        let line = String::from_utf8_lossy(line);
        if line.starts_with("data:") { on_text(&collector.line(&line)) } else { whole += &line }
    };
    let mut rest: Vec<u8> = Vec::new();
    let mut pieces = response.bytes_stream();
    while let Some(piece) = pieces.next().await {
        let piece = piece.map_err(|e| e.without_url().to_string())?;
        // Only the new part can hold a line end, so a long line isn't read again and again.
        let mut from = 0;
        while let Some(end) = piece[from..].iter().position(|b| *b == b'\n').map(|i| from + i) {
            rest.extend_from_slice(&piece[from..end]);
            take(&rest);
            rest.clear();
            from = end + 1;
        }
        rest.extend_from_slice(&piece[from..]);
        if rest.len() > MOST_BYTES {
            return Err("The answer is too long.".to_owned());
        }
    }
    take(&rest);
    if whole.trim_start().starts_with('{') {
        on_text(&collector.line(&whole));
    }
    match collector.error.take() {
        Some(problem) => Err(problem),
        None => Ok(collector.reply(first_id)),
    }
}
