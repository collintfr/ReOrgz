//! The user's folder on a WebDAV server.

use std::collections::VecDeque;
use std::sync::Arc;

use parking_lot::Mutex;
use percent_encoding::percent_decode_str;
use roxmltree::{Document, Node};
use rules::notebook::is_ours;
use rules::sync::Failure;
use url::Url;

use crate::trust::Trust;
use crate::web::{Answer, Web, typed};
use crate::{SyncError, Synced};

const QUESTION: &[u8] =
    br#"<?xml version="1.0"?><d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/><d:getetag/><d:getlastmodified/><d:getcontentlength/></d:prop></d:propfind>"#;

#[derive(Clone, Debug)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct DavSettings {
    pub url: String,
    pub user: String,
    pub password: String,
    /// The certificate of a server that made its own. Empty if the device decides.
    pub certificate: String,
}

/// A notebook on the server. `revision` changes with every version.
#[derive(Clone, Debug, PartialEq)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct DavFile {
    pub name: String,
    pub revision: String,
    /// The server's own mark for this version. Some servers give none that we can rely on.
    pub etag: Option<String>,
}

#[derive(Clone, Debug)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct DavText {
    pub bytes: Vec<u8>,
    pub revision: String,
}

/// One folder on a WebDAV server. It never writes over a version that the app hasn't seen.
#[cfg_attr(feature = "phone", derive(uniffi::Object))]
pub struct DavFolder {
    web: Mutex<Web>,
    root: Url,
}

/// One line of the server's list, with its place below our folder.
struct Item {
    place: Vec<String>,
    is_folder: bool,
    revision: String,
    etag: Option<String>,
}

#[cfg_attr(feature = "phone", uniffi::export)]
impl DavFolder {
    #[cfg_attr(feature = "phone", uniffi::constructor)]
    pub fn open(settings: DavSettings, trust: Arc<dyn Trust>) -> Synced<DavFolder> {
        let root = typed(&settings.url).ok_or_else(|| SyncError::setup("The WebDAV address isn't valid."))?;
        let mut web = Web::new(&settings.certificate, trust.as_ref(), usize::MAX)?;
        if !settings.user.is_empty() {
            web.sign_in(&settings.user, &settings.password)?;
        }
        Ok(DavFolder { web: Mutex::new(web), root })
    }

    /// Every notebook in the folder, and in the folders below it.
    pub fn list(&self) -> Synced<Vec<DavFile>> {
        let mut found = Vec::new();
        let mut waiting = VecDeque::from([Vec::new()]);
        while let Some(folder) = waiting.pop_front() {
            let address = self.address(&folder, true);
            let answer = check(self.ask("PROPFIND", &address, &[("Depth", "1"), ("Content-Type", "application/xml")], Some(QUESTION))?, &[])?;
            for item in self.read(&answer.body, &address)? {
                // The list also holds the folder itself.
                if item.place.len() <= folder.len() {
                    continue;
                }
                let name = item.place.join("/");
                if !item.is_folder {
                    if is_ours(&name) {
                        found.push(DavFile { name, revision: item.revision, etag: item.etag });
                    }
                } else if item.place.iter().all(|p| !p.starts_with('.') && !p.trim().is_empty() && !p.contains('/')) {
                    waiting.push_back(item.place);
                }
            }
        }
        Ok(found)
    }

    /// The text and its revision, or `None` if the file changed or went away meanwhile.
    pub fn get(&self, name: &str) -> Synced<Option<DavText>> {
        let Some(before) = self.version(name)? else { return Ok(None) };
        let answer = check(self.ask("GET", &self.file(name), &[], None)?, &[404])?;
        if answer.code == 404 || self.version(name)?.as_ref() != Some(&before) {
            return Ok(None);
        }
        Ok(Some(DavText { bytes: answer.body, revision: before.revision }))
    }

    /// Saves the file and returns its new revision. Returns `None` if someone else changed it first.
    pub fn put(&self, name: &str, bytes: Vec<u8>, expected: Option<String>) -> Synced<Option<String>> {
        if expected.is_some() && self.version(name)?.and_then(|v| v.etag) != expected {
            return Ok(None);
        }
        let parts: Vec<String> = name.split('/').map(str::to_owned).collect();
        for depth in 1..parts.len() {
            // The server says 405 if the folder exists.
            check(self.ask("MKCOL", &self.address(&parts[..depth], true), &[], None)?, &[405])?;
        }
        let only = expected.as_ref().map_or(("If-None-Match", "*"), |etag| ("If-Match", etag));
        let answer = check(self.ask("PUT", &self.file(name), &[only, ("Content-Type", "application/octet-stream")], Some(&bytes))?, &[412])?;
        Ok(if answer.code == 412 { None } else { self.version(name)?.map(|v| v.revision) })
    }

