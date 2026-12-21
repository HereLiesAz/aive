//! The summary model engine across the boundary: the epoch-8 Summary Synthesizer (the merged fp16 export), loaded once and held.
//!
//! Kotlin installs the export (download, SHA-256, extraction) and hands Rust the directory and the ONNX Runtime library it bundles;
//! Rust owns the rest: [`SummaryEngine::load`] makes the one ONNX Runtime environment, loads the model and tokenizer (so a model that
//! cannot load is an error at install or start, not at the first summary), and the object keeps them for its life. The pair-summary
//! pass takes it as the summary chain's model engine ([`crate::consolidate::consolidate_pair_summaries`]); with none, the chain is the
//! centroid, LexRank and Luhn engines as before. Dropping the object frees the model.

use std::path::Path;
use std::sync::Arc;

use aive_memory::consolidate::epoch8::Epoch8Summarizer;
use aive_memory::consolidate::summary_chain::{AbstractiveSummarizer, SummarizerChain};
use aive_memory::specialist::{use_runtime_library, QwenGenerator};

use crate::FfiError;

/// The loaded Summary Synthesizer: one model session, shared by every pass that holds the object.
#[derive(uniffi::Object)]
pub struct SummaryEngine {
    summarizer: Arc<dyn AbstractiveSummarizer>,
}

impl std::fmt::Debug for SummaryEngine {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str("SummaryEngine")
    }
}

/// The engine as a chain's model clerk (the chain owns a box; the session stays shared).
struct Shared(Arc<dyn AbstractiveSummarizer>);

impl AbstractiveSummarizer for Shared {
    fn summarize(
        &self,
        paragraphs: &[String],
        limit: usize,
        instruction: &str,
    ) -> Result<String, String> {
        self.0.summarize(paragraphs, limit, instruction)
    }
}

impl SummaryEngine {
    /// An engine over any summarizer (the tests' stand-ins).
    #[cfg(test)]
    pub(crate) fn over(summarizer: impl AbstractiveSummarizer + 'static) -> Arc<Self> {
        Arc::new(Self {
            summarizer: Arc::new(summarizer),
        })
    }

    /// `chain` with this engine as its first engine.
    pub fn into_chain(&self, chain: SummarizerChain) -> SummarizerChain {
        chain.with_model(Box::new(Shared(self.summarizer.clone())))
    }
}

#[uniffi::export]
impl SummaryEngine {
    /// Loads the export under `model_directory` (`model.onnx` with its external data, `tokenizer.json`, `config.json`) on the ONNX
    /// Runtime library at `ort_library`, the host's own copy. Fails when the library or the model cannot be loaded.
    #[uniffi::constructor]
    pub fn load(model_directory: String, ort_library: String) -> Result<Arc<Self>, FfiError> {
        let refuse = |reason: String| FfiError::Memory { reason };
        use_runtime_library(Path::new(&ort_library)).map_err(refuse)?;
        let generator = Arc::new(QwenGenerator::new(Path::new(&model_directory)));
        generator.load_now().map_err(|e| FfiError::Memory {
            reason: format!("{model_directory}: {e}"),
        })?;
        Ok(Arc::new(Self {
            summarizer: Arc::new(Epoch8Summarizer::new(generator)),
        }))
    }

    /// The Summary Synthesizer's summary of `paragraphs`, as the model wrote it and before the chain judges it (its character limit and
    /// abstractive retention); an error when the model's answer is not the schema it was trained on. For the screens that show what
    /// the model does; the pair-summary pass is the one that uses it.
    pub fn summarize(&self, paragraphs: Vec<String>) -> Result<String, FfiError> {
        self.summarizer
            .summarize(&paragraphs, usize::MAX, "")
            .map_err(|reason| FfiError::Memory { reason })
    }
}
