//! Tries a setup, and says in plain words what works and what to fix.

use std::net::IpAddr;
use std::path::Path;

use anyhow::{Context, Result, anyhow, bail};
use qrcode::QrCode;
use qrcode::render::unicode::Dense1x2;
use rules::link::Pairing;
use rules::thoughty::{Message, Role, Tools};

use crate::config::{Config, Git};
use crate::mail::Account;
use crate::model::{Answer, Call, Model};
use crate::notes::Notes;

/// Reads the notes into a folder that goes away again, and asks whether the server may push.
/// Returns how many notebooks there are.
pub async fn git(git: &Git, data: &Path) -> Result<usize> {
    let folder = tempfile::tempdir()?;
    // Use the Git server's key from before, if there is one, so that a changed key shows up here too.
    let known = data.join("known_hosts");
    if known.exists() {
        std::fs::copy(known, folder.path().join("known_hosts"))?;
    }
    let mut git = git.clone();
    // systemd's copy of the key works for the service. But root owns it and its group can read it,
    // so SSH refuses it when root runs a check.
    if let Some(key) = git.ssh_key_file.take_if(|k| k.starts_with("/run/credentials")) {
        let own = folder.path().join("ssh-key");
        crate::setup::write(&own, &std::fs::read_to_string(&key).with_context(|| format!("can't read {}. Is the service running?", key.display()))?)?;
        git.ssh_key_file = Some(own);
    }
    let mut notes = Notes::open(git, folder.path().join("notes")).await?;
    notes.pull().await.context("can't read the repository")?;
    let books = notes.books().await?.len();
    notes.try_push().await.context("can read the repository, but can't write to it. Give the key write access")?;
    Ok(books)
}

/// Asks the model for one tool call. Returns whether it made one in the usual way.
pub async fn model(model: &Model) -> Result<bool> {
    let ask: Message = serde_json::from_value(serde_json::json!({ "role": Role::User, "text": "Use the agenda tool to look at today." }))?;
    let call = |native_tools| Call {
        system: "You help with notes. Use a tool to answer.",
        messages: std::slice::from_ref(&ask),
        tools: Tools::of(native_tools),
        first_id: 0,
    };
    match model.ask(&call(true), |_| {}).await {
        Answer::Good(reply) => Ok(!reply.calls.is_empty()),
        Answer::NoTools => match model.ask(&call(false), |_| {}).await {
            Answer::Bad(problem) => bail!(problem),
            _ => Ok(false),
        },
        Answer::Bad(problem) => bail!(problem),
    }
}

/// The address for the app, or `None` if a phone can't reach the one in the settings.
pub fn address(config: &Config) -> Option<String> {
    let ip = config.listen.ip();
    (!ip.is_loopback() && !ip.is_unspecified()).then(|| format!("http://{}", config.listen))
}

/// True for an address that anyone on the internet may reach.
fn is_open(ip: IpAddr) -> bool {
    match ip {
        // 100.64 to 100.127 is what Tailscale uses.
        IpAddr::V4(ip) => !(ip.is_private() || ip.is_loopback() || ip.is_link_local() || (ip.octets()[0] == 100 && ip.octets()[1] & 0xc0 == 64)),
        IpAddr::V6(ip) => !(ip.is_unique_local() || ip.is_loopback() || ip.is_unicast_link_local()),
    }
}

/// Checks everything, and returns whether all of it works.
pub async fn all(config: &Config) -> bool {
    let mut works = true;
    let mut say = |name: &str, result: Result<String>| match result {
        Ok(text) => println!("ok       {name}: {text}"),
        Err(e) => {
            works = false;
            println!("problem  {name}: {e:#}");
        }
    };
    say("Token", config.token().map(|_| "long enough".to_owned()));
    say("Settings", config.thoughty().map(|_| "every setting has a valid value".to_owned()));
    say("Git", git(&config.git, &config.data).await.map(|n| format!("can read and write. Notebooks found: {n}")));
    let answer = match config.model() {
        Ok(it) => model(&it).await,
        Err(e) => Err(e),
    };
    let about = |tools| if tools { "answers, and can use tools" } else { "answers, but didn't use a tool. Thoughty works better with a model that can." };
    say("Model", answer.map(|tools| about(tools).to_owned()));
    for (name, mailbox) in &config.mail {
        let about = async { Account::new(name, mailbox, false).find("").await.map(|found| found.len()) };
        say(
            &format!("Email, {name}"),
            about.await.map(|n| {
                if n == 0 {
                    "answers, but shows no email. If the inbox isn't empty, sign in to this account again.".to_owned()
                } else {
                    format!("can read the inbox. Emails in the first look: {n}")
                }
            }),
        );
    }
    let open = is_open(config.listen.ip());
    let about = if address(config).is_none() && !open {
        "only programs on this machine can connect. Set \"listen\" to an address that your phone can reach."
    } else if open {
        "the internet may reach this address. Make sure that a firewall lets only your private network in."
    } else {
        "in a private network"
    };
    say("Address", Ok(format!("{}, {about}", config.listen)));
    works
}

/// Shows a QR code that the app can scan.
pub fn pair(config: &Config, given: Option<String>) -> Result<String> {
    let url = given
        .or_else(|| address(config))
        .context("your phone can't reach the address in the settings. Add the one it can reach, such as: --address http://100.64.0.1:8630")?;
    let pairing = Pairing { url, token: config.token()? };
    if Pairing::parse(&pairing.text()).is_none() {
        bail!("the address must start with http:// or https://, and the token can't have spaces");
    }
    let code = QrCode::new(pairing.text())
        .map_err(|e| anyhow!("the address or token is too long: {e}"))?
        .render::<Dense1x2>()
        .dark_color(Dense1x2::Light)
        .light_color(Dense1x2::Dark)
        .build();
    Ok(format!(
        "{code}\nScan this in the app. Or type them there:\n\n  Address: {}\n  Token:   {}\n\nAnyone with the token can read your notes, so keep it to yourself.",
        pairing.url, pairing.token
    ))
}
