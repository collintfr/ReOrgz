//! Gets the user's calendars from their links.

use std::sync::Arc;

use rules::sync::Failure;
use url::Url;

use crate::trust::Trust;
use crate::web::Web;
use crate::{SyncError, Synced};

/// A larger answer is surely not a calendar.
const MOST: usize = 32 << 20;

/// The text behind a link.
#[cfg_attr(feature = "phone", uniffi::export)]
pub fn calendar_text(link: &str, trust: Arc<dyn Trust>) -> Synced<String> {
    let address = Url::parse(link.trim()).ok().filter(|u| ["http", "https"].contains(&u.scheme())).ok_or_else(|| SyncError::setup("This link isn't valid."))?;
    let answer = Web::new("", trust.as_ref(), MOST)?.ask("GET", &address, &[], None)?;
    match answer.code {
        200..300 => Ok(String::from_utf8_lossy(&answer.body).into_owned()),
        code => Err(SyncError::new(if [401, 403, 404, 410].contains(&code) { Failure::Setup } else { Failure::Server }, format!("HTTP {code}"))),
    }
}
