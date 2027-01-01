//! The app's own SSH key, and the keys that servers show.

use base64::{Engine, prelude::BASE64_STANDARD as BASE64};
use p256::elliptic_curve::Generate;
use p256::pkcs8::{DecodePrivateKey, EncodePrivateKey, EncodePublicKey};
use russh::keys::{Algorithm, PrivateKey, PublicKey, ssh_key};
use sha2::{Digest, Sha256};

/// Makes a key pair as text: the private part, a space, and the public part.
pub fn new_key() -> String {
    let key = p256::SecretKey::generate();
    let secret = key.to_pkcs8_der().expect("a new key can be written");
    let open = key.public_key().to_public_key_der().expect("a new key can be written");
    format!("{} {}", BASE64.encode(secret.as_bytes()), BASE64.encode(open.as_bytes()))
}

pub(super) fn read_key(text: &str) -> Option<PrivateKey> {
    let secret = BASE64.decode(text.split(' ').next()?).ok()?;
    let key = p256::SecretKey::from_pkcs8_der(&secret).ok()?;
    let pair = ssh_key::private::EcdsaKeypair::NistP256 { public: key.public_key().into(), private: key.into() };
    PrivateKey::new(pair.into(), "").ok()
}

/// The line that the user adds to the Git server.
pub fn public_line(text: &str) -> Option<String> {
    Some(format!("{} reorgz", line(read_key(text)?.public_key())))
}

/// A key as one line: its kind, a space, and the key.
pub(super) fn line(key: &PublicKey) -> String {
    format!("{} {}", key.algorithm().as_str(), BASE64.encode(key.to_bytes().unwrap_or_default()))
}

/// True if `known` is this key. Older versions of the app kept only a hash.
pub(super) fn is_known(known: &str, key: &PublicKey) -> bool {
    let plain = |t: &str| t.split(' ').take(2).collect::<Vec<_>>().join(" ");
    plain(known) == line(key) || older_hash(key).is_some_and(|h| h == known)
}

/// The hash of the key in the form that Java uses.
fn older_hash(key: &PublicKey) -> Option<String> {
    const ED25519: &[u8] = &[0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00];
    let der = match key.key_data() {
        ssh_key::public::KeyData::Ed25519(k) => [ED25519, &k.0].concat(),
        ssh_key::public::KeyData::Ecdsa(ssh_key::public::EcdsaPublicKey::NistP256(p)) => {
            p256::PublicKey::from_sec1_bytes(p.as_bytes()).ok()?.to_public_key_der().ok()?.into_vec()
        }
        _ => return None,
    };
    Some(BASE64.encode(Sha256::digest(der)))
}

/// The kinds of key to ask a server for, with the kind that the app already knows first. A server can have several keys.
pub(super) fn wanted(known: Option<&str>, all: &[Algorithm]) -> Vec<Algorithm> {
    let kind = known.and_then(|k| k.split(' ').next()).unwrap_or_default();
    let is_known = |a: &Algorithm| a.as_str() == kind || kind == "ssh-rsa" && matches!(a, Algorithm::Rsa { .. });
    let (first, rest): (Vec<_>, Vec<_>) = all.iter().cloned().partition(is_known);
    [first, rest].concat()
}
