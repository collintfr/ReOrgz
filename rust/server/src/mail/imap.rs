//! Reads a mailbox over IMAP. Proton Mail Bridge offers one on the same machine.

use std::fmt;
use std::net::IpAddr;
use std::path::PathBuf;
use std::sync::Arc;

use anyhow::{Context, Result, anyhow, bail};
use async_imap::types::{Fetch, Flag, NameAttribute};
use async_imap::{Client, Session};
use futures_util::TryStreamExt;
use mail_builder::MessageBuilder;
use mail_parser::{Address, Message, MessageParser};
use orgzly::DateTime;
use rules::thoughty::{Draft, Email};
use tokio::net::TcpStream;
use tokio_rustls::TlsConnector;
use tokio_rustls::client::TlsStream;
use tokio_rustls::rustls::ClientConfig;
use tokio_rustls::rustls::client::danger::{HandshakeSignatureValid, ServerCertVerified, ServerCertVerifier};
use tokio_rustls::rustls::crypto::{CryptoProvider, aws_lc_rs, verify_tls12_signature, verify_tls13_signature};
use tokio_rustls::rustls::pki_types::{CertificateDer, ServerName, UnixTime};
use tokio_rustls::rustls::{DigitallySignedStruct, Error, SignatureScheme};

use crate::config::secret;

use super::{MOST_FOUND, local, moment};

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

fn set(numbers: &[u32]) -> String {
    numbers.iter().map(u32::to_string).collect::<Vec<_>>().join(",")
}

/// Puts words in quotes. They can't hold a line end, or they could start another command.
fn quoted(text: &str) -> String {
    let safe: String = text.chars().map(|c| if c.is_control() { ' ' } else { c }).collect();
    format!("\"{}\"", safe.replace('\\', "\\\\").replace('"', "\\\""))
}

fn addresses(all: Option<&Address>) -> String {
    let one = |a: &mail_parser::Addr| match (a.name(), a.address()) {
        (Some(name), Some(address)) => format!("{name} <{address}>"),
        (name, address) => address.or(name).unwrap_or_default().to_owned(),
    };
    all.into_iter().flat_map(|a| a.iter()).map(one).collect::<Vec<_>>().join(", ")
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

    /// The headers of the mail that a search finds, newest first.
    async fn headers(session: &mut Open, search: &str, most: usize) -> Result<Vec<Email>> {
        // A higher number doesn't mean a newer email. Proton Mail Bridge gets the newest ones first, so its oldest
        // email has the highest number. Only the date tells. Look at recent email first, to compare fewer dates.
        let mut numbers: Vec<u32> = Vec::new();
        for days in RECENT.map(Some).into_iter().chain([None]) {
            let since = days.map(|d| (chrono::Local::now() - chrono::TimeDelta::days(d)).format("SINCE %d-%b-%Y ").to_string());
            // The character set has to come first.
            let (charset, rest) = search.strip_prefix(UTF8).map_or(("", search), |rest| (UTF8, rest));
            numbers = session.uid_search(format!("{charset}{}{rest}", since.unwrap_or_default())).await?.into_iter().collect();
            if numbers.len() >= most {
                break;
            }
        }
        if numbers.len() > most {
            let dates: Vec<Fetch> = session.uid_fetch(set(&numbers), "(UID INTERNALDATE)").await?.try_collect().await?;
            let mut dated: Vec<_> = dates.iter().filter_map(|f| Some((f.internal_date()?, f.uid?))).collect();
            dated.sort_unstable_by(|a, b| b.cmp(a));
            numbers = dated.into_iter().take(most).map(|(_, number)| number).collect();
        }
        if numbers.is_empty() {
            return Ok(Vec::new());
        }
        let fetched: Vec<Fetch> = session.uid_fetch(set(&numbers), "(UID FLAGS INTERNALDATE BODY.PEEK[HEADER])").await?.try_collect().await?;
        let mut found: Vec<Email> = fetched.iter().filter_map(email).collect();
        found.sort_by_key(|e| std::cmp::Reverse(e.date));
        Ok(found)
    }

    /// The folder with this use, such as Drafts.
    async fn folder(session: &mut Open, wanted: &NameAttribute<'_>, names: &[&str]) -> Result<Option<String>> {
        let all: Vec<_> = session.list(Some(""), Some("*")).await?.try_collect().await?;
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
        let day = moment(at)?.format("%d-%b-%Y");
        let found = Imap::headers(&mut session, &format!("SINCE {day}"), MOST).await?;
        _ = session.logout().await;
        Ok(found)
    }

    pub async fn find(&self, words: &str, unread: bool) -> Result<Vec<Email>> {
        let mut session = self.open().await?;
        let state = if unread { "UNSEEN " } else { "" };
        let search = if words.is_empty() {
            session.examine("INBOX").await?;
            format!("{state}ALL")
        } else {
            Imap::look_everywhere(&mut session).await?;
            let charset = if words.is_ascii() { "" } else { UTF8 };
            format!("{charset}{state}TEXT {}", quoted(words))
        };
        let found = Imap::headers(&mut session, &search, MOST_FOUND).await?;
        _ = session.logout().await;
        Ok(found)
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

    pub async fn save_draft(&self, draft: &Draft) -> Result<()> {
        // Headers can't hold a line end, or the text could add its own.
        let clean = |text: &str| text.split_whitespace().collect::<Vec<_>>().join(" ");
        let to = MessageParser::default().parse(format!("To: {}\r\n\r\n", clean(&draft.to)).as_bytes()).map(|m| m.to().cloned().map(Address::into_owned));
        let to: Vec<(String, String)> = to
            .flatten()
            .into_iter()
            .flat_map(|a| a.iter().map(|a| (a.name().unwrap_or_default().to_owned(), a.address().unwrap_or_default().to_owned())).collect::<Vec<_>>())
            .collect();
        if to.is_empty() || to.iter().any(|(_, address)| address.is_empty()) {
            bail!("\"{}\" isn't an email address", draft.to);
        }
        let mut message = MessageBuilder::new().from(self.address.clone()).to(to).subject(clean(&draft.subject)).text_body(draft.text.clone());
        if let Some(id) = &draft.reply_to {
            message = message.in_reply_to(clean(id)).references(clean(id));
        }
        let bytes = message.write_to_vec()?;
        let mut session = self.open().await?;
        let folder = Imap::folder(&mut session, &NameAttribute::Drafts, &["Drafts", "INBOX.Drafts"]).await?.context("this mailbox has no folder for drafts")?;
        session.append(&folder, Some("(\\Draft \\Seen)"), None, &bytes).await.context("the mailbox refused the draft")?;
        _ = session.logout().await;
        Ok(())
    }
}
