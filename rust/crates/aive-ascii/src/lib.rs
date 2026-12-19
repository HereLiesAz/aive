//! 3D ASCII SDF renderer (skeleton). Depends only on `aive-core`'s read-only
//! `RenderSnapshot`; never touches async, network or stdio.
#![forbid(unsafe_code)]

/// Re-export so renderer code names the one snapshot contract.
pub use aive_core::RenderSnapshot;
