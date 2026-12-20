//! The queen (the `Nucleus`): Kotlin `SpatialMeshBuilder.queen` (`SpatialHiveMesh.kt`), not a body but a small luminous starburst
//! where the links converge: a hot core, and rays of added light curving out of it with a fine hair of filaments between and a few
//! lit beads. Some of it is opaque and some translucent (added to what is behind), so it is built into two sinks.

use super::mycelium::blur_scale;
use super::tardigrade::ORGANELLE;
use super::{add, cosf, cross, ease, mix, scale, sinf, unit, Material, Pen, Tube, VertexSink, P3};
use crate::kotlin_random::KotlinRandom;
use std::f32::consts::PI;

/// `SpatialMaterials.QueenCore`: the hot core.
pub const QUEEN_CORE: Material = Material {
    roughness: 0.28,
    transmission: 0.08,
    emission: 1.27,
};
/// `SpatialMaterials.QueenRay`.
pub const QUEEN_RAY: Material = Material {
    roughness: 0.25,
    transmission: 0.26,
    emission: 0.26,
};
/// `SpatialMaterials.QueenHalo`.
pub const QUEEN_HALO: Material = Material {
    roughness: 0.95,
    transmission: 0.0,
    emission: 0.0,
};
/// `SpatialMaterials.Membrane`: the petals.
pub const MEMBRANE: Material = Material {
    roughness: 0.23,
    transmission: 0.72,
    emission: 0.0,
};
/// `SpatialMaterials.Hair`: the fine filaments.
pub const HAIR: Material = Material {
    roughness: 0.38,
    transmission: 0.22,
    emission: 0.0,
};

/// One queen to build: `SpatialRenderBody`'s position, radius, seed and blur scale, and the builder's detail.
#[derive(Clone, Copy, Debug)]
pub struct Queen {
    /// `position`.
    pub position: P3,
    /// `radius`.
    pub radius: f32,
    /// `seed`.
    pub seed: i32,
    /// `blurScale` (before `spatialBlurScale`).
    pub blur_scale: f32,
    /// The builder's `keepEvery`: 1, 2 or 3.
    pub keep_every: usize,
}

/// Kotlin `direction(rng)`: a random unit direction.
pub(crate) fn direction(rng: &mut KotlinRandom) -> P3 {
    let y = rng.next_float() * 2.0 - 1.0;
    let angle = rng.next_float() * 2.0 * PI;
    let radial = (1.0 - y * y).max(0.0).sqrt();
    [cosf(angle) * radial, y, sinf(angle) * radial]
}

fn side_of(d: P3) -> P3 {
    unit(cross(
        d,
        if d[1].abs() > 0.9 {
            [1.0, 0.0, 0.0]
        } else {
            [0.0, 1.0, 0.0]
        },
    ))
}

