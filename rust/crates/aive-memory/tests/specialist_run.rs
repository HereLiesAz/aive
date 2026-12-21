//! The generative engine against real weights (feature `specialists`): the SummarySynthesizer clerk of the epoch-8 release, run through
//! the summarizer chain as its model engine. Skips (passes, saying so) when `AIVE_SPECIALIST_DIR` (the extracted export: `model.onnx`,
//! `tokenizer.json`, `config.json`) or `ORT_DYLIB_PATH` (an ONNX Runtime 1.31 or newer) is not set, as `minilm_install` does.

#![cfg(feature = "specialists")]

use std::path::PathBuf;

use aive_memory::consolidate::microagent::{ClerkSummarizer, TextGenerator};
use aive_memory::consolidate::summary_chain::{
    AbstractiveSummarizer, SummarizerChain, SummaryRequest, DEFAULT_SUMMARY_INSTRUCTION,
};
use aive_memory::specialist::QwenGenerator;

fn export() -> Option<PathBuf> {
    let dir = PathBuf::from(std::env::var_os("AIVE_SPECIALIST_DIR")?);
    std::env::var_os("ORT_DYLIB_PATH")?;
    dir.join("model.onnx").is_file().then_some(dir)
}

fn paragraphs() -> Vec<String> {
    vec![
        "The build failed on CI because the Gradle cache was stale. We cleared the cache and reran the job.".to_string(),
        "After clearing the cache the build passed in 4 minutes. The owner decided to keep the nightly cache purge.".to_string(),
    ]
}

#[test]
fn the_summary_synthesizer_answers_through_the_chain() {
    let Some(dir) = export() else {
        eprintln!("skipped: AIVE_SPECIALIST_DIR or ORT_DYLIB_PATH is not set");
        return;
    };
    let mut generator = QwenGenerator::new(&dir);
    if let Some(lora) = std::env::var_os("AIVE_SPECIALIST_LORA") {
        // A shared base: the adapter's tensors are graph inputs.
        generator = generator.with_lora(
            aive_memory::specialist::LoraInputs::load(std::path::Path::new(&lora))
                .expect("a readable adapter"),
        );
    }
    // The raw answer first, so a failure shows what the model said.
    let packet_prompt = aive_memory::consolidate::microagent::render_prompt(
        &aive_memory::consolidate::microagent::summary_chain_packet(
            &paragraphs(),
            200,
            DEFAULT_SUMMARY_INSTRUCTION,
        ),
        aive_memory::consolidate::clerks::Role::SummarySynthesizer,
    );
    let chat = aive_memory::consolidate::microagent::chat_prompt(
        aive_memory::consolidate::clerks::Role::SummarySynthesizer,
        &packet_prompt,
    );
    if let Some(path) = std::env::var_os("AIVE_SPECIALIST_DUMP") {
        // The raw prompt and the Rust answer, for a reference run on another runtime.
        let raw = generator.generate(&chat).expect("the model answers");
        std::fs::write(&path, &chat).expect("write the prompt");
        std::fs::write(PathBuf::from(&path).with_extension("answer"), raw)
            .expect("write the answer");
    }
    let started = std::time::Instant::now();
    let raw = generator.generate(&chat).expect("the model answers");
    eprintln!("raw answer in {:?}: {raw:?}", started.elapsed());
    assert!(!raw.trim().is_empty());

    let clerk = ClerkSummarizer::new(generator);
    let outcome = clerk.summarize(&paragraphs(), 200, DEFAULT_SUMMARY_INSTRUCTION);
    eprintln!("clerk outcome: {outcome:?}");
    let chain = SummarizerChain::new().with_model(Box::new(clerk));
    let request = SummaryRequest::new(paragraphs(), 200, vec![0.5, 0.5], "\n\n");
    let summary = chain.summarize(&request);
    eprintln!("chain: engine {} text {:?}", summary.engine, summary.text);
}
