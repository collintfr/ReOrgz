//! Finds a newer version of the app in GitHub's answer.

use std::sync::LazyLock;

use orgzly::text::{compile, lines, trim};
use regex::Regex;
use semver::Version;
use serde::{Deserialize, Deserializer, Serialize};

/// Reads a version such as "v1.2.3". A test version such as "1.2.3-beta" doesn't count.
pub fn version(text: &str) -> Option<Version> {
    let text = trim(text);
    let version = Version::parse(text.strip_prefix('v').unwrap_or(text)).ok()?;
    (version.pre.is_empty() && version.build.is_empty()).then_some(version)
}

/// A newer app. `sha256` is empty if GitHub doesn't give it.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct Update {
    pub version: String,
    pub notes: String,
    pub url: String,
    pub size: i64,
    pub sha256: String,
}

/// GitHub leaves some fields out and gives null for others. Both mean the default.
fn or_default<'d, D: Deserializer<'d>, T: Default + Deserialize<'d>>(value: D) -> Result<T, D::Error> {
    Ok(Option::deserialize(value)?.unwrap_or_default())
}

#[derive(Deserialize)]
struct Release {
    #[serde(default, deserialize_with = "or_default")]
    tag_name: String,
    #[serde(default, deserialize_with = "or_default")]
    body: String,
    #[serde(default, deserialize_with = "or_default")]
    draft: bool,
    #[serde(default, deserialize_with = "or_default")]
    prerelease: bool,
    #[serde(default, deserialize_with = "or_default")]
    assets: Vec<Asset>,
}

#[derive(Deserialize)]
struct Asset {
    #[serde(default, deserialize_with = "or_default")]
    name: String,
    #[serde(default, deserialize_with = "or_default")]
    browser_download_url: String,
    #[serde(default, deserialize_with = "or_default")]
    size: i64,
    #[serde(default, deserialize_with = "or_default")]
    digest: String,
}

/// Reads GitHub's answer about the latest release. Gives `None` if it has no newer app.
pub fn find(answer: &str, current: &str) -> serde_json::Result<Option<Update>> {
    let release: Release = serde_json::from_str(answer)?;
    let is_app = |a: &Asset| a.name.ends_with(".apk") && a.browser_download_url.starts_with("https://github.com/");
    let (Some(version), Some(app)) = (version(&release.tag_name), release.assets.into_iter().find(is_app)) else { return Ok(None) };
    if release.draft || release.prerelease || !is_newer(&version.to_string(), current) {
        return Ok(None);
    }
    let sha256 = app.digest.split_once("sha256:").map_or("", |d| d.1).to_owned();
    Ok(Some(Update { version: version.to_string(), notes: plain(&release.body), url: app.browser_download_url, size: app.size, sha256 }))
}

/// True if `new` is a version, and `current` isn't one or comes before it.
pub fn is_newer(new: &str, current: &str) -> bool {
    version(new).is_some_and(|new| version(current).is_none_or(|old| new > old))
}

/// Turns the Markdown of the release notes into plain text.
fn plain(markdown: &str) -> String {
    static COMMIT: LazyLock<Regex> = LazyLock::new(|| compile(r"{S}*\(\[[0-9a-f]{7,}\]\([^)]*\)\)"));
    static LINK: LazyLock<Regex> = LazyLock::new(|| compile(r"\[([^\]]*)\]\([^)]*\)"));
    static HEADING: LazyLock<Regex> = LazyLock::new(|| compile(r"\A#+ "));
    static BULLET: LazyLock<Regex> = LazyLock::new(|| compile(r"\A[*-] "));
    static GAPS: LazyLock<Regex> = LazyLock::new(|| compile(r"\n{2,}"));
    let line = |line: &&str| {
        let line = COMMIT.replace_all(line, "");
        let line = LINK.replace_all(&line, "$1").replace("**", "");
        BULLET.replace(&HEADING.replace(&line, ""), "• ").into_owned()
    };
    let kept: Vec<String> = lines(markdown).iter().filter(|l| !l.starts_with("# ") && !l.starts_with("## ")).map(line).collect();
    trim(&GAPS.replace_all(&kept.join("\n"), "\n")).to_owned()
}
