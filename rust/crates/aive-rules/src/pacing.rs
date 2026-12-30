//! Per-source pacing: how many requests a keyless Source may be given, and when the next one may go. Kotlin asks through
//! `aive-ffi` (`NativeSourcePacer`) and does the waiting. Pure: the clock is passed in, never read.
//!
//! A keyless Source states a request limit per IP address in its catalog text; automatic choice passes over a
//! Source that has had its share in the window until the window moves on. A Source with no stated number is never
//! paced here: only the rate-limit answers it sends back bench it.

use std::collections::HashMap;

/// At most `requests` in `window_millis`.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct KeylessRateLimit {
    /// Requests allowed in the window; at least one.
    pub requests: usize,
    /// The window's length in milliseconds.
    pub window_millis: u64,
}

/// The limits the catalog text states for a keyless Source; `None` for one whose text gives no number.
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

    /// True when `id` may be given another request at `now`, under `limit` (`None`: unpaced).
    pub fn has_room(&mut self, id: &str, limit: Option<KeylessRateLimit>, now: u64) -> bool {
        self.wait_millis(id, limit, now) == 0
    }

    /// Counts a request given to `id` at `now`; an unpaced Source is not counted.
    pub fn record(&mut self, id: &str, limit: Option<KeylessRateLimit>, now: u64) {
        if limit.is_some() {
            self.starts.entry(id.to_owned()).or_default().push(now);
        }
    }

    /// How long until `id` may be given another request: 0 when it has room now, else until the request that
    /// frees a place leaves the window.
    pub fn wait_millis(&mut self, id: &str, limit: Option<KeylessRateLimit>, now: u64) -> u64 {
        let Some(limit) = limit else { return 0 };
        let Some(recent) = self.starts.get_mut(id) else {
            return 0;
        };
        recent.retain(|&t| t + limit.window_millis > now);
        let requests = limit.requests.max(1);
        if recent.len() < requests {
            return 0;
        }
        (recent[recent.len() - requests] + limit.window_millis).saturating_sub(now)
    }

    /// Decides `id`'s turn when no more than `remaining_millis` may still be waited, and counts the request when it goes now.
    pub fn take_turn(
        &mut self,
        id: &str,
        limit: Option<KeylessRateLimit>,
        now: u64,
        remaining_millis: u64,
    ) -> PaceTurn {
        let turn = pace_turn(self.wait_millis(id, limit, now), remaining_millis);
        if turn == PaceTurn::Go {
            self.record(id, limit, now);
        }
        turn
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
        assert_eq!(pacer.wait_millis("ovh", TWO_A_MINUTE, 0), 0);
        pacer.record("ovh", TWO_A_MINUTE, 0);
        assert_eq!(pacer.wait_millis("ovh", TWO_A_MINUTE, 10_000), 0);
        pacer.record("ovh", TWO_A_MINUTE, 10_000);
        assert_eq!(pacer.wait_millis("ovh", TWO_A_MINUTE, 20_000), 40_000);
        assert!(!pacer.has_room("ovh", TWO_A_MINUTE, 20_000));
        assert_eq!(pacer.wait_millis("ovh", TWO_A_MINUTE, 60_000), 0);
        assert!(pacer.has_room("ovh", TWO_A_MINUTE, 60_000));
    }

    #[test]
    fn a_source_with_no_stated_limit_is_never_waited_for() {
        let mut pacer = KeylessPacer::new();
        for _ in 0..10 {
            pacer.record("keyed", None, 0);
        }
        assert_eq!(pacer.wait_millis("keyed", None, 0), 0);
        assert!(pacer.has_room("keyed", None, 0));
        assert!(pacer.starts.is_empty(), "an unpaced Source is not counted");
    }

    #[test]
    fn a_turn_is_counted_only_when_it_goes() {
        let mut pacer = KeylessPacer::new();
        let mut turn = |now, remaining| pacer.take_turn("ovh", TWO_A_MINUTE, now, remaining);
        assert_eq!(turn(0, 90_000), PaceTurn::Go);
        assert_eq!(turn(10_000, 90_000), PaceTurn::Go);
        assert_eq!(turn(20_000, 40_000), PaceTurn::Wait(40_000));
        assert_eq!(turn(20_000, 39_999), PaceTurn::TooLong);
        // Neither the wait nor the refusal was counted: the first place frees at 60 s and the second at 70 s.
        assert_eq!(turn(60_000, 0), PaceTurn::Go);
        assert_eq!(turn(60_000, 90_000), PaceTurn::Wait(10_000));
    }
}
