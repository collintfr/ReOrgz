//! Reads a mailbox over IMAP. Proton Mail Bridge offers one on the same machine.

use std::fmt;
use std::net::IpAddr;
use std::path::PathBuf;
use std::sync::Arc;

use anyhow::{Context, Result, anyhow, bail};
use async_imap::extensions::idle::IdleResponse;
use async_imap::imap_proto::{MailboxDatum, Response};
use async_imap::types::{Fetch, Flag, Name, NameAttribute};
use async_imap::{Client, Session};
use base64::Engine;
use base64::engine::{GeneralPurpose, general_purpose::NO_PAD};
use futures_util::TryStreamExt;
use itertools::Itertools;
use mail_builder::MessageBuilder;
use mail_parser::{Address, Message, MessageParser};
use orgzly::text::one_line;
use orgzly::{Date, DateTime, Time};
use rules::thoughty::{ARCHIVE, Draft, Email, MailChange, Search, TRASH, is_going};
use tokio::net::TcpStream;
use tokio_rustls::TlsConnector;
use tokio_rustls::client::TlsStream;
use tokio_rustls::rustls::ClientConfig;
use tokio_rustls::rustls::client::danger::{HandshakeSignatureValid, ServerCertVerified, ServerCertVerifier};
use tokio_rustls::rustls::crypto::{CryptoProvider, aws_lc_rs, verify_tls12_signature, verify_tls13_signature};
use tokio_rustls::rustls::pki_types::{CertificateDer, ServerName, UnixTime};
use tokio_rustls::rustls::{DigitallySignedStruct, Error, SignatureScheme};

use crate::clock::{local, moment, now};
use crate::config::secret;

use super::{LISTEN, PATIENCE, Sent, all_people, people};

const MOST: usize = 200;
/// This is enough for the text, which comes before attachments.
const MOST_BYTES: usize = 512 << 10;
/// Port 993 starts with encryption. The others start it with a command.
const SAFE_PORT: u16 = 993;

/// Where the password of a mailbox comes from.
#[derive(Clone)]
pub enum Password {
    /// Another program can write this file later, so read it each time.
    File(PathBuf),
    Known(String),
    /// Proton wants the user to sign in again.
    SignedOut,
}

impl Password {
    fn get(&self) -> Result<String> {
        match self {
            Password::File(file) => secret(file).context("the server has no password for this account yet"),
            Password::Known(password) => Ok(password.clone()),
            Password::SignedOut => bail!("Proton signed this account out. Choose Add account to sign in again"),
        }
    }
}

impl fmt::Debug for Password {
    fn fmt(&self, f: &mut fmt::Formatter) -> fmt::Result {
        f.write_str("a password")
    }
}

#[derive(Clone, Debug)]
pub struct Imap {
    pub address: String,
    pub user: String,
    pub password: Password,
    pub host: String,
    pub port: u16,
}

type Open = Session<TlsStream<TcpStream>>;

/// Accepts any certificate. Proton Mail Bridge makes its own, which nobody else can vouch for. Use this
/// only on the same machine, where nobody can sit in between.
#[derive(Debug)]
struct Own(Arc<CryptoProvider>);

impl ServerCertVerifier for Own {
    fn verify_server_cert(&self, _: &CertificateDer, _: &[CertificateDer], _: &ServerName, _: &[u8], _: UnixTime) -> Result<ServerCertVerified, Error> {
        Ok(ServerCertVerified::assertion())
    }

    fn verify_tls12_signature(&self, message: &[u8], cert: &CertificateDer, signed: &DigitallySignedStruct) -> Result<HandshakeSignatureValid, Error> {
        verify_tls12_signature(message, cert, signed, &self.0.signature_verification_algorithms)
    }

    fn verify_tls13_signature(&self, message: &[u8], cert: &CertificateDer, signed: &DigitallySignedStruct) -> Result<HandshakeSignatureValid, Error> {
        verify_tls13_signature(message, cert, signed, &self.0.signature_verification_algorithms)
    }

    fn supported_verify_schemes(&self) -> Vec<SignatureScheme> {
        self.0.signature_verification_algorithms.supported_schemes()
    }
}

