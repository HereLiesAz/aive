//! The crossings into the Rust failure rules (`aive-rules`; blueprint step 3 wiring): the failure classifier and the rules that read its kind.
//!
//! Kotlin's call site is `classifyError` in `UserFacingError.kt`, which `ProviderFailover`, the swarm draft, the sources panel,
//! the control draft and the workflow coordinator all read. The rule is `aive_rules::classify_error` (re-exported as `aive_runtime::llm::errors`); this module
//! only maps its [`ErrorKind`] onto a UniFFI enum in Kotlin's order. Kotlin's own `NativeCore` kind (the app's sentence about a
//! missing library) is not here: it is decided in Kotlin before this is called, because that sentence is what a failed load says.

use aive_rules::generation::{self, Spent};
use aive_rules::{
    backoff_millis, classify_error, cooldown_millis, is_conclusive, parse_retry_after_millis,
    should_fail_over, ErrorKind,
};

/// Coarse cause of a raw failure message, in Kotlin's `ErrorKind` order (without `NativeCore`, which Kotlin decides itself).
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum FailureKind {
    /// A key was refused.
    KeyRejected,
    /// Balance spent.
    OutOfCredit,
    /// Slow down.
    RateLimited,
    /// Could not reach the host.
    Offline,
    /// Took too long.
    TimedOut,
    /// Provider-side failure.
    ServerError,
    /// Nothing connected can do the work.
    NoAgent,
    /// Reply cut off at the output limit.
    OutputTooLong,
    /// Request longer than the source takes.
    InputTooLong,
    /// Malformed request.
    BadRequest,
    /// Address or client refused.
    Blocked,
    /// Anything else.
    Other,
}

impl From<ErrorKind> for FailureKind {
    fn from(kind: ErrorKind) -> Self {
        match kind {
            ErrorKind::KeyRejected => Self::KeyRejected,
            ErrorKind::OutOfCredit => Self::OutOfCredit,
            ErrorKind::RateLimited => Self::RateLimited,
            ErrorKind::Offline => Self::Offline,
            ErrorKind::TimedOut => Self::TimedOut,
            ErrorKind::ServerError => Self::ServerError,
            ErrorKind::NoAgent => Self::NoAgent,
            ErrorKind::OutputTooLong => Self::OutputTooLong,
            ErrorKind::InputTooLong => Self::InputTooLong,
            ErrorKind::BadRequest => Self::BadRequest,
            ErrorKind::Blocked => Self::Blocked,
            ErrorKind::Other => Self::Other,
        }
    }
}

impl From<FailureKind> for ErrorKind {
    fn from(kind: FailureKind) -> Self {
        match kind {
            FailureKind::KeyRejected => Self::KeyRejected,
            FailureKind::OutOfCredit => Self::OutOfCredit,
            FailureKind::RateLimited => Self::RateLimited,
            FailureKind::Offline => Self::Offline,
            FailureKind::TimedOut => Self::TimedOut,
            FailureKind::ServerError => Self::ServerError,
            FailureKind::NoAgent => Self::NoAgent,
            FailureKind::OutputTooLong => Self::OutputTooLong,
            FailureKind::InputTooLong => Self::InputTooLong,
            FailureKind::BadRequest => Self::BadRequest,
            FailureKind::Blocked => Self::Blocked,
            FailureKind::Other => Self::Other,
        }
    }
}

/// What a raw exception or HTTP error message means (Kotlin `classifyError`): a status or code outranks a word. Pure.
#[uniffi::export]
pub fn classify_failure(raw: Option<String>) -> FailureKind {
    classify_error(raw.as_deref()).into()
}

/// Whether another provider could do the same work (Kotlin `ProviderFailover.shouldFailOver`). Pure.
#[uniffi::export]
pub fn failure_should_fail_over(kind: FailureKind) -> bool {
    should_fail_over(kind.into())
}

/// Whether a failure of this kind will repeat until the keeper acts (Kotlin `ProviderFailover.isConclusive`). Pure.
#[uniffi::export]
pub fn failure_is_conclusive(kind: FailureKind) -> bool {
    is_conclusive(kind.into())
}

/// How long to pass a provider over after a `kind` failure with text `raw`; `jitter` is 0..=1 (Kotlin `ProviderFailover.cooldownMillis`).
/// With no text and no jitter it is the kind's own cooldown. Pure.
#[uniffi::export]
pub fn failure_cooldown_millis(kind: FailureKind, raw: Option<String>, jitter: f64) -> u64 {
    cooldown_millis(kind.into(), raw.as_deref(), jitter)
}

/// Wait before the next attempt after `consecutive_failures` in a row (Kotlin `net.backoffMillis`). Pure.
#[uniffi::export]
pub fn backoff_delay_millis(
    consecutive_failures: u32,
    retry_after_millis: Option<u64>,
    base_millis: u64,
    cap_millis: u64,
) -> u64 {
    backoff_millis(
        consecutive_failures,
        retry_after_millis,
        base_millis,
        cap_millis,
    )
}

