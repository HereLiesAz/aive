//! The tissue between the bodies: Kotlin `SpatialMeshBuilder.cord` (`SpatialHiveMesh.kt`) for every kind but `Memory` (the mycelium,
//! `mycelium.rs`): the dependency and transfer stalks (`axon`), the dashed conditional tethers, the inflamed and burrowed tissue, and the
//! decorative neurite with its two twining strands. All of it is opaque, built in the order the cords were given.

use super::mycelium::blur_scale;
use super::queen::MEMBRANE;
use super::{cosf, ease, expf, kmax, mix, powf, scale, sinf, Material, Pen, Tube, VertexSink, P3};
use std::f32::consts::PI;

/// `SpatialMaterials.Solid`.
pub const SOLID: Material = Material {
    roughness: 0.58,
    transmission: 0.0,
    emission: 0.0,
};
/// `SpatialMaterials.Tissue`.
pub const TISSUE: Material = Material {
    roughness: 0.27,
    transmission: 0.58,
    emission: 0.0,
};
/// `SpatialMaterials.Transfer`.
pub const TRANSFER: Material = Material {
    roughness: 0.28,
    transmission: 0.28,
    emission: 0.85,
};

/// The kinds of cord this module builds (`SpatialRenderCord.kind`; `Memory` is the mycelium's).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Kind {
    /// `Neural`.
    Neural,
    /// `Exploratory`.
    Exploratory,
    /// `Reticulate`.
    Reticulate,
    /// `Cord`.
    Cord,
    /// `Dependency`.
    Dependency,
    /// `Transfer`.
    Transfer,
    /// `ConditionalFailure`.
    ConditionalFailure,
    /// `ConditionalAny`.
    ConditionalAny,
    /// `Attacked`.
    Attacked,
    /// `Burrowed`.
    Burrowed,
    /// `Consultation`: one agent consulted another.
    Consultation,
    /// Any other name: the plain tissue.
    Other,
}

impl Kind {
    /// The kind named by Kotlin's string, or `None` for `Memory`, which is not built here.
    pub fn parse(name: &str) -> Option<Kind> {
        Some(match name {
            "Memory" => return None,
            "Neural" => Kind::Neural,
            "Exploratory" => Kind::Exploratory,
            "Reticulate" => Kind::Reticulate,
            "Cord" => Kind::Cord,
            "Dependency" => Kind::Dependency,
            "Transfer" => Kind::Transfer,
            "ConditionalFailure" => Kind::ConditionalFailure,
            "ConditionalAny" => Kind::ConditionalAny,
            "Attacked" => Kind::Attacked,
            "Burrowed" => Kind::Burrowed,
            "Consultation" => Kind::Consultation,
            _ => Kind::Other,
        })
    }

    /// Kotlin `cordTint`.
    fn tint(self) -> P3 {
        match self {
            Kind::Neural => [0.15, 0.54, 0.62],
            Kind::Exploratory => [0.2, 0.48, 0.37],
            Kind::Reticulate => [0.32, 0.3, 0.62],
            Kind::Cord => [0.7, 0.27, 0.16],
            Kind::Dependency => [0.18, 0.36, 0.5],
            Kind::Transfer => [1.0, 0.55, 0.18],
            Kind::ConditionalFailure => [0.82, 0.25, 0.25],
            Kind::ConditionalAny => [0.95, 0.8, 0.25],
            Kind::Attacked => [0.62, 0.1, 0.1],
            Kind::Burrowed => [0.3, 0.03, 0.09],
            Kind::Consultation => [0.58, 0.4, 0.9],
            Kind::Other => [0.15, 0.5, 0.46],
        }
    }

    /// The material `beginCord` leaves the builder holding.
    fn material(self) -> Material {
        match self {
            Kind::Transfer => TRANSFER,
            Kind::Dependency => SOLID,
            Kind::Attacked | Kind::Burrowed => MEMBRANE,
            _ => TISSUE,
        }
    }
}

/// One cord: `SpatialRenderCord`'s points, width, kind, blur scale and whether it starts at a tail.
#[derive(Clone, Copy, Debug)]
pub struct Cord<'a> {
    /// `points`.
    pub points: &'a [P3],
    /// `width`.
    pub width: f32,
    /// `kind`.
    pub kind: Kind,
    /// `blurScale` (before `spatialBlurScale`).
    pub blur_scale: f32,
    /// `startsAtTail`.
    pub starts_at_tail: bool,
}

/// Kotlin `spatialNeuriteProfile`: the radius of a neurite along it, thick at the ends and thin through the neck.
pub fn neurite_profile(fraction: f32, phase: f32) -> f32 {
    let t = fraction.clamp(0.0, 1.0);
    let a = 0.14 + 0.045 * sinf(phase);
    let b = 0.16 + 0.055 * cosf(phase + 1.3);
    let left = expf(-powf(t / a, 1.7));
    let right = expf(-powf((1.0 - t) / b, 1.7));
    let neck = 0.19 + 0.10 * (0.5 + 0.5 * sinf(phase * 1.7));
    (neck + (1.0 - neck) * kmax(left, right)) * (1.0 + 0.18 * sinf(PI * t) * sinf(phase + t * 11.0))
}