/// The email of the last month or year is often enough.
const RECENT: [i64; 2] = [30, 365];
const UTF8: &str = "CHARSET UTF-8 ";

/// A part of a search, such as "SINCE 01-Mar-2026 ".
fn named(word: &str, at: DateTime) -> Result<String> {
    Ok(format!("{word} {} ", moment(at)?.format("%d-%b-%Y")))
}

fn noon(day: Date) -> Option<DateTime> {
    Some(day.at(Time::new(12, 0)?))
}

fn set(numbers: &[u32]) -> String {
    numbers.iter().join(",")
}

/// Puts words in quotes. They can't hold a line end, or they could start another command.
fn quoted(text: &str) -> String {
    let safe: String = text.chars().map(|c| if c.is_control() { ' ' } else { c }).collect();
    format!("\"{}\"", safe.replace('\\', "\\\\").replace('"', "\\\""))
}

/// IMAP writes the names of folders in a kind of UTF-7, as in "Entw&APw-rfe".
const UTF7: GeneralPurpose = GeneralPurpose::new(&base64::alphabet::IMAP_MUTF7, NO_PAD);

fn decoded(name: &str) -> String {
    let (mut out, mut rest) = (String::new(), name);
    while let Some((before, after)) = rest.split_once('&') {
        out += before;
        let part = after.split_once('-').and_then(|(code, next)| {
            let bytes = UTF7.decode(code).ok()?;
            let units: Vec<u16> = bytes.as_chunks().0.iter().map(|b| u16::from_be_bytes(*b)).collect();
            Some((if code.is_empty() { "&".to_owned() } else { String::from_utf16(&units).ok()? }, next))
        });
        // Some servers don't keep to the rule. Then the name means what it says.
        let (text, next) = part.unwrap_or_else(|| ("&".to_owned(), after));
        out += &text;
        rest = next;
    }
    out + rest
}

fn encoded(name: &str) -> String {
    let (mut out, mut other) = (String::new(), Vec::new());
    for c in name.chars().map(Some).chain([None]) {
        let is_plain = c.is_none_or(|c| (' '..='~').contains(&c));
        if is_plain && !other.is_empty() {
            out += &format!("&{}-", UTF7.encode(&other));
            other.clear();
        }
        match c {
            Some('&') => out += "&-",
            Some(c) if is_plain => out.push(c),
            Some(c) => other.extend(c.encode_utf16(&mut [0; 2]).iter().flat_map(|u| u.to_be_bytes())),
            None => {}
        }
    }
    out
}

/// A folder in the mailbox.
struct Folder {
    /// The name with a slash between its parts, as the user sees it.
    name: String,
    /// What the mail server calls it.
    raw: String,
    /// False for a folder that only holds others.
    has_mail: bool,
    /// Shows email that is really in other folders.
    is_view: bool,
    is_going: bool,
    /// What the mail server puts between the parts of a name.
    between: String,
}

impl Folder {
    fn new(found: &Name) -> Folder {
        let between = found.delimiter().unwrap_or("/").to_owned();
        let name = decoded(found.name()).replace(&between, "/");
        let is = |wanted: &NameAttribute| found.attributes().contains(wanted);
        // Proton Mail Bridge shows its labels as folders. An email there is also somewhere else.
        let is_view = is(&NameAttribute::All) || is(&NameAttribute::Flagged) || ["All Mail", "Starred"].contains(&name.as_str()) || name.starts_with("Labels/");
        Folder {
            raw: found.name().to_owned(),
            has_mail: !is(&NameAttribute::NoSelect),
            is_view,
            is_going: is(&NameAttribute::Trash) || is(&NameAttribute::Junk) || is_going(&name),
            between,
            name,
        }
    }
}

fn addresses(all: Option<&Address>) -> String {
    let one = |a: &mail_parser::Addr| match (a.name(), a.address()) {
        (Some(name), Some(address)) => format!("{name} <{address}>"),
        (name, address) => address.or(name).unwrap_or_default().to_owned(),
    };
    all.into_iter().flat_map(|a| a.iter()).map(one).join(", ")
}

