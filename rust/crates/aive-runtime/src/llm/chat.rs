//! OpenAI-compatible streaming chunks (`OpenAiCompatibleChatApi.kt:178-245`),
//! the `<think>` splitter (`StreamingTextGeneration.kt:122-170`) and the
//! terminal checks (`requireStreamTerminated`, finish reason `length`).

use serde_json::Value;

/// A piece of a streamed generation.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum LlmChunk {
    /// The model's visible reasoning.
    Thinking(String),
    /// The answer.
    Text(String),
}

impl LlmChunk {
    fn len(&self) -> usize {
        match self {
            Self::Thinking(s) | Self::Text(s) => s.chars().count(),
        }
    }
}

/// Tokens a provider reported.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct Usage {
    /// Prompt tokens.
    pub prompt_tokens: Option<u64>,
    /// Completion tokens.
    pub completion_tokens: Option<u64>,
    /// Prompt tokens served from the provider's cache.
    pub cached_tokens: Option<u64>,
}

/// A completed generation.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct ChatResult {
    /// The trimmed answer.
    pub text: String,
    /// The trimmed reasoning, if any.
    pub thinking: Option<String>,
    /// Reported usage.
    pub usage: Usage,
}

/// Splits `<think>...</think>` spans out of answer text; a tag split across
/// chunks is held back until it can be read.
#[derive(Debug, Default)]
pub struct ThinkTagSplitter {
    in_think: bool,
    pending: String,
}

const OPEN: &str = "<think>";
const CLOSE: &str = "</think>";

impl ThinkTagSplitter {
    /// A splitter outside any think span.
    pub fn new() -> Self {
        Self::default()
    }

    fn emit(&self, out: &mut Vec<LlmChunk>, text: &str) {
        if text.is_empty() {
            return;
        }
        out.push(if self.in_think {
            LlmChunk::Thinking(text.into())
        } else {
            LlmChunk::Text(text.into())
        });
    }

    /// Feeds streamed answer text.
    pub fn accept(&mut self, text: &str) -> Vec<LlmChunk> {
        self.pending.push_str(text);
        let mut out = Vec::new();
        loop {
            let tag = if self.in_think { CLOSE } else { OPEN };
            if let Some(at) = self.pending.find(tag) {
                let head = self.pending[..at].to_string();
                self.emit(&mut out, &head);
                self.pending.drain(..at + tag.len());
                self.in_think = !self.in_think;
                continue;
            }
            let keep = (1..tag.len())
                .rev()
                .find(|&k| self.pending.ends_with(&tag[..k]))
                .unwrap_or(0);
            let cut = self.pending.len() - keep;
            let head = self.pending[..cut].to_string();
            self.emit(&mut out, &head);
            self.pending.drain(..cut);
            return out;
        }
    }

    /// End of stream: whatever is held back is released.
    pub fn finish(&mut self) -> Vec<LlmChunk> {
        let mut out = Vec::new();
        let rest = std::mem::take(&mut self.pending);
        self.emit(&mut out, &rest);
        out
    }
}

/// Why a stream failed after it started.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct ChatFailure(pub String);

/// Folds SSE data payloads into a result, enforcing the terminal rules.
#[derive(Debug)]
pub struct ChatAccumulator {
    splitter: ThinkTagSplitter,
    text: String,
    reasoning: String,
    usage: Usage,
    finish_reason: Option<String>,
    done: bool,
    produced: usize,
    max_output_chars: usize,
}

impl ChatAccumulator {
    /// An accumulator that fails past `max_output_chars` characters (Kotlin: 2,000,000).
    pub fn new(max_output_chars: usize) -> Self {
        Self {
            splitter: ThinkTagSplitter::new(),
            text: String::new(),
            reasoning: String::new(),
            usage: Usage::default(),
            finish_reason: None,
            done: false,
            produced: 0,
            max_output_chars,
        }
    }