/// Builds `cords`, in order, into `sink` (`keep_every` is the builder's detail, 1, 2 or 3).
pub fn build(cords: &[Cord<'_>], keep_every: usize, sink: &mut VertexSink) {
    for c in cords {
        cord(c, keep_every, sink);
    }
}

fn cord(c: &Cord<'_>, keep: usize, sink: &mut VertexSink) {
    let pen = Pen {
        optical_multiplier: blur_scale(c.blur_scale),
        material: c.kind.material(),
        anchor: None,
    };
    let tint = c.kind.tint();
    let pts = c.points;
    let phase = pts.first().map_or(0.0, |p| p[0] * 2.0 + p[2] * 3.0);
    let mut tube = |t: Tube<'_>| {
        pen.tube_with(sink, keep, &t);
    };
    match c.kind {
        Kind::Dependency | Kind::Transfer => {
            let teal = [0.12, 0.55, 0.54];
            let warm = [0.78, 0.30, 0.14];
            let transfer = c.kind == Kind::Transfer;
            let tint_at = |u: f32| {
                if transfer {
                    mix(warm, [1.0, 0.55, 0.18], u)
                } else if c.starts_at_tail {
                    mix(warm, teal, sinf(PI * u))
                } else {
                    mix(teal, warm, ease(0.35, 1.0, u))
                }
            };
            let profile = |u: f32| {
                let s = sinf(PI * u);
                let ends = 1.0 - powf(if s < 0.0 { 0.0 } else { s }, 0.5);
                let flare = if c.starts_at_tail {
                    ease(0.45, 1.0, u)
                } else {
                    1.0
                };
                0.42 + 2.6 * ends * ends * flare + 0.08 * sinf(u * 9.0 + phase)
            };
            tube(
                Tube::new(pts, c.width, tint, 12)
                    .material(if transfer { TRANSFER } else { MEMBRANE })
                    .tint_at(&tint_at)
                    .profile(&profile),
            );
        }
        Kind::ConditionalFailure | Kind::ConditionalAny => {
            // Dashed: every other stretch of the strand, in the colour of what it waits for.
            let mut i = 0;
            while i + 1 < pts.len() {
                tube(Tube::new(&pts[i..i + 2], c.width * 1.15, tint, 6));
                i += 2;
            }
        }
        Kind::Attacked => {
            let profile = |u: f32| 1.0 + 0.35 * sinf(PI * u * 5.0) * sinf(PI * u);
            tube(Tube::new(pts, c.width * 2.4, tint, 10).profile(&profile));
        }
        Kind::Burrowed => {
            let profile = |u: f32| 1.0 + 1.1 * sinf(PI * u) * sinf(PI * u);
            tube(Tube::new(pts, c.width * 2.6, tint, 12).profile(&profile));
        }
        _ => {
            let profile = |u: f32| neurite_profile(u, phase);
            tube(Tube::new(pts, c.width * 2.1, tint, 9).profile(&profile));
            if pts.len() < 3 {
                return;
            }
            let last = (pts.len() - 1) as f32;
            for strand in 0..2 {
                let path: Vec<P3> = pts
                    .iter()
                    .enumerate()
                    .map(|(i, p)| {
                        let t = i as f32 / last;
                        let envelope = sinf(PI * t) * c.width * 0.65;
                        let a = t * 19.0 + phase + strand as f32 * PI;
                        let offset = scale([cosf(a), sinf(a), 0.0], envelope);
                        [p[0] + offset[0], p[1] + offset[1], p[2] + offset[2]]
                    })
                    .collect();
                let color = if strand == 0 {
                    [0.72, 0.22, 0.09]
                } else {
                    [0.22, 0.36, 0.88]
                };
                tube(Tube::new(&path, c.width * 0.18, color, 5).profile(&profile));
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn line(n: usize) -> Vec<P3> {
        (0..n)
            .map(|i| [i as f32 * 0.3, 0.1 * i as f32, 0.0])
            .collect()
    }

    fn built(kind: Kind, n: usize, tail: bool) -> usize {
        let pts = line(n);
        let mut sink = VertexSink::new();
        build(
            &[Cord {
                points: &pts,
                width: 0.05,
                kind,
                blur_scale: 1.0,
                starts_at_tail: tail,
            }],
            1,
            &mut sink,
        );
        sink.vertex_count()
    }

    #[test]
    fn memory_is_not_built_here() {
        assert!(Kind::parse("Memory").is_none());
        assert_eq!(Kind::parse("Cord"), Some(Kind::Cord));
        assert_eq!(Kind::parse("anything"), Some(Kind::Other));
    }

    #[test]
    fn a_dashed_tether_is_every_other_stretch() {
        // Five points: two dashes of one segment, six sides, two triangles each.
        assert_eq!(built(Kind::ConditionalAny, 5, false), 2 * 6 * 6);
        assert_eq!(built(Kind::ConditionalFailure, 1, false), 0);
    }

    #[test]
    fn plain_tissue_has_two_strands_only_from_three_points() {
        assert_eq!(built(Kind::Cord, 2, false), 9 * 6);
        assert_eq!(built(Kind::Cord, 3, false), 2 * 9 * 6 + 2 * 2 * 5 * 6);
    }

    #[test]
    fn every_kind_builds_whole_finite_vertices() {
        for kind in [
            Kind::Dependency,
            Kind::Transfer,
            Kind::Attacked,
            Kind::Burrowed,
        ] {
            assert!(built(kind, 6, true) > 0);
        }
    }
}