/// Builds the queen: the opaque vertices into `opaque`, the translucent ones into `glass`.
pub fn build(b: &Queen, opaque: &mut VertexSink, glass: &mut VertexSink) {
    let pen = |material| Pen {
        optical_multiplier: blur_scale(b.blur_scale),
        material,
        anchor: Some(b.position),
    };
    let core = pen(QUEEN_CORE);
    let halo = pen(QUEEN_HALO);
    let membrane = pen(MEMBRANE);
    let ray_pen = pen(QUEEN_RAY);
    let hair_pen = pen(HAIR);
    let bead = pen(ORGANELLE);
    let r = b.radius;
    let c = b.position;
    let mut rng = KotlinRandom::new(b.seed);
    // A warm bias keeps the starburst golden against the teal water.
    let gold = [1.16, 0.48, 0.018];
    let hot = scale(gold, 0.65);
    let dim = scale(gold, 0.24);
    let violet = [0.42, 0.105, 0.88];
    let orchid = [0.65, 0.13, 0.77];
    core.plain_sphere(opaque, c, r * 0.42, [1.08, 0.58, 0.12], 14);
    let rays = 52;
    halo.plain_sphere(glass, c, r * 4.8, gold, 20);
    // Short petals fade in away from the center, where several of them overlap.
    for it in 0..16 {
        let d = direction(&mut rng);
        let side = side_of(d);
        let path: Vec<P3> = (0..=6)
            .map(|k| {
                let t = k as f32 / 6.0;
                add(
                    add(c, scale(d, r * 0.2 + r * 1.0 * t)),
                    scale(side, r * 0.25 * t * sinf(it as f32 + t * 3.0)),
                )
            })
            .collect();
        membrane.tube_with(
            glass,
            b.keep_every,
            &Tube::new(&path, r * 0.105, hot, 6)
                .tint_at(&|t| mix(dim, hot, ease(0.0, 0.8, t)))
                .profile(&|t| 1.0 - 0.85 * t),
        );
    }
    for i in 0..rays {
        let d = direction(&mut rng);
        let side = side_of(d);
        let reach = r
            * (1.1
                + 2.1 * rng.next_float() * rng.next_float()
                + if i % 9 == 0 { 1.2 } else { 0.0 });
        let curl = (rng.next_float() - 0.5) * 1.4;
        let phase = rng.next_float() * 2.0 * PI;
        let path: Vec<P3> = (0..=12)
            .map(|k| {
                let t = k as f32 / 12.0;
                add(
                    add(
                        add(c, scale(d, r * 0.22 + reach * t)),
                        scale(side, reach * curl * 0.3 * t * sinf(phase + t * 3.0)),
                    ),
                    [0.0, -reach * 0.08 * t * t, 0.0],
                )
            })
            .collect();
        let tail = if i % 3 == 0 { violet } else { orchid };
        ray_pen.tube_with(
            glass,
            b.keep_every,
            &Tube::new(&path, r * (0.045 + 0.038 * rng.next_float()), hot, 5)
                .tint_at(&|t| {
                    mix(
                        mix(dim, hot, ease(0.08, 0.38, t)),
                        tail,
                        ease(0.34, 0.92, t),
                    )
                })
                .profile(&|t| 1.0 - 0.85 * t),
        );
    }
    // Fine hairs between the rays, and a few lit beads strung on some of them.
    for _ in 0..46 {
        let d = direction(&mut rng);
        let reach = r * (0.8 + 1.3 * rng.next_float());
        let bend = scale(direction(&mut rng), reach * 0.25);
        let path: Vec<P3> = (0..=7)
            .map(|k| {
                let t = k as f32 / 7.0;
                add(add(c, scale(d, r * 0.25 + reach * t)), scale(bend, t * t))
            })
            .collect();
        let root_tint = mix(hot, dim, rng.next_float());
        hair_pen.tube_with(
            opaque,
            b.keep_every,
            &Tube::new(&path, r * 0.012, root_tint, 3)
                .tint_at(&|t| mix(root_tint, violet, ease(0.40, 1.0, t)))
                .profile(&|t| 1.0 - 0.85 * t),
        );
    }
    for _ in 0..9 {
        let d = direction(&mut rng);
        let at = add(c, scale(d, r * (0.55 + 0.9 * rng.next_float())));
        bead.plain_sphere(opaque, at, r * 0.06, dim, 7);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn counts(keep_every: usize) -> (usize, usize) {
        let (mut opaque, mut glass) = (VertexSink::new(), VertexSink::new());
        build(
            &Queen {
                position: [1.0, 2.0, 3.0],
                radius: 0.4,
                seed: 31,
                blur_scale: 1.0,
                keep_every,
            },
            &mut opaque,
            &mut glass,
        );
        assert!(opaque.to_vec().iter().all(|v| v.is_finite()));
        assert!(glass.to_vec().iter().all(|v| v.is_finite()));
        (opaque.vertex_count(), glass.vertex_count())
    }

    #[test]
    fn a_queen_has_a_solid_core_and_a_translucent_halo() {
        let (opaque, glass) = counts(1);
        assert!(opaque > 0 && glass > opaque);
    }

    #[test]
    fn a_leaner_world_builds_fewer_translucent_vertices() {
        assert!(counts(1).1 > counts(3).1);
    }
}
