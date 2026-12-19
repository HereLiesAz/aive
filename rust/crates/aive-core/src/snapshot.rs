//! The immutable Structure-of-Arrays frame published at the end of each tick.
//! Both `aive-cli` and `aive-ffi` consume exactly this shape.

use crate::hash::{hash_f32_slice, hash_u32_slice, hash_u64_slice, hash_u8_slice, FNV_OFFSET};
use std::fmt;

/// Per-tick render contract. Node arrays share `node_count()`, edge arrays
/// `edge_count()`, pulse arrays the pulse count.
#[derive(Clone, Debug, Default, PartialEq)]
pub struct RenderSnapshot {
    /// Simulation tick this frame was produced at.
    pub tick: u64,
    /// Simulation time in seconds.
    pub sim_time_sec: f32,

    /// Packed `(generation << 32) | index` for picking.
    pub node_ids: Vec<u64>,
    /// World x.
    pub pos_x: Vec<f32>,
    /// World y.
    pub pos_y: Vec<f32>,
    /// World z.
    pub pos_z: Vec<f32>,
    /// Sphere radius.
    pub radius: Vec<f32>,
    /// Trust `0.0..=1.0`.
    pub trust: Vec<f32>,
    /// Activity `0.0..=1.0`.
    pub activity: Vec<f32>,
    /// Packed `NodeLifecycle::tag`.
    pub lifecycle: Vec<u8>,
    /// `0.0` intact to `1.0` dissolved.
    pub cull_erosion: Vec<f32>,

    /// Filament source, dense index into this snapshot's node arrays.
    pub edge_from: Vec<u32>,
    /// Filament destination, dense node index.
    pub edge_to: Vec<u32>,
    /// Traveling signal strength.
    pub edge_flux: Vec<f32>,
    /// Seconds since the filament formed.
    pub edge_age: Vec<f32>,

    /// Immune wave centers.
    pub pulse_origin: Vec<[f32; 3]>,
    /// Immune wave current radii.
    pub pulse_radius: Vec<f32>,
    /// Immune wave strengths.
    pub pulse_intensity: Vec<f32>,
}

/// Why a snapshot failed validation.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum SnapshotError {
    /// An array's length disagrees with its group.
    LengthMismatch {
        /// Field name.
        field: &'static str,
        /// Expected length.
        expected: usize,
        /// Actual length.
        actual: usize,
    },
    /// An edge references a node index that is not in the node arrays.
    EdgeOutOfRange {
        /// Edge position.
        edge: usize,
        /// Offending node index.
        node: u32,
    },
}

impl fmt::Display for SnapshotError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::LengthMismatch {
                field,
                expected,
                actual,
            } => {
                write!(f, "{field}: length {actual}, expected {expected}")
            }
            Self::EdgeOutOfRange { edge, node } => {
                write!(f, "edge {edge} references missing node index {node}")
            }
        }
    }
}

impl std::error::Error for SnapshotError {}

impl RenderSnapshot {
    /// A snapshot with no nodes, edges or pulses.
    pub fn empty(tick: u64, sim_time_sec: f32) -> Self {
        Self {
            tick,
            sim_time_sec,
            ..Self::default()
        }
    }

    /// Builds a snapshot from its parts and validates it.
    #[allow(clippy::too_many_arguments)]
    pub fn new(
        tick: u64,
        sim_time_sec: f32,
        nodes: NodeColumns,
        edges: EdgeColumns,
        pulses: PulseColumns,
    ) -> Result<Self, SnapshotError> {
        let s = Self {
            tick,
            sim_time_sec,
            node_ids: nodes.node_ids,
            pos_x: nodes.pos_x,
            pos_y: nodes.pos_y,
            pos_z: nodes.pos_z,
            radius: nodes.radius,
            trust: nodes.trust,
            activity: nodes.activity,
            lifecycle: nodes.lifecycle,
            cull_erosion: nodes.cull_erosion,
            edge_from: edges.from,
            edge_to: edges.to,
            edge_flux: edges.flux,
            edge_age: edges.age,
            pulse_origin: pulses.origin,
            pulse_radius: pulses.radius,
            pulse_intensity: pulses.intensity,
        };
        s.validate()?;
        Ok(s)
    }

    /// Number of nodes.
    pub fn node_count(&self) -> usize {
        self.node_ids.len()
    }

