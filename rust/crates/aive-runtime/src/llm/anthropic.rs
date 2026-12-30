//! Anthropic Messages streaming (`LlmRestApis.kt` `streamOnce`, lines 506-571).
//! Events are named; the JSON `type` field decides, as in Kotlin.

use super::chat::{ChatFailure, ChatResult, LlmChunk, Usage};
use super::client::ChatRequest;
use super::decode::{parse_event, require_terminated, OutputCap, StreamDecoder};
use serde_json::Value;

/// A request for `{base_url}/messages` with Anthropic's headers
/// (`x-api-key`, `anthropic-version: 2023-06-01`). The caller supplies the
/// body (model, messages, `"stream": true`, `max_tokens`).
pub fn anthropic_request(base_url: &str, api_key: &str, body: Value) -> ChatRequest {
    ChatRequest {
        url: format!("{}/messages", base_url.trim_end_matches('/')),
        api_key: None,
        headers: vec![
            ("x-api-key".into(), api_key.into()),
            ("anthropic-version".into(), "2023-06-01".into()),
        ],
        body: body.to_string().into_bytes(),
    }
}

/// Folds an Anthropic message stream.
#[derive(Debug)]
pub struct AnthropicDecoder {
    cap: OutputCap,
    text: String,
    reasoning: String,
    input: Option<InputUsage>,
    output_tokens: Option<u64>,
    stop_reason: Option<String>,
    stopped: bool,
}

#[derive(Debug, Clone, Copy)]
struct InputUsage {
    prompt: Option<u64>,
    cache_read: Option<u64>,
}

impl AnthropicDecoder {
    /// A decoder that fails past `max_output_chars`.
    pub fn new(max_output_chars: usize) -> Self {
        Self {
            cap: OutputCap::new("Claude", max_output_chars),
            text: String::new(),
            reasoning: String::new(),
            input: None,
            output_tokens: None,
            stop_reason: None,
            stopped: false,
        }
    }

    fn push(&mut self, chunk: LlmChunk, out: &mut Vec<LlmChunk>) -> Result<(), ChatFailure> {
        self.cap.check(&chunk)?;
        match &chunk {
            LlmChunk::Thinking(s) => self.reasoning.push_str(s),
            LlmChunk::Text(s) => self.text.push_str(s),
        }
        out.push(chunk);
        Ok(())
    }

    fn usage(&self) -> Usage {
        Usage {
            prompt_tokens: self.input.and_then(|i| i.prompt),
            completion_tokens: self.output_tokens,
            cached_tokens: self.input.and_then(|i| i.cache_read),
        }
    }
}

/// The whole prompt: uncached input plus tokens written to and read from the cache.
fn input_usage(u: &Value) -> InputUsage {
    let n = |k: &str| u.get(k).and_then(Value::as_u64);
    InputUsage {
        prompt: n("input_tokens").map(|i| {
            i + n("cache_creation_input_tokens").unwrap_or(0)
                + n("cache_read_input_tokens").unwrap_or(0)
        }),
        cache_read: n("cache_read_input_tokens"),
    }
}

impl StreamDecoder for AnthropicDecoder {
    fn on_event(
        &mut self,
        _event: Option<&str>,
        data: &str,
        out: &mut Vec<LlmChunk>,
    ) -> Result<(), ChatFailure> {
        let v: Value = parse_event(data, "Claude")?;
        match v.get("type").and_then(Value::as_str).unwrap_or("") {
            "message_start" => {
                self.input = v
                    .get("message")
                    .and_then(|m| m.get("usage"))
                    .filter(|u| u.is_object())
                    .map(input_usage);
            }
            "content_block_start" => {
                let thinking_block = v
                    .get("content_block")
                    .and_then(|b| b.get("type"))
                    .and_then(Value::as_str)
                    == Some("thinking");
                if thinking_block && !self.reasoning.is_empty() {
                    self.push(LlmChunk::Thinking("\n\n".into()), out)?;
                }
            }
            "content_block_delta" => {
                let delta = v.get("delta");
                let kind = delta.and_then(|d| d.get("type")).and_then(Value::as_str);
                match kind {
                    Some("thinking_delta") => {
                        if let Some(t) = delta
                            .and_then(|d| d.get("thinking"))
                            .and_then(Value::as_str)
                            .filter(|t| !t.is_empty())
                        {
                            self.push(LlmChunk::Thinking(t.into()), out)?;
                        }
                    }
                    Some("text_delta") => {
                        if let Some(t) = delta
                            .and_then(|d| d.get("text"))
                            .and_then(Value::as_str)
                            .filter(|t| !t.is_empty())
                        {
                            self.push(LlmChunk::Text(t.into()), out)?;
                        }
                    }
                    _ => {}
                }
            }
            "message_delta" => {
                if let Some(r) = v
                    .get("delta")
                    .and_then(|d| d.get("stop_reason"))
                    .and_then(Value::as_str)
                {
                    self.stop_reason = Some(r.into());
                }
                if let Some(n) = v
                    .get("usage")
                    .and_then(|u| u.get("output_tokens"))
                    .and_then(Value::as_u64)
                {
                    self.output_tokens = Some(n);
                }
            }
            "message_stop" => self.stopped = true,
            "error" => {
                let msg = v
                    .get("error")
                    .and_then(|e| e.get("message"))
                    .and_then(Value::as_str)
                    .map_or_else(|| data.chars().take(300).collect(), String::from);
                return Err(ChatFailure::plain(format!("Claude stream error: {msg}")));
            }
            _ => {}
        }
        Ok(())
    }

