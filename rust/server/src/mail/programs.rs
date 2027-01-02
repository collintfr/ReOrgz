//! Proton Mail Bridge and Thunderbird, if this server runs them. The user signs in to accounts there, and the
//! server reads every account that they have.

use std::collections::BTreeMap;
use std::path::PathBuf;
use std::time::Duration;

use anyhow::{Context, Result, bail};
use rules::programs::{Download, MailProgram, ProgramState, bridge_accounts, bridge_download, shown};
use serde::{Deserialize, Serialize};
use serde_json::json;
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::UnixStream;

use super::imap::{Imap, Password};
use super::thunderbird::Thunderbird;
use super::{Account, Reach};
use crate::bridge;

/// Bridge starts first, which takes a while.
const PATIENCE: Duration = Duration::from_secs(100);
const SOON: Duration = Duration::from_secs(10);
const READY: &str = ">>>";

#[derive(Clone, Debug, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields, default)]
pub struct Programs {
    #[serde(skip_serializing_if = "Option::is_none")]
    pub proton: Option<Bridge>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub thunderbird: Option<Screen>,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Bridge {
    /// The socket file where Bridge asks its questions.
    pub questions: PathBuf,
    /// What Bridge says about its accounts. The file is missing while Bridge starts.
    pub accounts: PathBuf,
    /// The lines about the download from its log.
    pub progress: PathBuf,
    /// The certificate that Bridge made for itself.
    pub certificate: PathBuf,
    #[serde(default = "super::proton")]
    pub port: u16,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Screen {
    /// The hidden screen, over VNC.
    pub screen: PathBuf,
    /// Where the add-on's program waits.
    pub socket: PathBuf,
}

/// What one program says now. It has no accounts to tell while it starts.
pub struct Look {
    pub state: ProgramState,
    pub accounts: Option<Vec<Account>>,
}

impl Programs {
    /// Asks each program. `names` gives the user's own names for addresses.
    pub async fn look(&self, names: &BTreeMap<String, String>) -> Vec<Look> {
        let mut looks = Vec::new();
        if let Some(it) = &self.proton {
            let accounts = it.accounts(names);
            let log = std::fs::read_to_string(&it.progress).unwrap_or_default();
            let download = if accounts.as_ref().is_some_and(|a| !a.is_empty()) { bridge_download(&log) } else { Download::Unknown };
            looks.push(look(MailProgram::Proton, accounts, download));
        }
        if let Some(it) = &self.thunderbird {
            let accounts = tokio::time::timeout(SOON, it.accounts(names)).await.ok().and_then(Result::ok);
            looks.push(look(MailProgram::Thunderbird, accounts, Download::Unknown));
        }
        looks
    }

    /// Takes an account out of Bridge. The mailbox at Proton stays as it is.
    pub async fn sign_out(&self, account: &Account) -> Result<()> {
        let bridge = self.proton.as_ref().filter(|_| account.program == Some(MailProgram::Proton));
        let bridge = bridge.context("you can only sign out of Proton from here. For the others, use their own window")?;
        tokio::time::timeout(PATIENCE, bridge.sign_out(&account.signed_in_as)).await.context("Proton Mail Bridge takes too long to answer")?
    }
}

fn look(program: MailProgram, accounts: Option<Vec<Account>>, download: Download) -> Look {
    Look { state: ProgramState { program, is_ready: accounts.is_some(), download }, accounts }
}

fn named(names: &BTreeMap<String, String>, address: &str) -> String {
    names.get(&address.to_lowercase()).cloned().unwrap_or_else(|| address.to_owned())
}

impl Screen {
    async fn accounts(&self, names: &BTreeMap<String, String>) -> Result<Vec<Account>> {
        let addresses: Vec<String> = serde_json::from_value(bridge::ask(&self.socket, &json!({ "ask": "accounts" })).await?)?;
        let account = |address: String| Account {
            name: named(names, &address),
            program: Some(MailProgram::Thunderbird),
            signed_in_as: address.clone(),
            address: address.clone(),
            reach: Reach::Thunderbird(Thunderbird { socket: self.socket.clone(), address }),
        };
        Ok(addresses.into_iter().map(account).collect())
    }
}

impl Bridge {
    fn accounts(&self, names: &BTreeMap<String, String>) -> Option<Vec<Account>> {
        let all = bridge_accounts(&std::fs::read_to_string(&self.accounts).ok()?)?;
        let account = |signed_in_as: &str, address: String, password: Password| Account {
            name: named(names, &address),
            program: Some(MailProgram::Proton),
            signed_in_as: signed_in_as.to_owned(),
            address: address.clone(),
            reach: Reach::Imap(Imap {
                user: address.clone(),
                address,
                host: super::here(),
                port: self.port,
                certificate: Some(self.certificate.clone()),
                password,
            }),
        };
        let mut found = Vec::new();
        for it in all {
            if it.addresses.is_empty() {
                found.push(account(&it.name, it.name.clone(), Password::SignedOut));
            }
            found.extend(it.addresses.into_iter().map(|(address, password)| account(&it.name, address, Password::Known(password))));
        }
        Some(found)
    }

    async fn sign_out(&self, name: &str) -> Result<()> {
        let stream = UnixStream::connect(&self.questions).await.context("Proton Mail Bridge isn't running, or its sign-in page is open")?;
        let mut talk = Talk { stream, said: Vec::new() };
        talk.until(|line| line == READY).await?;
        // With one account, Bridge takes that one, whatever name it gets. So check which one it asks about.
        let line = talk.say(&format!("delete {name}")).await?;
        let is_right = line.contains(&format!("remove account {name}?"));
        if line != READY {
            let said = talk.say(if is_right { "yes" } else { "no" }).await?;
            if said != READY {
                bail!("Proton Mail Bridge asked something new: {said}");
            }
        }
        if !is_right {
            bail!("Proton Mail Bridge doesn't know the account {name} any more");
        }
        let said = shown(&String::from_utf8_lossy(&talk.said));
        if let Some(problem) = said.lines().find(|l| l.starts_with("Cannot delete")) {
            bail!("Proton Mail Bridge said: {}", problem.trim());
        }
        // Bridge saves its work when it closes.
        talk.stream.write_all(b"exit\n").await?;
        _ = tokio::time::timeout(SOON, talk.stream.read_to_end(&mut Vec::new())).await;
        Ok(())
    }
}

/// A talk with Bridge, over its command line.
struct Talk {
    stream: UnixStream,
    /// Everything since the last answer.
    said: Vec<u8>,
}

impl Talk {
    /// Waits for a line that fits, and returns it.
    async fn until(&mut self, fits: impl Fn(&str) -> bool) -> Result<String> {
        loop {
            let mut part = [0; 4096];
            let count = self.stream.read(&mut part).await?;
            if count == 0 {
                bail!("Proton Mail Bridge closed before it was done");
            }
            self.said.extend(&part[..count]);
            let text = shown(&String::from_utf8_lossy(&self.said));
            let line = text.lines().next_back().unwrap_or_default().trim();
            if fits(line) {
                return Ok(line.to_owned());
            }
        }
    }

    /// Types a line, and waits for the next question. Bridge first shows what it got, and then a new line.
    async fn say(&mut self, text: &str) -> Result<String> {
        self.said.clear();
        // Bridge shows a question just before it starts to listen.
        tokio::time::sleep(Duration::from_millis(200)).await;
        self.stream.write_all(format!("{text}\n").as_bytes()).await?;
        while !self.said.contains(&b'\n') {
            self.until(|_| true).await?;
        }
        let is_question = |line: &str| line == READY || line.ends_with("yes/no:");
        let text = shown(&String::from_utf8_lossy(&self.said));
        let line = text.lines().next_back().unwrap_or_default().trim();
        if !text.ends_with('\n') && is_question(line) { Ok(line.to_owned()) } else { self.until(is_question).await }
    }
}
