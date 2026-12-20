//! The bank format and store: a Rust reader and writer of the same SQLite bank files the Kotlin
//! memory layer writes (docs/architecture/RUST_MEMORY_COST_BENEFIT.md, "What a port must reproduce").
//!
//! * [`model`]: the records, with the JSON field names, defaults and validation of the Kotlin data classes.
//! * [`codec`]: the vector byte encoding and Java's `String.hashCode`.
//! * [`store`]: [`store::SqlMemoryStore`], the schema of `Memory.sq` and its keyed reads.
//! * [`lineage`]: the add-only workflow lineage (heredity) and the bank file stem.
//! * [`index_file`]: `memory-index.json`, the settings file that holds the lineage and the bank registry.
//! * [`budget`]: one decoded snapshot per bank, under one budget.

pub mod budget;
pub mod codec;
pub mod index_file;
pub mod lineage;
pub mod model;
pub mod store;
pub mod terms;

pub use model::*;
