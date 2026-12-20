//! `EventChain` (`shared/.../events/EventChain.kt`): a run's event journal, hash-chained. Each event's link is SHA-256 of the
//! link before it, a newline and the event's stored text, so the final link (the tip) commits to every event, their order and
//! their count. The store records the tip as events are written; checking a run folds every stored event again.

use sha2::{Digest, Sha256};
use std::fmt::Write;

/// The link before the first event.
pub const GENESIS: &str = "0000000000000000000000000000000000000000000000000000000000000000";

/// The link after `payload`, given the link `previous` it: SHA-256 of `previous`, `"\n"` and `payload` (UTF-8), as lower-case hex.
pub fn next(previous: &str, payload: &str) -> String {
    let mut hasher = Sha256::new();
    hasher.update(previous.as_bytes());
    hasher.update(b"\n");
    hasher.update(payload.as_bytes());
    let digest = hasher.finalize();
    let mut hex = String::with_capacity(64);
    for byte in digest {
        // Writing to a String cannot fail.
        let _ = write!(hex, "{byte:02x}");
    }
    hex
}

/// How many events a chain covers and its last link.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Tip {
    /// The number of events folded.
    pub count: usize,
    /// The last link.
    pub tip: String,
}

/// The count and tip of `payloads` folded in order from [`GENESIS`].
pub fn fold<S: AsRef<str>>(payloads: &[S]) -> Tip {
    let mut tip = GENESIS.to_owned();
    for payload in payloads {
        tip = next(&tip, payload.as_ref());
    }
    Tip {
        count: payloads.len(),
        tip,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_link_is_sha256_of_the_previous_link_a_newline_and_the_payload() {
        // sha256("0000…0000\none"), computed independently with `printf '%s\n%s' … | sha256sum`.
        assert_eq!(
            next(GENESIS, "one"),
            "35151f30ff0286cea7ae44d7c3de49ac184b3da9d0739837426604fa126e24ba"
        );
    }

    #[test]
    fn folding_is_order_and_count_sensitive_and_an_empty_journal_is_genesis() {
        let a = fold(&["one", "two"]);
        assert_eq!(a.count, 2);
        assert_eq!(a.tip, next(&next(GENESIS, "one"), "two"));
        assert_ne!(a.tip, fold(&["two", "one"]).tip);
        assert_ne!(a.tip, fold(&["one", "two", ""]).tip);
        let none: [&str; 0] = [];
        assert_eq!(
            fold(&none),
            Tip {
                count: 0,
                tip: GENESIS.into()
            }
        );
    }
}
