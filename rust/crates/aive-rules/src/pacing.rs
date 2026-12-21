//! Per-source pacing, ported from Kotlin: `KeylessPacer`, `paceTurn` and `ProviderCatalog.keylessRateLimit`
//! (`workflow/ProviderFailover.kt`, `ProviderCatalog.kt`). Pure: the clock is passed in, never read.
//!
//! A keyless Source states a request limit per IP address in its catalog text; automatic choice passes over a
//! Source that has had its share in the window until the window moves on. A Source with no stated number is never
//! paced here: only the rate-limit answers it sends back bench it.

use std::collections::HashMap;

/// At most `requests` in `window_millis`. `ProviderCatalog.KeylessRateLimit`.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct KeylessRateLimit {
    /// Requests allowed in the window.
    pub requests: usize,
    /// The window's length in milliseconds.
    pub window_millis: u64,
}

/// The limits the catalog text states for a keyless Source; `None` for one whose text gives no number.
/// `ProviderCatalog.keylessRateLimit`.
pub fn keyless_rate_limit(id: &str) -> Option<KeylessRateLimit> {
    match id {
        "kilo" => Some(KeylessRateLimit {
            requests: 200,
            window_millis: 60 * 60_000,
        }),
        "ovhcloud" => Some(KeylessRateLimit {
            requests: 2,
            window_millis: 60_000,
        }),
        // Seen 2026-12-15: a second request at once got HTTP 429 "Please retry in 1 seconds".
        "llm7" => Some(KeylessRateLimit {
            requests: 1,
            window_millis: 1_000,
        }),
        _ => None,
    }
}

/// The longest one queen call waits for a Source's turn: more than a minute, so a Source limited to 2 a minute
/// always has a turn within it. `QUEEN_PACE_CALL_MILLIS`.
pub const QUEEN_PACE_CALL_MILLIS: u64 = 90_000;
/// The most a whole dispute waits for Sources' turns in all. `QUEEN_PACE_TOTAL_MILLIS`.
pub const QUEEN_PACE_TOTAL_MILLIS: u64 = 10 * 60_000;

/// What a request that must keep a Source's limit does next.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum PaceTurn {
    /// Go now.
    Go,
    /// Wait this many milliseconds, then go.
    Wait(u64),
    /// The turn is further off than may be waited.
    TooLong,
}

/// The turn for a Source that needs `wait_millis` more, when no more than `remaining_millis` may still be waited.
pub fn pace_turn(wait_millis: u64, remaining_millis: u64) -> PaceTurn {
    if wait_millis == 0 {
        PaceTurn::Go
    } else if wait_millis > remaining_millis {
        PaceTurn::TooLong
    } else {
        PaceTurn::Wait(wait_millis)
    }
}

/// Counts the requests given to each paced Source. Times are milliseconds from any one monotonic origin.
#[derive(Debug, Default)]
pub struct KeylessPacer {
    starts: HashMap<String, Vec<u64>>,
}

impl KeylessPacer {
    /// An empty pacer.
    pub fn new() -> Self {
        Self::default()
    }

    /// True when `id` may be given another request at `now`.
    pub fn has_room(&mut self, id: &str, now: u64) -> bool {
        self.has_room_under(id, keyless_rate_limit(id), now)
    }

    /// [`Self::has_room`] under a given limit (`None`: unpaced).
    pub fn has_room_under(&mut self, id: &str, limit: Option<KeylessRateLimit>, now: u64) -> bool {
        let Some(limit) = limit else { return true };
        let Some(recent) = self.starts.get_mut(id) else {
            return true;
        };
        recent.retain(|&t| t + limit.window_millis > now);
        recent.len() < limit.requests
    }

    /// Counts a request given to `id` at `now`; an unpaced Source is not counted.
    pub fn record(&mut self, id: &str, now: u64) {
        self.record_under(id, keyless_rate_limit(id), now);
    }

