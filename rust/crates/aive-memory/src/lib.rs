//! The Aive memory layer, ported from Kotlin (the parity oracle).
//!
//! Modules are owned by separate slices; each fills only its own file.
pub mod bank;
pub mod consolidate;
pub mod habits;
pub mod recall;
pub mod web;
pub mod web_layout;
