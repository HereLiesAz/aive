//! The epoch-8 specialists' own prompt and answer format (`memory_and_orchestration_layers.ipynb`, the cell that writes
//! `dual_gpu_engine.py`): the owner's released `memory-layer-epoch8` models were not trained on `MemoryMicroAgentPrompts` but on
//! templated rows, so they are spoken to in that format and read in that schema.
//!
//! Training row, per role: system turn `"You are the Summary Synthesizer."`; user turn `json.dumps({"units": [...], "source_id":
//! "s_0000"})` (Python's default separators, `ensure_ascii`); assistant turn `json.dumps({"mutations": [{"op":
//! "synthesize_summary", "target_ref": "s_0000", "payload": {"summary": "..."}, "provenance_sources": ["s_0000"],
//! "derivation_fidelity": 1.0}]}, indent=2)`, wrapped in the Qwen chat template. Only the Summary Synthesizer is here: it is the only
//! epoch-8 role the summary chain asks, and the only one verified against the real weights.

use serde_json::Value;

use super::kt::{is_not_blank, trim};
use super::microagent::TextGenerator;
use super::summary_chain::AbstractiveSummarizer;

/// The training system turn of specialist 06.
pub const SUMMARY_SYSTEM: &str = "You are the Summary Synthesizer.";
/// The training rows' `source_id` for a chain request (one request, one source).
const SOURCE_ID: &str = "s_0000";
/// The op the Summary Synthesizer was trained to emit.
pub const SUMMARY_OP: &str = "synthesize_summary";

/// Python's `json.dumps` of a string (`ensure_ascii=True`): non-ASCII as `\uXXXX` (surrogate pairs above the BMP).
fn py_string(s: &str, out: &mut String) {
    out.push('"');
    for c in s.chars() {
        match c {
            '"' => out.push_str("\\\""),
            '\\' => out.push_str("\\\\"),
            '\n' => out.push_str("\\n"),
            '\r' => out.push_str("\\r"),
            '\t' => out.push_str("\\t"),
            '\u{8}' => out.push_str("\\b"),
            '\u{c}' => out.push_str("\\f"),
            c if (c as u32) < 0x20 || (c as u32) > 0x7f => {
                let mut units = [0u16; 2];
                for u in c.encode_utf16(&mut units) {
                    out.push_str(&format!("\\u{u:04x}"));
                }
            }
            c => out.push(c),
        }
    }
    out.push('"');
}

/// The user turn: `json.dumps({"units": paragraphs, "source_id": "s_0000"})`.
pub fn summary_user_turn(paragraphs: &[String]) -> String {
    let mut out = String::from("{\"units\": [");
    for (i, p) in paragraphs.iter().enumerate() {
        if i > 0 {
            out.push_str(", ");
        }
        py_string(p, &mut out);
    }
    out.push_str("], \"source_id\": \"");
    out.push_str(SOURCE_ID);
    out.push_str("\"}");
    out
}

/// The Qwen chat template as `apply_chat_template` wrote the training rows, with the generation prompt.
pub fn summary_chat_prompt(paragraphs: &[String]) -> String {
    format!(
        "<|im_start|>system\n{SUMMARY_SYSTEM}<|im_end|>\n<|im_start|>user\n{}<|im_end|>\n<|im_start|>assistant\n",
        summary_user_turn(paragraphs)
    )
}

/// The summary a Summary Synthesizer answer carries: the first `synthesize_summary` mutation's `payload.summary`, trimmed. The answer
/// is cut to its first `{` and last `}` (fences and chatter dropped); any other op, a missing or blank summary, or text that is not
/// the `mutations` schema is a refusal.
pub fn decode_summary(text: &str) -> Result<String, String> {
    let (start, end) = match (text.find('{'), text.rfind('}')) {
        (Some(s), Some(e)) if e > s => (s, e),
        _ => return Err("the epoch-8 clerk did not return JSON".to_string()),
    };
    let answer: Value =
        serde_json::from_str(&text[start..=end]).map_err(|e| format!("invalid JSON: {e}"))?;
    let mutations = answer
        .get("mutations")
        .and_then(Value::as_array)
        .ok_or("the epoch-8 clerk's answer has no mutations")?;
    mutations
        .iter()
        .filter(|m| m.get("op").and_then(Value::as_str) == Some(SUMMARY_OP))
        .find_map(|m| {
            let summary = m.pointer("/payload/summary")?.as_str()?;
            is_not_blank(summary).then(|| trim(summary))
        })
        .ok_or_else(|| "the epoch-8 clerk proposed no summary".to_string())
}

/// The epoch-8 Summary Synthesizer, run on `generator`, as the summary chain's model engine. The chain's own `validate` still judges
/// the text (length, abstractive retention), as for any model engine.
pub struct Epoch8Summarizer<G: TextGenerator> {
    generator: G,
}

impl<G: TextGenerator> Epoch8Summarizer<G> {
    pub fn new(generator: G) -> Self {
        Self { generator }
    }
}