    /// [`Self::record`] under a given limit.
    pub fn record_under(&mut self, id: &str, limit: Option<KeylessRateLimit>, now: u64) {
        if limit.is_some() {
            self.starts.entry(id.to_owned()).or_default().push(now);
        }
    }

    /// How long until `id` may be given another request: 0 when it has room now, else until the request that
    /// frees a place leaves the window.
    pub fn wait_millis(&mut self, id: &str, now: u64) -> u64 {
        self.wait_millis_under(id, keyless_rate_limit(id), now)
    }

    /// [`Self::wait_millis`] under a given limit.
    pub fn wait_millis_under(
        &mut self,
        id: &str,
        limit: Option<KeylessRateLimit>,
        now: u64,
    ) -> u64 {
        let Some(limit) = limit else { return 0 };
        let Some(recent) = self.starts.get_mut(id) else {
            return 0;
        };
        recent.retain(|&t| t + limit.window_millis > now);
        if recent.len() < limit.requests {
            return 0;
        }
        (recent[recent.len() - limit.requests] + limit.window_millis).saturating_sub(now)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const TWO_A_MINUTE: Option<KeylessRateLimit> = Some(KeylessRateLimit {
        requests: 2,
        window_millis: 60_000,
    });

    #[test]
    fn the_catalog_limits() {
        assert_eq!(keyless_rate_limit("kilo").unwrap().requests, 200);
        assert_eq!(keyless_rate_limit("kilo").unwrap().window_millis, 3_600_000);
        assert_eq!(keyless_rate_limit("ovhcloud"), TWO_A_MINUTE);
        assert_eq!(keyless_rate_limit("llm7").unwrap().window_millis, 1_000);
        assert_eq!(keyless_rate_limit("blockrun"), None);
    }

    #[test]
    fn pace_turn_goes_waits_or_gives_up() {
        assert_eq!(pace_turn(0, 0), PaceTurn::Go);
        assert_eq!(pace_turn(30_000, 90_000), PaceTurn::Wait(30_000));
        assert_eq!(pace_turn(90_000, 90_000), PaceTurn::Wait(90_000));
        assert_eq!(pace_turn(90_001, 90_000), PaceTurn::TooLong);
    }

    #[test]
    fn wait_is_until_the_oldest_counted_request_leaves_the_window() {
        let mut pacer = KeylessPacer::new();
        assert_eq!(pacer.wait_millis_under("ovh", TWO_A_MINUTE, 0), 0);
        pacer.record_under("ovh", TWO_A_MINUTE, 0);
        assert_eq!(pacer.wait_millis_under("ovh", TWO_A_MINUTE, 10_000), 0);
        pacer.record_under("ovh", TWO_A_MINUTE, 10_000);
        assert_eq!(pacer.wait_millis_under("ovh", TWO_A_MINUTE, 20_000), 40_000);
        assert!(!pacer.has_room_under("ovh", TWO_A_MINUTE, 20_000));
        assert_eq!(pacer.wait_millis_under("ovh", TWO_A_MINUTE, 60_000), 0);
        assert!(pacer.has_room_under("ovh", TWO_A_MINUTE, 60_000));
    }

    #[test]
    fn a_source_with_no_stated_limit_is_never_waited_for() {
        let mut pacer = KeylessPacer::new();
        for _ in 0..10 {
            pacer.record_under("keyed", None, 0);
        }
        assert_eq!(pacer.wait_millis_under("keyed", None, 0), 0);
        assert!(pacer.has_room_under("keyed", None, 0));
        assert!(pacer.starts.is_empty(), "an unpaced Source is not counted");
    }

    #[test]
    fn the_catalog_entry_points_pace_by_id() {
        let mut pacer = KeylessPacer::new();
        pacer.record("llm7", 100);
        assert!(!pacer.has_room("llm7", 500));
        assert_eq!(pacer.wait_millis("llm7", 500), 600);
        assert!(pacer.has_room("llm7", 1_100));
        pacer.record("unlisted", 0);
        assert!(pacer.has_room("unlisted", 0));
    }
}