    /// Number of edges.
    pub fn edge_count(&self) -> usize {
        self.edge_from.len()
    }

    /// Number of active immune pulses.
    pub fn pulse_count(&self) -> usize {
        self.pulse_origin.len()
    }

    /// Checks every SoA length agrees and edges point at real nodes.
    pub fn validate(&self) -> Result<(), SnapshotError> {
        let n = self.node_count();
        let node_lens: [(&'static str, usize); 8] = [
            ("pos_x", self.pos_x.len()),
            ("pos_y", self.pos_y.len()),
            ("pos_z", self.pos_z.len()),
            ("radius", self.radius.len()),
            ("trust", self.trust.len()),
            ("activity", self.activity.len()),
            ("lifecycle", self.lifecycle.len()),
            ("cull_erosion", self.cull_erosion.len()),
        ];
        let e = self.edge_count();
        let edge_lens: [(&'static str, usize); 3] = [
            ("edge_to", self.edge_to.len()),
            ("edge_flux", self.edge_flux.len()),
            ("edge_age", self.edge_age.len()),
        ];
        let p = self.pulse_count();
        let pulse_lens: [(&'static str, usize); 2] = [
            ("pulse_radius", self.pulse_radius.len()),
            ("pulse_intensity", self.pulse_intensity.len()),
        ];
        for (group, expected) in [
            (&node_lens[..], n),
            (&edge_lens[..], e),
            (&pulse_lens[..], p),
        ] {
            for &(field, actual) in group {
                if actual != expected {
                    return Err(SnapshotError::LengthMismatch {
                        field,
                        expected,
                        actual,
                    });
                }
            }
        }
        for (i, (&a, &b)) in self.edge_from.iter().zip(&self.edge_to).enumerate() {
            for node in [a, b] {
                if node as usize >= n {
                    return Err(SnapshotError::EdgeOutOfRange { edge: i, node });
                }
            }
        }
        Ok(())
    }

    /// Canonical FNV-1a hash of the whole snapshot (floats by bits, `-0.0`
    /// folded). Replay compares this per tick.
    pub fn canonical_hash(&self) -> u64 {
        let mut h = FNV_OFFSET;
        h = hash_u64_slice(
            h,
            &[
                self.tick,
                self.node_count() as u64,
                self.edge_count() as u64,
                self.pulse_count() as u64,
            ],
        );
        h = hash_f32_slice(h, &[self.sim_time_sec]);
        h = hash_u64_slice(h, &self.node_ids);
        for col in [
            &self.pos_x,
            &self.pos_y,
            &self.pos_z,
            &self.radius,
            &self.trust,
            &self.activity,
        ] {
            h = hash_f32_slice(h, col);
        }
        h = hash_u8_slice(h, &self.lifecycle);
        h = hash_f32_slice(h, &self.cull_erosion);
        h = hash_u32_slice(h, &self.edge_from);
        h = hash_u32_slice(h, &self.edge_to);
        h = hash_f32_slice(h, &self.edge_flux);
        h = hash_f32_slice(h, &self.edge_age);
        for o in &self.pulse_origin {
            h = hash_f32_slice(h, o);
        }
        h = hash_f32_slice(h, &self.pulse_radius);
        hash_f32_slice(h, &self.pulse_intensity)
    }
}

/// Node columns for [`RenderSnapshot::new`].
#[derive(Clone, Debug, Default)]
pub struct NodeColumns {
    /// See [`RenderSnapshot::node_ids`].
    pub node_ids: Vec<u64>,
    /// See [`RenderSnapshot::pos_x`].
    pub pos_x: Vec<f32>,
    /// See [`RenderSnapshot::pos_y`].
    pub pos_y: Vec<f32>,
    /// See [`RenderSnapshot::pos_z`].
    pub pos_z: Vec<f32>,
    /// See [`RenderSnapshot::radius`].
    pub radius: Vec<f32>,
    /// See [`RenderSnapshot::trust`].
    pub trust: Vec<f32>,
    /// See [`RenderSnapshot::activity`].
    pub activity: Vec<f32>,
    /// See [`RenderSnapshot::lifecycle`].
    pub lifecycle: Vec<u8>,
    /// See [`RenderSnapshot::cull_erosion`].
    pub cull_erosion: Vec<f32>,
}

/// Edge columns for [`RenderSnapshot::new`].
#[derive(Clone, Debug, Default)]
pub struct EdgeColumns {
    /// See [`RenderSnapshot::edge_from`].
    pub from: Vec<u32>,
    /// See [`RenderSnapshot::edge_to`].
    pub to: Vec<u32>,
    /// See [`RenderSnapshot::edge_flux`].
    pub flux: Vec<f32>,
    /// See [`RenderSnapshot::edge_age`].
    pub age: Vec<f32>,
}

/// Pulse columns for [`RenderSnapshot::new`].
#[derive(Clone, Debug, Default)]
pub struct PulseColumns {
    /// See [`RenderSnapshot::pulse_origin`].
    pub origin: Vec<[f32; 3]>,
    /// See [`RenderSnapshot::pulse_radius`].
    pub radius: Vec<f32>,
    /// See [`RenderSnapshot::pulse_intensity`].
    pub intensity: Vec<f32>,
}

#[cfg(test)]
mod tests {
    use super::*;

    fn two_nodes() -> NodeColumns {
        NodeColumns {
            node_ids: vec![1 << 32, (1 << 32) | 1],
            pos_x: vec![0.0, 1.0],
            pos_y: vec![0.0; 2],
            pos_z: vec![0.0; 2],
            radius: vec![0.3; 2],
            trust: vec![1.0; 2],
            activity: vec![0.5; 2],
            lifecycle: vec![1, 1],
            cull_erosion: vec![0.0; 2],
        }
    }

    #[test]
    fn empty_is_valid_and_counts_zero() {
        let s = RenderSnapshot::empty(3, 0.15);
        assert_eq!((s.node_count(), s.edge_count(), s.pulse_count()), (0, 0, 0));
        assert!(s.validate().is_ok());
    }

    #[test]
    fn new_accepts_consistent_columns() {
        let edges = EdgeColumns {
            from: vec![0],
            to: vec![1],
            flux: vec![0.5],
            age: vec![0.0],
        };
        let s = RenderSnapshot::new(1, 0.05, two_nodes(), edges, PulseColumns::default()).unwrap();
        assert_eq!((s.node_count(), s.edge_count()), (2, 1));
    }

    #[test]
    fn rejects_length_mismatch_naming_the_field() {
        let mut nodes = two_nodes();
        nodes.trust.pop();
        let err = RenderSnapshot::new(
            0,
            0.0,
            nodes,
            EdgeColumns::default(),
            PulseColumns::default(),
        )
        .unwrap_err();
        assert_eq!(
            err,
            SnapshotError::LengthMismatch {
                field: "trust",
                expected: 2,
                actual: 1
            }
        );
        let edges = EdgeColumns {
            from: vec![0],
            to: vec![],
            flux: vec![],
            age: vec![],
        };
        assert!(matches!(
            RenderSnapshot::new(0, 0.0, two_nodes(), edges, PulseColumns::default()),
            Err(SnapshotError::LengthMismatch {
                field: "edge_to",
                ..
            })
        ));
        let pulses = PulseColumns {
            origin: vec![[0.0; 3]],
            radius: vec![],
            intensity: vec![0.0],
        };
        assert!(RenderSnapshot::new(0, 0.0, two_nodes(), EdgeColumns::default(), pulses).is_err());
    }

    #[test]
    fn rejects_dangling_edge() {
        let edges = EdgeColumns {
            from: vec![0],
            to: vec![2],
            flux: vec![0.0],
            age: vec![0.0],
        };
        assert_eq!(
            RenderSnapshot::new(0, 0.0, two_nodes(), edges, PulseColumns::default()).unwrap_err(),
            SnapshotError::EdgeOutOfRange { edge: 0, node: 2 }
        );
    }

    #[test]
    fn hash_is_stable_sensitive_and_zero_sign_blind() {
        let edges = || EdgeColumns {
            from: vec![0],
            to: vec![1],
            flux: vec![0.5],
            age: vec![0.0],
        };
        let a =
            RenderSnapshot::new(1, 0.05, two_nodes(), edges(), PulseColumns::default()).unwrap();
        let b = a.clone();
        assert_eq!(a.canonical_hash(), b.canonical_hash());
        let mut c = a.clone();
        c.pos_y[0] = -0.0;
        assert_eq!(a.canonical_hash(), c.canonical_hash());
        c.pos_x[1] = 1.000_000_1;
        assert_ne!(a.canonical_hash(), c.canonical_hash());
    }
}