/// A `Retry-After` header as delta-seconds in milliseconds, capped at five minutes; `None` for a date, a negative or no value
/// (Kotlin `net.parseRetryAfterMillis`). Pure.
#[uniffi::export]
pub fn retry_after_header_millis(header: Option<String>) -> Option<u64> {
    parse_retry_after_millis(header.as_deref())
}

/// Tokens a generation was billed, in Kotlin's `Long?` pair; `None` is "not reported", which is not zero.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, uniffi::Record)]
pub struct BilledTokens {
    /// Billed prompt tokens, when any attempt reported them.
    pub input: Option<u64>,
    /// Billed reply tokens, when any attempt reported them.
    pub output: Option<u64>,
}

impl From<Spent> for BilledTokens {
    fn from(spent: Spent) -> Self {
        Self {
            input: spent.input,
            output: spent.output,
        }
    }
}

impl From<BilledTokens> for Spent {
    fn from(billed: BilledTokens) -> Self {
        Self {
            input: billed.input,
            output: billed.output,
        }
    }
}

/// `total` plus one more attempt's counts; a missing count adds nothing (Kotlin `ToolCalling` `spend`). Pure.
#[uniffi::export]
pub fn generation_spend(
    total: BilledTokens,
    input: Option<u64>,
    output: Option<u64>,
) -> BilledTokens {
    Spent::from(total).plus(input, output).into()
}

/// Whether a failure with this total owes tokens: either count was seen (Kotlin `ToolCalling`'s rethrow test). Pure.
#[uniffi::export]
pub fn generation_spend_is_owed(total: BilledTokens) -> bool {
    Spent::from(total).is_owed()
}

/// A finished attempt's reported usage plus the estimate for the attempts memory abandoned (Kotlin `InterruptibleGeneration.run`). Pure.
#[uniffi::export]
pub fn generation_with_abandoned(
    reported: BilledTokens,
    abandoned_input: u64,
    abandoned_output: u64,
) -> BilledTokens {
    Spent::from(reported)
        .with_abandoned(abandoned_input, abandoned_output)
        .into()
}

/// Tokens estimated for `chars` characters of a stream that was cut off and reported none (three characters a token, rounded up). Pure.
#[uniffi::export]
pub fn generation_estimate_tokens(chars: u64) -> u64 {
    generation::estimate_tokens(chars)
}

/// Whether a generation takes a message from memory (Kotlin `InterruptibleGeneration.offer`). Pure.
#[uniffi::export]
pub fn generation_accepts_recall(
    active: bool,
    message: String,
    interrupts: u32,
    max_interrupts: u32,
) -> bool {
    generation::accepts_recall(active, &message, interrupts, max_interrupts)
}

