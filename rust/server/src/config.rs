//! The settings file. It names the files that hold secrets, but never holds a secret itself.

use std::net::SocketAddr;
use std::path::{Path, PathBuf};

use anyhow::{Context, Result, bail};
use rules::thoughty::Settings;
use serde::Deserialize;

/// A shorter one is too easy to guess.
const LEAST_TOKEN: usize = 24;

#[derive(Clone, Debug, Deserialize)]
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
    /// The key for the model's service, if it needs one.
    pub model_key_file: Option<PathBuf>,
    /// The same settings as on Thoughty's page in the app. Each one is optional.
    #[serde(default)]
    pub thoughty: toml::Table,
}

#[derive(Clone, Debug, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Git {
    pub url: String,
    #[serde(default = "main_branch")]
    pub branch: String,
    pub ssh_key_file: Option<PathBuf>,
    /// For an address that starts with https.
    pub user: Option<String>,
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
