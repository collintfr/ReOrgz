//! Which servers the app trusts.

use std::fmt::Debug;

use base64::{Engine, prelude::BASE64_STANDARD as BASE64};

/// What the user and the device trust.
#[cfg_attr(feature = "phone", uniffi::export(with_foreign))]
pub trait Trust: Debug + Send + Sync {
    /// Keeps the key of a server that the app sees for the first time.
    fn host(&self, address: String, key: String);
    /// The certificates that the device trusts, with the ones that the user added.
    fn certificates(&self) -> Vec<Vec<u8>>;
}

/// The certificates as the text that OpenSSL reads.
pub fn pem(all: &[Vec<u8>]) -> String {
    all.iter().map(|c| format!("-----BEGIN CERTIFICATE-----\n{}\n-----END CERTIFICATE-----\n", BASE64.encode(c))).collect()
}
