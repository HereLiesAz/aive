//! Recall: BM25, tag and vector recall composed per bank, with supersession, as `GraphMemoryTool` does.
//!
//! * [`assoc`]: association strength, hop attenuation and fan damping.
//! * [`bm25`]: BM25F over one bank, and the statistics a lineage's banks share.
//! * [`bank_recall`]: what recall derives from one physical bank at one revision.
//! * [`index`]: the lineage view over several banks (supersession, BM25 totals, links, hubs, valid time).
//! * [`vectors`]: the flat, int8 and sign-bit similarity indexes, and the exact re-score.
//! * [`hnsw`]: the seeded HNSW graph, and the `kotlin.random.Random` it draws levels from.
//! * [`engine`]: [`engine::GraphRecall`], `grip`, tag grip, `expand` and the fusion.
//!
//! **Tie order (deterministic, and the order Kotlin's stable sorts give).** Seeds are ordered by score,
//! then salience, then confidence, all descending, with ties left in *candidate order*: the lineage's
//! active memories in bank order, own bank first, each bank in rowid order. The final ranking
//! (`fusedOrder`) ends in the memory id (UTF-16 order), so it is total. No hash-map iteration order
//! reaches a result.

pub mod assoc;
pub mod bank_recall;
pub mod bm25;
pub mod embedder;
pub mod engine;
pub mod hnsw;
pub mod index;
pub mod minilm;
#[cfg(feature = "minilm")]
pub mod minilm_ort;
pub mod model_embedder;
pub mod vectors;

pub use engine::*;
