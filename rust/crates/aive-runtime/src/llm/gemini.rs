//! Gemini `streamGenerateContent?alt=sse` (`LlmRestApis.kt:662-720`). There is
//! no named terminal event: the last chunk carries a finish reason, and a
//! stream without one was cut off.

use super::chat::{ChatFailure, ChatResult, LlmChunk, Usage};
use super::client::ChatRequest;
use super::decode::{parse_event, require_terminated, OutputCap, StreamDecoder};
use serde_json::Value;

/// A request for `{base_url}/models/{model}:streamGenerateContent?alt=sse`
/// with the `x-goog-api-key` header. The model id becomes a URL path segment,
/// so it may only contain letters, digits, `.`, `_` and `-`, and may not be
/// `.` or `..` (Kotlin refuses the same ids).
pub fn gemini_request(
    base_url: &str,
    model: &str,
    api_key: &str,
    body: Value,
) -> Result<ChatRequest, String> {
    let ok = !model.is_empty()
        && model != "."
        && model != ".."
        && model
            .chars()
            .all(|c| c.is_ascii_alphanumeric() || matches!(c, '.' | '_' | '-'));
    if !ok {
        return Err("Gemini model id contains characters that are not allowed".into());
    }
    Ok(ChatRequest {
        url: format!(
            "{}/models/{model}:streamGenerateContent?alt=sse",
            base_url.trim_end_matches('/')
        ),
        api_key: None,
        headers: vec![("x-goog-api-key".into(), api_key.into())],
        body: body.to_string().into_bytes(),
    })
}

/// Folds a Gemini stream.
#[derive(Debug)]
pub struct GeminiDecoder {
    cap: OutputCap,
    text: String,
    reasoning: String,
    usage: Usage,
    finish_reason: Option<String>,
}

