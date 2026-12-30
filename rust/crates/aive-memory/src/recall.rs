//! Recall: words, tags, links and meaning, read from the banks' files while a question is asked; between questions no bank is in RAM.
//!
//! * [`assoc`]: association strength, hop attenuation and fan damping.
//! * [`bm25`]: BM25F, and the statistics a lineage's banks share.
//! * [`index`]: a question's view of several banks as one (BM25 totals, tags, links, valid time).
//! * `kept`: the graph of vectors, kept in a file between runs.
//! * [`vectors`]: similarity over vectors a caller holds, and the embedder recall asks for a question's.
//! * [`engine`]: [`engine::GraphRecall`], `grip`, tag grip, `expand` and the fusion.
//!
//! **Tie order (deterministic).** Every memory a question's words, tags or meaning reach is a seed. The final ranking
//! (`fused_order`) ends in the memory id (`str` order), so it is total. No hash-map iteration order
//! reaches a result.

pub mod assoc;
pub mod bm25;
pub mod embedder;
pub mod engine;
pub mod index;
mod kept;
pub mod minilm;
#[cfg(feature = "minilm")]
pub mod minilm_ort;
pub mod model_embedder;
pub mod vectors;

pub use engine::*;
