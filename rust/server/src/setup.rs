//! Asks for each setting, tries it, and writes the files. On NixOS, `services.reorgz` does this instead.

use std::collections::BTreeMap;
use std::fs::{DirBuilder, OpenOptions};
use std::io::Write;
use std::net::{IpAddr, Ipv4Addr, SocketAddr};
use std::os::unix::fs::{DirBuilderExt, OpenOptionsExt};
use std::path::{Path, PathBuf};
use std::process::Command;

use anyhow::{Context, Result, anyhow, bail};
use dialoguer::{Confirm, Input, Password, Select};

use crate::bridge;
use crate::check;
use crate::config::{Config, Git};
use crate::mail::{Account, Mailbox, Programs};

/// Everything the user answers.
pub struct Answers {
    pub listen: SocketAddr,
    pub data: PathBuf,
    pub git: Git,
    pub model_url: String,
    pub model: String,
    pub model_key: String,
    pub context_tokens: i32,
    pub mail: BTreeMap<String, Mailbox>,
}

/// Writes a file that only this user can read. It never replaces one.
pub fn write(file: &Path, text: &str) -> Result<()> {
    let mut out = OpenOptions::new().write(true).create_new(true).mode(0o600).open(file).with_context(|| format!("can't make {}", file.display()))?;
    Ok(out.write_all(text.as_bytes())?)
}

fn new_token() -> Result<String> {
    let mut bytes = [0; 32];
    getrandom::fill(&mut bytes).map_err(|e| anyhow!("can't make a random token: {e}"))?;
    Ok(bytes.iter().map(|b| format!("{b:02x}")).collect())
}

/// Writes the settings and the secrets, and returns the settings file.
pub fn save(answers: Answers, folder: &Path) -> Result<PathBuf> {
    let token_file = folder.join("token");
    if !token_file.exists() {
        write(&token_file, &new_token()?)?;
    }
    let model_key_file = if answers.model_key.is_empty() { None } else { Some(folder.join("model-key")) };
    if let Some(file) = &model_key_file {
        replace(file, &answers.model_key)?;
    }
    let mut thoughty = toml::Table::new();
    thoughty.insert("url".to_owned(), answers.model_url.into());
    thoughty.insert("model".to_owned(), answers.model.into());
    thoughty.insert("contextTokens".to_owned(), answers.context_tokens.into());
    let config = Config {
        listen: answers.listen,
        data: answers.data,
        token_file,
        git: answers.git,
        model_key_file,
        mail: answers.mail,
        programs: Programs::default(),
        novnc: None,
        phone_git: None,
        thoughty,
    };
    config.thoughty()?;
    let file = folder.join("settings.toml");
    // This file comes last, so if it exists, the setup is complete.
    write(&file, &format!("# See docs/SERVER.md for every setting. To try them, run: reorgz-server check\n{}", toml::to_string(&config)?))?;
    Ok(file)
}

/// Writes a secret again after the user corrects it.
fn replace(file: &Path, text: &str) -> Result<()> {
    if file.exists() {
        std::fs::remove_file(file)?;
    }
    write(file, text)
}

fn home(variable: &str, rest: &str) -> Result<PathBuf> {
    // XDG folders must be absolute, or they don't count.
    if let Some(folder) = std::env::var_os(variable).map(PathBuf::from).filter(|p| p.is_absolute()) {
        return Ok(folder);
    }
    Ok(std::env::home_dir().context("this user has no home folder")?.join(rest))
}

/// Where the settings are if the user names no other file.
pub fn usual_file() -> Result<PathBuf> {
    Ok(home("XDG_CONFIG_HOME", ".config")?.join("reorgz/settings.toml"))
}

fn ask(question: &str, first: &str) -> Result<String> {
    let mut input = Input::<String>::new().with_prompt(question);
    if !first.is_empty() {
        input = input.default(first.to_owned());
    }
    Ok(input.interact_text()?.trim().to_owned())
}

fn yes(question: &str) -> Result<bool> {
    Ok(Confirm::new().with_prompt(question).default(true).interact()?)
}

/// Makes a key for the Git server, or uses the one from an earlier try.
fn ssh_key(folder: &Path) -> Result<PathBuf> {
    let file = folder.join("ssh-key");
    if !file.exists() {
        let done = Command::new("ssh-keygen").args(["-q", "-t", "ed25519", "-N", "", "-C", "reorgz-server", "-f"]).arg(&file).status();
        if !done.context("can't start ssh-keygen. Install OpenSSH first")?.success() {
            bail!("ssh-keygen couldn't make a key");
        }
    }
    Ok(file)
}

