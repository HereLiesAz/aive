//! The Aive memory layer, ported from Kotlin.
//!
//! Modules are owned by separate slices; each fills only its own file.

#![forbid(unsafe_code)]

pub mod bank;
pub mod bridge;
pub mod consolidate;
pub mod habits;
pub mod imports;
#[cfg(feature = "minilm")]
pub(crate) mod ort_env;
pub mod pin;
pub mod recall;
pub mod text;
pub mod web;
pub mod web_layout;
