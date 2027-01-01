//! `retryBackoffMillis` (`shared/.../workflow/WorkflowEngine.kt`): how long a creature waits before retrying a provider failure.

/// The first retry waits about this long; each further attempt doubles it, up to [`RETRY_BACKOFF_MAX_MILLIS`].
pub const RETRY_BACKOFF_BASE_MILLIS: i64 = 5_000;
/// The longest a retry waits before jitter.
pub const RETRY_BACKOFF_MAX_MILLIS: i64 = 60_000;

/// Java's `String.hashCode` (and so Kotlin's): `31 * h + unit` over the UTF-16 code units, wrapping in 32 bits.
fn java_hash(text: &str) -> i32 {
    text.encode_utf16().fold(0i32, |h, unit| {
        h.wrapping_mul(31).wrapping_add(i32::from(unit))
    })
}

/// The first wait and the longest, in milliseconds, before jitter. An agent queen may set them
/// (`aive-queen`, `authority`).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Backoff {
    /// About how long the first retry waits.
    pub base_millis: i64,
    /// The longest a retry waits.
    pub max_millis: i64,
}

impl Default for Backoff {
    fn default() -> Self {
        Self {
            base_millis: RETRY_BACKOFF_BASE_MILLIS,
            max_millis: RETRY_BACKOFF_MAX_MILLIS,
        }
    }
}

/// [`retry_backoff_within`] at the default waits.
pub fn retry_backoff_millis(attempt: i32, seed: &str) -> i64 {
    retry_backoff_within(attempt, seed, Backoff::default())
}

/// How long a creature waits before retrying a provider failure on `attempt` (the one that just failed): 5 s doubling to
/// 60 s unless other waits are given, with up to 20% jitter taken from `seed` and the attempt, so creatures do not all retry in the same instant and
/// the result is the same every time it is asked (no clock or dice). Kotlin's 32-bit arithmetic is kept exactly, so any
/// `attempt` (including one that wraps) gives Kotlin's answer.
pub fn retry_backoff_within(attempt: i32, seed: &str, waits: Backoff) -> i64 {
    let doublings = attempt.wrapping_sub(1).clamp(0, 10);
    // A day is past any wait worth asking for, and keeps the arithmetic below from overflowing.
    let bounded = |millis: i64| millis.clamp(0, 86_400_000);
    let raw = (bounded(waits.base_millis) << doublings).min(bounded(waits.max_millis));
    let hash = java_hash(seed).wrapping_mul(31).wrapping_add(attempt) & 0x7fff_ffff;
    let jitter_per_mille = i64::from(hash % 401) - 200; // -200..200 = -20%..+20%
    raw + raw * jitter_per_mille / 1000
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn java_hash_matches_javas_known_values() {
        assert_eq!(java_hash(""), 0);
        assert_eq!(java_hash("a"), 97);
        assert_eq!(java_hash("hello"), 99_162_322);
        assert_eq!(java_hash("😀"), 1_772_899); // a surrogate pair hashes as two units
    }

    #[test]
    fn it_doubles_to_the_cap_and_stays_within_twenty_percent() {
        for attempt in 1..=12 {
            let raw = (5_000i64 << (attempt - 1).min(10)).min(60_000);
            let waited = retry_backoff_millis(attempt, "t");
            assert!(
                (raw * 8 / 10..=raw * 12 / 10).contains(&waited),
                "attempt {attempt}: {waited}"
            );
        }
    }

    #[test]
    fn other_waits_are_used_when_given() {
        let waits = Backoff {
            base_millis: 100,
            max_millis: 150,
        };
        assert!((80..=120).contains(&retry_backoff_within(1, "t", waits)));
        assert!((120..=180).contains(&retry_backoff_within(5, "t", waits)));
    }

    #[test]
    fn it_is_deterministic_and_the_seed_spreads_it() {
        assert_eq!(
            retry_backoff_millis(1, "alpha"),
            retry_backoff_millis(1, "alpha")
        );
        let spread: std::collections::HashSet<i64> = (1..=20)
            .map(|i| retry_backoff_millis(1, &format!("task-{i}")))
            .collect();
        assert!(spread.len() > 5);
    }
}
