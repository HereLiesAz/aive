//! The epoch-8 Summary Synthesizer (merged fp16 export) answering the prompt it was trained on, through `QwenGenerator`. Skips when
//! `AIVE_SPECIALIST_DIR` / `ORT_DYLIB_PATH` are unset. `AIVE_EPOCH8_RECORD=<file>` writes each input and raw answer as JSON lines.

#![cfg(feature = "specialists")]

use std::path::PathBuf;

use aive_memory::consolidate::epoch8::{decode_summary, summary_chat_prompt, Epoch8Summarizer};
use aive_memory::consolidate::microagent::TextGenerator;
use aive_memory::consolidate::summary_chain::{SummarizerChain, SummaryRequest};
use aive_memory::specialist::QwenGenerator;

fn export() -> Option<PathBuf> {
    let dir = PathBuf::from(std::env::var_os("AIVE_SPECIALIST_DIR")?);
    std::env::var_os("ORT_DYLIB_PATH")?;
    dir.join("model.onnx").is_file().then_some(dir)
}

fn s(v: &[&str]) -> Vec<String> {
    v.iter().map(|x| x.to_string()).collect()
}

#[test]
fn the_epoch8_summary_synthesizer_answers_in_its_schema() {
    let Some(dir) = export() else {
        eprintln!("skipped: AIVE_SPECIALIST_DIR or ORT_DYLIB_PATH is not set");
        return;
    };
    let inputs = vec![
        s(&["Requested postgresql.", "Caught connection timeout on port 5432."]),
        s(&["The build failed on CI because the Gradle cache was stale. We cleared the cache and reran the job.", "After clearing the cache the build passed in 4 minutes. The owner decided to keep the nightly cache purge."]),
        s(&["Maya owns the release checklist.", "The checklist is reviewed every Friday before the build is tagged."]),
        s(&["Requested redis.", "Caught cache key miss rate spikes to 80%."]),
        s(&["The camera preview stalls when the app returns from the background.", "Releasing the ImageReader in onPause fixed the stall on the Pixel 8."]),
        s(&["The café menu moved to the new vendor 😀."]),
    ];
    let generator = QwenGenerator::new(&dir);
    let mut record = String::new();
    let mut decoded = 0;
    for units in &inputs {
        let raw = generator
            .generate(&summary_chat_prompt(units))
            .expect("the model answers");
        let summary = decode_summary(&raw);
        eprintln!("units {units:?}\nraw {raw:?}\nsummary {summary:?}\n");
        decoded += summary.is_ok() as usize;
        record.push_str(&serde_json::json!({"units": units, "raw": raw}).to_string());
        record.push('\n');
    }
    if let Some(path) = std::env::var_os("AIVE_EPOCH8_RECORD") {
        std::fs::write(path, record).expect("write the record");
    }
    // Through the summary chain as its model engine, which still judges the text.
    let chain = SummarizerChain::new().with_model(Box::new(Epoch8Summarizer::new(generator)));
    for units in &inputs {
        let request = SummaryRequest::new(units.clone(), 90, vec![0.5; units.len()], "\n\n");
        let result = chain.summarize(&request);
        eprintln!("chain: engine {} text {:?}", result.engine, result.text);
    }
    assert!(
        decoded >= inputs.len() - 1,
        "{decoded} of {} answers decode",
        inputs.len()
    );
}
