//! One way to read every kind of mailbox, to save drafts in it, and to
//! mark and move email. Nothing here can send or delete email.

mod imap;
mod programs;
mod thunderbird;

use std::path::PathBuf;
use std::time::Duration;

use anyhow::{Context, Result, anyhow, bail};
use futures_util::future::join_all;
use itertools::Itertools;
use orgzly::DateTime;
use rules::programs::MailProgram;
use rules::thoughty::{Draft, Email, MailChange, Search, is_going};
use serde::{Deserialize, Serialize};

use self::imap::{Imap, Password};
pub use self::programs::{Look, Programs};
use self::thunderbird::Thunderbird;
use crate::bridge::usual_socket;

const PATIENCE: Duration = Duration::from_secs(120);
/// The most emails for one search.
const MOST_FOUND: usize = 15;
/// With dates, the user looks through a whole time and not only for one email.
const MOST_IN_DATES: usize = 30;
/// The most new emails at one look. The rest wait for the next one.
pub const MOST_NEW: usize = 40;

/// How the server reaches one mailbox.
#[derive(Clone, Debug, Serialize, Deserialize)]
#[serde(tag = "kind", rename_all = "camelCase", rename_all_fields = "camelCase", deny_unknown_fields)]
pub enum Mailbox {
    /// An account that is signed in to Thunderbird, through our add-on there.
    Thunderbird {
        /// The user's own address, which names the account in Thunderbird.
        address: String,
        /// The file where the add-on's program waits, if it isn't the usual one.
        #[serde(skip_serializing_if = "Option::is_none")]
        socket: Option<PathBuf>,
    },
    /// Any server that speaks IMAP, such as Proton Mail Bridge.
    Imap {
        address: String,
        #[serde(default = "here")]
        host: String,
        #[serde(default = "proton")]
        port: u16,
        /// The name to sign in with, if it isn't the address.
        #[serde(skip_serializing_if = "Option::is_none")]
        user: Option<String>,
        password_file: PathBuf,
    },
    /// Gives a name to an account in the Proton Mail Bridge that this server runs.
    Proton { address: String },
}

impl Mailbox {
    pub fn address(&self) -> &str {
        let (Mailbox::Thunderbird { address, .. } | Mailbox::Imap { address, .. } | Mailbox::Proton { address }) = self;
        address
    }
}

fn here() -> String {
    "127.0.0.1".to_owned()
}

fn proton() -> u16 {
    1143
}

#[derive(Clone, Debug)]
enum Reach {
    Thunderbird(Thunderbird),
    Imap(Imap),
}

#[derive(Clone, Debug)]
pub struct Account {
    /// The name in the settings, or the address. Every email and draft carries it.
    pub name: String,
    /// The user's own address.
    pub address: String,
    /// The program that holds the account, if this server runs it.
    pub program: Option<MailProgram>,
    /// What that program calls the account.
    pub signed_in_as: String,
    reach: Reach,
}

/// Stops after a while, so that a mailbox that hangs can't hold up the rest.
async fn in_time<T>(work: impl Future<Output = Result<T>>) -> Result<T> {
    tokio::time::timeout(PATIENCE, work).await.map_err(|_| anyhow!("the mailbox takes too long to answer"))?
}

/// Asks either kind of mailbox the same thing.
macro_rules! ask {
    ($account:ident, $what:ident($($given:expr),*)) => {
        in_time(async {
            match &$account.reach {
                Reach::Thunderbird(it) => it.$what($($given),*).await,
                Reach::Imap(it) => it.$what($($given),*).await,
            }
        })
        .await
    };
}

impl Account {
    /// An account that the settings describe in full. For Proton Mail Bridge, they give only a name.
    pub fn new(name: &str, mailbox: &Mailbox) -> Option<Account> {
        let own = mailbox.address().to_owned();
        let reach = match mailbox.clone() {
            Mailbox::Proton { .. } => return None,
            Mailbox::Thunderbird { address, socket } => Reach::Thunderbird(Thunderbird { socket: socket.unwrap_or_else(usual_socket), address }),
            Mailbox::Imap { address, host, port, user, password_file } => {
                Reach::Imap(Imap { user: user.unwrap_or_else(|| address.clone()), address, host, port, password: Password::File(password_file) })
            }
        };
        Some(Account { name: name.to_owned(), signed_in_as: own.clone(), address: own, program: None, reach })
    }

