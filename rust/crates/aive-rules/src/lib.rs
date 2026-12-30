//! Failure rules ported from Kotlin: `UserFacingError.kt` (`classifyError`),
//! `net/RetryAfter.kt` and `workflow/ProviderFailover.kt`. Pure functions. Per-source pacing is in [`pacing`].

#![forbid(unsafe_code)]

pub mod generation;
pub mod injection;
pub mod pacing;
pub mod reasoning;

/// Coarse cause of a failure. `UserFacingError.kt:31`.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum ErrorKind {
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
    /// Address or client refused (401/403 from a keyless source).
    Blocked,
    /// Anything else.
    Other,
}

/// Longest wait a `Retry-After` may ask for: 5 minutes. `RetryAfter.kt:16`.
pub const MAX_RETRY_AFTER_MILLIS: u64 = 5 * 60 * 1000;
/// Longest a provider is passed over: an hour. `ProviderFailover.kt:86`.
pub const MAX_COOLDOWN_MILLIS: u64 = 60 * 60_000;

/// `Retry-After` as delta-seconds, in milliseconds, capped at 5 minutes. A date,
/// a negative or a missing value is `None`. `RetryAfter.kt:23-27`.
pub fn parse_retry_after_millis(header: Option<&str>) -> Option<u64> {
    let seconds: i64 = header?.trim().parse().ok()?;
    if seconds < 0 {
        return None;
    }
    Some((seconds as u64).min(MAX_RETRY_AFTER_MILLIS / 1000) * 1000)
}

/// Wait before the next attempt after `consecutive_failures` failures in a
/// row: exponential from `base`, capped at `cap`, never shorter than the
/// server's `Retry-After` (itself capped). `RetryAfter.kt:46-56`.
pub fn backoff_millis(
    consecutive_failures: u32,
    retry_after_millis: Option<u64>,
    base_millis: u64,
    cap_millis: u64,
) -> u64 {
    let exponent = consecutive_failures.saturating_sub(1).min(20);
    let exponential = (base_millis << exponent).min(cap_millis);
    let asked = retry_after_millis.unwrap_or(0).min(MAX_RETRY_AFTER_MILLIS);
    exponential.max(asked)
}

/// True when `code` (three digits) appears with no digit on either side.
fn has_code(text: &str, codes: &[&str]) -> bool {
    let b = text.as_bytes();
    codes.iter().any(|code| {
        text.match_indices(code).any(|(i, _)| {
            let before = i == 0 || !b[i - 1].is_ascii_digit();
            let after = i + code.len() >= b.len() || !b[i + code.len()].is_ascii_digit();
            before && after
        })
    })
}

fn any(text: &str, needles: &[&str]) -> bool {
    needles.iter().any(|n| text.contains(n))
}

/// Text of a failure to an [`ErrorKind`]; a status or code outranks a word.
/// Branch order is Kotlin's. `UserFacingError.kt:40-109`.
pub fn classify_error(raw: Option<&str>) -> ErrorKind {
    let text = raw.unwrap_or("").to_lowercase();
    if text.trim().is_empty() {
        return ErrorKind::Other;
    }
    let t = text.as_str();
    if any(
        t,
        &[
            "no agent provider satisfies",
            "only inside a linked repository",
            "runs against a linked",
            "cannot resume without its linked",
            "is not registered",
        ],
    ) {
        return ErrorKind::NoAgent;
    }
    if t.contains("truncated") && t.contains("token") {
        return ErrorKind::OutputTooLong;
    }
    if (t.contains("takes at most") && t.contains("characters"))
        || any(
            t,
            &[
                "maximum context length",
                "context_length_exceeded",
                "prompt is too long",
                "input is too long",
            ],
        )
    {
        return ErrorKind::InputTooLong;
    }
    if any(t, &["did not finish in time", "timed out and was stopped"]) {
        return ErrorKind::TimedOut;
    }
    if (t.contains("quota_exceeded") || t.contains("insufficient_quota"))
        && (t.contains("retry in") || t.contains("retry_after"))
        && t.contains("free")
    {
        return ErrorKind::RateLimited;
    }
    if has_code(t, &["402"])
        || any(
            t,
            &["payment required", "payment_required", "insufficient_quota"],
        )
    {
        return ErrorKind::OutOfCredit;
    }
    if has_code(t, &["401", "403"])
        || any(
            t,
            &[
                "unauthorized",
                "forbidden",
                "invalid api key",
                "invalid_api_key",
                "incorrect api key",
            ],
        )
    {
        return ErrorKind::KeyRejected;
    }
    if has_code(t, &["429"]) || any(t, &["too many requests", "resource_exhausted"]) {
        return ErrorKind::RateLimited;
    }
    if has_code(t, &["500", "502", "503", "504", "529"])
        || any(
            t,
            &[
                "internal server error",
                "bad gateway",
                "service unavailable",
                "did not contain assistant text",
            ],
        )
    {
        return ErrorKind::ServerError;
    }
    if has_code(t, &["400"])
        || any(
            t,
            &[
                "invalid_request",
                "missing required parameter",
                "bad request",
            ],
        )
    {
        return ErrorKind::BadRequest;
    }
    if any(
        t,
        &[
            "insufficient balance",
            "insufficient credit",
            "credit balance",
            "out of credit",
            "requires credits",
            "add credits",
            "need credits",
            "billing",
        ],
    ) {
        return ErrorKind::OutOfCredit;
    }
    if any(t, &["authentication", "permission denied"]) {
        return ErrorKind::KeyRejected;
    }
    if any(t, &["rate limit", "rate-limit", "ratelimit", "quota"]) {
        return ErrorKind::RateLimited;
    }
    if any(t, &["overloaded", "server error"]) {
        return ErrorKind::ServerError;
    }
    if any(t, &["timeout", "timed out", "deadline exceeded"]) {
        return ErrorKind::TimedOut;
    }
    if any(
        t,
        &[
            "unable to resolve host",
            "unknownhost",
            "unknown host",
            "connection refused",
            "failed to connect",
            "network is unreachable",
            "no address associated",
            "offline",
            "connectexception",
            "connection reset",
            "no route to host",
            "unreachable",
        ],
    ) {
        return ErrorKind::Offline;
    }
    ErrorKind::Other
}