/// The dynamic prompt a generation restarts with after memory interrupted it (Kotlin `InterruptibleGeneration.continuationText`). Pure.
#[uniffi::export]
pub fn generation_continuation_text(
    prompt: String,
    reasoning: String,
    answer: String,
    recalls: Vec<String>,
) -> String {
    generation::continuation_text(&prompt, &reasoning, &answer, &recalls)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn kind(text: &str) -> FailureKind {
        classify_failure(Some(text.to_string()))
    }

    // The sentences of Kotlin's `UserFacingErrorTest`, so the crossing is held to the oracle's own cases.
    #[test]
    fn the_kotlin_oracles_sentences_classify_the_same() {
        assert_eq!(kind("HTTP 401 Unauthorized"), FailureKind::KeyRejected);
        assert_eq!(kind("429 Too Many Requests"), FailureKind::RateLimited);
        assert_eq!(kind("HTTP 402: Payment Required"), FailureKind::OutOfCredit);
        assert_eq!(
            kind("Unable to resolve host \"api.openai.com\""),
            FailureKind::Offline
        );
        assert_eq!(
            kind("java.net.ConnectException: Connection refused"),
            FailureKind::Offline
        );
        assert_eq!(kind("Request timeout has expired"), FailureKind::TimedOut);
        assert_eq!(kind("Read timed out"), FailureKind::TimedOut);
        assert_eq!(kind("Task 14290 failed at step 4010"), FailureKind::Other);
        assert_eq!(kind("Project could not be loaded"), FailureKind::Other);
        assert_eq!(classify_failure(None), FailureKind::Other);
        assert_eq!(kind("   "), FailureKind::Other);
    }

    #[test]
    fn a_session_id_with_digits_inside_a_word_is_no_status() {
        assert_eq!(
            kind("agent ab400cd1 did not finish in time"),
            FailureKind::TimedOut
        );
    }

    const ALL: [FailureKind; 12] = [
        FailureKind::KeyRejected,
        FailureKind::OutOfCredit,
        FailureKind::RateLimited,
        FailureKind::Offline,
        FailureKind::TimedOut,
        FailureKind::ServerError,
        FailureKind::NoAgent,
        FailureKind::OutputTooLong,
        FailureKind::InputTooLong,
        FailureKind::BadRequest,
        FailureKind::Blocked,
        FailureKind::Other,
    ];

    #[test]
    fn the_two_kind_enums_map_one_to_one() {
        for kind in ALL {
            assert_eq!(FailureKind::from(ErrorKind::from(kind)), kind);
        }
    }

    // The sentences of Kotlin's `ProviderFailoverTest` and `ProviderCooldownTest`.
    #[test]
    fn failover_and_conclusive_follow_the_kotlin_table() {
        let fails_over = [
            FailureKind::KeyRejected,
            FailureKind::OutOfCredit,
            FailureKind::RateLimited,
            FailureKind::Offline,
            FailureKind::TimedOut,
            FailureKind::ServerError,
            FailureKind::Blocked,
            FailureKind::OutputTooLong,
            FailureKind::InputTooLong,
        ];
        for kind in ALL {
            assert_eq!(
                failure_should_fail_over(kind),
                fails_over.contains(&kind),
                "{kind:?}"
            );
            assert_eq!(
                failure_is_conclusive(kind),
                matches!(kind, FailureKind::KeyRejected | FailureKind::OutOfCredit),
                "{kind:?}"
            );
        }
    }

    #[test]
    fn cooldowns_stretch_to_what_was_asked_and_cap_at_an_hour() {
        let minute = 60_000;
        assert_eq!(
            failure_cooldown_millis(FailureKind::OutOfCredit, None, 0.0),
            30 * minute
        );
        assert_eq!(
            failure_cooldown_millis(FailureKind::Other, Some("retry in 9 seconds".into()), 1.0),
            0
        );
        assert_eq!(
            failure_cooldown_millis(FailureKind::RateLimited, None, 0.0),
            minute
        );
        let asked = Some("Please retry in 3600 seconds".to_string());
        assert_eq!(
            failure_cooldown_millis(FailureKind::RateLimited, asked.clone(), 0.0),
            60 * minute
        );
        assert_eq!(
            failure_cooldown_millis(FailureKind::RateLimited, asked, 1.0),
            75 * minute
        );
        // Only a rate limit or a server error stretches.
        assert_eq!(
            failure_cooldown_millis(
                FailureKind::Offline,
                Some("retry in 600 seconds".into()),
                0.0
            ),
            minute
        );
        assert_eq!(
            failure_cooldown_millis(FailureKind::TimedOut, None, f64::NAN),
            minute
        );
    }

    #[test]
    fn retry_after_and_backoff_follow_kotlin() {
        assert_eq!(retry_after_header_millis(Some(" 30 ".into())), Some(30_000));
        assert_eq!(
            retry_after_header_millis(Some("99999".into())),
            Some(300_000)
        );
        assert_eq!(retry_after_header_millis(Some("-1".into())), None);
        assert_eq!(
            retry_after_header_millis(Some("Wed, 21 Oct 2026 07:28:00 GMT".into())),
            None
        );
        assert_eq!(retry_after_header_millis(None), None);
        assert_eq!(backoff_delay_millis(1, None, 1_000, 60_000), 1_000);
        assert_eq!(backoff_delay_millis(4, None, 1_000, 60_000), 8_000);
        assert_eq!(backoff_delay_millis(0, None, 1_000, 60_000), 1_000);
        assert_eq!(backoff_delay_millis(30, None, 1_000, 60_000), 60_000);
        assert_eq!(backoff_delay_millis(1, Some(20_000), 1_000, 60_000), 20_000);
        assert_eq!(
            backoff_delay_millis(1, Some(9_999_999), 1_000, 60_000),
            300_000
        );
    }

    #[test]
    fn the_generation_rules_cross_with_unreported_counts_kept_unreported() {
        let none = BilledTokens::default();
        assert!(!generation_spend_is_owed(none));
        let total = generation_spend(generation_spend(none, Some(10), None), None, Some(4));
        assert_eq!(
            total,
            BilledTokens {
                input: Some(10),
                output: Some(4)
            }
        );
        assert!(generation_spend_is_owed(total));
        assert_eq!(generation_with_abandoned(none, 0, 0), none);
        assert_eq!(
            generation_with_abandoned(
                BilledTokens {
                    input: Some(100),
                    output: Some(10)
                },
                2,
                23
            ),
            BilledTokens {
                input: Some(102),
                output: Some(33)
            }
        );
        assert_eq!(generation_estimate_tokens(4), 2);
        assert!(generation_accepts_recall(
            true,
            "⟦memory⟧ x".to_string(),
            2,
            3
        ));
        assert!(!generation_accepts_recall(true, "x".to_string(), 0, 3));
        assert!(
            generation_continuation_text("P".into(), "".into(), "".into(), vec!["m".into()])
                .starts_with("P\n\nMEMORY\nm")
        );
    }
}