    fn own(&self, emails: Vec<Email>) -> Vec<Email> {
        emails.into_iter().filter(|e| !e.id.is_empty()).map(|e| Email { account: self.name.clone(), ..e }).collect()
    }

    /// The headers of the mail in the inbox since a time, or maybe a bit before.
    pub async fn since(&self, at: DateTime) -> Result<Vec<Email>> {
        Ok(self.own(ask!(self, since(at))?))
    }

    /// The newest mail in the inbox, to see that the account works.
    pub async fn newest(&self) -> Result<Vec<Email>> {
        self.find(&Search::default(), MOST_FOUND).await
    }

    /// Mail that fits, newest first. Without words or dates, it is the newest in the inbox.
    async fn find(&self, search: &Search, most: usize) -> Result<Vec<Email>> {
        Ok(self.own(ask!(self, find(search, most))?))
    }

    /// The email with its text.
    pub async fn read(&self, email: &Email) -> Result<Email> {
        let (text, is_read) = ask!(self, read(&email.id))?;
        Ok(Email { text, is_read: Some(is_read), ..email.clone() })
    }

    pub async fn save_draft(&self, draft: &Draft) -> Result<()> {
        ask!(self, save_draft(draft))
    }

    /// The folders that email can go to.
    async fn folders(&self) -> Result<Vec<String>> {
        let mut all = ask!(self, folders())?;
        all.retain(|f| !is_going(f));
        all.sort_by_key(|f| f.to_lowercase());
        Ok(all)
    }

    /// Marks or moves email. Trying again after a part of it failed does no harm.
    pub async fn change(&self, change: &MailChange) -> Result<()> {
        if change.folder.as_deref().is_some_and(is_going) {
            bail!("only you can delete email or call it junk");
        }
        ask!(self, change(change))
    }
}

#[derive(Clone, Debug, Default)]
pub struct Accounts(pub Vec<Account>);

impl Accounts {
    pub fn names(&self) -> Vec<String> {
        self.0.iter().map(|a| a.name.clone()).collect()
    }

    pub fn get(&self, name: &str) -> Result<&Account> {
        self.0.iter().find(|a| a.name.eq_ignore_ascii_case(name)).with_context(|| format!("your server has no email account named {name}"))
    }

    /// Every account, or only the one with this name.
    fn only(&self, name: &str) -> Result<Vec<&Account>> {
        let accounts = if name.is_empty() { self.0.iter().collect() } else { vec![self.get(name)?] };
        if accounts.is_empty() {
            bail!("the user's server has no email accounts yet");
        }
        Ok(accounts)
    }

    /// One line for each account, with its folders.
    pub async fn folders(&self, only: &str) -> Result<String> {
        let accounts = self.only(only)?;
        let line = |(account, folders): (&&Account, Result<Vec<String>>)| match folders {
            Ok(folders) => format!("{}: {}", account.name, folders.join(", ")),
            Err(e) => format!("Error: {}: {e:#}", account.name),
        };
        Ok(accounts.iter().zip(join_all(accounts.iter().map(|a| a.folders())).await).map(line).join("\n"))
    }

    /// Returns what works and what doesn't, and whether older email fits too.
    pub async fn find(&self, search: &Search) -> Result<(Vec<Email>, Vec<String>, bool)> {
        let accounts = self.only(&search.account)?;
        let most = if search.has_dates() { MOST_IN_DATES } else { MOST_FOUND };
        let (mut found, mut problems) = (Vec::new(), Vec::new());
        for (account, result) in accounts.iter().zip(join_all(accounts.iter().map(|a| a.find(search, most + 1))).await) {
            match result {
                Ok(emails) => found.extend(emails),
                Err(e) => problems.push(format!("{}: {e:#}", account.name)),
            }
        }
        found.sort_by_key(|e| std::cmp::Reverse(e.date));
        let more = found.len() > most;
        found.truncate(most);
        Ok((found, problems, more))
    }
}
