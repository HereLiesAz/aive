//! Pacing the keyless Sources (`aive_rules::pacing`): what a Source allows, and whose turn it is.
//!
//! Kotlin's call sites are `ProviderCatalog.keylessRateLimit` and `KeylessPacer`. Kotlin keeps the clock and does the waiting; the counts
//! and the rule are here.

use std::sync::{Arc, Mutex, MutexGuard, PoisonError};

use aive_rules::pacing::{self, KeylessPacer, KeylessRateLimit, PaceTurn};

/// At most `requests` in `window_millis`, for each network address.
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Record)]
pub struct SourceLimitRecord {
    /// Requests allowed in the window; at least one.
    pub requests: u32,
    /// The window's length in milliseconds.
    pub window_millis: u64,
}

impl From<SourceLimitRecord> for KeylessRateLimit {
    fn from(limit: SourceLimitRecord) -> Self {
        Self {
            requests: limit.requests as usize,
            window_millis: limit.window_millis,
        }
    }
}

/// What a request that must keep a Source's limit does next.
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum SourceTurn {
    /// Go now; the request has been counted.
    Go,
    /// Wait this long and ask again.
    Wait {
        /// Milliseconds until the turn.
        millis: u64,
    },
    /// The turn is further off than may be waited. Nothing was counted.
    TooLong,
}

/// The limit the catalog text states for the keyless Source `id`; `None` when it gives no number. Pure.
#[uniffi::export]
pub fn source_rate_limit(id: String) -> Option<SourceLimitRecord> {
    pacing::keyless_rate_limit(&id).map(|limit| SourceLimitRecord {
        requests: u32::try_from(limit.requests).unwrap_or(u32::MAX),
        window_millis: limit.window_millis,
    })
}

/// The requests given to each paced Source. One per provider registry. Times are milliseconds from any one origin; a `None` limit is
/// never paced.
#[derive(Debug, uniffi::Object)]
pub struct NativeSourcePacer {
    pacer: Mutex<KeylessPacer>,
}

impl NativeSourcePacer {
    fn pacer(&self) -> MutexGuard<'_, KeylessPacer> {
        self.pacer.lock().unwrap_or_else(PoisonError::into_inner)
    }
}

#[uniffi::export]
impl NativeSourcePacer {
    /// Nothing counted yet.
    #[uniffi::constructor]
    pub fn open() -> Arc<Self> {
        Arc::new(Self {
            pacer: Mutex::new(KeylessPacer::new()),
        })
    }

    /// Whether `id` may be given another request at `now_millis`. Counts nothing.
    pub fn has_room(&self, id: String, limit: Option<SourceLimitRecord>, now_millis: u64) -> bool {
        self.pacer()
            .has_room(&id, limit.map(Into::into), now_millis)
    }

    /// Counts a request given to `id` whether or not it had room.
    pub fn record(&self, id: String, limit: Option<SourceLimitRecord>, now_millis: u64) {
        self.pacer().record(&id, limit.map(Into::into), now_millis);
    }

    /// `id`'s turn, when no more than `remaining_millis` may still be waited. Going counts the request.
    pub fn take_turn(
        &self,
        id: String,
        limit: Option<SourceLimitRecord>,
        now_millis: u64,
        remaining_millis: u64,
    ) -> SourceTurn {
        let turn = self
            .pacer()
            .take_turn(&id, limit.map(Into::into), now_millis, remaining_millis);
        match turn {
            PaceTurn::Go => SourceTurn::Go,
            PaceTurn::Wait(millis) => SourceTurn::Wait { millis },
            PaceTurn::TooLong => SourceTurn::TooLong,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_source_is_paced_by_the_limit_it_states() {
        let limit = source_rate_limit("ovhcloud".into());
        assert_eq!(
            limit,
            Some(SourceLimitRecord {
                requests: 2,
                window_millis: 60_000
            })
        );
        let pacer = NativeSourcePacer::open();
        pacer.record("ovhcloud".into(), limit, 0);
        assert!(pacer.has_room("ovhcloud".into(), limit, 1));
        assert_eq!(
            pacer.take_turn("ovhcloud".into(), limit, 1, 0),
            SourceTurn::Go
        );
        assert!(!pacer.has_room("ovhcloud".into(), limit, 1));
        assert_eq!(
            pacer.take_turn("ovhcloud".into(), limit, 1, 90_000),
            SourceTurn::Wait { millis: 59_999 }
        );
        assert_eq!(
            pacer.take_turn("ovhcloud".into(), limit, 1, 10),
            SourceTurn::TooLong
        );
        assert_eq!(source_rate_limit("blockrun".into()), None);
    }
}
