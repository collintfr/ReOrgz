//! The settings file. It names the files that hold secrets, but never holds a secret itself.

use std::collections::BTreeMap;
use std::net::SocketAddr;
use std::path::{Path, PathBuf};

use anyhow::{Context, Result, bail};
use rules::programs::MailProgram;
use rules::thoughty::Settings;
use serde::{Deserialize, Serialize};

use crate::mail::{Account, Accounts, Mailbox, Programs};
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
    /// Lets Thoughty name each chat. It costs one short request to the model for each new chat.
    #[serde(default = "yes")]
    pub name_chats: bool,
    /// The key for the model's service, if it needs one.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub model_key_file: Option<PathBuf>,
    /// The email accounts that Thoughty may read, each with a name.
    #[serde(default, skip_serializing_if = "BTreeMap::is_empty")]
    pub mail: BTreeMap<String, Mailbox>,
    /// The email programs that this server runs itself. The user signs in to their accounts from the app.
    #[serde(default)]
    pub programs: Programs,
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

fn yes() -> bool {
    true
}

fn main_branch() -> String {
    "main".to_owned()
}

fn text(file: &Path) -> Result<String> {
    std::fs::read_to_string(file).with_context(|| format!("can't read {}", file.display()))
}

/// Reads a secret, without the line end that editors add.
pub fn secret(file: &Path) -> Result<String> {
    Ok(text(file)?.trim().to_owned())
}

impl Config {
    pub fn read(file: &Path) -> Result<Config> {
        let config: Config = toml::from_str(&text(file)?).with_context(|| format!("{} isn't valid", file.display()))?;
        if config.programs.proton.is_none() && config.mail.values().any(|m| matches!(m, Mailbox::Proton { .. })) {
            bail!("this server doesn't run Proton Mail Bridge itself. Use the kind \"imap\" for Proton. docs/SERVER.md says how");
        }
        Ok(config)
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

    /// The program where the user signs in to this account, if the server runs it.
    fn program(&self, mailbox: &Mailbox) -> Option<MailProgram> {
        match mailbox {
            Mailbox::Proton { .. } => Some(MailProgram::Proton),
            Mailbox::Thunderbird { socket: None, .. } if self.programs.thunderbird.is_some() => Some(MailProgram::Thunderbird),
            _ => None,
        }
    }

    /// The accounts that need no program of this server.
    pub fn mail(&self) -> Accounts {
        Accounts(self.mail.iter().filter(|(_, m)| self.program(m).is_none()).filter_map(|(name, m)| Account::new(name, m)).collect())
    }

    /// Every account now, with those in the server's own programs.
    pub async fn all_mail(&self) -> Accounts {
        let mut all = self.mail();
        all.0.extend(self.programs.look(&self.names()).await.into_iter().filter_map(|l| l.accounts).flatten());
        all
    }

    /// The user's own names for the accounts in the server's programs, by address.
    pub fn names(&self) -> BTreeMap<String, String> {
        self.mail.iter().filter(|(_, m)| self.program(m).is_some()).map(|(name, m)| (m.address().to_lowercase(), name.clone())).collect()
    }

    pub fn sign_ins(&self) -> SignIns {
        let proton = self.programs.proton.iter().map(|p| (MailProgram::Proton, Way::Text(p.questions.clone())));
        let thunderbird = self.programs.thunderbird.iter().map(|t| (MailProgram::Thunderbird, Way::Screen(t.screen.clone())));
        let wanted = self.mail.values().filter_map(|m| Some((self.program(m)?, m.address().to_owned()))).collect();
        SignIns::new(proton.chain(thunderbird).collect(), wanted, self.novnc.clone().unwrap_or_default())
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
