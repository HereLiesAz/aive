//! The first crossing into `aive-runtime` (blueprint step 3 wiring): the failure classifier.
//!
//! Kotlin's call site is `classifyError` in `UserFacingError.kt`, which `ProviderFailover`, the swarm draft, the sources panel,
//! the control draft and the workflow coordinator all read. The rule is `aive_rules::classify_error` (re-exported as `aive_runtime::llm::errors`); this module
//! only maps its [`ErrorKind`] onto a UniFFI enum in Kotlin's order. Kotlin's own `NativeCore` kind (the app's sentence about a
//! missing library) is not here: it is decided in Kotlin before this is called, because that sentence is what a failed load says.

use aive_rules::{classify_error, ErrorKind};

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

/// What a raw exception or HTTP error message means (Kotlin `classifyError`): a status or code outranks a word. Pure.
#[uniffi::export]
pub fn classify_failure(raw: Option<String>) -> FailureKind {
    classify_error(raw.as_deref()).into()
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
}
