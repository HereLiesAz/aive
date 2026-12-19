//! `aive-core`: the pure, deterministic heart of The Aive's Rust workspace.
//!
//! No async, no network, no terminal. Everything here is plain data plus pure
//! functions so a run can be replayed bit-for-bit. See
//! `docs/RUST-CENTRIC-BLUEPRINT.md` for the architecture.
#![forbid(unsafe_code)]

pub mod arena;
pub mod hash;
pub mod lifecycle;
pub mod ring;
pub mod rng;
pub mod snapshot;

pub use arena::{Arena, NodeId};
pub use hash::{hash_f32_slice, hash_u32_slice, hash_u64_slice, hash_u8_slice, FNV_OFFSET};
pub use lifecycle::{transition, HygieneFlag, InvalidTransition, LifecycleTrigger, NodeLifecycle};
pub use ring::EventRing;
pub use rng::DetRng;
pub use snapshot::{RenderSnapshot, SnapshotError};