fn is_read(fetched: &Fetch) -> bool {
    fetched.flags().any(|f| f == Flag::Seen)
}

fn email(fetched: &Fetch) -> Option<Email> {
    let message = MessageParser::default().parse(fetched.header()?)?;
    Some(Email {
        id: message.message_id().unwrap_or_default().to_owned(),
        // An answer goes where the sender wants it.
        from: addresses(message.reply_to().or_else(|| message.from())),
        to: addresses(message.to()),
        subject: message.subject().unwrap_or_default().to_owned(),
        // The sender can write any date, so use the one from the server.
        date: fetched.internal_date().and_then(|d| local(d.to_utc())),
        is_read: Some(is_read(fetched)),
        ..Email::default()
    })
}

impl Imap {
    fn tls(&self) -> Result<ClientConfig> {
        let provider = Arc::new(aws_lc_rs::default_provider());
        let is_here = self.host == "localhost" || self.host.parse::<IpAddr>().is_ok_and(|ip| ip.is_loopback());
        let builder = ClientConfig::builder_with_provider(provider.clone()).with_safe_default_protocol_versions()?.dangerous();
        let verifier: Arc<dyn ServerCertVerifier> =
            if is_here { Arc::new(Own(provider)) } else { Arc::new(rustls_platform_verifier::Verifier::new(provider)?) };
        Ok(builder.with_custom_certificate_verifier(verifier).with_no_client_auth())
    }

    async fn open(&self) -> Result<Open> {
        let password = self.password.get()?;
        let place = format!("{}:{}", self.host, self.port);
        let mut stream = TcpStream::connect((self.host.as_str(), self.port)).await.with_context(|| format!("can't reach {place}. Check that it runs"))?;
        if self.port != SAFE_PORT {
            let mut plain = Client::new(stream);
            plain.read_response().await?.context("the mail server hung up")?;
            plain.run_command_and_check_ok("STARTTLS", None).await.context("the mail server doesn't offer encryption")?;
            stream = plain.into_inner();
        }
        let name = ServerName::try_from(self.host.clone())?;
        let safe = TlsConnector::from(Arc::new(self.tls()?)).connect(name, stream).await.context("can't start encryption with the mail server")?;
        let mut client = Client::new(safe);
        if self.port == SAFE_PORT {
            client.read_response().await?.context("the mail server hung up")?;
        }
        client.login(&self.user, &password).await.map_err(|(e, _)| anyhow!("can't sign in as {}: {e}", self.user))
    }

    /// The headers of the mail that a search finds, newest first. `days` holds the first and the last day.
    async fn headers(session: &mut Open, search: &str, days: (Option<Date>, Option<Date>), most: usize) -> Result<Vec<Email>> {
        // A higher number doesn't mean a newer email. Proton Mail Bridge gets the newest ones first, so its oldest
        // email has the highest number. Only the date tells. Look at recent email first, to compare fewer dates.
        let wanted = Search { from: days.0, to: days.1, ..Search::default() };
        // The mail server can count days in another time zone, so ask for a day more on each side.
        let until = days.1.and_then(|d| d.plus_days(2));
        let before = until.and_then(noon).map(|d| named("BEFORE", d)).transpose()?.unwrap_or_default();
        let last = days.1.unwrap_or_else(|| now().date);
        let mut numbers: Vec<u32> = Vec::new();
        for back in RECENT.map(Some).into_iter().chain([None]) {
            let start = back.and_then(|d| last.plus_days(-d)).max(days.0.and_then(|d| d.plus_days(-1)));
            let since = start.and_then(noon).map(|d| named("SINCE", d)).transpose()?.unwrap_or_default();
            // The character set has to come first.
            let (charset, rest) = search.strip_prefix(UTF8).map_or(("", search), |rest| (UTF8, rest));
            numbers = session.uid_search(format!("{charset}{since}{before}{rest}")).await?.into_iter().collect();
            if numbers.len() > most || wanted.has_dates() && !numbers.is_empty() {
                let dates: Vec<Fetch> = session.uid_fetch(set(&numbers), "(UID INTERNALDATE)").await?.try_collect().await?;
                let mut dated: Vec<_> = dates.iter().filter_map(|f| Some((f.internal_date()?, f.uid?))).collect();
                dated.retain(|(at, _)| !wanted.has_dates() || local(at.to_utc()).is_some_and(|at| wanted.fits(at.date)));
                dated.sort_unstable_by(|a, b| b.cmp(a));
                numbers = dated.into_iter().take(most).map(|(_, number)| number).collect();
            }
            if numbers.len() >= most {
                break;
            }
        }
        if numbers.is_empty() {
            return Ok(Vec::new());
        }
        let fetched: Vec<Fetch> = session.uid_fetch(set(&numbers), "(UID FLAGS INTERNALDATE BODY.PEEK[HEADER])").await?.try_collect().await?;
        let mut found: Vec<Email> = fetched.iter().filter_map(email).collect();
        found.sort_by_key(|e| std::cmp::Reverse(e.date));
        Ok(found)
    }

