//! The app's own SSH key. Libraries make it and read it.

use base64::{Engine, prelude::BASE64_STANDARD as BASE64};
use p256::SecretKey;
use p256::elliptic_curve::{Generate, sec1::ToSec1Point};
use p256::pkcs8::{DecodePrivateKey, EncodePrivateKey, EncodePublicKey, LineEnding};
use ssh_key::public::{EcdsaPublicKey, KeyData};

/// Makes a key pair as text: the private part, a space, and the public part.
pub fn new_key() -> String {
    let key = SecretKey::generate();
    let secret = key.to_pkcs8_der().expect("a new key can be written");
    let open = key.public_key().to_public_key_der().expect("a new key can be written");
    format!("{} {}", BASE64.encode(secret.as_bytes()), BASE64.encode(open.as_bytes()))
}

fn read_key(text: &str) -> Option<SecretKey> {
    SecretKey::from_pkcs8_der(&BASE64.decode(text.split(' ').next()?).ok()?).ok()
}

/// The private part in the form that OpenSSL reads.
pub(super) fn private_text(text: &str) -> Option<impl AsRef<str> + use<>> {
    read_key(text)?.to_pkcs8_pem(LineEnding::LF).ok()
}

/// The line that the user adds to the Git server.
pub fn public_line(text: &str) -> Option<String> {
    let point = read_key(text)?.public_key().to_sec1_point(false);
    let key = KeyData::Ecdsa(EcdsaPublicKey::from_sec1_bytes(point.as_bytes()).ok()?);
    ssh_key::PublicKey::new(key, "reorgz").to_openssh().ok()
}