async fn ask_git(folder: &Path, data: &Path) -> Result<Git> {
    let (mut url, mut branch) = (String::new(), "main".to_owned());
    loop {
        println!("\nYour notes\nThe app must already sync with this Git repository.");
        url = ask("Address of the repository", &url)?;
        branch = ask("Branch", &branch)?;
        let mut git = Git { url: url.clone(), branch: branch.clone(), ssh_key_file: None, user: None, password_file: None };
        if url.starts_with("http://") || url.starts_with("https://") {
            git.user = Some(ask("User name", "")?);
            let file = folder.join("git-password");
            replace(&file, &Password::new().with_prompt("Password or access token").interact()?)?;
            git.password_file = Some(file);
        } else if !Path::new(&url).is_absolute() {
            let key = ssh_key(folder)?;
            println!("\nAdd this key to your Git server, and allow it to write:\n\n{}", std::fs::read_to_string(key.with_extension("pub"))?);
            git.ssh_key_file = Some(key);
            if !yes("Did you add the key?")? {
                bail!("Nothing is set up yet. Add the key, and run this again. It keeps the same key.");
            }
        }
        println!("Trying the repository...");
        match check::git(&git, data).await {
            Ok(books) => {
                println!("It works. Notebooks found: {books}");
                return Ok(git);
            }
            Err(e) => println!("That didn't work: {e:#}\nCheck your answers, and try again."),
        }
    }
}

/// Tailscale's own address for this machine, if it runs here.
fn tailscale() -> Option<IpAddr> {
    let output = Command::new("tailscale").args(["ip", "-4"]).output().ok()?;
    String::from_utf8(output.stdout).ok()?.lines().next()?.trim().parse().ok()
}

async fn ask_model() -> Result<(String, String, String, i32)> {
    let (mut url, mut name) = ("http://127.0.0.1:11434/v1".to_owned(), String::new());
    loop {
        println!("\nYour model\nIt can be any service with an OpenAI-compatible address.");
        url = ask("Address of the model's service", &url)?;
        name = ask("Name of the model", &name)?;
        let key = Password::new().with_prompt("Key (press Enter if it needs none)").allow_empty_password(true).interact()?.trim().to_owned();
        println!("Trying the model. This can take a minute...");
        match check::model(&crate::model::Model::new(&url, &name, key.clone())?).await {
            Ok(uses_tools) => {
                println!(
                    "{}",
                    if uses_tools {
                        "It works, and it can use tools."
                    } else {
                        "It answers, but it didn't use a tool. Thoughty works better with a model that can."
                    }
                );
                if uses_tools || yes("Use this model?")? {
                    let tokens = Input::new()
                        .with_prompt("How many tokens does it hold?")
                        .default(32_768)
                        .validate_with(|n: &i32| if *n >= 4096 { Ok(()) } else { Err("Use at least 4096.") });
                    return Ok((url, name, key, tokens.interact_text()?));
                }
            }
            Err(e) => println!("That didn't work: {e:#}\nCheck your answers, and try again."),
        }
    }
}