    async fn list(session: &mut Open) -> Result<Vec<Name>> {
        Ok(session.list(Some(""), Some("*")).await?.try_collect().await?)
    }

    async fn all_folders(session: &mut Open) -> Result<Vec<Folder>> {
        Ok(Imap::list(session).await?.iter().map(Folder::new).collect())
    }

    /// The folder with this use, such as Drafts.
    async fn folder(session: &mut Open, wanted: &NameAttribute<'_>, names: &[&str]) -> Result<Option<String>> {
        let all = Imap::list(session).await?;
        let by_use = all.iter().find(|n| n.attributes().contains(wanted));
        let found = by_use.or_else(|| all.iter().find(|n| names.iter().any(|w| n.name().eq_ignore_ascii_case(w))));
        Ok(found.map(|n| n.name().to_owned()))
    }

    /// Opens every folder at once, if the server has such a view. If not, opens the inbox. It opens them only to read.
    async fn look_everywhere(session: &mut Open) -> Result<()> {
        let all = Imap::folder(session, &NameAttribute::All, &["All Mail"]).await?;
        session.examine(all.as_deref().unwrap_or("INBOX")).await?;
        Ok(())
    }

    pub async fn since(&self, at: DateTime) -> Result<Vec<Email>> {
        let mut session = self.open().await?;
        session.examine("INBOX").await?;
        let found = Imap::headers(&mut session, &named("SINCE", at)?, (None, None), MOST).await?;
        _ = session.logout().await;
        Ok(found)
    }

    pub async fn find(&self, search: &Search, most: usize) -> Result<Vec<Email>> {
        let mut session = self.open().await?;
        if search.is_inbox() {
            session.examine("INBOX").await?;
        } else {
            Imap::look_everywhere(&mut session).await?;
        }
        let (words, state) = (&search.words, if search.unread { "UNSEEN " } else { "" });
        let charset = if words.is_ascii() { "" } else { UTF8 };
        let text = if words.is_empty() { "ALL".to_owned() } else { format!("TEXT {}", quoted(words)) };
        // IMAP puts the "or" first, as in "OR FROM a OR TO a FROM b".
        let places = search.people.iter().flat_map(|p| ["FROM", "TO"].map(|place| format!("{place} {}", quoted(p)))).collect_vec();
        let who = places.iter().enumerate().map(|(i, p)| if i + 1 < places.len() { format!("OR {p} ") } else { format!("{p} ") }).join("");
        let found = Imap::headers(&mut session, &format!("{charset}{state}{who}{text}"), (search.from, search.to), most).await?;
        _ = session.logout().await;
        Ok(found)
    }

