//! OpenAI Responses streaming (`LlmRestApis.kt:249-310`). Also what xAI's
//! Responses API speaks. The JSON `type` decides, as in Kotlin.

use super::chat::{ChatFailure, ChatResult, LlmChunk, Usage};
use super::client::ChatRequest;
use super::decode::{parse_event, require_terminated, OutputCap, StreamDecoder};
use serde_json::Value;

/// A request for `{base_url}/responses` with a bearer key. The caller supplies
/// the body (model, input, `"stream": true`, optional `reasoning`).
pub fn responses_request(base_url: &str, api_key: &str, body: Value) -> ChatRequest {
    ChatRequest {
        url: format!("{}/responses", base_url.trim_end_matches('/')),
        api_key: Some(api_key.into()),
        headers: vec![],
        body: body.to_string().into_bytes(),
    }
}

/// Folds a Responses event stream.
#[derive(Debug)]
pub struct ResponsesDecoder {
    cap: OutputCap,
    text: String,
    thinking: String,
    usage: Usage,
    completed: bool,
}

fn usage_of(response: Option<&Value>) -> Usage {
    let u = response.and_then(|r| r.get("usage"));
    let n = |v: Option<&Value>, k: &str| v.and_then(|v| v.get(k)).and_then(Value::as_u64);
    Usage {
        prompt_tokens: n(u, "input_tokens"),
        completion_tokens: n(u, "output_tokens"),
        cached_tokens: u
            .and_then(|u| u.get("input_tokens_details"))
            .and_then(|d| d.get("cached_tokens"))
            .and_then(Value::as_u64),
    }
}

fn detail(response: Option<&Value>) -> String {
    response
        .and_then(|r| {
            r.get("error")
                .and_then(|e| e.get("message"))
                .and_then(Value::as_str)
                .or_else(|| {
                    r.get("incomplete_details")
                        .and_then(|d| d.get("reason"))
                        .and_then(Value::as_str)
                })
        })
        .unwrap_or("no detail")
        .to_string()
}

impl ResponsesDecoder {
    /// A decoder that fails past `max_output_chars`.
    pub fn new(max_output_chars: usize) -> Self {
        Self {
            cap: OutputCap::new("OpenAI", max_output_chars),
            text: String::new(),
            thinking: String::new(),
            usage: Usage::default(),
            completed: false,
        }
    }

    fn push(&mut self, chunk: LlmChunk, out: &mut Vec<LlmChunk>) -> Result<(), ChatFailure> {
        self.cap.check(&chunk)?;
        match &chunk {
            LlmChunk::Thinking(s) => self.thinking.push_str(s),
            LlmChunk::Text(s) => self.text.push_str(s),
        }
        out.push(chunk);
        Ok(())
    }
}

impl StreamDecoder for ResponsesDecoder {
    fn on_event(
        &mut self,
        _event: Option<&str>,
        data: &str,
        out: &mut Vec<LlmChunk>,
    ) -> Result<(), ChatFailure> {
        let v: Value = parse_event(data, "OpenAI")?;
        let delta = v
            .get("delta")
            .and_then(Value::as_str)
            .filter(|d| !d.is_empty());
        match v.get("type").and_then(Value::as_str).unwrap_or("") {
            "response.reasoning_summary_text.delta" => {
                if let Some(d) = delta {
                    self.push(LlmChunk::Thinking(d.into()), out)?;
                }
            }
            "response.reasoning_summary_part.done" => {
                if !self.thinking.is_empty() {
                    self.push(LlmChunk::Thinking("\n\n".into()), out)?;
                }
            }
            "response.output_text.delta" => {
                if let Some(d) = delta {
                    self.push(LlmChunk::Text(d.into()), out)?;
                }
            }
            "response.completed" => {
                self.usage = usage_of(v.get("response"));
                self.completed = true;
            }
            "response.incomplete" => {
                let response = v.get("response");
                let reason = response
                    .and_then(|r| r.get("incomplete_details"))
                    .and_then(|d| d.get("reason"))
                    .and_then(Value::as_str);
                let usage = usage_of(response);
                return Err(if reason == Some("max_output_tokens") {
                    ChatFailure::truncated("OpenAI response was truncated at the output-token limit (max_output_tokens); output is incomplete", usage)
                } else {
                    ChatFailure::spent(
                        format!("OpenAI response incomplete: {}", detail(response)),
                        usage,
                    )
                });
            }
            "response.failed" => {
                return Err(ChatFailure::plain(format!(
                    "OpenAI response failed: {}",
                    detail(v.get("response"))
                )))
            }
            "error" => {
                let msg = v
                    .get("message")
                    .and_then(Value::as_str)
                    .map_or_else(|| data.chars().take(300).collect(), String::from);
                return Err(ChatFailure::plain(format!("OpenAI stream error: {msg}")));
            }
            _ => {}
        }
        Ok(())
    }