impl<G: TextGenerator> std::fmt::Debug for Epoch8Summarizer<G> {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str("Epoch8Summarizer")
    }
}

impl<G: TextGenerator> AbstractiveSummarizer for Epoch8Summarizer<G> {
    /// The character limit and instruction are not part of the training rows, so the model is not told them; the chain enforces the
    /// limit when it validates the answer.
    fn summarize(
        &self,
        paragraphs: &[String],
        _limit: usize,
        _instruction: &str,
    ) -> Result<String, String> {
        decode_summary(&self.generator.generate(&summary_chat_prompt(paragraphs))?)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_user_turn_is_what_python_json_dumps_writes() {
        let units = vec!["a \"q\"\n".to_string(), "café 😀 \u{1}".to_string()];
        assert_eq!(
            summary_user_turn(&units),
            r#"{"units": ["a \"q\"\n", "caf\u00e9 \ud83d\ude00 \u0001"], "source_id": "s_0000"}"#
        );
        assert_eq!(
            summary_user_turn(&[]),
            r#"{"units": [], "source_id": "s_0000"}"#
        );
    }

    #[test]
    fn the_prompt_is_the_training_chat_template() {
        assert_eq!(
            summary_chat_prompt(&["x".to_string()]),
            "<|im_start|>system\nYou are the Summary Synthesizer.<|im_end|>\n<|im_start|>user\n{\"units\": [\"x\"], \"source_id\": \"s_0000\"}<|im_end|>\n<|im_start|>assistant\n"
        );
    }

    #[test]
    fn the_decoder_reads_the_mutations_schema() {
        let answer = "{\n  \"mutations\": [\n    {\n      \"op\": \"synthesize_summary\",\n      \"target_ref\": \"s_0000\",\n      \"payload\": {\n        \"summary\": \" Setup x. \"\n      },\n      \"provenance_sources\": [\"s_0000\"],\n      \"derivation_fidelity\": 1.0\n    }\n  ]\n}";
        assert_eq!(decode_summary(answer).unwrap(), "Setup x.");
        assert_eq!(
            decode_summary(&format!("```json\n{answer}\n```")).unwrap(),
            "Setup x."
        );
    }

    #[test]
    fn the_decoder_refuses_everything_else() {
        for bad in [
            "no json",
            "{\"sections\":[]}",
            "{\"mutations\":[]}",
            "{\"mutations\":[{\"op\":\"create_unit\",\"payload\":{\"summary\":\"x\"}}]}",
            "{\"mutations\":[{\"op\":\"synthesize_summary\",\"payload\":{\"summary\":\"  \"}}]}",
            "{\"mutations\":[{\"op\":\"synthesize_summary\",\"payload\":{\"summary\":3}}]}",
            "{\"mutations\":[",
        ] {
            assert!(decode_summary(bad).is_err(), "{bad}");
        }
    }

    /// Answers the real epoch-8 06 fp16 weights gave (`tests/epoch8_run.rs`, `AIVE_EPOCH8_RECORD`), for the prompts this module builds.
    #[test]
    fn the_decoder_reads_what_the_real_weights_answered() {
        let rows = include_str!("../../tests/fixtures/epoch8_summary_answers.jsonl");
        let mut n = 0;
        for line in rows.lines() {
            let row: Value = serde_json::from_str(line).unwrap();
            let raw = row["raw"].as_str().unwrap();
            let summary = decode_summary(raw).unwrap_or_else(|e| panic!("{raw}: {e}"));
            assert!(summary.starts_with("Setup "), "{summary}");
            n += 1;
        }
        assert_eq!(n, 6);
        let first: Value = serde_json::from_str(rows.lines().next().unwrap()).unwrap();
        assert_eq!(
            decode_summary(first["raw"].as_str().unwrap()).unwrap(),
            "Setup postgresql, hit connection timeout on port 5432."
        );
        // The non-ASCII input came back `\u`-escaped, as Python wrote its training answers; the decoder unescapes.
        assert!(rows.contains("caf\\\\u00e9"));
        assert!(decode_summary(
            rows.lines()
                .last()
                .map(|l| serde_json::from_str::<Value>(l).unwrap()["raw"]
                    .as_str()
                    .unwrap()
                    .to_string())
                .unwrap()
                .as_str()
        )
        .unwrap()
        .contains("café"));
    }

    struct Canned(&'static str);
    impl TextGenerator for Canned {
        fn generate(&self, prompt: &str) -> Result<String, String> {
            assert!(prompt.contains("\"units\": [\"p\"]"));
            Ok(self.0.to_string())
        }
    }

    #[test]
    fn the_engine_summarizes_through_the_generator() {
        let ok = Epoch8Summarizer::new(Canned(
            "{\"mutations\":[{\"op\":\"synthesize_summary\",\"payload\":{\"summary\":\"S.\"}}]}",
        ));
        assert_eq!(ok.summarize(&["p".to_string()], 100, "i").unwrap(), "S.");
        assert!(Epoch8Summarizer::new(Canned("{}"))
            .summarize(&["p".to_string()], 100, "i")
            .is_err());
    }
}
