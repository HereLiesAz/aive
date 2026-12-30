//! Effect executor, process supervisor and event feedback loop for The Aive.
//!
//! `aive-core` stays pure; this crate performs the side effects its
//! `DomainEffect`s describe and feeds typed events back. See
//! `docs/RUST-RUNTIME-DESIGN.md`. TLS, when HTTP arrives, is rustls only.
#![forbid(unsafe_code)]

pub mod executor;
pub mod lines;
pub mod llm;
pub mod mcp;
pub mod runtime_loop;
pub mod supervisor;
mod tree;

pub use executor::{
    stream_failure_input, EffectExecutor, EventSink, WorkerExecutor, WorkerLauncher,
};
pub use runtime_loop::{RuntimeLoop, TickReport};
pub use supervisor::{run_process, BoundedTail, ProcessOutcome, ProcessSpec, ProcessStatus};
