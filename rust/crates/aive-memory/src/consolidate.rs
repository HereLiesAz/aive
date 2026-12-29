//! Consolidation: the passes that turn banked episodes into linked memory, and similar memories into one text made from all of them.
//!
//! Every pass here is a pure, deterministic function: the keyed reads it needs go in, add-only memory and link
//! writes come out. Nothing is deleted, hidden or ranked, and repeats are not deduplicated. Kotlin holds the queue and commits the results.
//!
//! The pass inputs and outputs are plain structs ([`model`]).

pub mod action;
pub mod adapter;
pub mod alike;
pub mod analyzer;
pub mod blend;
pub mod clerks;
pub mod code_semantics;
pub mod consolidation;
pub mod context;
pub mod contrast;
pub mod kt;
pub mod language;
pub mod lexical;
pub mod lexical_assoc;
pub mod minhash;
pub mod model;
pub mod names;
pub mod pair_summary;
pub mod pos_tagger;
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
pub mod temporal;
pub mod text_clerks;
pub mod time;
pub mod variant;
pub mod wordnet;
pub mod writer;
