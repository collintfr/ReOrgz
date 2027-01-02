//! Asks web servers. libcurl and OpenSSL do all of the work, and they check who the server is. This file
//! only gives them settings, and explains their errors.

use std::time::Duration;

use curl::easy::{Auth, Easy2, Handler, List, PostRedirections, WriteError};
use openssl::x509::X509;
use rules::sync::Failure;
use url::Url;

use crate::trust::{Trust, pem};
use crate::{SyncError, Synced};

const CONNECT: Duration = Duration::from_secs(20);
/// A server that sends nothing for this long is gone.
const SILENCE: Duration = Duration::from_secs(60);
const UNTRUSTED: &str = "Your device doesn't trust this server's certificate. Check the address, or add the certificate to your device.";

pub struct Answer {
    pub code: u32,
    pub body: Vec<u8>,
    /// How many seconds the server asks us to wait.
    pub wait: Option<i64>,
}

struct Reader {
    answer: Answer,
    most: usize,
    is_too_large: bool,
}

impl Handler for Reader {
    fn write(&mut self, data: &[u8]) -> Result<usize, WriteError> {
        if self.answer.body.len() + data.len() > self.most {
            self.is_too_large = true;
            return Ok(0);
        }
        self.answer.body.extend_from_slice(data);
        Ok(data.len())
    }

    fn header(&mut self, data: &[u8]) -> bool {
        let line = String::from_utf8_lossy(data);
        if line.starts_with("HTTP/") {
            // Another answer begins, such as after a redirect or a sign-in.
            self.answer.wait = None;
        } else if let Some((name, value)) = line.split_once(':')
            && name.eq_ignore_ascii_case("retry-after")
        {
            self.answer.wait = value.trim().parse().ok();
        }
        true
    }
}

/// One server, and how to reach it. It keeps the connection open between questions.
pub struct Web {
    easy: Easy2<Reader>,
    /// What to tell the user if the library refuses the server's certificate.
    pub untrusted: &'static str,
    /// True if a question may follow the server to another address. Headers such as a key go along.
    pub follows: bool,
}

impl Web {
    /// Trusts only `certificate` if the user pasted one, and otherwise what the device trusts.
    pub fn new(certificate: &str, trust: &dyn Trust, most: usize) -> Synced<Web> {
        let answer = Answer { code: 0, body: Vec::new(), wait: None };
        let mut easy = Easy2::new(Reader { answer, most, is_too_large: false });
        let set = |easy: &mut Easy2<Reader>| {
            easy.connect_timeout(CONNECT)?;
            easy.low_speed_limit(1)?;
            easy.low_speed_time(SILENCE)?;
            easy.useragent("ReOrgz")
        };
        set(&mut easy).map_err(|e| explain(&e))?;
        let trusted = if certificate.trim().is_empty() {
            pem(&trust.certificates())
        } else {
            pasted(certificate)?;
            certificate.trim().to_owned()
        };
        // Without any certificate, the library trusts nobody.
        if !trusted.is_empty() {
            easy.ssl_cainfo_blob(trusted.as_bytes()).map_err(|e| explain(&e))?;
        }
        Ok(Web { easy, untrusted: UNTRUSTED, follows: true })
    }

    /// Lets the library sign in, in the safest way that the server offers.
    pub fn sign_in(&mut self, user: &str, password: &str) -> Synced<()> {
        let mut set = || {
            self.easy.http_auth(Auth::new().basic(true).digest(true))?;
            self.easy.username(user)?;
            self.easy.password(password)
        };
        set().map_err(|e| explain(&e))
    }

    /// Takes `name` for this device, and never asks a proxy on the way.
    pub fn stay_here(&mut self, name: &str, port: u16) -> Synced<()> {
        let mut set = || {
            let mut list = List::new();
            list.append(&format!("{name}:{port}:127.0.0.1,[::1]"))?;
            self.easy.resolve(list)?;
            self.easy.proxy("")
        };
        set().map_err(|e| explain(&e))
    }

    /// Waits for the answer. A request that changes something never follows the server to another address.
    pub fn ask(&mut self, method: &str, address: &Url, headers: &[(&str, &str)], body: Option<&[u8]>) -> Synced<Answer> {
        let easy = &mut self.easy;
        let mut set = || {
            easy.url(address.as_str())?;
            if let Some(body) = body {
                easy.post(true)?;
                easy.post_fields_copy(body)?;
            } else {
                easy.get(true)?;
            }
            easy.custom_request(method)?;
            easy.follow_location(self.follows && ["GET", "PROPFIND"].contains(&method))?;
            // Without this, the question loses its text on the way to the new address.
            easy.post_redirections(PostRedirections::new().redirect_all(true))?;
            let mut list = List::new();
            // Some servers don't know this header, and the library would wait for them.
            list.append("Expect:")?;
            for (name, value) in headers {
                list.append(&format!("{name}: {value}"))?;
            }
            easy.http_headers(list)
        };
        set().map_err(|e| explain(&e))?;
        let reader = easy.get_mut();
        (reader.answer, reader.is_too_large) = (Answer { code: 0, body: Vec::new(), wait: None }, false);
        let done = easy.perform();
        if easy.get_ref().is_too_large {
            return Err(SyncError::setup("The file is too large."));
        }
        if let Err(e) = done {
            let is_untrusted = e.is_peer_failed_verification() || e.is_ssl_cacert() || e.is_ssl_cacert_badfile();
            return Err(if is_untrusted { SyncError::setup(format!("{} ({})", self.untrusted, text(&e))) } else { explain(&e) });
        }
        let code = easy.response_code().map_err(|e| explain(&e))?;
        let Answer { body, wait, .. } = std::mem::replace(&mut easy.get_mut().answer, Answer { code: 0, body: Vec::new(), wait: None });
        Ok(Answer { code, body, wait })
    }
}

/// Reads the certificates that the user pasted.
pub fn pasted(text: &str) -> Synced<Vec<X509>> {
    let all = X509::stack_from_pem(text.trim().as_bytes()).unwrap_or_default();
    if all.is_empty() { Err(SyncError::setup("The certificate isn't valid. Paste the text that starts with BEGIN CERTIFICATE.")) } else { Ok(all) }
}

/// The address that the user typed, with one slash at the end.
pub fn typed(address: &str) -> Option<Url> {
    let url = Url::parse(&format!("{}/", address.trim().trim_end_matches('/'))).ok()?;
    (["http", "https"].contains(&url.scheme()) && url.has_host()).then_some(url)
}

fn text(e: &curl::Error) -> &str {
    e.extra_description().unwrap_or(e.description())
}

fn explain(e: &curl::Error) -> SyncError {
    let text = text(e);
    // OpenSSL names its own errors. Without one, the connection broke.
    if e.is_url_malformed() || e.is_unsupported_protocol() || e.is_ssl_connect_error() && text.contains("error:") {
        return SyncError::setup(text);
    }
    if e.is_too_many_redirects() {
        return SyncError::new(Failure::Server, text);
    }
    SyncError::unreachable(text)
}
