//! The email programs that the server runs, and what they say about their accounts.

use std::collections::BTreeMap;

use serde::{Deserialize, Serialize};

/// A program that the server runs, where the user signs in to email accounts.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[cfg_attr(feature = "phone", derive(uniffi::Enum))]
#[serde(rename_all = "camelCase")]
pub enum MailProgram {
    Proton,
    Thunderbird,
}

/// How much of the email is on the server.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
#[cfg_attr(feature = "phone", derive(uniffi::Enum))]
#[serde(tag = "is", rename_all = "camelCase")]
pub enum Download {
    #[default]
    Unknown,
    Running {
        percent: u32,
        /// How long the program thinks it still takes.
        minutes: Option<u32>,
    },
    Done,
    Failed,
}

impl Download {
    /// True if the email of the last days is there. The newest comes first, and the rest can take hours.
    pub fn has_newest(self) -> bool {
        !matches!(self, Download::Running { percent: 0..=2, .. })
    }
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct ProgramState {
    pub program: MailProgram,
    /// False while the program starts, or if it doesn't run.
    pub is_ready: bool,
    pub download: Download,
}

/// What a terminal shows after it gets this text. Programs draw a line again to change it.
pub fn shown(text: &str) -> String {
    let (mut done, mut line, mut at) = (String::new(), Vec::new(), 0);
    let mut letters = text.chars().peekable();
    while let Some(letter) = letters.next() {
        match letter {
            '\x1b' if letters.next_if_eq(&'[').is_some() => {
                let end = letters.by_ref().find(char::is_ascii_alphabetic);
                if matches!(end, Some('J' | 'K')) {
                    line.truncate(at);
                }
            }
            '\n' => {
                done.extend(line.drain(..));
                done.push('\n');
                at = 0;
            }
            '\r' => at = 0,
            '\x08' => at = at.saturating_sub(1),
            _ if letter >= ' ' => {
                if at < line.len() {
                    line[at] = letter
                } else {
                    line.push(letter)
                }
                at += 1;
            }
            _ => {}
        }
    }
    done.extend(line);
    done
}

/// An account in Proton Mail Bridge.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct BridgeAccount {
    /// The name that Bridge uses for it.
    pub name: String,
    /// Each address with the password that Bridge made for it. Empty if Proton signed the account out.
    pub addresses: Vec<(String, String)>,
}

/// Reads the answers of Bridge to `list`, `info 0`, `list`, `info 1` and so on. Returns `None` if Bridge
/// still opens an account.
pub fn bridge_accounts(said: &str) -> Option<Vec<BridgeAccount>> {
    let said = shown(said);
    // Each list starts with this line, and the answer about one account follows it.
    let parts: Vec<Vec<&str>> = said.split("# : account ").skip(1).map(|p| p.lines().skip(1).map(str::trim).collect()).collect();
    let mut accounts = Vec::new();
    for line in parts.first().into_iter().flatten().take_while(|l| !l.is_empty()) {
        let (_, about) = line.split_once(": ")?;
        let (name, state) = about.rsplit_once(" (")?;
        if state.starts_with("locked") {
            return None;
        }
        // With one account, Bridge gives the same answer for every number.
        let info = parts.get(accounts.len())?;
        let (mut addresses, mut address) = (Vec::<(String, String)>::new(), "");
        for line in info {
            if let Some(next) = line.strip_prefix("Configuration for ") {
                address = next;
            } else if let Some(password) = line.strip_prefix("Password:")
                && !address.is_empty()
                && addresses.iter().all(|(a, _)| a != address)
            {
                addresses.push((address.to_owned(), password.trim().to_owned()));
            }
        }
        accounts.push(BridgeAccount { name: name.trim().to_owned(), addresses });
    }
    Some(accounts)
}

/// Reads the lines about the download in the log of Bridge, oldest first.
pub fn bridge_download(log: &str) -> Download {
    let mut last = BTreeMap::new();
    for line in log.lines() {
        let Some((_, event)) = line.split_once("event=\"Sync") else { continue };
        let Some((kind, about)) = event.split_once(": UserID: ") else { continue };
        let user = about.split([',', '"']).next().unwrap_or_default();
        let number = |name: &str| about.split_once(name)?.1.split(['s', ',', '"']).next()?.trim().parse::<f64>().ok();
        let state = match kind {
            "Started" => Download::Running { percent: 0, minutes: None },
            "Progress" => Download::Running {
                percent: (number("Progress: ").unwrap_or_default() * 100.0).clamp(0.0, 99.0) as u32,
                // The first guesses can be wild.
                minutes: number("Remaining: ").filter(|s| (0.1..172_800.0).contains(s)).map(|s| (s / 60.0).ceil() as u32),
            },
            "Finished" => Download::Done,
            _ => Download::Failed,
        };
        last.insert(user, state);
    }
    // The account that needs the longest counts.
    let rank = |d: &Download| match d {
        Download::Running { percent, .. } => *percent,
        Download::Failed => 100,
        Download::Done => 101,
        Download::Unknown => 102,
    };
    last.into_values().min_by_key(rank).unwrap_or_default()
}

#[cfg(test)]
mod tests {
    use super::*;

    const LIST: &str = "\x1b[1m# : account              (status         , address mode   )\x1b[0m
0 : me                   (connected      , combined       )
1 : other@proton.example (signed out     , combined       )

";

    #[test]
    fn bridge_tells_its_accounts() {
        let info = "\x1b[1mConfiguration for me@own.example\x1b[0m\nIMAP Settings\nAddress:   127.0.0.1\nIMAP port: 1143\nUsername:  me@own.example\nPassword:  imap word\nSecurity:  STARTTLS\n\nSMTP Settings\nPassword:  imap word\n\n";
        let said =
            format!("Welcome\nyes/no: {LIST}{info}{LIST}Please login to other@proton.example to get email client configuration.\n{LIST}Wrong input '2'.\n");
        let me = BridgeAccount { name: "me".into(), addresses: vec![("me@own.example".into(), "imap word".into())] };
        let other = BridgeAccount { name: "other@proton.example".into(), addresses: vec![] };
        assert_eq!(Some(vec![me, other]), bridge_accounts(&said));
        assert_eq!(None, bridge_accounts(&said.replace("connected ", "locked    ")));
        assert_eq!(Some(vec![]), bridge_accounts("No active accounts. Please add account to continue.\n"));
        assert_eq!("Up to date\n>>>  ", shown("\x1b[J\x1b[2K\r>>> l\x1b[J\x1b[2K\rUp to date\r\n\x1b[J\x1b[2K\r>>>  \x08"));
    }

    #[test]
    fn the_download_of_the_slowest_account_counts() {
        let line = |event: &str| format!("time=\"2026-12-26 05:12:45.052\" level=\"debug\" msg=\"Publishing event\" event=\"{event}\" pkg=\"bridge\"\n");
        let half = line("SyncProgress: UserID: a==, Progress: 0.425000, Elapsed: 60.0s, Remaining: 130.2s");
        let running = Download::Running { percent: 42, minutes: Some(3) };
        assert_eq!(Download::Unknown, bridge_download(""));
        assert_eq!(Download::Running { percent: 0, minutes: None }, bridge_download(&line("SyncStarted: UserID: a==")));
        assert_eq!(running, bridge_download(&(half.clone() + &line("SyncFinished: UserID: b=="))));
        assert_eq!(Download::Done, bridge_download(&(half + &line("SyncFinished: UserID: a=="))));
        assert_eq!(Download::Failed, bridge_download(&line("SyncFailed: UserID: a==, Err: no: network")));
    }
}
