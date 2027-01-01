//! Connects Git to a server, over HTTP or SSH. The Git library only reads and writes here.

use std::cell::RefCell;
use std::io::{self, Read, Write};
use std::sync::{Arc, LazyLock, Once};
use std::time::Duration;

use git2::transport::{Service, SmartSubtransport, SmartSubtransportStream, Transport};
use parking_lot::Mutex;
use reqwest::{Client, Response, StatusCode, Url};
use rules::sync::Failure;
use russh::client::{self, Handle};
use russh::keys::{PrivateKeyWithHashAlg, PublicKeyOrCertificate};
use russh::{Channel, ChannelMsg, ChannelWriteHalf, Disconnect, Preferred};
use rustls::client::danger::{HandshakeSignatureValid, ServerCertVerified, ServerCertVerifier};
use rustls::client::verify_server_name;
use rustls::crypto::{CryptoProvider, aws_lc_rs, verify_tls12_signature, verify_tls13_signature};
use rustls::pki_types::{CertificateDer, ServerName, UnixTime};
use rustls::server::ParsedCertificate;
use rustls::{ClientConfig, DigitallySignedStruct, SignatureScheme};
use tokio::runtime::{Builder, Runtime};

use super::{GitSettings, Trust, key};
use crate::{SyncError, Synced};

const WAIT: Duration = Duration::from_secs(45);
/// The address that the Git library sees in place of the real one.
pub(super) const ADDRESS: &str = "reorgz://server";

static RUNTIME: LazyLock<Runtime> =
    LazyLock::new(|| Builder::new_multi_thread().worker_threads(1).thread_name("git").enable_all().build().expect("the system can start a thread"));

thread_local! { static NOW: RefCell<Option<Arc<Link>>> = const { RefCell::new(None) } }

/// The way to one server.
pub(super) struct Link {
    settings: GitSettings,
    trust: Arc<dyn Trust>,
    /// The real reason why the connection failed. The Git library only passes on a text.
    failure: Mutex<Option<SyncError>>,
}

/// Runs `act` while the Git library uses this link. An error is the real reason, if the link knows it.
pub(super) fn with_link<T>(settings: &GitSettings, trust: Arc<dyn Trust>, act: impl FnOnce() -> Result<T, git2::Error>) -> Synced<T> {
    static READY: Once = Once::new();
    READY.call_once(|| {
        let make = |remote: &git2::Remote| {
            let link = NOW.with_borrow(Clone::clone).ok_or_else(|| git2::Error::from_str("No connection is open."))?;
            let is_http = !link.settings.uses_ssh();
            Transport::smart(remote, is_http, Connection(link))
        };
        // SAFETY: this runs once, before the library makes its first connection.
        unsafe { git2::transport::register("reorgz", make) }.expect("the name is free");
    });
    let link = Arc::new(Link { settings: settings.clone(), trust, failure: Mutex::new(None) });
    let before = NOW.replace(Some(link.clone()));
    let done = act();
    NOW.set(before);
    done.map_err(|e| link.failure.lock().take().unwrap_or_else(|| explain(&e)))
}

fn explain(e: &git2::Error) -> SyncError {
    let text = e.message();
    let is_missing = e.code() == git2::ErrorCode::NotFound
        || ["not found", "no such", "does not appear to be a git", "could not find repository"].iter().any(|w| text.to_lowercase().contains(w));
    if is_missing { no_repository() } else { SyncError::unreachable(text) }
}

fn no_repository() -> SyncError {
    SyncError::setup("The Git server has no repository at this address.")
}

fn refused() -> SyncError {
    SyncError::new(Failure::SignIn, "The Git server refused your token or key.")
}

impl Link {
    /// Keeps the first reason, and gives the Git library something to stop with.
    fn fail(&self, e: SyncError) -> io::Error {
        let text = e.to_string();
        self.failure.lock().get_or_insert(e);
        io::Error::other(text)
    }

    fn run<T>(&self, work: impl Future<Output = Synced<T>>) -> io::Result<T> {
        let timed = async { tokio::time::timeout(WAIT, work).await.unwrap_or_else(|_| Err(SyncError::unreachable("The Git server didn't answer in time."))) };
        RUNTIME.block_on(timed).map_err(|e| self.fail(e))
    }
}

struct Connection(Arc<Link>);