/// Whether another provider could do the same work. `ProviderFailover.kt:45-59`.
pub fn should_fail_over(kind: ErrorKind) -> bool {
    use ErrorKind::*;
    matches!(
        kind,
        KeyRejected
            | OutOfCredit
            | RateLimited
            | Offline
            | TimedOut
            | ServerError
            | Blocked
            | OutputTooLong
            | InputTooLong
    )
}

/// Will fail the same way until the keeper acts. `ProviderFailover.kt:67`.
pub fn is_conclusive(kind: ErrorKind) -> bool {
    matches!(kind, ErrorKind::KeyRejected | ErrorKind::OutOfCredit)
}

fn base_cooldown_millis(kind: ErrorKind) -> u64 {
    const MINUTE: u64 = 60_000;
    use ErrorKind::*;
    match kind {
        OutOfCredit | KeyRejected => 30 * MINUTE,
        ServerError => 2 * MINUTE,
        Blocked => 5 * MINUTE,
        RateLimited | TimedOut | Offline => MINUTE,
        NoAgent | OutputTooLong | InputTooLong | BadRequest | Other => 0,
    }
}

/// How long the provider asked to be left alone, read from failure text:
/// `retry-after 30s`, a `retry_after` field, or "retry in N seconds".
/// `ProviderFailover.kt:88-100`.
pub fn retry_after_millis_in(raw: Option<&str>) -> Option<u64> {
    // ASCII-only folding, as Kotlin's `RegexOption.IGNORE_CASE` does: it keeps the length, so `\D{0,6}` counts the same characters.
    let text = raw?.to_ascii_lowercase();
    let seconds = retry_after_seconds(&text).or_else(|| retry_in_seconds(&text))?;
    Some(seconds * 1000)
}

fn digits_from(s: &str, max: usize) -> Option<(u64, usize)> {
    let n = s.bytes().take(max).take_while(u8::is_ascii_digit).count();
    (n > 0).then(|| (s[..n].parse().unwrap_or(0), n))
}

/// `retry[ _-]?after\D{0,6}(\d{1,7})`
fn retry_after_seconds(text: &str) -> Option<u64> {
    text.match_indices("retry").find_map(|(i, _)| {
        let mut rest = &text[i + 5..];
        if rest.starts_with([' ', '_', '-']) {
            rest = &rest[1..];
        }
        let mut rest = rest.strip_prefix("after")?;
        // `\D{0,6}` counts characters, not bytes.
        let gap: usize = rest
            .chars()
            .take_while(|c| !c.is_ascii_digit())
            .map(char::len_utf8)
            .sum();
        if rest[..gap].chars().count() > 6 {
            return None;
        }
        rest = &rest[gap..];
        digits_from(rest, 7).map(|(n, _)| n)
    })
}

