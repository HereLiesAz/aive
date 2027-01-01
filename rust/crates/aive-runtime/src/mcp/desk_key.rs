//! The desk key, made from the keeper's terminal passphrase and kept nowhere.
//! `TerminalPassphrase.kt` writes the line this reads: a salt and the SHA-256 of
//! the key PBKDF2-HMAC-SHA256 makes, which check a key and open nothing.

use base64::engine::general_purpose::{STANDARD, URL_SAFE_NO_PAD};
use base64::Engine;
use graviola::hashing::hmac::Hmac;
use graviola::hashing::{Hash, Sha256};

const SCHEME: &str = "aive-desk-check-1";
/// More than this is a damaged file, not a slower check.
const MAX_ROUNDS: u32 = 10_000_000;

/// The app's check of a passphrase. Using it needs the processor check `build_client` makes.
pub(super) struct Check {
    rounds: u32,
    salt: Vec<u8>,
    digest: Vec<u8>,
}

impl Check {
    /// The check in `text`; `None` where no passphrase has been set.
    pub(super) fn parse(text: &str) -> Option<Self> {
        let parts: Vec<&str> = text.trim().split(':').collect();
        let [SCHEME, rounds, salt, digest] = parts[..] else {
            return None;
        };
        Some(Self {
            rounds: rounds
                .parse()
                .ok()
                .filter(|r| (1..=MAX_ROUNDS).contains(r))?,
            salt: STANDARD.decode(salt).ok()?,
            digest: STANDARD.decode(digest).ok()?,
        })
    }

    /// The key to send, or `None` where `passphrase` is not the one. Slow on purpose.
    pub(super) fn key(&self, passphrase: &str) -> Option<String> {
        let key = URL_SAFE_NO_PAD.encode(self.derive(passphrase.trim().as_bytes()));
        (Sha256::hash(key.as_bytes()).as_ref() == self.digest.as_slice()).then_some(key)
    }

    /// PBKDF2-HMAC-SHA256, its first block: 32 bytes.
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

    /// The line `TerminalPassphraseTest.kt` reads too; neither side made it.
    pub(crate) const VECTOR: &str = "aive-desk-check-1:1000:ABEiM0RVZneImaq7zN3u/w==:\
8dM28EysTSzrxQiDouTWDEeKkbm0X/8xjZZ628yTyI8=";

    #[test]
    fn the_shared_vector_gives_its_key_for_its_passphrase_alone() {
        let check = Check::parse(VECTOR).unwrap();
        assert_eq!(
            check.key(" the crows know my name é ").as_deref(),
            Some("znbJ3C85Sna0J8whd2tRNEJ0TAJ6T6VqpsLtno2S8rI")
        );
        assert_eq!(check.key("the crows know my name"), None);
    }

    #[test]
    fn a_key_in_a_file_is_not_a_check() {
        assert!(Check::parse("desk-ABCDEFGHIJKLMNOPQRSTUVWXYZ01234").is_none());
        assert!(Check::parse("").is_none());
        assert!(Check::parse(&VECTOR.replace(":1000:", ":0:")).is_none());
    }
}
