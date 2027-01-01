//! `aive-core`: the pure, deterministic heart of The Aive's Rust workspace.
//!
//! No async, no network, no terminal. Everything here is plain data plus pure
//! functions so a run can be replayed bit-for-bit. See
//! `docs/RUST-CENTRIC-BLUEPRINT.md` for the architecture.
#![forbid(unsafe_code)]

pub mod antagonist;
pub mod arena;
pub mod command_permit;
pub mod frame;
pub mod hash;
pub mod hygiene;
pub mod kotlin_random;
pub mod lifecycle;
pub mod lights;
pub mod live;
pub mod memory_draw;
pub mod mesh;
pub mod replay;
pub mod ring;
pub mod rng;
pub mod secret_shape;
pub mod signals;
pub mod sim;
pub mod snapshot;
pub mod synth;
pub mod workflow;

pub use arena::{Arena, NodeId};
pub use hash::{hash_f32_slice, hash_u32_slice, hash_u64_slice, hash_u8_slice, FNV_OFFSET};
pub use lifecycle::{transition, HygieneFlag, InvalidTransition, LifecycleTrigger, NodeLifecycle};
pub use ring::EventRing;
pub use rng::DetRng;
pub use sim::{step, Command, DomainEffect, Event, FixedDt, Input, Rules, State};
pub use snapshot::{RenderSnapshot, SnapshotError};
