//! Asks the Syncthing app on this device how it is doing. Syncthing itself moves the files.

use std::path::{Path, PathBuf};
use std::sync::Arc;

use rules::sync::Failure;
use serde_json::Value;
use url::Url;

use crate::trust::Trust;
use crate::web::{Web, pasted, typed};
use crate::{SyncError, Synced};

const UNTRUSTED: &str = "ReOrgz doesn't trust Syncthing's certificate. Open the Syncthing settings in ReOrgz and paste the text in https-cert.pem.";

#[derive(Clone, Debug)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct SyncthingAccess {
    pub url: String,
    pub key: String,
    /// The certificate that Syncthing made for itself.
    pub certificate: String,
}

#[derive(Clone, Debug, PartialEq)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct SyncthingState {
    pub state: String,
    pub percent: i32,
    pub devices: i32,
    /// False if Syncthing doesn't share the notebooks folder.
    pub folder_found: bool,
}

/// How Syncthing does with the notebooks folder. With `rescan`, it first looks for changed files.
#[cfg_attr(feature = "phone", uniffi::export)]
pub fn syncthing_state(access: SyncthingAccess, folder: &str, rescan: bool, trust: Arc<dyn Trust>) -> Synced<SyncthingState> {
    let mut link = Link::new(access, trust.as_ref())?;
    let folders = link.get("rest/config/folders", None)?;
    let folders = folders.as_array().ok_or_else(unexpected)?;
    let notes = real(Path::new(folder));
    let id = folders.iter().find(|f| f["path"].as_str().is_some_and(|p| notes.starts_with(real(&at_home(p))))).and_then(|f| f["id"].as_str());
    let connections = link.get("rest/system/connections", None)?;
    let devices = connections["connections"].as_object().map_or(0, |all| all.values().filter(|c| c["connected"] == true).count() as i32);
    let Some(id) = id else { return Ok(SyncthingState { state: String::new(), percent: 0, devices, folder_found: false }) };
    if rescan {
        link.ask("POST", "rest/db/scan", Some(id))?;
    }
    let status = link.get("rest/db/status", Some(id))?;
    let [all, need] = ["globalBytes", "needBytes"].map(|n| status[n].as_f64().unwrap_or_default());
    let percent = if all <= 0.0 { 100 } else { ((all - need) * 100.0 / all) as i32 };
    Ok(SyncthingState { state: status["state"].as_str().unwrap_or_default().to_owned(), percent, devices, folder_found: true })
}

struct Link {
    web: Web,
    root: Url,
    key: String,
    /// True if the address holds the name in the certificate.
    is_renamed: bool,
}

impl Link {
    fn new(access: SyncthingAccess, trust: &dyn Trust) -> Synced<Link> {
        let mut root = typed(&access.url).ok_or_else(|| SyncError::setup("The Syncthing address isn't valid."))?;
        let mut web = Web::new(&access.certificate, trust, 64 << 20)?;
        web.untrusted = UNTRUSTED;
        // The key belongs only to Syncthing.
        web.follows = false;
        let is_here = ["localhost", "127.0.0.1", "[::1]"].contains(&root.host_str().unwrap_or_default());
        let is_renamed = is_here && root.scheme() == "https" && !access.certificate.trim().is_empty();
        if is_renamed {
            // The certificate holds the name of the device and no number. So connect to that name, which leads here.
            let wrong = || SyncError::setup("This isn't Syncthing's certificate. Paste the text in https-cert.pem.");
            let names = pasted(&access.certificate)?[0].subject_alt_names().ok_or_else(wrong)?;
            let name = names.iter().find_map(|n| n.dnsname()).ok_or_else(wrong)?;
            root.set_host(Some(name)).map_err(|_| wrong())?;
            web.stay_here(root.host_str().unwrap_or_default(), root.port_or_known_default().unwrap_or(443))?;
        }
        Ok(Link { web, root, key: access.key, is_renamed })
    }

    fn ask(&mut self, method: &str, path: &str, folder: Option<&str>) -> Synced<Vec<u8>> {
        let mut url = self.root.join(path).map_err(|_| unexpected())?;
        if let Some(id) = folder {
            url.query_pairs_mut().append_pair("folder", id);
        }
        // Syncthing answers only if the request names this device in the usual way.
        let host = self.is_renamed.then_some(("Host", "localhost"));
        let headers: Vec<(&str, &str)> = [("X-API-Key", self.key.as_str())].into_iter().chain(host).collect();
        let answer = self.web.ask(method, &url, &headers, (method == "POST").then_some(b""))?;
        match answer.code {
            200..300 => Ok(answer.body),
            401 | 403 => Err(SyncError::new(Failure::SignIn, "Syncthing refused the API key.")),
            code => Err(SyncError::new(Failure::Server, format!("Syncthing has a problem ({code})."))),
        }
    }

    fn get(&mut self, path: &str, folder: Option<&str>) -> Synced<Value> {
        serde_json::from_slice(&self.ask("GET", path, folder)?).map_err(|_| unexpected())
    }
}

fn unexpected() -> SyncError {
    SyncError::new(Failure::Server, "Syncthing sent an unexpected answer.")
}

/// Syncthing writes ~ for the user's home folder.
fn at_home(path: &str) -> PathBuf {
    match (path.strip_prefix('~'), std::env::home_dir()) {
        (Some(rest), Some(home)) => home.join(rest.trim_start_matches('/')),
        _ => path.into(),
    }
}

/// The path without links, because both programs may reach one folder by different ways.
fn real(path: &Path) -> PathBuf {
    path.canonicalize().unwrap_or_else(|_| path.to_owned())
}