    fn finish(self: Box<Self>, _out: &mut Vec<LlmChunk>) -> Result<ChatResult, ChatFailure> {
        require_terminated(self.stopped, "Claude")?;
        match self.stop_reason.as_deref() {
            Some("max_tokens") => {
                return Err(ChatFailure::truncated(
                    "Claude response was truncated at the token limit; output is incomplete",
                    self.usage(),
                ));
            }
            Some("refusal") => {
                return Err(ChatFailure::spent(
                    "Claude declined this request",
                    self.usage(),
                ))
            }
            _ => {}
        }
        if self.text.trim().is_empty() {
            return Err(ChatFailure::spent(
                "Claude response did not contain text",
                self.usage(),
            ));
        }
        let thinking = self.reasoning.trim();
        Ok(ChatResult {
            usage: self.usage(),
            text: self.text,
            thinking: (!thinking.is_empty()).then(|| thinking.to_string()),
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::llm::chat::FailureNature::{Plain, Spent, Truncated};

    fn run(events: &[&str]) -> (Vec<LlmChunk>, Result<ChatResult, ChatFailure>) {
        let mut d: Box<dyn StreamDecoder> = Box::new(AnthropicDecoder::new(1000));
        let mut out = Vec::new();
        for e in events {
            if let Err(f) = d.on_event(None, e, &mut out) {
                return (out, Err(f));
            }
        }
        let r = d.finish(&mut out);
        (out, r)
    }

    const START: &str = r#"{"type":"message_start","message":{"usage":{"input_tokens":10,"cache_creation_input_tokens":5,"cache_read_input_tokens":20}}}"#;
    const STOP: &str = r#"{"type":"message_stop"}"#;

    #[test]
    fn a_stream_with_two_thinking_blocks_and_text() {
        let (chunks, r) = run(&[
            START,
            r#"{"type":"content_block_start","content_block":{"type":"thinking"}}"#,
            r#"{"type":"content_block_delta","delta":{"type":"thinking_delta","thinking":"one"}}"#,
            r#"{"type":"content_block_start","content_block":{"type":"thinking"}}"#,
            r#"{"type":"content_block_delta","delta":{"type":"thinking_delta","thinking":"two"}}"#,
            r#"{"type":"content_block_start","content_block":{"type":"text"}}"#,
            r#"{"type":"content_block_delta","delta":{"type":"text_delta","text":"Hi "}}"#,
            r#"{"type":"content_block_delta","delta":{"type":"text_delta","text":"there"}}"#,
            r#"{"type":"ping"}"#,
            r#"{"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":7}}"#,
            STOP,
        ]);
        assert!(
            chunks.contains(&LlmChunk::Thinking("\n\n".into())),
            "blocks are separated"
        );
        let r = r.unwrap();
        assert_eq!(r.text, "Hi there");
        assert_eq!(r.thinking.as_deref(), Some("one\n\ntwo"));
        assert_eq!(
            r.usage,
            Usage {
                prompt_tokens: Some(35),
                completion_tokens: Some(7),
                cached_tokens: Some(20)
            }
        );
    }

    #[test]
    fn terminal_and_stop_reason_rules() {
        let text = r#"{"type":"content_block_delta","delta":{"type":"text_delta","text":"x"}}"#;
        let (_, cut) = run(&[START, text]);
        assert!(cut.unwrap_err().message.contains("output is incomplete"));
        let (_, max) = run(&[
            START,
            text,
            r#"{"type":"message_delta","delta":{"stop_reason":"max_tokens"}}"#,
            STOP,
        ]);
        assert!(max
            .unwrap_err()
            .message
            .contains("truncated at the token limit"));
        let (_, refused) = run(&[
            START,
            text,
            r#"{"type":"message_delta","delta":{"stop_reason":"refusal"}}"#,
            STOP,
        ]);
        assert_eq!(refused.unwrap_err().message, "Claude declined this request");
        let (_, empty) = run(&[START, STOP]);
        assert_eq!(
            empty.unwrap_err().message,
            "Claude response did not contain text"
        );
        let (_, err) = run(&[r#"{"type":"error","error":{"message":"Overloaded"}}"#]);
        assert_eq!(err.unwrap_err().message, "Claude stream error: Overloaded");
    }

    #[test]
    fn the_request_carries_anthropic_headers_and_a_clean_url() {
        let r = anthropic_request(
            "https://api.anthropic.com/v1/",
            "key",
            serde_json::json!({"stream":true}),
        );
        assert_eq!(r.url, "https://api.anthropic.com/v1/messages");
        assert!(r
            .headers
            .contains(&("anthropic-version".into(), "2023-06-01".into())));
        assert!(r.api_key.is_none());
    }

    #[test]
    fn a_failure_says_its_kind_and_what_was_billed() {
        let billed = Usage {
            prompt_tokens: Some(35),
            completion_tokens: Some(7),
            cached_tokens: Some(20),
        };
        for (reason, nature) in [
            ("max_tokens", Truncated),
            ("refusal", Spent),
            ("end_turn", Spent),
        ] {
            let delta = format!(
                r#"{{"type":"message_delta","delta":{{"stop_reason":"{reason}"}},"usage":{{"output_tokens":7}}}}"#
            );
            let f = run(&[START, &delta, STOP]).1.unwrap_err();
            assert_eq!((f.nature, f.usage), (nature, billed), "{reason}");
        }
        let f = run(&[START]).1.unwrap_err();
        assert_eq!((f.nature, f.usage), (Plain, Usage::default()));
    }
}
