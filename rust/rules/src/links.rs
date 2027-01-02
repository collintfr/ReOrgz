//! Where an org link leads.

use itertools::Itertools;
use orgzly::Entry;
use orgzly::text::{eq_ignore_case, is_blank, starts_with_ignore_case, trim, utf16_len};

use crate::notebook::{EntryRef, Notebook, is_notebook, named};

#[derive(Clone, Debug, PartialEq, Eq)]
#[cfg_attr(feature = "phone", derive(uniffi::Enum))]
pub enum LinkTarget {
    Web(String),
    Note(EntryRef),
    Book(String),
    /// Another file in the notebooks folder, such as a picture.
    File(String),
}

const WEB: [&str; 6] = ["http:", "https:", "mailto:", "tel:", "geo:", "sms:"];

fn last_part(name: &str) -> &str {
    name.rsplit('/').next().unwrap_or(name)
}

/// Where a link leads, if it leads out of the notebooks.
pub fn address(link: &str) -> Option<String> {
    // Without notebooks, a file is never a notebook, and a link to a note leads nowhere.
    match resolve(link, "", &[])? {
        LinkTarget::Web(address) => Some(address),
        LinkTarget::File(name) => Some(name),
        _ => None,
    }
}

/// Finds the target of `link` in the notebook `from`. Returns `None` if it isn't there.
pub fn resolve(link: &str, from: &str, notebooks: &[Notebook]) -> Option<LinkTarget> {
    let text = trim(link);
    let one_line = !text.contains(['\n', '\r', '\u{85}', '\u{2028}', '\u{2029}']);
    if one_line && WEB.iter().any(|w| starts_with_ignore_case(text, w)) {
        return Some(LinkTarget::Web(text.to_owned()));
    }
    if starts_with_ignore_case(text, "id:") {
        let id: String = text.chars().skip(3).collect();
        let id = trim(id.split("::").next().unwrap_or_default());
        return notebooks.iter().find_map(|n| entry(n, |e| e.property("ID").map(trim) == Some(id)));
    }
    let after_file = Some(text).filter(|t| starts_with_ignore_case(t, "file:")).and_then(|t| t.split_once(':')).map(|(_, path)| path);
    let is_file = after_file.is_some() || ["./", "../", "/", "~/"].iter().any(|s| text.starts_with(s));
    if !is_file && let Some(found) = named(notebooks, from).and_then(|here| search(here, text)) {
        return Some(found);
    }
    let path = after_file.map_or(text, |p| p.strip_prefix("//").unwrap_or(p));
    let (address, inside) = path.split_once("::").unwrap_or((path, ""));
    let name = place(address, from)?;
    if !is_file && !name.contains('.') {
        return None;
    }
    // An address from another computer has other folders above the notebook, so look at its last part too.
    let ends_name = |n: &&Notebook| name.strip_suffix(n.name.as_str()).is_some_and(|start| start.ends_with('/'));
    let above = || notebooks.iter().rev().filter(ends_name).max_by_key(|n| utf16_len(&n.name));
    let is_alike = |n: &&Notebook| path.starts_with(['/', '~']) && last_part(&n.name) == last_part(&name);
    let alike = || notebooks.iter().filter(is_alike).exactly_one().ok();
    match named(notebooks, &name).or_else(above).or_else(alike) {
        Some(book) => {
            let found = if is_blank(inside) { None } else { search(book, inside) };
            Some(found.unwrap_or_else(|| LinkTarget::Book(book.name.clone())))
        }
        None if is_notebook(&name) => None,
        None => Some(LinkTarget::File(name)),
    }
}

/// Joins a relative address with the folder of the notebook. Returns `None` if it leaves the notebooks folder.
fn place(path: &str, from: &str) -> Option<String> {
    if path.starts_with(['/', '~']) {
        return Some(path.trim_start_matches(['~', '/']).to_owned());
    }
    let mut parts: Vec<&str> = from.split('/').collect();
    parts.pop();
    for part in path.split('/') {
        match part {
            "" | "." => {}
            ".." => drop(parts.pop()?),
            _ => parts.push(part),
        }
    }
    Some(parts.join("/")).filter(|p| !p.is_empty())
}

fn search(notebook: &Notebook, text: &str) -> Option<LinkTarget> {
    if let Some(id) = text.strip_prefix('#') {
        return entry(notebook, |e| e.property("CUSTOM_ID").map(trim) == Some(trim(id)));
    }
    let title = trim(text.strip_prefix('*').unwrap_or(text));
    entry(notebook, |e| trim(e.title()) == title).or_else(|| entry(notebook, |e| eq_ignore_case(trim(e.title()), title)))
}

fn entry(notebook: &Notebook, matches: impl Fn(&Entry) -> bool) -> Option<LinkTarget> {
    notebook.places().find(|f| matches(f.entry())).map(|f| LinkTarget::Note(f.entry_ref()))
}
