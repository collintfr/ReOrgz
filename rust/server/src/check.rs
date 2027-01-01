//! Tries a setup, and says in plain words what works and what to fix.

use std::net::{IpAddr, SocketAddr, UdpSocket};
use std::path::Path;

use anyhow::{Context, Result, anyhow, bail};
use qrcode::QrCode;
use qrcode::render::unicode::Dense1x2;
use rules::link::Pairing;
use rules::thoughty::{Message, Role, Tools};

use crate::config::{Config, Git};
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

/// 100.64 to 100.127 is what Tailscale uses.
fn is_tailscale(ip: IpAddr) -> bool {
    matches!(ip, IpAddr::V4(ip) if ip.octets()[0] == 100 && ip.octets()[1] & 0xc0 == 64)
}

/// This machine's address in Tailscale. It asks the system which address it would use to reach Tailscale's
/// own name server, and sends nothing.
pub fn tailscale() -> Option<IpAddr> {
    let socket = UdpSocket::bind("0.0.0.0:0").ok()?;
    socket.connect("100.100.100.100:53").ok()?;
    socket.local_addr().ok().map(|a| a.ip()).filter(|ip| is_tailscale(*ip))
}

/// The address for the app, or `None` if a phone can't reach the one in the settings. 0.0.0.0 stands for every
/// address of this machine, so the phone needs the one in Tailscale.
pub fn address(listen: SocketAddr, tailscale: impl Fn() -> Option<IpAddr>) -> Option<String> {
    let ip = match listen.ip() {
        ip if ip.is_unspecified() => tailscale()?,
        ip if ip.is_loopback() => return None,
        ip => ip,
    };
    Some(format!("http://{}", SocketAddr::new(ip, listen.port())))
}

/// True for an address that anyone on the internet may reach.
fn is_open(ip: IpAddr) -> bool {
    match ip {
        IpAddr::V4(v4) => !(v4.is_private() || v4.is_loopback() || v4.is_link_local() || is_tailscale(ip)),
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
    for account in &config.all_mail().await.0 {
        let found = account.newest().await.map(|found| found.len());
        say(
            &format!("Email, {}", account.name),
            found.map(|n| {
                if n == 0 {
                    "answers, but shows no email. If the inbox isn't empty, sign in to this account again.".to_owned()
                } else {
                    format!("can read the inbox. Emails in the first look: {n}")
                }
            }),
        );
    }
    let ip = config.listen.ip();
    let about = if ip.is_unspecified() {
        let phone = address(config.listen, tailscale).map_or_else(String::new, |a| format!(" Your phone can use {a}."));
        format!("every network can reach this port unless a firewall stops it. Open it only for your private network.{phone}")
    } else if ip.is_loopback() {
        "only programs on this machine can connect. Set \"listen\" to an address that your phone can reach.".to_owned()
    } else if is_open(ip) {
        "the internet may reach this address. Make sure that a firewall lets only your private network in.".to_owned()
    } else {
        "in a private network".to_owned()
    };
    say("Address", Ok(format!("{}, {about}", config.listen)));
    works
}

/// Shows a QR code that the app can scan.
pub fn pair(config: &Config, given: Option<String>) -> Result<String> {
    let url = given
        .or_else(|| address(config.listen, tailscale))
        .context("your phone can't reach the address in the settings, and this machine has none in Tailscale. Add the one it can reach, such as: --address http://100.64.0.1:8630")?;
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
        "{code}\nScan this with the phone app. In the desktop app, paste this line:\n\n  {}\n\nOr type them there:\n\n  Address: {}\n  Token:   {}\n\nAnyone with the token can read your notes, so keep it to yourself.",
        pairing.text(),
        pairing.url,
        pairing.token
    ))
}
