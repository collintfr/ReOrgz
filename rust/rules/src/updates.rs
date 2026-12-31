//! Finds a newer version of the app in GitHub's answer.

use itertools::Itertools;
use orgzly::text::{lines, pattern, trim};
use semver::Version;
use serde::{Deserialize, Serialize};
use serde_with::{As, DefaultOnNull};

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
#[serde_with::apply(_ => #[serde(deserialize_with = "As::<DefaultOnNull>::deserialize")])]
#[derive(Default, Deserialize)]
#[serde(default)]
struct Release {
    tag_name: String,
    body: String,
    draft: bool,
    prerelease: bool,
    assets: Vec<Asset>,
}

#[serde_with::apply(_ => #[serde(deserialize_with = "As::<DefaultOnNull>::deserialize")])]
#[derive(Default, Deserialize)]
#[serde(default)]
struct Asset {
    name: String,
    browser_download_url: String,
    size: i64,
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
    pattern!(COMMIT, r"{S}*\(\[[0-9a-f]{7,}\]\([^)]*\)\)");
    pattern!(LINK, r"\[([^\]]*)\]\([^)]*\)");
    pattern!(HEADING, r"\A#+ ");
    pattern!(BULLET, r"\A[*-] ");
    pattern!(GAPS, r"\n{2,}");
    let line = |line: &&str| {
        let line = COMMIT.replace_all(line, "");
        let line = LINK.replace_all(&line, "$1").replace("**", "");
        BULLET.replace(&HEADING.replace(&line, ""), "• ").into_owned()
    };
    let kept = lines(markdown).iter().filter(|l| !l.starts_with("# ") && !l.starts_with("## ")).map(line).join("\n");
    trim(&GAPS.replace_all(&kept, "\n")).to_owned()
}
