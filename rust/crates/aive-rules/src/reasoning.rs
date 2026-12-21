//! The rule that decides whether a refused request is retried without the reasoning option, ported from Kotlin:
//! `StreamRejected.rejectsReasoning` (`providers/llm/.../StreamingTextGeneration.kt`) and the decision inside
//! `withReasoningFallback` (`LlmRestApis.kt`). Pure.
//!
//! Only request-shape refusals (400, 422) that name one of the options the client adds count: an authentication or
//! account error (401, 403, "unrecognized API key", "verify your account") must not permanently switch reasoning or
//! usage off for the adapter.

/// The words of the options the client adds to a request; matched in the body ignoring ASCII case, as Kotlin's
/// `RegexOption.IGNORE_CASE` does.
const REASONING_WORDS: [&str; 7] = [
    "thinking",
    "reasoning",
    "thought",
    "budget_tokens",
    "adaptive",
    "stream_options",
    "include_usage",
];

/// True when a refusal with HTTP `status` and `body` reads as the reasoning option itself being unsupported or not
/// allowed.
pub fn rejects_reasoning(status: u16, body: &str) -> bool {
    if status != 400 && status != 422 {
        return false;
    }
    let lower = body.to_ascii_lowercase();
    REASONING_WORDS.iter().any(|word| lower.contains(word))
}

/// What a request that asked for reasoning does after a refusal.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum ReasoningRetry {
    /// Fail with the refusal.
    Fail,
    /// Remember not to ask again and retry once without the option.
    RetryWithout,
}

/// `withReasoningFallback`'s choice: a request that did not ask for reasoning has nothing to switch off, so its
/// refusal stands; one that did is retried once without it when the refusal names the option.
pub fn reasoning_retry(requested_reasoning: bool, status: u16, body: &str) -> ReasoningRetry {
    if requested_reasoning && rejects_reasoning(status, body) {
        ReasoningRetry::RetryWithout
    } else {
        ReasoningRetry::Fail
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_request_shape_refusals_naming_an_option_count() {
        assert!(rejects_reasoning(
            400,
            r#"{"error":{"message":"Unsupported parameter: 'reasoning_effort'"}}"#
        ));
        assert!(rejects_reasoning(422, "Unknown field THINKING"));
        assert!(rejects_reasoning(400, "stream_options is not allowed"));
        assert!(rejects_reasoning(
            400,
            "budget_tokens must be at least 1024"
        ));
        assert!(!rejects_reasoning(
            401,
            r#"{"error":{"message":"Unrecognized API key"}}"#
        ));
        assert!(!rejects_reasoning(
            403,
            "thinking is not enabled for your organization"
        ));
        assert!(!rejects_reasoning(400, "prompt is too long"));
        assert!(!rejects_reasoning(500, "reasoning failed"));
    }

    #[test]
    fn the_fold_is_ascii_only() {
        // "ſ" (long s) must not fold to "s" the way a full Unicode lowercase of "ſtream_options" would not either.
        assert!(!rejects_reasoning(400, "ſtream_options"));
        assert!(rejects_reasoning(400, "Include_Usage"));
    }

    #[test]
    fn a_request_that_never_asked_has_nothing_to_switch_off() {
        assert_eq!(
            reasoning_retry(false, 400, "thinking"),
            ReasoningRetry::Fail
        );
        assert_eq!(
            reasoning_retry(true, 400, "thinking"),
            ReasoningRetry::RetryWithout
        );
        assert_eq!(reasoning_retry(true, 401, "thinking"), ReasoningRetry::Fail);
    }
}
