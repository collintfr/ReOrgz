//! Lets the Git library connect to a server. The library, OpenSSL and libssh2 do all of the work, and
//! they check who the server is. This file only gives them settings, and explains their errors.

use std::cell::RefCell;
use std::ffi::CString;
use std::io;
use std::path::Path;
use std::sync::{Arc, Once};

use base64::{Engine, prelude::BASE64_STANDARD as BASE64};
use git2::{CertificateCheckStatus, Cred, CredentialType, Error, ErrorClass, ErrorCode, RemoteCallbacks, opts};
use parking_lot::Mutex;
use rules::sync::Failure;

use super::{GitSettings, Trust, key};
use crate::files::write_safely;
use crate::{SyncError, Synced};

const WAIT_MILLISECONDS: i32 = 45_000;

/// The library has one set of connection settings for the whole app. It holds the certificates that the library already has.
static SETTINGS: Mutex<Vec<Vec<u8>>> = Mutex::new(vec![]);

/// Runs `act` with everything that the library needs for this server. `home` is a folder for the library's own files.
pub(super) fn with_server<T>(s: &GitSettings, trust: &Arc<dyn Trust>, home: &Path, act: impl FnOnce(RemoteCallbacks) -> Result<T, Error>) -> Synced<T> {
    let mut certificates = SETTINGS.lock();
    static READY: Once = Once::new();
    READY.call_once(|| {
        // SAFETY: this runs once, and the lock keeps other connections out.
        unsafe {
            let _ = opts::set_server_connect_timeout_in_milliseconds(WAIT_MILLISECONDS);
            let _ = opts::set_server_timeout_in_milliseconds(WAIT_MILLISECONDS);
        }
    });
    let address = if s.uses_ssh() { Some(ssh_address(&s.url)?) } else { None };
    if address.is_some() {
        give_known_hosts(s, home)?;
    } else if s.url.starts_with("https:") {
        let now = trust.certificates();
        if *certificates != now {
            give_certificates(&now, home)?;
            *certificates = now;
        }
    }

    let failure = RefCell::new(None);
    let fail = |e: SyncError| {
        let text = e.to_string();
        failure.borrow_mut().get_or_insert(e);
        Error::from_str(&text)
    };
    let known = address.as_ref().and_then(|a| s.known_hosts.get(a));
    let mut callbacks = RemoteCallbacks::new();
    let mut is_second = false;
    callbacks.credentials(|_, name, wanted| {
        if wanted.contains(CredentialType::USERNAME) {
            return Cred::username(name.unwrap_or("reorgz"));
        }
        // The library asks again if the server said no.
        if std::mem::replace(&mut is_second, true) {
            return Err(fail(refused()));
        }
        if wanted.contains(CredentialType::SSH_KEY) {
            let key = key::private_text(&s.key).ok_or_else(|| fail(refused()))?;
            Cred::ssh_key_from_memory(name.unwrap_or("reorgz"), None, key.as_ref(), None)
        } else if s.token.is_empty() {
            Err(fail(refused()))
        } else {
            Cred::userpass_plaintext(if s.user.trim().is_empty() { "git" } else { &s.user }, &s.token)
        }
    });
    callbacks.certificate_check(|shown, _| {
        // Trust a server the first time. After that, and for every web address, the library decides.
        if let (Some(address), None, Some(key)) = (&address, known, shown.as_hostkey()) {
            let (Some(kind), Some(bytes)) = (key.hostkey_type(), key.hostkey()) else { return Ok(CertificateCheckStatus::CertificatePassthrough) };
            trust.host(address.clone(), format!("{} {}", kind.name(), BASE64.encode(bytes)));
            return Ok(CertificateCheckStatus::CertificateOk);
        }
        Ok(CertificateCheckStatus::CertificatePassthrough)
    });
    let done = act(callbacks);
    done.map_err(|e| failure.take().unwrap_or_else(|| explain(&e, known.is_some())))
}