/// `retry in (\d{1,7}) ?(?:seconds?|secs?|s)\b`
fn retry_in_seconds(text: &str) -> Option<u64> {
    text.match_indices("retry in ").find_map(|(i, _)| {
        let rest = &text[i + 9..];
        let (n, len) = digits_from(rest, 7)?;
        let mut tail = &rest[len..];
        if let Some(t) = tail.strip_prefix(' ') {
            tail = t;
        }
        let word: String = tail.chars().take_while(char::is_ascii_alphabetic).collect();
        let boundary = tail[word.len()..]
            .chars()
            .next()
            .is_none_or(|c| !(c.is_alphanumeric() || c == '_'));
        (matches!(word.as_str(), "second" | "seconds" | "sec" | "secs" | "s") && boundary)
            .then_some(n)
    })
}

/// How long to pass a provider over after a `kind` failure with text `raw`:
/// the cooldown its kind earns, stretched to what it asked (rate limit or
/// server error only), capped at an hour, plus up to a quarter more by
/// `jitter` (0..=1). Zero stays zero. `ProviderFailover.kt:107-113`.
pub fn cooldown_millis(kind: ErrorKind, raw: Option<&str>, jitter: f64) -> u64 {
    let base = base_cooldown_millis(kind);
    if base == 0 {
        return 0;
    }
    let asked = if matches!(kind, ErrorKind::RateLimited | ErrorKind::ServerError) {
        retry_after_millis_in(raw)
    } else {
        None
    };
    let wait = base.max(asked.unwrap_or(0)).min(MAX_COOLDOWN_MILLIS);
    wait + (wait as f64 * 0.25 * jitter.clamp(0.0, 1.0)) as u64
}

#[cfg(test)]
mod tests {
    use super::*;
    use ErrorKind::*;

    #[test]
    fn retry_after_header_is_seconds_capped() {
        // RetryAfterTest.theHeaderIsReadAsSecondsAndCapped
        assert_eq!(parse_retry_after_millis(Some(" 7 ")), Some(7_000));
        assert_eq!(
            parse_retry_after_millis(Some("86400")),
            Some(MAX_RETRY_AFTER_MILLIS)
        );
        assert_eq!(
            parse_retry_after_millis(Some("Wed, 21 Oct 2026 07:28:00 GMT")),
            None
        );
        assert_eq!(parse_retry_after_millis(None), None);
        assert_eq!(parse_retry_after_millis(Some("-3")), None);
    }

    #[test]
    fn backoff_doubles_is_capped_and_honours_the_server() {
        // RetryAfterTest.backoffDoublesIsCappedAndHonoursTheServer
        let b = |n, ra| backoff_millis(n, ra, 1_000, 60_000);
        assert_eq!(b(1, None), 1_000);
        assert_eq!(b(2, None), 2_000);
        assert_eq!(b(3, None), 4_000);
        assert_eq!(b(40, None), 60_000);
        assert_eq!(b(1, Some(30_000)), 30_000);
        assert_eq!(b(10, Some(5_000)), 60_000);
        assert_eq!(b(0, None), 1_000, "zero failures behaves like the first");
    }

    #[test]
    fn status_codes_decide_before_words() {
        // UserFacingErrorTest lines 69-110.
        let c = classify_error;
        assert_eq!(
            c(Some(
                "Unable to generate: HTTP 429: slow down, your billing is fine"
            )),
            RateLimited
        );
        assert_eq!(
            c(Some(
                "Unable to generate: HTTP 500: the quota service failed"
            )),
            ServerError
        );
        assert_eq!(
            c(Some(
                "Unable to generate: HTTP 400: invalid_request, field billing_address is missing"
            )),
            BadRequest
        );
        assert_eq!(
            c(Some(
                "Unable to generate: HTTP 401: see your billing page for a new key"
            )),
            KeyRejected
        );
        assert_eq!(
            c(Some("HTTP 429: {\"code\":\"insufficient_quota\"}")),
            OutOfCredit
        );
        assert_eq!(c(Some("Fix the billing page")), OutOfCredit);
        assert_eq!(c(Some("You exceeded your quota")), RateLimited);
        assert_eq!(c(Some("The model is overloaded")), ServerError);
        assert_eq!(
            c(Some(
                "Compatible chat response did not contain assistant text"
            )),
            ServerError
        );
    }

