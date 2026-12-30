//! One trait for every provider's stream format, so `client::stream_with` is
//! written once. Each decoder folds SSE events into typed chunks and applies
//! its provider's terminal rules (`requireStreamTerminated` in Kotlin).

use super::chat::{ChatFailure, ChatResult, LlmChunk, Usage};
use serde_json::Value;

/// Folds the events of one streamed generation.
pub trait StreamDecoder: Send {
    /// Handles one event (`event` is the SSE event name when there was one);
    /// new chunks are appended to `out`.
    fn on_event(
        &mut self,
        event: Option<&str>,
        data: &str,
        out: &mut Vec<LlmChunk>,
    ) -> Result<(), ChatFailure>;

    /// End of stream: apply the terminal rules and return the whole answer.
    fn finish(self: Box<Self>, out: &mut Vec<LlmChunk>) -> Result<ChatResult, ChatFailure>;
}

/// Counts produced characters and fails past the cap (`cappedOutput`,
/// `STREAM_MAX_OUTPUT_CHARS`).
#[derive(Debug)]
pub struct OutputCap {
    produced: usize,
    max: usize,
    provider: &'static str,
}

impl OutputCap {
    /// A cap of `max` characters; `provider` names it in the error.
    pub fn new(provider: &'static str, max: usize) -> Self {
        Self {
            produced: 0,
            max,
            provider,
        }
    }

    /// Accounts for a chunk.
    pub fn check(&mut self, chunk: &LlmChunk) -> Result<(), ChatFailure> {
        let (LlmChunk::Thinking(s) | LlmChunk::Text(s)) = chunk;
        self.produced += s.chars().count();
        if self.produced > self.max {
            return Err(ChatFailure::truncated(
                format!(
                    "{} stream was truncated at the output limit of {} characters; output is incomplete",
                    self.provider, self.max
                ),
                Usage::default(),
            ));
        }
        Ok(())
    }
}

/// Every protocol ends with an explicit terminal event; EOF without one was a
/// cut-off connection. `StreamingTextGeneration.kt` `requireStreamTerminated`.
pub fn require_terminated(terminated: bool, provider: &str) -> Result<(), ChatFailure> {
    if terminated {
        Ok(())
    } else {
        Err(ChatFailure::plain(format!(
            "{provider} stream ended before the response was complete; output is incomplete"
        )))
    }
}

/// One event's JSON. A `\u` escape naming half of a surrogate pair is legal JSON
/// text that Kotlin reads and Rust strings cannot hold, so it becomes U+FFFD
/// instead of failing the whole generation.
pub(super) fn parse_event(data: &str, provider: &str) -> Result<Value, ChatFailure> {
    serde_json::from_str(data)
        .or_else(|e| match without_lone_surrogates(data) {
            Some(repaired) => serde_json::from_str(&repaired),
            None => Err(e),
        })
        .map_err(|e| ChatFailure::plain(format!("{provider} stream sent unreadable data: {e}")))
}

/// `json` with every unpaired surrogate escape replaced by `\ufffd`; `None` when it has none.
fn without_lone_surrogates(json: &str) -> Option<String> {
    let unit = |at: usize| -> Option<u16> {
        let hex = json.get(at..at + 6)?.strip_prefix("\\u")?;
        hex.bytes()
            .all(|b| b.is_ascii_hexdigit())
            .then(|| u16::from_str_radix(hex, 16).ok())?
    };
    let bytes = json.as_bytes();
    let mut out = String::with_capacity(json.len());
    let (mut copied, mut at, mut found) = (0, 0, false);
    while at < bytes.len() {
        if bytes[at] != b'\\' {
            at += 1;
            continue;
        }
        match unit(at) {
            Some(0xD800..=0xDBFF) if matches!(unit(at + 6), Some(0xDC00..=0xDFFF)) => at += 12,
            Some(0xD800..=0xDFFF) => {
                out.push_str(&json[copied..at]);
                out.push_str("\\ufffd");
                at += 6;
                copied = at;
                found = true;
            }
            Some(_) => at += 6,
            // Any other escape: the backslash and the byte after it.
            None => at += 2,
        }
    }
    out.push_str(&json[copied..]);
    found.then_some(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn half_of_a_surrogate_pair_is_replaced_and_everything_else_is_kept() {
        let text = |json: &str| {
            parse_event(json, "Test").map(|v| v["t"].as_str().unwrap_or_default().to_string())
        };
        assert_eq!(text(r#"{"t":"a\ud83d b"}"#).unwrap(), "a\u{fffd} b");
        assert_eq!(text(r#"{"t":"\uDE00x"}"#).unwrap(), "\u{fffd}x");
        assert_eq!(text(r#"{"t":"\ud83d\ude00\ud83d"}"#).unwrap(), "😀\u{fffd}");
        // An escaped backslash before the letter u is not an escape of a code unit.
        assert_eq!(text(r#"{"t":"\\ud83d\ud83d"}"#).unwrap(), "\\ud83d\u{fffd}");
        assert_eq!(text(r#"{"t":"é\n\ud83d"}"#).unwrap(), "é\n\u{fffd}");
        let failure = text("not json").unwrap_err();
        assert!(failure
            .message
            .starts_with("Test stream sent unreadable data"));
        assert!(text(r#"{"t":"\ud83"#).is_err());
    }
}