    fn finish(self: Box<Self>, _out: &mut Vec<LlmChunk>) -> Result<ChatResult, ChatFailure> {
        require_terminated(self.completed, "OpenAI")?;
        if self.text.trim().is_empty() {
            return Err(ChatFailure::spent(
                "OpenAI response did not contain output text",
                self.usage,
            ));
        }
        let thinking = self.thinking.trim();
        Ok(ChatResult {
            usage: self.usage,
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
        let mut d: Box<dyn StreamDecoder> = Box::new(ResponsesDecoder::new(1000));
        let mut out = Vec::new();
        for e in events {
            if let Err(f) = d.on_event(None, e, &mut out) {
                return (out, Err(f));
            }
        }
        let r = d.finish(&mut out);
        (out, r)
    }

    const DONE: &str = r#"{"type":"response.completed","response":{"usage":{"input_tokens":9,"output_tokens":3,"input_tokens_details":{"cached_tokens":4}}}}"#;

    #[test]
    fn a_normal_response_with_reasoning_summary_parts() {
        let (chunks, r) = run(&[
            r#"{"type":"response.reasoning_summary_text.delta","delta":"plan"}"#,
            r#"{"type":"response.reasoning_summary_part.done"}"#,
            r#"{"type":"response.reasoning_summary_text.delta","delta":"more"}"#,
            r#"{"type":"response.output_text.delta","delta":"Hel"}"#,
            r#"{"type":"response.output_text.delta","delta":"lo"}"#,
            r#"{"type":"response.created"}"#,
            DONE,
        ]);
        assert!(chunks.contains(&LlmChunk::Thinking("\n\n".into())));
        let r = r.unwrap();
        assert_eq!(r.text, "Hello");
        assert_eq!(r.thinking.as_deref(), Some("plan\n\nmore"));
        assert_eq!(
            r.usage,
            Usage {
                prompt_tokens: Some(9),
                completion_tokens: Some(3),
                cached_tokens: Some(4)
            }
        );
    }

    #[test]
    fn a_part_done_with_no_prior_thinking_adds_nothing() {
        let (chunks, _) = run(&[r#"{"type":"response.reasoning_summary_part.done"}"#]);
        assert!(chunks.is_empty());
    }

    #[test]
    fn incomplete_failed_error_and_terminal_rules() {
        let (_, trunc) = run(&[
            r#"{"type":"response.incomplete","response":{"incomplete_details":{"reason":"max_output_tokens"}}}"#,
        ]);
        assert!(trunc
            .unwrap_err()
            .message
            .contains("truncated at the output-token limit"));
        let (_, other) = run(&[
            r#"{"type":"response.incomplete","response":{"incomplete_details":{"reason":"content_filter"}}}"#,
        ]);
        assert_eq!(
            other.unwrap_err().message,
            "OpenAI response incomplete: content_filter"
        );
        let (_, failed) =
            run(&[r#"{"type":"response.failed","response":{"error":{"message":"server_error"}}}"#]);
        assert_eq!(
            failed.unwrap_err().message,
            "OpenAI response failed: server_error"
        );
        let (_, nodetail) = run(&[r#"{"type":"response.failed","response":{}}"#]);
        assert_eq!(
            nodetail.unwrap_err().message,
            "OpenAI response failed: no detail"
        );
        let (_, err) = run(&[r#"{"type":"error","message":"rate"}"#]);
        assert_eq!(err.unwrap_err().message, "OpenAI stream error: rate");
        let (_, cut) = run(&[r#"{"type":"response.output_text.delta","delta":"x"}"#]);
        assert!(cut.unwrap_err().message.contains("output is incomplete"));
        let (_, empty) = run(&[DONE]);
        assert_eq!(
            empty.unwrap_err().message,
            "OpenAI response did not contain output text"
        );
    }

    #[test]
    fn the_request_is_bearer_authenticated() {
        let r = responses_request("https://api.openai.com/v1", "k", serde_json::json!({}));
        assert_eq!(r.url, "https://api.openai.com/v1/responses");
        assert_eq!(r.api_key.as_deref(), Some("k"));
    }

    #[test]
    fn a_failure_says_its_kind_and_what_was_billed() {
        let billed = Usage {
            prompt_tokens: Some(9),
            completion_tokens: Some(3),
            cached_tokens: None,
        };
        for (reason, nature) in [("max_output_tokens", Truncated), ("content_filter", Spent)] {
            let event = format!(
                r#"{{"type":"response.incomplete","response":{{"usage":{{"input_tokens":9,"output_tokens":3}},"incomplete_details":{{"reason":"{reason}"}}}}}}"#
            );
            let f = run(&[&event]).1.unwrap_err();
            assert_eq!((f.nature, f.usage), (nature, billed), "{reason}");
        }
        assert_eq!(run(&[DONE]).1.unwrap_err().nature, Spent);
        let f = run(&[r#"{"type":"response.failed","response":{}}"#])
            .1
            .unwrap_err();
        assert_eq!((f.nature, f.usage), (Plain, Usage::default()));
    }
}