impl SmartSubtransport for Connection {
    fn action(&self, _: &str, service: Service) -> Result<Box<dyn SmartSubtransportStream>, git2::Error> {
        let (name, asks) = match service {
            Service::UploadPackLs => ("git-upload-pack", true),
            Service::UploadPack => ("git-upload-pack", false),
            Service::ReceivePackLs => ("git-receive-pack", true),
            Service::ReceivePack => ("git-receive-pack", false),
        };
        let link = self.0.clone();
        if !link.settings.uses_ssh() {
            return Ok(Box::new(Web { link, name, asks, sent: vec![], answer: None, rest: vec![], at: 0 }));
        }
        let shell = link.run(Shell::open(link.clone(), name)).map_err(|e| git2::Error::from_str(&e.to_string()))?;
        Ok(Box::new(shell))
    }

    fn close(&self) -> Result<(), git2::Error> {
        Ok(())
    }
}

// HTTP

/// One question over HTTP. It goes out when the Git library wants to read the answer.
struct Web {
    link: Arc<Link>,
    name: &'static str,
    /// True for the first question, which asks what the server has.
    asks: bool,
    sent: Vec<u8>,
    answer: Option<Response>,
    rest: Vec<u8>,
    at: usize,
}

impl Web {
    async fn send(&self) -> Synced<Response> {
        let Web { link, name, .. } = self;
        let s = &link.settings;
        let base = s.url.trim_end_matches('/');
        let address = if self.asks { format!("{base}/info/refs?service={name}") } else { format!("{base}/{name}") };
        let address = Url::parse(&address).map_err(|_| SyncError::setup("The repository address isn't valid."))?;
        let client = client(link.trust.clone())?;
        let mut ask = if self.asks {
            client.get(address)
        } else {
            client
                .post(address)
                .header("Content-Type", format!("application/x-{name}-request"))
                .header("Accept", format!("application/x-{name}-result"))
                .body(self.sent.clone())
        };
        if !s.token.is_empty() {
            ask = ask.basic_auth(if s.user.trim().is_empty() { "git" } else { &s.user }, Some(&s.token));
        }
        let answer = ask.send().await.map_err(|e| link.failure.lock().take().unwrap_or_else(|| unanswered(&e)))?;
        let kind = answer.headers().get("Content-Type").and_then(|k| k.to_str().ok()).unwrap_or_default();
        match answer.status() {
            StatusCode::UNAUTHORIZED | StatusCode::FORBIDDEN => Err(refused()),
            StatusCode::NOT_FOUND | StatusCode::GONE => Err(no_repository()),
            s if s.is_server_error() => Err(SyncError::new(Failure::Server, format!("The Git server answered with error {}.", s.as_u16()))),
            s if !s.is_success() => Err(SyncError::unreachable(format!("The Git server answered with {}.", s.as_u16()))),
            // A web page in place of a repository, such as a sign-in page.
            _ if !kind.starts_with(&format!("application/x-{name}-")) => Err(no_repository()),
            _ => Ok(answer),
        }
    }
}

impl Read for Web {
    fn read(&mut self, into: &mut [u8]) -> io::Result<usize> {
        if self.answer.is_none() {
            self.answer = Some(self.link.run(self.send())?);
        }
        while self.at == self.rest.len() {
            let Some(answer) = &mut self.answer else { return Ok(0) };
            let Some(next) = self.link.run(async { answer.chunk().await.map_err(|e| SyncError::unreachable(reason(&e))) })? else { return Ok(0) };
            (self.rest, self.at) = (next.to_vec(), 0);
        }
        let count = into.len().min(self.rest.len() - self.at);
        into[..count].copy_from_slice(&self.rest[self.at..self.at + count]);
        self.at += count;
        Ok(count)
    }
}

impl Write for Web {
    fn write(&mut self, bytes: &[u8]) -> io::Result<usize> {
        self.sent.extend_from_slice(bytes);
        Ok(bytes.len())
    }
    fn flush(&mut self) -> io::Result<()> {
        Ok(())
    }
}

/// The first cause says the most.
fn reason(e: &dyn std::error::Error) -> String {
    std::iter::successors(Some(e), |e| e.source()).last().unwrap_or(e).to_string()
}