    /// Deletes the file, unless it changed.
    pub fn delete(&self, name: &str, expected: Option<String>) -> Synced<()> {
        if expected.is_some() && self.version(name)?.and_then(|v| v.etag) != expected {
            return Ok(());
        }
        check(self.ask("DELETE", &self.file(name), &[], None)?, &[404]).map(drop)
    }
}

impl DavFolder {
    fn ask(&self, method: &str, address: &Url, headers: &[(&str, &str)], body: Option<&[u8]>) -> Synced<Answer> {
        self.web.lock().ask(method, address, headers, body)
    }

    fn address(&self, place: &[String], is_folder: bool) -> Url {
        let mut url = self.root.clone();
        // A web address always has a path.
        if let Ok(mut path) = url.path_segments_mut() {
            path.pop_if_empty().extend(place);
            if is_folder {
                path.push("");
            }
        }
        url
    }

    fn file(&self, name: &str) -> Url {
        self.address(&name.split('/').map(str::to_owned).collect::<Vec<_>>(), false)
    }

    fn version(&self, name: &str) -> Synced<Option<DavFile>> {
        let address = self.file(name);
        let answer = check(self.ask("PROPFIND", &address, &[("Depth", "0"), ("Content-Type", "application/xml")], Some(QUESTION))?, &[404])?;
        if answer.code == 404 {
            return Ok(None);
        }
        let item = self.read(&answer.body, &address)?.into_iter().next();
        Ok(item.map(|i| DavFile { name: name.to_owned(), revision: i.revision, etag: i.etag }))
    }

    /// Reads a list from the server. It skips what lies outside our folder.
    fn read(&self, xml: &[u8], address: &Url) -> Synced<Vec<Item>> {
        let bad = |_| SyncError::new(Failure::Server, "The server sent an unexpected answer.");
        let text = String::from_utf8_lossy(xml);
        let list = Document::parse(text.trim_start_matches('\u{feff}')).map_err(bad)?;
        let root = parts(&self.root);
        let item = |node: Node| {
            let find = |tag: &str| node.descendants().find(|n| n.has_tag_name(("DAV:", tag)));
            let value = |tag: &str| find(tag).and_then(|n| n.text()).map(str::trim).filter(|t| !t.is_empty());
            let place = parts(&address.join(value("href")?).ok()?).strip_prefix(root.as_slice())?.to_vec();
            let etag = value("getetag").filter(|e| e.starts_with('"')).map(str::to_owned);
            let word = |tag: &str| value(tag).unwrap_or("null").to_owned();
            let revision = etag.clone().unwrap_or_else(|| format!("{} {} {}", word("getetag"), word("getlastmodified"), word("getcontentlength")));
            Some(Item { place, is_folder: find("collection").is_some(), revision, etag })
        };
        Ok(list.descendants().filter(|n| n.has_tag_name(("DAV:", "response"))).filter_map(item).collect())
    }
}

/// The names in the path, as people read them.
fn parts(url: &Url) -> Vec<String> {
    let names = url.path().trim_matches('/').split('/').filter(|p| !p.is_empty());
    names.map(|p| percent_decode_str(p).decode_utf8_lossy().into_owned()).collect()
}

fn check(answer: Answer, allowed: &[u32]) -> Synced<Answer> {
    let code = answer.code;
    if (200..300).contains(&code) || allowed.contains(&code) {
        return Ok(answer);
    }
    let (kind, detail) = match code {
        300..400 => (Failure::Setup, format!("The server moved this folder to another address ({code}). Enter the new address.")),
        401 | 403 => (Failure::SignIn, format!("The server refused your name or password ({code}).")),
        404 => (Failure::Setup, "The server has no folder at this address (404).".to_owned()),
        400..=422 => (Failure::Setup, format!("The server refused the request ({code}).")),
        _ => (Failure::Server, format!("The server has a problem ({code}).")),
    };
    Err(SyncError::Failed { kind, detail, wait: answer.wait })
}

#[cfg(test)]
mod tests;
