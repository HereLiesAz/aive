//! One trait for every provider's stream format, so `client::stream_with` is
//! written once. Each decoder folds SSE events into typed chunks and applies
//! its provider's terminal rules (`requireStreamTerminated` in Kotlin).

use super::chat::{ChatFailure, ChatResult, LlmChunk};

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
            return Err(ChatFailure(format!(
                "{} stream was truncated at the output limit of {} characters; output is incomplete",
                self.provider, self.max
            )));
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
        Err(ChatFailure(format!(
            "{provider} stream ended before the response was complete; output is incomplete"
        )))
    }
}