    fn deliver(
        &mut self,
        chunks: Vec<LlmChunk>,
        out: &mut Vec<LlmChunk>,
    ) -> Result<(), ChatFailure> {
        for c in chunks {
            self.produced += c.len();
            if self.produced > self.max_output_chars {
                return Err(ChatFailure(format!(
                    "Compatible chat stream was truncated at the output limit of {} characters; output is incomplete",
                    self.max_output_chars
                )));
            }
            match &c {
                LlmChunk::Thinking(s) => self.reasoning.push_str(s),
                LlmChunk::Text(s) => self.text.push_str(s),
            }
            out.push(c);
        }
        Ok(())
    }

    /// Handles one event's data; new chunks are appended to `out`.
    pub fn on_data(&mut self, data: &str, out: &mut Vec<LlmChunk>) -> Result<(), ChatFailure> {
        if data.trim() == "[DONE]" {
            self.done = true;
            return Ok(());
        }
        let v: Value = serde_json::from_str(data).map_err(|e| {
            ChatFailure(format!("Compatible chat stream sent unreadable data: {e}"))
        })?;
        if let Some(err) = v.get("error").filter(|e| !e.is_null()) {
            let msg = err
                .get("message")
                .and_then(Value::as_str)
                .map_or_else(|| data.chars().take(300).collect(), String::from);
            return Err(ChatFailure(format!("Compatible chat stream error: {msg}")));
        }
        if let Some(u) = v.get("usage").filter(|u| u.is_object()) {
            self.usage = Usage {
                prompt_tokens: u.get("prompt_tokens").and_then(Value::as_u64),
                completion_tokens: u.get("completion_tokens").and_then(Value::as_u64),
                cached_tokens: u
                    .get("prompt_tokens_details")
                    .and_then(|d| d.get("cached_tokens"))
                    .and_then(Value::as_u64),
            };
        }
        for choice in v
            .get("choices")
            .and_then(Value::as_array)
            .into_iter()
            .flatten()
        {
            if let Some(r) = choice.get("finish_reason").and_then(Value::as_str) {
                self.finish_reason = Some(r.to_string());
            }
            let Some(delta) = choice.get("delta") else {
                continue;
            };
            let thought = delta
                .get("reasoning_content")
                .and_then(Value::as_str)
                .or_else(|| delta.get("reasoning").and_then(Value::as_str));
            if let Some(t) = thought.filter(|t| !t.is_empty()) {
                self.deliver(vec![LlmChunk::Thinking(t.into())], out)?;
            }
            if let Some(c) = delta
                .get("content")
                .and_then(Value::as_str)
                .filter(|c| !c.is_empty())
            {
                let chunks = self.splitter.accept(c);
                self.deliver(chunks, out)?;
            }
        }
        Ok(())
    }

    /// End of stream. A stream with no `[DONE]` and no finish reason was cut
    /// off; `length` is a truncation; no assistant text is a failure.
    pub fn finish(mut self, out: &mut Vec<LlmChunk>) -> Result<ChatResult, ChatFailure> {
        let rest = self.splitter.finish();
        self.deliver(rest, out)?;
        if !(self.done || self.finish_reason.is_some()) {
            return Err(ChatFailure("Compatible chat stream ended before the response was complete; output is incomplete".into()));
        }
        if self
            .finish_reason
            .as_deref()
            .is_some_and(|r| r.eq_ignore_ascii_case("length"))
        {
            return Err(ChatFailure("Compatible chat response was truncated because the provider reached its output-token limit".into()));
        }
        if self.text.trim().is_empty() {
            return Err(ChatFailure(
                "Compatible chat response did not contain assistant text".into(),
            ));
        }
        let thinking = self.reasoning.trim();
        Ok(ChatResult {
            text: self.text.trim().to_string(),
            thinking: (!thinking.is_empty()).then(|| thinking.to_string()),
            usage: self.usage,
        })
    }
}

impl super::decode::StreamDecoder for ChatAccumulator {
    fn on_event(
        &mut self,
        _event: Option<&str>,
        data: &str,
        out: &mut Vec<LlmChunk>,
    ) -> Result<(), ChatFailure> {
        self.on_data(data, out)
    }

