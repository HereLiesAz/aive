//! Consolidation: the passes that turn banked episodes into condensed, contrasted, linked memory.
//!
//! Every pass here is a pure, deterministic function: the keyed reads it needs go in, add-only memory and link
//! writes come out. Nothing is deleted, repeats are not deduplicated, contrast is consolidation and not judgment.
//! The Kotlin passes (`shared/.../memory/MemoryConsolidation.kt` and friends) stay the parity oracle; each pass
//! has a fixture generated from them under `scripts/` and a test in `tests/`.
//!
//! The pass inputs and outputs are plain structs ([`model`]) until the bank's own types land; the adapter is a
//! `From` impl away.

pub mod action;
pub mod adapter;
pub mod analyzer;
pub mod claim;
pub mod clerks;
pub mod code_semantics;
pub mod condense;
pub mod contrast;
pub mod epoch8;
pub mod kt;
pub mod language;
pub mod lexical;
pub mod lexical_assoc;
pub mod lexicon;
pub mod microagent;
pub mod minhash;
pub mod model;
pub mod pair_summary;
pub mod programmatic_assoc;
pub mod recollection;
pub mod rewrite;
pub mod salience;
pub mod section;
pub mod semantic;
pub mod sentences;
pub mod similarity;
pub mod strength;
pub mod summary_chain;
pub mod synthesis;
pub mod tagging;
pub mod temporal;
pub mod text_clerks;
pub mod time;
pub mod variant;
pub mod wordnet;