    /// How many emails are in the inbox, once there are more than `seen`.
    pub async fn wait(&self, seen: Option<u64>) -> Result<u64> {
        let open = async {
            let mut session = self.open().await?;
            let count = u64::from(session.examine("INBOX").await?.exists);
            anyhow::Ok((session, count))
        };
        let (mut session, mut count) = tokio::time::timeout(PATIENCE, open).await.context("the mailbox takes too long to answer")??;
        if seen.is_some_and(|seen| seen >= count) && session.capabilities().await?.has_str("IDLE") {
            let mut idle = session.idle();
            idle.init().await?;
            // A change of a mark comes here too, so go on until the number grows.
            let until = tokio::time::Instant::now() + LISTEN;
            while let Some(left) = until.checked_duration_since(tokio::time::Instant::now()) {
                let IdleResponse::NewData(news) = idle.wait_with_timeout(left).0.await? else { break };
                if let Response::MailboxData(MailboxDatum::Exists(now)) = news.parsed() {
                    let old = std::mem::replace(&mut count, u64::from(*now));
                    if count > old {
                        break;
                    }
                }
            }
            session = idle.done().await?;
        }
        _ = session.logout().await;
        Ok(count)
    }

    pub async fn sent(&self, since: DateTime) -> Result<Vec<Sent>> {
        let mut session = self.open().await?;
        let folder = Imap::folder(&mut session, &NameAttribute::Sent, &["Sent", "Sent Items", "Sent Mail", "Sent Messages", "INBOX.Sent"]).await?;
        session.examine(&folder.context("this mailbox has no folder for sent email")?).await?;
        let numbers: Vec<u32> = session.uid_search(named("SINCE", since)?).await?.into_iter().collect();
        let mut sent = Vec::new();
        for part in numbers.chunks(MOST) {
            let what = "(UID INTERNALDATE BODY.PEEK[HEADER.FIELDS (TO CC MESSAGE-ID)])";
            let fetched: Vec<Fetch> = session.uid_fetch(set(part), what).await?.try_collect().await?;
            sent.extend(fetched.iter().filter_map(|f| {
                let message = MessageParser::default().parse(f.header()?)?;
                let to = [all_people(message.to()), all_people(message.cc())].concat();
                Some(Sent { id: message.message_id()?.to_owned(), at: local(f.internal_date()?.to_utc())?, to })
            }));
        }
        _ = session.logout().await;
        Ok(sent)
    }

    /// The text, and whether the user has read it.
    pub async fn read(&self, id: &str) -> Result<(String, bool)> {
        let mut session = self.open().await?;
        Imap::look_everywhere(&mut session).await?;
        let number = session
            .uid_search(format!("HEADER Message-ID {}", quoted(id)))
            .await?
            .into_iter()
            .next()
            .context("the mailbox doesn't have this email any more")?;
        let fetched: Vec<Fetch> = session.uid_fetch(number.to_string(), format!("(UID FLAGS BODY.PEEK[]<0.{MOST_BYTES}>)")).await?.try_collect().await?;
        let bytes = fetched.iter().find_map(|f| f.body()).context("the mail server sent an empty email")?;
        let message: Message = MessageParser::default().parse(bytes).context("can't read this email")?;
        let text = message.body_text(0).unwrap_or_default().into_owned();
        let is_read = fetched.iter().any(is_read);
        _ = session.logout().await;
        Ok((text, is_read))
    }

    pub async fn folders(&self) -> Result<Vec<String>> {
        let mut session = self.open().await?;
        let all = Imap::all_folders(&mut session).await?;
        _ = session.logout().await;
        Ok(all.into_iter().filter(|f| f.has_mail && !f.is_going && (!f.is_view || f.name.starts_with("Labels/"))).map(|f| f.name).collect())
    }