    fn finish(self: Box<Self>, out: &mut Vec<LlmChunk>) -> Result<ChatResult, ChatFailure> {
        ChatAccumulator::finish(*self, out)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn run(events: &[&str]) -> (Vec<LlmChunk>, Result<ChatResult, ChatFailure>) {
        let mut acc = ChatAccumulator::new(1000);
        let mut out = Vec::new();
        for e in events {
            if let Err(f) = acc.on_data(e, &mut out) {
                return (out, Err(f));
            }
        }
        let r = acc.finish(&mut out);
        (out, r)
    }

    #[test]
    fn splitter_handles_whole_and_split_tags() {
        let mut s = ThinkTagSplitter::new();
        let mut all = Vec::new();
        for piece in ["Hi <thi", "nk>why", " now</th", "ink> bye"] {
            all.extend(s.accept(piece));
        }
        all.extend(s.finish());
        let join = |think: bool| -> String {
            all.iter()
                .filter_map(|c| match c {
                    LlmChunk::Thinking(t) if think => Some(t.as_str()),
                    LlmChunk::Text(t) if !think => Some(t.as_str()),
                    _ => None,
                })
                .collect()
        };
        assert_eq!(join(false), "Hi  bye");
        assert_eq!(join(true), "why now");
    }

    #[test]
    fn splitter_releases_a_false_tag_start_at_the_end() {
        let mut s = ThinkTagSplitter::new();
        let mut all = s.accept("a <thi");
        all.extend(s.finish());
        let text: String = all
            .iter()
            .map(|c| match c {
                LlmChunk::Text(t) | LlmChunk::Thinking(t) => t.as_str(),
            })
            .collect();
        assert_eq!(text, "a <thi");
    }

    #[test]
    fn a_normal_stream_with_reasoning_usage_and_done() {
        let (chunks, r) = run(&[
            r#"{"choices":[{"delta":{"reasoning_content":"hmm"}}]}"#,
            r#"{"choices":[{"delta":{"content":"Hel"}}]}"#,
            r#"{"choices":[{"delta":{"content":"lo"},"finish_reason":"stop"}]}"#,
            r#"{"choices":[],"usage":{"prompt_tokens":5,"completion_tokens":2}}"#,
            "[DONE]",
        ]);
        assert_eq!(chunks[0], LlmChunk::Thinking("hmm".into()));
        let r = r.unwrap();
        assert_eq!(r.text, "Hello");
        assert_eq!(r.thinking.as_deref(), Some("hmm"));
        assert_eq!(
            r.usage,
            Usage {
                prompt_tokens: Some(5),
                completion_tokens: Some(2),
                cached_tokens: None
            }
        );
    }

    #[test]
    fn terminal_rules() {
        let (_, cut) = run(&[r#"{"choices":[{"delta":{"content":"partial"}}]}"#]);
        assert!(cut.unwrap_err().0.contains("output is incomplete"));
        let (_, len) =
            run(&[r#"{"choices":[{"delta":{"content":"x"},"finish_reason":"length"}]}"#]);
        assert!(len.unwrap_err().0.contains("truncated"));
        let (_, empty) = run(&[r#"{"choices":[{"delta":{},"finish_reason":"stop"}]}"#]);
        assert!(empty
            .unwrap_err()
            .0
            .contains("did not contain assistant text"));
        let (_, err) = run(&[r#"{"error":{"message":"boom"}}"#]);
        assert_eq!(err.unwrap_err().0, "Compatible chat stream error: boom");
        let (_, bad) = run(&["not json"]);
        assert!(bad.is_err());
    }

    #[test]
    fn output_is_capped() {
        let mut acc = ChatAccumulator::new(5);
        let mut out = Vec::new();
        let r = acc.on_data(r#"{"choices":[{"delta":{"content":"123456"}}]}"#, &mut out);
        assert!(r.unwrap_err().0.contains("output limit"));
    }
}
