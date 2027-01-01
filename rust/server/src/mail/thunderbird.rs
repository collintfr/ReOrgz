//! Reads an account in Thunderbird, through our own add-on. See `bridge.rs` and the `addon` folder.

use std::path::PathBuf;

use anyhow::{Context, Result};
use itertools::Itertools;
use mail_parser::decoders::html::html_to_text;
use orgzly::{Date, DateTime, Time};
use rules::thoughty::{Draft, Email, MailChange, Search};
use serde::Deserialize;
use serde::de::DeserializeOwned;
use serde_json::{Value, json};

use crate::bridge;
use crate::clock::{local, moment};

use super::{LISTEN, Sent, people};

const MOST: usize = 200;

#[derive(Clone, Debug)]
pub struct Thunderbird {
    pub socket: PathBuf,
    pub address: String,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Found {
    id: String,
    from: String,
    to: String,
    subject: String,
    is_read: bool,
    date: chrono::DateTime<chrono::Utc>,
}

#[derive(Deserialize)]
struct Wrote {
    id: String,
    date: chrono::DateTime<chrono::Utc>,
    to: Vec<String>,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Opened {
    is_read: bool,
    parts: Vec<Part>,
}

#[derive(Deserialize)]
struct Part {
    kind: String,
    text: String,
}

impl Thunderbird {
    async fn ask<T: DeserializeOwned>(&self, mut question: Value) -> Result<T> {
        question["address"] = self.address.clone().into();
        serde_json::from_value(bridge::ask(&self.socket, &question).await?).context("the ReOrgz add-on is another version. Update it")
    }

    async fn emails(&self, question: Value) -> Result<Vec<Email>> {
        let found: Vec<Found> = self.ask(question).await?;
        let email =
            |m: Found| Email { id: m.id, from: m.from, to: m.to, subject: m.subject, date: local(m.date), is_read: Some(m.is_read), ..Email::default() };
        Ok(found.into_iter().map(email).collect())
    }

    pub async fn since(&self, at: DateTime) -> Result<Vec<Email>> {
        self.emails(json!({ "ask": "find", "since": moment(at)?.to_utc().to_rfc3339(), "most": MOST })).await
    }

    pub async fn find(&self, search: &Search, most: usize) -> Result<Vec<Email>> {
        let start = |day: Date| Ok::<_, anyhow::Error>(moment(day.at(Time::MIDNIGHT))?.to_utc().to_rfc3339());
        let since = search.from.map(start).transpose()?;
        let until = search.to.and_then(|d| d.plus_days(1)).map(start).transpose()?;
        let everywhere = !search.is_inbox();
        self.emails(json!({
            "ask": "find", "words": search.words, "people": search.people, "unread": search.unread, "since": since, "until": until, "everywhere": everywhere, "most": most,
        }))
        .await
    }

    pub async fn sent(&self, since: DateTime) -> Result<Vec<Sent>> {
        let found: Vec<Wrote> = self.ask(json!({ "ask": "sent", "since": moment(since)?.to_utc().to_rfc3339() })).await?;
        Ok(found.into_iter().filter_map(|m| Some(Sent { id: m.id, at: local(m.date)?, to: m.to.iter().flat_map(|t| people(t)).collect() })).collect())
    }

    /// How often new email came in since Thunderbird started, once that differs from `seen`.
    pub async fn wait(&self, seen: Option<u64>) -> Result<u64> {
        tokio::time::timeout(LISTEN, self.ask(json!({ "ask": "wait", "seen": seen }))).await.unwrap_or_else(|_| Ok(seen.unwrap_or_default()))
    }

    pub async fn folders(&self) -> Result<Vec<String>> {
        self.ask(json!({ "ask": "folders" })).await
    }

    pub async fn change(&self, change: &MailChange) -> Result<()> {
        let emails: Vec<&str> = change.emails.iter().map(|e| e.id.as_str()).collect();
        self.ask::<bool>(json!({ "ask": "change", "emails": emails, "read": change.read, "folder": change.folder })).await.map(drop)
    }

    /// The text, and whether the user has read it.
    pub async fn read(&self, id: &str) -> Result<(String, bool)> {
        let Opened { is_read, parts } = self.ask(json!({ "ask": "read", "email": id })).await?;
        let of = |kind: &str| parts.iter().filter(|p| p.kind == kind).map(|p| &p.text).join("\n");
        // An email often holds the same text twice, as plain text and as a web page.
        let plain = of("text/plain");
        Ok((if plain.trim().is_empty() { html_to_text(&of("text/html")) } else { plain }, is_read))
    }

    pub async fn save_draft(&self, draft: &Draft) -> Result<()> {
        let question = match &draft.reply_to {
            Some(id) => json!({ "ask": "reply", "email": id, "text": draft.text }),
            None => json!({ "ask": "write", "to": draft.to, "subject": draft.subject, "text": draft.text }),
        };
        self.ask::<bool>(question).await.map(drop)
    }
}
