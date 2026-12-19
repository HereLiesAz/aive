//! 3D ASCII SDF renderer. Depends only on `aive-core`'s read-only
//! `RenderSnapshot`; never touches async, network or stdio, so frame output is
//! deterministic and snapshot-testable as plain UTF-8 strings.
//!
//! Pipeline (see `README.md`): [`scene`] ranks and bins the snapshot,
//! [`march`] sphere-traces each occupied cell, [`edge`] picks tangent glyphs
//! for silhouettes, [`render`] resolves cells into a [`frame::FrameBuffer`],
//! and [`ansi`] encodes the dirty cells as ANSI bytes.
#![forbid(unsafe_code)]

pub mod ansi;
pub mod camera;
pub mod edge;
pub mod frame;
pub mod march;
pub mod math;
pub mod render;
pub mod scene;

/// Re-export so renderer code names the one snapshot contract.
pub use aive_core::RenderSnapshot;
pub use ansi::{rgb_to_ansi256, ColorMode, DiffWriter, EncodeStats};
pub use camera::{Camera, CameraFrame};
pub use edge::{detect_edges, filament_glyph, pick_directional_glyph, EdgeConfig};
pub use frame::{Cell, FrameBuffer, FLAG_BOLD, FLAG_DIM, FLAG_SELECTED};
pub use render::{frame_snapshot, RenderConfig, RenderStats, Renderer};
pub use scene::Layer;