/// The server's name as a `known_hosts` file writes it.
fn ssh_address(url: &str) -> Synced<String> {
    let bad = || SyncError::setup("The repository address isn't valid.");
    let url = gix_url::parse(url.trim().replace(' ', "%20").as_str()).map_err(|_| bad())?;
    let host = url.host().ok_or_else(bad)?;
    Ok(match url.port.unwrap_or(22) {
        22 => host.to_owned(),
        port => format!("[{host}]:{port}"),
    })
}

/// Gives libssh2 the servers that the app knows. It then refuses another key, and asks a server for the kind of key that it knows.
fn give_known_hosts(s: &GitSettings, home: &Path) -> io::Result<()> {
    // Old versions kept only a hash, which the library can't check. It refuses such a server until you forget it.
    let lines: String = s.known_hosts.iter().filter(|(_, key)| key.contains(' ')).map(|(address, key)| format!("{address} {key}\n")).collect();
    write_safely(&home.join(".ssh/known_hosts"), lines.as_bytes())?;
    let home = CString::new(home.to_string_lossy().as_bytes())?;
    // SAFETY: the library copies the text, and the lock keeps other connections out.
    unsafe { libgit2_sys::git_libgit2_opts(libgit2_sys::GIT_OPT_SET_HOMEDIR as _, home.as_ptr()) };
    Ok(())
}

/// Gives OpenSSL the certificates that the device trusts, so that the ones you added count too.
fn give_certificates(all: &[Vec<u8>], home: &Path) -> Synced<()> {
    let pem: String = all.iter().map(|c| format!("-----BEGIN CERTIFICATE-----\n{}\n-----END CERTIFICATE-----\n", BASE64.encode(c))).collect();
    let file = home.join("certificates.pem");
    write_safely(&file, pem.as_bytes())?;
    // SAFETY: the lock keeps other connections out.
    Ok(unsafe { opts::set_ssl_cert_file(file) }?)
}

fn no_repository() -> SyncError {
    SyncError::setup("The Git server has no repository at this address.")
}

fn refused() -> SyncError {
    SyncError::new(Failure::SignIn, "The Git server refused your token or key.")
}

fn explain(e: &Error, is_known: bool) -> SyncError {
    let text = e.message();
    let has = |words: &[&str]| words.iter().any(|w| text.to_lowercase().contains(w));
    let status = text.split_once("status code: ").and_then(|(_, n)| n.parse::<u16>().ok());
    match (e.code(), e.class(), status) {
        (ErrorCode::Auth, ..) | (.., Some(401 | 403)) => refused(),
        (.., Some(404 | 410)) => no_repository(),
        (.., Some(n)) if n >= 500 => SyncError::new(Failure::Server, format!("The Git server answered with error {n}.")),
        // The library also stops if the server no longer has the kind of key that it knows.
        (ErrorCode::Certificate, ErrorClass::Ssh, _) if is_known => changed(),
        (_, ErrorClass::Ssh, _) if is_known && has(&["exchange encryption keys"]) => changed(),
        (_, ErrorClass::Ssl, _) if has(&["certificate"]) => {
            SyncError::setup(format!("Your device doesn't trust this server's certificate. Check the address, or add the certificate to your device. ({text})"))
        }
        (ErrorCode::NotFound, ..) => no_repository(),
        // A web page in place of a repository, such as a sign-in page, or what the server says about a wrong path.
        _ if has(&["content-type", "not found", "no such file", "does not appear to be a git", "could not find repository"]) => no_repository(),
        _ => SyncError::unreachable(text),
    }
}

fn changed() -> SyncError {
    SyncError::setup("The server's identity changed. If you expected this, forget the server in Git settings.")
}

#[cfg(test)]
mod tests {
    use super::ssh_address;

    #[test]
    fn every_kind_of_ssh_address_has_the_name_that_older_versions_saved() {
        let name = |url| ssh_address(url).unwrap();
        assert_eq!(name("git@home.net:notes.git"), "home.net");
        assert_eq!(name("ssh://me@home.net/srv/my notes"), "home.net");
        assert_eq!(name("ssh://me@home.net:22/srv/notes"), "home.net");
        assert_eq!(name("ssh://me@home.net:2222/srv/notes"), "[home.net]:2222");
    }
}