/// The next cause. `source` skips the error inside an `io::Error`, so this looks there first.
fn inside<'a>(e: &'a (dyn std::error::Error + 'static)) -> Option<&'a (dyn std::error::Error + 'static)> {
    match e.downcast_ref::<io::Error>().and_then(|e| e.get_ref()) {
        Some(inner) => Some(inner),
        None => e.source(),
    }
}

/// Why a question got no answer. You can solve a problem with a certificate, but a lost connection comes back by itself.
fn unanswered(e: &reqwest::Error) -> SyncError {
    if std::iter::successors(Some(e as &(dyn std::error::Error + 'static)), |e| inside(*e)).any(|e| e.is::<rustls::Error>()) {
        SyncError::setup(format!(
            "Your device doesn't trust this server's certificate. Check the address, or add the certificate to your device. ({})",
            reason(e)
        ))
    } else {
        SyncError::unreachable(reason(e))
    }
}

fn client(trust: Arc<dyn Trust>) -> Synced<Client> {
    let crypto = Arc::new(aws_lc_rs::default_provider());
    let check = Arc::new(DeviceTrust { trust, crypto: crypto.clone() });
    let mut tls = ClientConfig::builder_with_provider(crypto)
        .with_safe_default_protocol_versions()
        .map_err(SyncError::setup_from)?
        .dangerous()
        .with_custom_certificate_verifier(check)
        .with_no_client_auth();
    tls.alpn_protocols = vec![b"h2".into(), b"http/1.1".into()];
    Client::builder().tls_backend_preconfigured(tls).user_agent("git/2 ReOrgz").connect_timeout(WAIT).build().map_err(SyncError::setup_from)
}

impl SyncError {
    fn setup_from(e: impl std::error::Error) -> SyncError {
        SyncError::setup(reason(&e))
    }
}

/// Asks the device if it trusts a certificate. So certificates that the user added count too.
#[derive(Debug)]
struct DeviceTrust {
    trust: Arc<dyn Trust>,
    crypto: Arc<CryptoProvider>,
}

impl ServerCertVerifier for DeviceTrust {
    fn verify_server_cert(
        &self,
        first: &CertificateDer,
        others: &[CertificateDer],
        name: &ServerName,
        _: &[u8],
        _: UnixTime,
    ) -> Result<ServerCertVerified, rustls::Error> {
        verify_server_name(&ParsedCertificate::try_from(first)?, name)?;
        let chain = std::iter::once(first).chain(others).map(|c| c.to_vec()).collect();
        if self.trust.certificate(chain) { Ok(ServerCertVerified::assertion()) } else { Err(rustls::CertificateError::UnknownIssuer.into()) }
    }

    fn verify_tls12_signature(&self, message: &[u8], cert: &CertificateDer, signed: &DigitallySignedStruct) -> Result<HandshakeSignatureValid, rustls::Error> {
        verify_tls12_signature(message, cert, signed, &self.crypto.signature_verification_algorithms)
    }

    fn verify_tls13_signature(&self, message: &[u8], cert: &CertificateDer, signed: &DigitallySignedStruct) -> Result<HandshakeSignatureValid, rustls::Error> {
        verify_tls13_signature(message, cert, signed, &self.crypto.signature_verification_algorithms)
    }

    fn supported_verify_schemes(&self) -> Vec<SignatureScheme> {
        self.crypto.signature_verification_algorithms.supported_schemes()
    }
}

// SSH

/// Where an SSH address leads.
#[derive(Debug, PartialEq)]
struct Place {
    user: String,
    host: String,
    port: u16,
    path: String,
}

impl Place {
    /// Reads "ssh://git@host:22/path" and "git@host:path".
    fn parse(url: &str) -> Option<Place> {
        let (who, path, port) = if let Some(rest) = url.strip_prefix("ssh://") {
            let (who, path) = rest.split_once('/')?;
            let (who, port) = match who.rsplit_once(':') {
                Some((who, port)) if !port.ends_with(']') => (who, port.parse().ok()?),
                _ => (who, 22),
            };
            // "/~me/notes" is a path in a home folder.
            (who, if path.starts_with('~') { path.to_owned() } else { format!("/{path}") }, port)
        } else {
            let (who, path) = url.split_once(':')?;
            (who, path.to_owned(), 22)
        };
        let (user, host) = who.rsplit_once('@').unwrap_or(("reorgz", who));
        Some(Place { user: user.to_owned(), host: host.trim_matches(['[', ']']).to_owned(), port, path })
    }
}

struct Guard {
    link: Arc<Link>,
    address: String,
}

impl client::Handler for Guard {
    type Error = russh::Error;

    /// Trusts a server the first time, and refuses it if its key changes later.
    async fn check_server_key(&mut self, shown: &PublicKeyOrCertificate) -> Result<bool, russh::Error> {
        let PublicKeyOrCertificate::PublicKey { key: shown, .. } = shown else { return Ok(false) };
        let line = key::line(shown);
        let old = self.link.settings.known_hosts.get(&self.address);
        if old.is_some_and(|old| !key::is_known(old, shown)) {
            self.link.fail(SyncError::setup("The server's identity changed. If you expected this, forget the server in Git settings."));
            return Ok(false);
        }
        if old != Some(&line) {
            self.link.trust.host(self.address.clone(), line);
        }
        Ok(true)
    }
}

/// A Git program that runs on the server.
struct Shell {
    link: Arc<Link>,
    session: Handle<Guard>,
    writer: ChannelWriteHalf<client::Msg>,
    reader: russh::ChannelReadHalf,
    rest: Vec<u8>,
    at: usize,
    /// What the program says about problems.
    errors: String,
}

impl Shell {
    async fn open(link: Arc<Link>, program: &str) -> Synced<Shell> {
        let s = &link.settings;
        let place = Place::parse(&s.url).ok_or_else(|| SyncError::setup("The repository address isn't valid."))?;
        let own = key::read_key(&s.key).ok_or_else(|| SyncError::setup("Create an SSH key first."))?;
        let address = if place.port == 22 { place.host.clone() } else { format!("[{}]:{}", place.host, place.port) };
        let usual = Preferred::default();
        let wanted = key::wanted(s.known_hosts.get(&address).map(String::as_str), &usual.key);
        let mut config = client::Config::default();
        (config.preferred, config.nodelay) = (Preferred { key: wanted.into(), ..usual }, true);
        let broken = |e: russh::Error| link.failure.lock().take().unwrap_or_else(|| SyncError::unreachable(reason(&e)));
        let mut session = client::connect(Arc::new(config), (place.host.as_str(), place.port), Guard { link: link.clone(), address }).await.map_err(broken)?;
        let signed = session.authenticate_publickey(place.user, PrivateKeyWithHashAlg::new(Arc::new(own), None)).await.map_err(broken)?;
        if !signed.success() {
            return Err(refused());
        }
        let channel: Channel<client::Msg> = session.channel_open_session().await.map_err(broken)?;
        channel.exec(false, format!("{program} {}", quoted(&place.path))).await.map_err(broken)?;
        let (reader, writer) = channel.split();
        Ok(Shell { link, session, writer, reader, rest: vec![], at: 0, errors: String::new() })
    }
}

/// The server's shell reads the path as one word. "~me" at the start keeps its meaning.
fn quoted(path: &str) -> String {
    let (home, rest) = if path.starts_with('~') { path.split_at(path.find('/').unwrap_or(path.len())) } else { ("", path) };
    let is_name = home.chars().skip(1).all(|c| c.is_ascii_alphanumeric() || "-_.".contains(c));
    let (home, rest) = if is_name { (home, rest) } else { ("", path) };
    format!("{home}'{}'", rest.replace('\'', r"'\''"))
}

impl Read for Shell {
    fn read(&mut self, into: &mut [u8]) -> io::Result<usize> {
        while self.at == self.rest.len() {
            let Shell { link, reader, errors, .. } = self;
            match link.run(async { Ok(reader.wait().await) })? {
                Some(ChannelMsg::Data { data }) => (self.rest, self.at) = (data.to_vec(), 0),
                Some(ChannelMsg::ExtendedData { data, .. }) => errors.push_str(&String::from_utf8_lossy(&data)),
                None if !errors.trim().is_empty() => {
                    let e = explain(&git2::Error::from_str(errors.trim()));
                    return Err(link.fail(e));
                }
                None => return Ok(0),
                _ => {}
            }
        }
        let count = into.len().min(self.rest.len() - self.at);
        into[..count].copy_from_slice(&self.rest[self.at..self.at + count]);
        self.at += count;
        Ok(count)
    }
}

impl Write for Shell {
    fn write(&mut self, bytes: &[u8]) -> io::Result<usize> {
        let Shell { link, writer, .. } = self;
        link.run(async { writer.data(bytes).await.map_err(SyncError::unreachable) })?;
        Ok(bytes.len())
    }
    fn flush(&mut self) -> io::Result<()> {
        Ok(())
    }
}

impl Drop for Shell {
    fn drop(&mut self) {
        let _ = RUNTIME.block_on(async { tokio::time::timeout(Duration::from_secs(1), self.session.disconnect(Disconnect::ByApplication, "", "")).await });
    }
}

#[cfg(test)]
mod tests {
    use super::{Place, quoted};

    #[test]
    fn every_kind_of_ssh_address_leads_to_the_right_path() {
        let parse = |url| Place::parse(url).map(|p| (p.user, p.host, p.port, p.path));
        let place = |user: &str, host: &str, port, path: &str| Some((user.into(), host.into(), port, path.into()));
        assert_eq!(parse("git@home.net:notes.git"), place("git", "home.net", 22, "notes.git"));
        assert_eq!(parse("ssh://me@home.net:2222/srv/my notes"), place("me", "home.net", 2222, "/srv/my notes"));
        assert_eq!(parse("ssh://me@[fd00::1]/~/notes"), place("me", "fd00::1", 22, "~/notes"));
        assert_eq!(quoted("~/it's; rm -rf"), r"~'/it'\''s; rm -rf'");
        assert_eq!(quoted("~$(id)/x"), "'~$(id)/x'");
    }
}
