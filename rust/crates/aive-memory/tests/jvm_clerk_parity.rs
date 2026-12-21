//! The SummarySynthesizer clerk as the summarizer chain runs it (`ClerkAbstractiveSummarizer` over `StructuredMemoryMicroAgent`) against the
//! real Kotlin jar driven from Java (`scripts/gen-jvm-memory-clerk-fixture.java`): 1200 requests with canned model answers. Compared: the
//! rendered prompt (the one-off packet, its key), the chat template, the input-size check, and the reading of the answer.

use aive_memory::consolidate::clerks::Role;
use aive_memory::consolidate::microagent::{chat_prompt, ClerkSummarizer, TextGenerator};
use aive_memory::consolidate::summary_chain::AbstractiveSummarizer;

fn dec(h: &str) -> String {
    let hex = h.strip_prefix('h').expect("a hex string starts with h");
    let bytes: Vec<u8> = (0..hex.len() / 2)
        .map(|i| u8::from_str_radix(&hex[2 * i..2 * i + 2], 16).unwrap())
        .collect();
    String::from_utf8(bytes).unwrap()
}

fn hex(s: &str) -> String {
    format!(
        "h{}",
        s.bytes().map(|b| format!("{b:02x}")).collect::<String>()
    )
}

// A test-only generator that records the chat prompt it is handed.
struct Recording {
    answer: String,
    seen: std::sync::Mutex<Option<String>>,
}

impl TextGenerator for &Recording {
    fn generate(&self, chat: &str) -> Result<String, String> {
        *self.seen.lock().unwrap() = Some(chat.to_string());
        Ok(self.answer.clone())
    }
}

#[test]
fn the_clerk_matches_the_kotlin_jar() {
    let fixture = include_str!("data/jvm_memory_clerk_fixture.txt");
    let mut lines = fixture.lines();
    let mut cases = 0;
    let mut ok = 0;
    while let Some(input) = lines.next() {
        let expected = lines.next().expect("an output follows each input");
        let w: Vec<&str> = input
            .strip_prefix("I CLK ")
            .expect("an input")
            .split(' ')
            .collect();
        let limit: usize = w[0].parse().unwrap();
        let instruction = dec(w[1]);
        let paragraphs: Vec<String> = w[2].split(',').map(dec).collect();
        let recording = Recording {
            answer: dec(w[3]),
            seen: std::sync::Mutex::new(None),
        };
        let result = ClerkSummarizer::new(&recording).summarize(&paragraphs, limit, &instruction);
        let seen = recording.seen.lock().unwrap().clone();
        // The chat prompt is `chatPrompt(role, rendered)`: recover the rendered prompt by the template's own frame.
        let rendered = seen.as_ref().map(|chat| {
            let head = chat_prompt(Role::SummarySynthesizer, "");
            let head = head
                .strip_suffix("<|im_end|>\n<|im_start|>assistant\n")
                .unwrap();
            chat.strip_prefix(head)
                .and_then(|c| c.strip_suffix("<|im_end|>\n<|im_start|>assistant\n"))
                .expect("the chat template")
                .to_string()
        });
        let got = format!(
            "{} {} {} {}",
            if result.is_ok() { "ok" } else { "err" },
            result.as_ref().map_or("-".to_string(), |t| hex(t)),
            rendered.as_deref().map_or("-".to_string(), hex),
            seen.as_deref().map_or("-".to_string(), hex),
        );
        assert_eq!(
            got,
            expected.strip_prefix("O ").unwrap(),
            "case {cases}: {input}"
        );
        ok += usize::from(result.is_ok());
        cases += 1;
    }
    assert_eq!(cases, 1200);
    assert!(ok > 300, "{ok} accepted answers in the fixture");
}