    /// The folder with this name. Makes it if it isn't there.
    async fn target(session: &mut Open, all: &[Folder], wanted: &str) -> Result<String> {
        if wanted == TRASH {
            let names = ["Trash", "Bin", "Deleted Items", "Deleted Messages", "INBOX.Trash"];
            return Imap::folder(session, &NameAttribute::Trash, &names).await?.context("this mailbox has no trash");
        }
        if wanted == ARCHIVE
            && let Some(found) = Imap::folder(session, &NameAttribute::Archive, &["Archive", "Archives", "INBOX.Archive"]).await?
        {
            return Ok(found);
        }
        // Proton Mail Bridge keeps the user's own folders inside this one, and allows no others beside it.
        let own = all.iter().find(|f| !f.has_mail && f.name == "Folders");
        let inside = own.filter(|_| !["Folders/", "Labels/"].iter().any(|start| wanted.starts_with(start))).map(|f| format!("{}/{wanted}", f.name));
        let same = |name: &str| all.iter().find(|f| f.has_mail && f.name.to_lowercase() == name.to_lowercase());
        if let Some(found) = same(wanted).or_else(|| same(inside.as_ref()?)) {
            if found.is_going {
                bail!("only you can delete email or call it junk");
            }
            return Ok(found.raw.clone());
        }
        let between = all.first().map_or("/", |f| f.between.as_str());
        let raw = encoded(&inside.unwrap_or_else(|| wanted.to_owned()).replace('/', between));
        session.create(&raw).await.with_context(|| format!("the mailbox can't make the folder {wanted}"))?;
        // Some email programs show only the folders that the user follows.
        _ = session.subscribe(&raw).await;
        Ok(raw)
    }

    pub async fn change(&self, change: &MailChange) -> Result<()> {
        let mut session = self.open().await?;
        let all = Imap::all_folders(&mut session).await?;
        let target = match &change.folder {
            // Without this command, a move is a copy and a deletion. Nothing here deletes email.
            Some(_) if !session.capabilities().await?.has_str("MOVE") => bail!("this mail server can't move email"),
            Some(folder) => Some(Imap::target(&mut session, &all, folder).await?),
            None => None,
        };
        // What is in the right folder already needs no move. Most of the rest is in the inbox.
        let others = all.iter().filter(|f| f.has_mail && !f.is_view && !f.is_going).map(|f| f.raw.as_str());
        let places = target.as_deref().into_iter().chain(["INBOX"]).chain(others).unique_by(|p| p.to_ascii_lowercase());
        let mut left: Vec<&str> = change.emails.iter().map(|e| e.id.as_str()).collect();
        for place in places {
            if left.is_empty() {
                break;
            }
            session.select(place).await?;
            let mut numbers: Vec<u32> = Vec::new();
            let mut missing = Vec::new();
            for id in left {
                // The brackets keep out an email whose id only ends like this one.
                let found = session.uid_search(format!("HEADER Message-ID {}", quoted(&format!("<{id}>")))).await?;
                if found.is_empty() {
                    missing.push(id);
                }
                numbers.extend(found);
            }
            left = missing;
            if numbers.is_empty() {
                continue;
            }
            if let Some(read) = change.read {
                let how = if read { "+FLAGS.SILENT (\\Seen)" } else { "-FLAGS.SILENT (\\Seen)" };
                let _: Vec<Fetch> = session.uid_store(set(&numbers), how).await?.try_collect().await?;
            }
            if let Some(target) = target.as_deref().filter(|t| *t != place) {
                session.uid_mv(set(&numbers), target).await.context("the mailbox refused to move the email")?;
            }
        }
        _ = session.logout().await;
        if !left.is_empty() {
            bail!("the mailbox doesn't have {} of these emails any more. The others are done", left.len());
        }
        Ok(())
    }

    pub async fn save_draft(&self, draft: &Draft) -> Result<()> {
        // Headers can't hold a line end, or the text could add its own.
        let to = people(&draft.to);
        if to.is_empty() || to.iter().any(|(_, address)| address.is_empty()) {
            bail!("\"{}\" isn't an email address", draft.to);
        }
        let mut message = MessageBuilder::new().from(self.address.clone()).to(to).subject(one_line(&draft.subject)).text_body(draft.text.clone());
        if let Some(id) = &draft.reply_to {
            message = message.in_reply_to(one_line(id)).references(one_line(id));
        }
        let bytes = message.write_to_vec()?;
        let mut session = self.open().await?;
        let folder = Imap::folder(&mut session, &NameAttribute::Drafts, &["Drafts", "INBOX.Drafts"]).await?.context("this mailbox has no folder for drafts")?;
        session.append(&folder, Some("(\\Draft \\Seen)"), None, &bytes).await.context("the mailbox refused the draft")?;
        _ = session.logout().await;
        Ok(())
    }
}
