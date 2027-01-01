//! Gets the user's calendars from their links.

use std::time::Duration;

use anyhow::{Context, Result, bail};
use futures_util::StreamExt;
use reqwest::Client;

const PATIENCE: Duration = Duration::from_secs(60);
/// A larger answer is surely not a calendar.
const MOST_BYTES: usize = 32 << 20;

/// The text behind a link. An error never names the link, because anyone who has it can read the calendar.
pub async fn get(link: &str) -> Result<String> {
    let http = Client::builder().connect_timeout(Duration::from_secs(20)).timeout(PATIENCE).build()?;
    let response = http.get(link).send().await.map_err(reqwest::Error::without_url).context("can't reach the calendar")?;
    if !response.status().is_success() {
        bail!("the calendar's server answered {}", response.status());
    }
    let mut bytes = Vec::new();
    let mut parts = response.bytes_stream();
    while let Some(part) = parts.next().await {
        bytes.extend_from_slice(&part.map_err(reqwest::Error::without_url)?);
        if bytes.len() > MOST_BYTES {
            bail!("the calendar is too large");
        }
    }
    Ok(String::from_utf8_lossy(&bytes).into_owned())
}