/// Asks for each email account, and tries it.
async fn ask_mail(folder: &Path) -> Result<BTreeMap<String, Mailbox>> {
    let mut all = BTreeMap::new();
    println!(
        "\nYour email\nThoughty can sort new email and write drafts. It marks or moves email only when you approve it, and it can't send or delete any. docs/SERVER.md says how to prepare each account."
    );
    while Confirm::new().with_prompt(if all.is_empty() { "Add an email account?" } else { "Add another one?" }).default(false).interact()? {
        let is_name = |name: &String| if name.chars().all(|c| c.is_ascii_alphanumeric()) { Ok(()) } else { Err("Use only letters and digits.") };
        let name = Input::<String>::new().with_prompt("A short name for it, such as School").validate_with(is_name).interact_text()?;
        let kinds = ["Thunderbird, on this machine", "IMAP, such as Proton Mail Bridge"];
        let is_imap = Select::new().with_prompt("Where can the server read it?").items(kinds).default(0).interact()? == 1;
        if !is_imap {
            let home = std::env::home_dir().context("can't find your home folder")?;
            bridge::register(&home, &std::env::current_exe()?)?;
            println!("Sign in to the account in Thunderbird, and install the ReOrgz add-on there. docs/SERVER.md says how.");
            println!("Restart Thunderbird, and keep it open.");
        }
        let (mut address, mut place) = (String::new(), "127.0.0.1:1143".to_owned());
        loop {
            address = ask("Your email address there", &address)?;
            let mailbox = if is_imap {
                place = ask("Address and port of the IMAP server", &place)?;
                let Some((host, port)) = place.rsplit_once(':').and_then(|(host, port)| Some((host.to_owned(), port.parse().ok()?))) else {
                    println!("Write the address with a port, such as 127.0.0.1:1143.");
                    continue;
                };
                let file = folder.join(format!("mail-{name}"));
                replace(&file, &Password::new().with_prompt("IMAP password").interact()?)?;
                Mailbox::Imap { address: address.clone(), host, port, user: None, password_file: file }
            } else {
                Mailbox::Thunderbird { address: address.clone(), socket: None }
            };
            println!("Trying the account...");
            let tried = Account::new(&name, &mailbox).context("this account has no address")?.newest().await;
            match tried {
                Ok(_) => {
                    println!("It works.");
                    all.insert(name, mailbox);
                    break;
                }
                Err(e) => println!("That didn't work: {e:#}"),
            }
            if !yes("Try this account again?")? {
                break;
            }
        }
    }
    Ok(all)
}

/// Writes a service for systemd that runs as this user.
fn service(file: &Path) -> Result<()> {
    let folder = home("XDG_CONFIG_HOME", ".config")?.join("systemd/user");
    std::fs::create_dir_all(&folder)?;
    // systemd reads % and $ as the start of a variable.
    let quoted = |path: &Path| format!("\"{}\"", path.display().to_string().replace('\\', r"\\").replace('"', "\\\"").replace('%', "%%").replace('$', "$$"));
    let unit = format!(
        "[Unit]\nDescription=Thoughty, the agent of ReOrgz\nStartLimitIntervalSec=0\n\n[Service]\nExecStart={} run {}\nRestart=on-failure\nRestartSec=10\nNoNewPrivileges=true\nUMask=0077\n\n[Install]\nWantedBy=default.target\n",
        quoted(&std::env::current_exe()?),
        quoted(file)
    );
    let to = folder.join("reorgz.service");
    std::fs::write(&to, unit).with_context(|| format!("can't write {}", to.display()))?;
    println!(
        "\nSaved {}. To start the server now and after each restart, run:\n\n  systemctl --user daemon-reload\n  systemctl --user enable --now reorgz\n  sudo loginctl enable-linger \"$USER\"",
        to.display()
    );
    Ok(())
}

pub async fn run(file: &Path) -> Result<()> {
    if Path::new("/etc/NIXOS").exists() {
        bail!("On NixOS, set up the server with services.reorgz in your system's settings. See docs/SERVER.md. To try those settings, run: sudo reorgz check");
    }
    if file.exists() {
        bail!("{} already exists. Edit it, and then run: reorgz-server check. To start over, move it away first.", file.display());
    }
    let file = std::path::absolute(file)?;
    let folder = file.parent().context("the settings need a folder")?;
    if file.file_name().is_none_or(|n| n != "settings.toml") {
        bail!("the settings file must have the name settings.toml");
    }
    DirBuilder::new().recursive(true).mode(0o700).create(folder)?;
    println!("This sets up Thoughty on this machine. It tries each answer before it saves anything final.");
    let data = home("XDG_DATA_HOME", ".local/share")?.join("reorgz");
    let git = ask_git(folder, &data).await?;
    let (model_url, model, model_key, context_tokens) = ask_model().await?;
    let mail = ask_mail(folder).await?;
    println!("\nYour phone\nUse this machine's address in your private network, such as Tailscale. Never use one on the open internet.");
    let first = SocketAddr::new(tailscale().unwrap_or(IpAddr::V4(Ipv4Addr::LOCALHOST)), 8630);
    let listen = Input::new().with_prompt("Address and port for the app").default(first).interact_text()?;
    save(Answers { listen, data, git, model_url, model, model_key, context_tokens, mail }, folder)?;
    println!("\nSaved {}.", file.display());
    if yes("Make a systemd service for it?")? {
        service(&file)?;
    }
    println!("\nTo connect the app, run: reorgz-server pair");
    Ok(())
}
