//! Connects the app to the notes repository when the user pairs it, so that the user copies no key and no address.

use std::path::PathBuf;
use std::time::Duration;

use anyhow::{Context, Result, bail};
use serde::{Deserialize, Serialize};
use tokio::sync::Mutex;

use crate::config::Config;
use crate::files;

/// More phones than anyone has. The oldest key goes first.
const MOST_KEYS: usize = 20;

/// Set when this machine keeps the repository itself.
#[derive(Clone, Debug, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct PhoneGit {
    /// The address for the app. `HOST` stands for the name that the app uses for this machine.
    pub address: String,
    /// The server writes the keys of the phones here.
    pub keys: PathBuf,
    /// The keys that SSH accepts. Another program with more rights copies them, because this server has few.
    pub accepted: PathBuf,
}

/// What the app needs to sync its notes.
#[derive(Debug, Serialize)]
pub struct Place {
    /// Empty if the app can't use the server's own address.
    pub address: String,
    pub branch: String,
    /// True if the app's key works already. Otherwise the user must add it to the Git server.
    pub ready: bool,
}

pub struct Phones {
    git: Option<PhoneGit>,
    url: String,
    branch: String,
    writing: Mutex<()>,
}

/// The kind and the key, without the comment, or `None` if this isn't one plain key. Nothing else may reach SSH's own file.
fn plain(key: &str) -> Option<String> {
    let mut parts = key.split(' ');
    let (kind, text) = (parts.next()?, parts.next()?);
    let is_base64 = !text.is_empty() && text.len() < 1000 && text.bytes().all(|b| b.is_ascii_alphanumeric() || b"+/=".contains(&b));
    (["ssh-ed25519", "ecdsa-sha2-nistp256"].contains(&kind) && is_base64 && !key.contains(['\n', '\r'])).then(|| format!("{kind} {text}"))
}

/// The machine's name, without the port.
fn host(header: &str) -> Option<&str> {
    let name = if header.starts_with('[') { header.split_inclusive(']').next()? } else { header.split(':').next()? };
    let is_safe = !name.is_empty() && !name.starts_with('-') && name.bytes().all(|b| b.is_ascii_alphanumeric() || b".-_[]:".contains(&b));
    is_safe.then_some(name)
}

impl Phones {
    pub fn new(config: &Config) -> Phones {
        Phones { git: config.phone_git.clone(), url: config.git.url.clone(), branch: config.git.branch.clone(), writing: Mutex::default() }
    }

    /// Lets the phone with this key sync, if this machine keeps the notes.
    pub async fn add(&self, key: &str, header: &str) -> Result<Place> {
        let place = |address: String, ready| Place { address, branch: self.branch.clone(), ready };
        let Some(git) = &self.git else {
            // A folder of this machine means nothing to a phone.
            let is_elsewhere = (self.url.contains("://") || self.url.contains('@')) && !self.url.starts_with("file:") && !self.url.contains("localhost");
            return Ok(place(if is_elsewhere { self.url.clone() } else { String::new() }, false));
        };
        let key = plain(key).context("this isn't a public SSH key that the server knows")?;
        let address = git.address.replace("HOST", host(header).context("the app gave no name for this machine")?);
        let _one = self.writing.lock().await;
        let old = std::fs::read_to_string(&git.keys).unwrap_or_default();
        let mut keys: Vec<&str> = old.lines().collect();
        let is_accepted = || std::fs::read_to_string(&git.accepted).is_ok_and(|all| all.lines().any(|l| l.ends_with(&key)));
        // This also writes a known key that SSH doesn't accept yet, because the write starts the other program.
        if !keys.contains(&key.as_str()) || !is_accepted() {
            keys.retain(|k| *k != key);
            keys.push(&key);
            let first = keys.len().saturating_sub(MOST_KEYS);
            files::write_bytes(&git.keys, (keys[first..].join("\n") + "\n").as_bytes())?;
        }
        for _ in 0..100 {
            if is_accepted() {
                return Ok(place(address, true));
            }
            tokio::time::sleep(Duration::from_millis(150)).await;
        }
        bail!("the server couldn't let this phone sync. Run: journalctl -u reorgz-keys")
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_one_plain_key_and_a_plain_name_get_through() {
        assert_eq!(Some("ssh-ed25519 AAAA+/=="), plain("ssh-ed25519 AAAA+/== my phone").as_deref());
        for bad in ["", "ssh-ed25519", "command=\"id\" ssh-ed25519 AAAA", "ssh-ed25519 AAAA\nssh-ed25519 BBBB", "ssh-rsa AAAA", "ssh-ed25519  AAAA"] {
            assert_eq!(None, plain(bad), "{bad}");
        }
        assert_eq!([Some("100.64.0.7"), Some("home"), Some("[::1]")], ["100.64.0.7:8630", "home", "[::1]:8630"].map(host));
        assert_eq!([None; 3], ["", "-oProxy=x", "a b"].map(host));
    }
}
