//! The desk key as the app keeps it: locked with the keeper's terminal passphrase.
//! `TerminalPassphrase.kt` writes the line this opens: the key sealed with
//! AES-256-GCM under a PBKDF2-HMAC-SHA256 key, beside the key's own digest.

use base64::engine::general_purpose::STANDARD;
use base64::Engine;
use graviola::aead::AesGcm;
use graviola::hashing::hmac::Hmac;
use graviola::hashing::Sha256;

const SCHEME: &str = "aive-desk-1";
/// More than this is a damaged file, not a slower lock.
const MAX_ROUNDS: u32 = 10_000_000;
const TAG: usize = 16;

/// A locked key. Opening it needs the processor check `build_client` makes.
pub(super) struct Locked {
    rounds: u32,
    salt: Vec<u8>,
    nonce: [u8; 12],
    sealed: Vec<u8>,
}

impl Locked {
    /// The locked key in `text`; `None` where no passphrase has been set.
    pub(super) fn parse(text: &str) -> Option<Self> {
        let parts: Vec<&str> = text.trim().split(':').collect();
        let [SCHEME, rounds, salt, nonce, sealed, _digest] = parts[..] else {
            return None;
        };
        Some(Self {
            rounds: rounds
                .parse()
                .ok()
                .filter(|r| (1..=MAX_ROUNDS).contains(r))?,
            salt: STANDARD.decode(salt).ok()?,
            nonce: STANDARD.decode(nonce).ok()?.try_into().ok()?,
            sealed: STANDARD.decode(sealed).ok()?,
        })
    }

    /// The key, or `None` where `passphrase` is not the one. Slow on purpose.
    pub(super) fn open(&self, passphrase: &str) -> Option<String> {
        let split = self.sealed.len().checked_sub(TAG)?;
        let (cipher, tag) = self.sealed.split_at(split);
        let mut plain = cipher.to_vec();
        AesGcm::new(&self.derive(passphrase.trim().as_bytes()))
            .decrypt(&self.nonce, &[], &mut plain, tag)
            .ok()?;
        String::from_utf8(plain).ok()
    }

    /// PBKDF2-HMAC-SHA256, its first block: the 32 bytes of an AES-256 key.
    fn derive(&self, passphrase: &[u8]) -> [u8; 32] {
        let mut mac = Hmac::<Sha256>::new(passphrase);
        mac.update(&self.salt);
        mac.update(1u32.to_be_bytes());
        let mut last = mac.finish();
        let mut key = [0u8; 32];
        key.copy_from_slice(last.as_ref());
        for _ in 1..self.rounds {
            let mut mac = Hmac::<Sha256>::new(passphrase);
            mac.update(last.as_ref());
            last = mac.finish();
            for (k, b) in key.iter_mut().zip(last.as_ref()) {
                *k ^= b;
            }
        }
        key
    }
}

#[cfg(test)]
pub(super) mod tests {
    use super::*;

    /// The line `TerminalPassphraseTest.kt` opens too; neither side made it.
    pub(crate) const VECTOR: &str = "aive-desk-1:1000:ABEiM0RVZneImaq7zN3u/w==:AQIDBAUGBwgJCgsM:\
j7t7qdLIqk4FnApCa480EXaLvILYZ5jJjyHiU2JOW79rGCVJwn5SccRpIVUTIUiAxk8m6aeKUq6WGQ==:\
FIDeNGT4naLxFoPnne7gfg49sYKlExFWhOXJzlq3pzs=";

    #[test]
    fn the_shared_vector_opens_for_its_passphrase_alone() {
        let locked = Locked::parse(VECTOR).unwrap();
        assert_eq!(
            locked.open(" the crows know my name é ").as_deref(),
            Some("desk-key-ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456")
        );
        assert_eq!(locked.open("the crows know my name"), None);
    }

    #[test]
    fn a_key_in_the_open_is_not_a_locked_one() {
        assert!(Locked::parse("desk-ABCDEFGHIJKLMNOPQRSTUVWXYZ01234").is_none());
        assert!(Locked::parse("").is_none());
        assert!(Locked::parse(&VECTOR.replace(":1000:", ":0:")).is_none());
    }
}
