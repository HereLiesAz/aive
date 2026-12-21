//! The Aive memory layer, ported from Kotlin (the parity oracle).
//!
//! Modules are owned by separate slices; each fills only its own file.
pub mod bank;
pub mod bridge;
pub mod consolidate;
pub mod habits;
#[cfg(any(feature = "minilm", feature = "specialists"))]
pub(crate) mod ort_env;
pub mod pin;
pub mod recall;
#[cfg(feature = "specialists")]
pub mod specialist;
pub mod web;
pub mod web_layout;
