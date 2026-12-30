//! The bank format and store. Kotlin reads and writes a bank through this crate and has no store of its own.
//!
//! * [`model`]: the records, with the JSON field names, defaults and validation of the Kotlin data classes.
//! * [`codec`]: the vector byte encoding and the hashes of text a bank keeps.
//! * [`store`]: [`store::SqlMemoryStore`], the bank file and its keyed reads.
//! * `text`, `vectors`, `lists`, `rows`: what the file holds: every text once, every vector once, who holds what, and every record with its
//!   text by number.
//! * [`lineage`]: the add-only workflow lineage (heredity) and the bank file stem.
//! * [`index_file`]: `memory-index.json`, the settings file that holds the lineage and the bank registry.
//! * `reading`: what recall asks of a bank, for the length of one question.

pub mod codec;
pub mod index_file;
pub mod lineage;
mod lists;
pub mod model;
pub(crate) mod reading;
pub(crate) mod rows;
pub mod store;
pub mod tags;
pub mod terms;
pub(crate) mod text;
mod vectors;

pub use model::*;
