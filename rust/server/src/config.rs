//! The settings file. It names the files that hold secrets, but never holds a secret itself.

use std::collections::BTreeMap;
use std::net::SocketAddr;
use std::path::{Path, PathBuf};

use anyhow::{Context, Result, bail};
use rules::thoughty::Settings;
use serde::{Deserialize, Serialize};

use crate::mail::{Account, Accounts, Mailbox};
use crate::model::Model;
use crate::phone_git::PhoneGit;
use crate::sign_in::{SignIns, Way};

/// A shorter one is too easy to guess.
const LEAST_TOKEN: usize = 24;

#[derive(Clone, Debug, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Config {
    /// Where the app connects. By default, only programs on the same machine can.
    #[serde(default = "here")]
    pub listen: SocketAddr,
    /// The server keeps its chats and its copy of the notes here.
    pub data: PathBuf,
    /// The app shows this token to sign in.
    pub token_file: PathBuf,
    pub git: Git,
    /// Lets the app sync with the repository on this machine.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub phone_git: Option<PhoneGit>,
    /// The key for the model's service, if it needs one.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub model_key_file: Option<PathBuf>,
    /// The email accounts that Thoughty may read, each with a name.
    #[serde(default, skip_serializing_if = "BTreeMap::is_empty")]
    pub mail: BTreeMap<String, Mailbox>,
    /// How to sign in to an email account from the app, for each account that this server runs itself.
    #[serde(default, skip_serializing_if = "BTreeMap::is_empty")]
    pub sign_in: BTreeMap<String, Way>,
    /// The folder of noVNC, which shows a hidden screen in the app.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub novnc: Option<PathBuf>,
    /// Thoughty's settings. docs/SERVER.md lists them. Each one is optional.
    #[serde(default)]
    pub thoughty: toml::Table,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Git {
    pub url: String,
    #[serde(default = "main_branch")]
    pub branch: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub ssh_key_file: Option<PathBuf>,
    /// For an address that starts with https.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub user: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub password_file: Option<PathBuf>,
}

fn here() -> SocketAddr {
    SocketAddr::from(([127, 0, 0, 1], 8630))
}

fn main_branch() -> String {
    "main".to_owned()
}

/// Reads a secret, without the line end that editors add.
pub fn secret(file: &Path) -> Result<String> {
    let text = std::fs::read_to_string(file).with_context(|| format!("can't read {}", file.display()))?;
    Ok(text.trim().to_owned())
}

impl Config {
    pub fn read(file: &Path) -> Result<Config> {
        let text = std::fs::read_to_string(file).with_context(|| format!("can't read {}", file.display()))?;
        toml::from_str(&text).with_context(|| format!("{} isn't valid", file.display()))
    }

    pub fn token(&self) -> Result<String> {
        let token = secret(&self.token_file)?;
        if token.len() < LEAST_TOKEN {
            bail!("the token in {} is too short. Use at least {LEAST_TOKEN} characters, such as from: openssl rand -hex 32", self.token_file.display());
        }
        Ok(token)
    }

    pub fn model(&self) -> Result<Model> {
        let settings = self.thoughty()?;
        let key = self.model_key_file.as_deref().map(secret).transpose()?.unwrap_or_default();
        Model::new(&settings.url, &settings.model, key)
    }

    pub fn mail(&self) -> Accounts {
        let account = |(name, mailbox): (&String, &Mailbox)| Account::new(name, mailbox, self.sign_in.contains_key(name));
        Accounts(self.mail.iter().map(account).collect())
    }

    pub fn sign_ins(&self) -> SignIns {
        let addresses = self.mail().0.into_iter().map(|account| (account.name, account.address)).collect();
        SignIns::new(self.sign_in.clone(), addresses, self.novnc.clone().unwrap_or_default())
    }

    pub fn thoughty(&self) -> Result<Settings> {
        let known = serde_json::to_value(Settings::default())?;
        if let Some(name) = self.thoughty.keys().find(|k| known.get(k).is_none()) {
            bail!("Thoughty has no setting named \"{name}\"");
        }
        let settings: Settings = self.thoughty.clone().try_into().context("a setting for Thoughty isn't valid")?;
        if settings.model.is_empty() {
            bail!("the settings name no model. Set \"model\" under [thoughty]");
        }
        Ok(settings)
    }
}