    #[test]
    fn app_deadlines_and_session_ids_are_not_status_codes() {
        let c = classify_error;
        assert_eq!(
            c(Some(
                "Claude Code timed out and was stopped after 30 minutes."
            )),
            TimedOut
        );
        assert_eq!(
            c(Some(
                "Moyai session ab400cd1 timed out: it did not finish in time"
            )),
            TimedOut
        );
        assert_eq!(
            c(Some(
                "Moyai session x502y timed out: it did not finish in time"
            )),
            TimedOut
        );
        assert_eq!(c(Some("Read timed out")), TimedOut);
        assert_eq!(c(Some("Request timeout has expired")), TimedOut);
        assert_eq!(
            c(Some("Unable to resolve host \"api.openai.com\"")),
            Offline
        );
        assert_eq!(
            c(Some("java.net.ConnectException: Connection refused")),
            Offline
        );
        assert_eq!(
            c(Some("OpenCode runs against a linked GitHub repository")),
            NoAgent
        );
        assert_eq!(c(Some("Task 14290 failed at step 4010")), Other);
        assert_eq!(c(None), Other);
        assert_eq!(c(Some("   ")), Other);
    }

    #[test]
    fn a_free_allowance_that_returns_is_a_rate_limit_not_a_spent_balance() {
        let raw = "Your free token allowance has been reached. Please retry in 3600 seconds, code quota_exceeded";
        assert_eq!(classify_error(Some(raw)), RateLimited);
        assert_eq!(retry_after_millis_in(Some(raw)), Some(3_600_000));
    }

    #[test]
    fn output_and_input_limits() {
        assert_eq!(
            classify_error(Some("reply was truncated at the output token limit")),
            OutputTooLong
        );
        assert_eq!(
            classify_error(Some("prompt is too long: 300000 tokens")),
            InputTooLong
        );
    }

    #[test]
    fn failover_and_conclusive_sets() {
        for k in [
            KeyRejected,
            OutOfCredit,
            RateLimited,
            Offline,
            TimedOut,
            ServerError,
            Blocked,
            OutputTooLong,
            InputTooLong,
        ] {
            assert!(should_fail_over(k), "{k:?}");
        }
        for k in [NoAgent, BadRequest, Other] {
            assert!(!should_fail_over(k), "{k:?}");
        }
        assert!(
            is_conclusive(KeyRejected) && is_conclusive(OutOfCredit) && !is_conclusive(RateLimited)
        );
    }

    #[test]
    fn cooldowns_stretch_to_the_ask_cap_and_jitter() {
        // ProviderFailoverTest lines 62-64, 104, 123.
        assert!(cooldown_millis(OutOfCredit, None, 0.0) > cooldown_millis(RateLimited, None, 0.0));
        assert!(cooldown_millis(KeyRejected, None, 0.0) > cooldown_millis(ServerError, None, 0.0));
        for k in [Other, InputTooLong, OutputTooLong, BadRequest, NoAgent] {
            assert_eq!(cooldown_millis(k, Some("retry-after 99s"), 1.0), 0);
        }
        assert_eq!(
            cooldown_millis(RateLimited, Some("HTTP 429 (retry-after 600s)"), 0.0),
            600_000
        );
        assert_eq!(
            cooldown_millis(RateLimited, Some("retry_after: 999999"), 0.0),
            MAX_COOLDOWN_MILLIS
        );
        assert_eq!(
            cooldown_millis(TimedOut, Some("retry-after 600s"), 0.0),
            60_000,
            "only rate limits and outages stretch"
        );
        assert_eq!(cooldown_millis(RateLimited, None, 1.0), 75_000);
        assert_eq!(
            cooldown_millis(RateLimited, None, 7.0),
            75_000,
            "jitter clamps to 1"
        );
    }

    #[test]
    fn retry_after_text_forms() {
        assert_eq!(retry_after_millis_in(Some("retry-after 30s")), Some(30_000));
        assert_eq!(retry_after_millis_in(Some("Retry After: 12")), Some(12_000));
        assert_eq!(
            retry_after_millis_in(Some("\"retry_after\":45")),
            Some(45_000)
        );
        assert_eq!(
            retry_after_millis_in(Some("Please retry in 5 secs")),
            Some(5_000)
        );
        assert_eq!(
            retry_after_millis_in(Some("Please retry in 5 secondsx")),
            None
        );
        assert_eq!(
            retry_after_millis_in(Some("retry-after, much later 7")),
            None,
            "more than 6 non-digits between"
        );
        assert_eq!(retry_after_millis_in(None), None);
    }

    // Kotlin's `\D{0,6}` counts characters and its IGNORE_CASE folds ASCII only; a byte count or a full lowercase would differ.
    #[test]
    fn the_retry_after_gap_counts_characters_and_folds_ascii_only() {
        assert_eq!(
            retry_after_millis_in(Some("retry after ééé 5")),
            Some(5_000)
        );
        assert_eq!(
            retry_after_millis_in(Some("retry after İİİ 5")),
            Some(5_000)
        );
        assert_eq!(retry_after_millis_in(Some("RETRY-AFTER: 7")), Some(7_000));
        assert_eq!(retry_after_millis_in(Some("retry after       5")), None);
    }
}
