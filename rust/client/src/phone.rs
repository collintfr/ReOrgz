//! What the apps in Kotlin can call, together with every type and method that has a `phone` mark.

use std::path::Path;

use rules::sync::Failure;

use crate::SyncError;
use crate::git::{self, GitCopy};

impl From<uniffi::UnexpectedUniFFICallbackError> for SyncError {
    fn from(e: uniffi::UnexpectedUniFFICallbackError) -> SyncError {
        SyncError::new(Failure::Setup, e.reason)
    }
}

#[uniffi::export]
impl GitCopy {
    /// `place` is a folder in the app's own storage.
    #[uniffi::constructor]
    pub fn at(place: String) -> GitCopy {
        GitCopy::new(Path::new(&place))
    }
}

/// Makes a key pair as text: the private part, a space, and the public part.
#[uniffi::export]
pub fn new_git_key() -> String {
    git::new_key()
}

/// The line that the user adds to the Git server.
#[uniffi::export]
pub fn public_git_key(text: &str) -> Option<String> {
    git::public_line(text)
}
