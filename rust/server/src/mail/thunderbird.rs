//! Reads an account in Thunderbird. The thunderbird-cli bridge gives its add-on a small HTTP address, which
//! its own MCP server uses too. See https://github.com/vitalio-sh/thunderbird-cli.

use anyhow::{Context, Result, anyhow, bail};
use orgzly::DateTime;
use reqwest::Client;
use rules::thoughty::{Draft, Email};
use serde_json::{Value, json};

use super::{MOST_FOUND, local, moment};

const MOST: usize = 200;

#[derive(Debug)]
pub struct Thunderbird {
    http: Client,
    url: String,
    address: String,
    token: Option<String>,
}

fn text(value: &Value) -> String {
    match value {
        Value::Array(all) => all.iter().map(text).collect::<Vec<_>>().join(", "),
        _ => value.as_str().unwrap_or_default().to_owned(),
    }
}

fn email(m: &Value) -> Email {
    let date = chrono::DateTime::parse_from_rfc3339(m["date"].as_str().unwrap_or_default()).ok();
    Email {
        id: text(&m["headerMessageId"]).trim_matches(['<', '>']).to_owned(),
        from: text(&m["author"]),
        to: text(&m["recipients"]),
        subject: text(&m["subject"]),
        date: date.and_then(|d| local(d.to_utc())),
        ..Email::default()
    }
}

fn emails(found: &Value) -> Result<Vec<Email>> {
    Ok(found["messages"].as_array().context("Thunderbird's answer has no emails in it")?.iter().map(email).collect())
}

impl Thunderbird {
    pub fn new(url: &str, address: String, token: Option<String>) -> Result<Thunderbird> {
        Ok(Thunderbird { http: Client::builder().build()?, url: url.trim_end_matches('/').to_owned(), address, token })
    }

    /// Asks the bridge. Give a body for a POST.
    async fn ask(&self, path: &str, body: Option<Value>) -> Result<Value> {
        let url = format!("{}{path}", self.url);
        let mut request = match body {
            Some(body) => self.http.post(url).header("Content-Type", "application/json").body(body.to_string()),
            None => self.http.get(url),
        };
        if let Some(token) = &self.token {
            request = request.bearer_auth(token);
        }
        let response = request.send().await.map_err(|e| anyhow!("can't reach the Thunderbird bridge. Check that tb-bridge runs: {}", e.without_url()))?;
        let status = response.status();
        let answer: Value = serde_json::from_str(&response.text().await?).with_context(|| format!("the Thunderbird bridge answered {status} without JSON"))?;
        // The add-on also reports some problems with a good status.
        if let Some(problem) = answer["error"].as_str() {
            bail!(match answer["code"].as_str().unwrap_or_default() {
                "EXTENSION_DISCONNECTED" => "Thunderbird isn't running, or its add-on is off".to_owned(),
                "AUTH_REQUIRED" => "the Thunderbird bridge refused the password".to_owned(),
                _ => format!("Thunderbird said: {problem}"),
            });
        }
        if !status.is_success() {
            bail!("the Thunderbird bridge answered {status}");
        }
        Ok(answer)
    }

    /// The account's id in Thunderbird.
    async fn account(&self) -> Result<String> {
        let accounts = self.ask("/accounts", None).await?;
        let is_own = |a: &&Value| a["identities"].as_array().into_iter().flatten().any(|i| text(&i["email"]).eq_ignore_ascii_case(&self.address));
        let own = accounts.as_array().into_iter().flatten().find(is_own);
        Ok(text(&own.with_context(|| format!("Thunderbird has no account with the address {}", self.address))?["id"]))
    }

    async fn inbox(&self) -> Result<String> {
        let account = self.account().await?;
        if account.contains(['/', '?', '#', '\\']) {
            bail!("Thunderbird gave the account an unknown name");
        }
        let folders = self.ask(&format!("/accounts/{account}/folders"), None).await?;
        let is_inbox = |f: &&Value| {
            f["type"] == "inbox" || f["specialUse"].as_array().is_some_and(|u| u.contains(&"inbox".into())) || text(&f["path"]).eq_ignore_ascii_case("/inbox")
        };
        Ok(text(&folders.as_array().into_iter().flatten().find(is_inbox).context("this account has no inbox in Thunderbird")?["id"]))
    }

    pub async fn since(&self, at: DateTime) -> Result<Vec<Email>> {
        let ask = json!({ "folderId": self.inbox().await?, "fromDate": moment(at)?.to_utc().to_rfc3339(), "limit": MOST });
        emails(&self.ask("/messages/search", Some(ask)).await?)
    }

    pub async fn find(&self, words: &str) -> Result<Vec<Email>> {
        if words.is_empty() {
            return emails(&self.ask("/messages/search", Some(json!({ "folderId": self.inbox().await?, "limit": MOST_FOUND }))).await?);
        }
        emails(&self.ask("/messages/search", Some(json!({ "accountId": self.account().await?, "query": words, "limit": MOST_FOUND }))).await?)
    }

    /// Thunderbird's number for an email. It can change when Thunderbird restarts, so never keep it.
    async fn number(&self, id: &str) -> Result<u64> {
        let found =
            self.ask("/messages/search", Some(json!({ "accountId": self.account().await?, "headerMessageId": id, "includeJunk": true, "limit": 1 }))).await?;
        found["messages"][0]["id"].as_u64().context("Thunderbird can't find this email any more")
    }

    pub async fn read(&self, id: &str) -> Result<String> {
        Ok(text(&self.ask(&format!("/messages/{}", self.number(id).await?), None).await?["parts"]["text"]))
    }

    pub async fn save_draft(&self, draft: &Draft) -> Result<()> {
        // The add-on saves a draft unless "send" is there. This code never writes that word.
        let done = match &draft.reply_to {
            Some(id) => self.ask("/reply", Some(json!({ "messageId": self.number(id).await?, "body": draft.text, "replyAll": false, "draft": true }))).await?,
            None => {
                let new = json!({ "to": draft.to, "subject": draft.subject, "body": draft.text, "identityId": self.address, "draft": true });
                self.ask("/compose", Some(new)).await?
            }
        };
        if done["action"] != "draft_saved" {
            bail!("Thunderbird didn't say that it saved the draft");
        }
        Ok(())
    }
}