impl GeminiDecoder {
    /// A decoder that fails past `max_output_chars`.
    pub fn new(max_output_chars: usize) -> Self {
        Self {
            cap: OutputCap::new("Gemini", max_output_chars),
            text: String::new(),
            reasoning: String::new(),
            usage: Usage::default(),
            finish_reason: None,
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
}

impl StreamDecoder for GeminiDecoder {
    fn on_event(
        &mut self,
        _event: Option<&str>,
        data: &str,
        out: &mut Vec<LlmChunk>,
    ) -> Result<(), ChatFailure> {
        let v: Value = parse_event(data, "Gemini")?;
        if let Some(err) = v.get("error").filter(|e| !e.is_null()) {
            let msg = err
                .get("message")
                .and_then(Value::as_str)
                .map_or_else(|| data.chars().take(300).collect(), String::from);
            return Err(ChatFailure::plain(format!("Gemini stream error: {msg}")));
        }
        if let Some(u) = v.get("usageMetadata").filter(|u| u.is_object()) {
            let n = |k: &str| u.get(k).and_then(Value::as_u64);
            self.usage = Usage {
                prompt_tokens: n("promptTokenCount"),
                // Thinking is billed as output and counted apart from the answer.
                completion_tokens: match (n("candidatesTokenCount"), n("thoughtsTokenCount")) {
                    (None, None) => None,
                    (answer, thoughts) => Some(answer.unwrap_or(0) + thoughts.unwrap_or(0)),
                },
                cached_tokens: n("cachedContentTokenCount"),
            };
        }
        let candidates = v
            .get("candidates")
            .and_then(Value::as_array)
            .map_or(&[][..], Vec::as_slice);
        if let Some(r) = candidates
            .first()
            .and_then(|c| c.get("finishReason"))
            .and_then(Value::as_str)
        {
            self.finish_reason = Some(r.into());
        }
        for part in candidates.iter().flat_map(|c| {
            c.get("content")
                .and_then(|c| c.get("parts"))
                .and_then(Value::as_array)
                .into_iter()
                .flatten()
        }) {
            let Some(piece) = part
                .get("text")
                .and_then(Value::as_str)
                .filter(|t| !t.is_empty())
            else {
                continue;
            };
            let chunk = if part.get("thought").and_then(Value::as_bool) == Some(true) {
                LlmChunk::Thinking(piece.into())
            } else {
                LlmChunk::Text(piece.into())
            };
            self.push(chunk, out)?;
        }
        Ok(())
    }

    fn finish(self: Box<Self>, _out: &mut Vec<LlmChunk>) -> Result<ChatResult, ChatFailure> {
        require_terminated(self.finish_reason.is_some(), "Gemini")?;
        match self.finish_reason.as_deref() {
            Some("STOP" | "FINISH_REASON_UNSPECIFIED") | None => {}
            Some("MAX_TOKENS") => {
                return Err(ChatFailure::truncated(
                    "Gemini response was truncated at the token limit; output is incomplete",
                    self.usage,
                ))
            }
            Some(other) => {
                return Err(ChatFailure::spent(
                    format!("Gemini response stopped early ({other}); output is incomplete"),
                    self.usage,
                ))
            }
        }
        if self.text.trim().is_empty() {
            return Err(ChatFailure::spent(
                "Gemini response did not contain text",
                self.usage,
            ));
        }
        let thinking = self.reasoning.trim();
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
        let mut d: Box<dyn StreamDecoder> = Box::new(GeminiDecoder::new(1000));
        let mut out = Vec::new();
        for e in events {
            if let Err(f) = d.on_event(None, e, &mut out) {
                return (out, Err(f));
            }
        }
        let r = d.finish(&mut out);
        (out, r)
    }

    #[test]
    fn thoughts_text_usage_and_a_final_finish_reason() {
        let (chunks, r) = run(&[
            r#"{"candidates":[{"content":{"parts":[{"text":"hm","thought":true}]}}]}"#,
            r#"{"candidates":[{"content":{"parts":[{"text":"Hel"},{"text":""}]}}]}"#,
            r#"{"candidates":[{"content":{"parts":[{"text":"lo"}]},"finishReason":"STOP"}],"usageMetadata":{"promptTokenCount":8,"candidatesTokenCount":2,"thoughtsTokenCount":5,"cachedContentTokenCount":3}}"#,
        ]);
        assert_eq!(chunks[0], LlmChunk::Thinking("hm".into()));
        let r = r.unwrap();
        assert_eq!(
            (r.text.as_str(), r.thinking.as_deref()),
            ("Hello", Some("hm"))
        );
        assert_eq!(
            r.usage,
            Usage {
                prompt_tokens: Some(8),
                completion_tokens: Some(7),
                cached_tokens: Some(3)
            }
        );
    }

    #[test]
    fn finish_reason_rules() {
        let body = |reason: &str| {
            format!(
                r#"{{"candidates":[{{"content":{{"parts":[{{"text":"x"}}]}},"finishReason":"{reason}"}}]}}"#
            )
        };
        assert!(run(&[&body("STOP")]).1.is_ok());
        assert!(run(&[&body("FINISH_REASON_UNSPECIFIED")]).1.is_ok());
        assert!(run(&[&body("MAX_TOKENS")])
            .1
            .unwrap_err()
            .message
            .contains("truncated at the token limit"));
        assert_eq!(
            run(&[&body("SAFETY")]).1.unwrap_err().message,
            "Gemini response stopped early (SAFETY); output is incomplete"
        );
        let cut = run(&[r#"{"candidates":[{"content":{"parts":[{"text":"x"}]}}]}"#]).1;
        assert!(cut.unwrap_err().message.contains("output is incomplete"));
        let empty = run(&[r#"{"candidates":[{"finishReason":"STOP"}]}"#]).1;
        assert_eq!(
            empty.unwrap_err().message,
            "Gemini response did not contain text"
        );
        let err = run(&[r#"{"error":{"message":"quota"}}"#]).1;
        assert_eq!(err.unwrap_err().message, "Gemini stream error: quota");
    }

    #[test]
    fn the_request_url_and_the_model_id_check() {
        let r = gemini_request(
            "https://generativelanguage.googleapis.com/v1beta",
            "gemini-3.8-flash",
            "k",
            serde_json::json!({}),
        )
        .unwrap();
        assert_eq!(r.url, "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.8-flash:streamGenerateContent?alt=sse");
        assert_eq!(
            r.headers,
            vec![("x-goog-api-key".to_string(), "k".to_string())]
        );
        for bad in ["", ".", "..", "a/b", "a?b", "a#b", "a b", "../x"] {
            assert!(
                gemini_request("u", bad, "k", serde_json::json!({})).is_err(),
                "{bad:?}"
            );
        }
    }

    #[test]
    fn a_failure_says_its_kind_and_what_was_billed() {
        let billed = Usage {
            prompt_tokens: Some(8),
            completion_tokens: Some(2),
            cached_tokens: None,
        };
        for (reason, nature) in [
            ("MAX_TOKENS", Truncated),
            ("SAFETY", Spent),
            ("STOP", Spent),
        ] {
            let event = format!(
                r#"{{"candidates":[{{"finishReason":"{reason}"}}],"usageMetadata":{{"promptTokenCount":8,"candidatesTokenCount":2}}}}"#
            );
            let f = run(&[&event]).1.unwrap_err();
            assert_eq!((f.nature, f.usage), (nature, billed), "{reason}");
        }
        assert_eq!(run(&[r#"{"candidates":[]}"#]).1.unwrap_err().nature, Plain);
    }
}
