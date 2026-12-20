//! The memory clerk: Kotlin `SpatialMeshBuilder.tardigrade` (`SpatialHiveMesh.kt`), a six-legged gummy body with a soft belly, a
//! blunt muzzle and neon-orange fuzz. One call builds the whole clerk; the vertices are opaque.

use super::mycelium::blur_scale;
use super::{add, cosf, mix, scale, sinf, unit, Material, Pen, VertexSink, P3};
use crate::kotlin_random::KotlinRandom;
use std::f32::consts::PI;

/// `SpatialMaterials.ClerkGel`.
pub const CLERK_GEL: Material = Material {
    roughness: 0.19,
    transmission: 0.27,
    emission: 0.0,
};
/// `SpatialMaterials.EmberFuzz`: the coat.
pub const EMBER_FUZZ: Material = Material {
    roughness: 0.38,
    transmission: 0.0,
    emission: 1.3,
};
/// `SpatialMaterials.Cornea`.
pub const CORNEA: Material = Material {
    roughness: 0.09,
    transmission: 0.16,
    emission: 0.0,
};
/// `SpatialMaterials.Catchlight`.
pub const CATCHLIGHT: Material = Material {
    roughness: 0.1,
    transmission: 0.0,
    emission: 1.6,
};
/// `SpatialMaterials.Organelle`: the bundle of spores a collecting clerk carries.
pub const ORGANELLE: Material = Material {
    roughness: 0.29,
    transmission: 0.24,
    emission: 2.1,
};

/// `warmGlow`: the coat's colour.
const WARM_GLOW: P3 = [1.12, 0.82, 0.025];

/// One clerk to build: `SpatialRenderBody`'s position, radius, seed and blur scale, whether it is collecting
/// (`state == ClerkState.Collecting`), and the builder's detail.
#[derive(Clone, Copy, Debug)]
pub struct Clerk {
    /// `position`.
    pub position: P3,
    /// `radius`.
    pub radius: f32,
    /// `seed`.
    pub seed: i32,
    /// `blurScale` (before `spatialBlurScale`).
    pub blur_scale: f32,
    /// A clerk collecting carries the spores it is fetching.
    pub collecting: bool,
    /// The builder's `keepEvery`: 1, 2 or 3.
    pub keep_every: usize,
}

impl Pen {
    /// One vertex: where it is, which way it faces and its tint.
    fn emit(&self, sink: &mut VertexSink, p: P3, n: P3, tint: P3) {
        let anchor = self.anchor.unwrap_or(p);
        sink.vertex([
            p[0],
            p[1],
            p[2],
            n[0],
            n[1],
            n[2],
            tint[0],
            tint[1],
            tint[2],
            anchor[0],
            anchor[1],
            anchor[2],
            self.optical_multiplier,
            self.material.roughness,
            self.material.transmission,
            self.material.emission,
        ]);
    }

    /// Kotlin `sphere(..., stretch = s)` for a form that is not sculpted: the unit directions stretched per axis, the
    /// normal following the stretch (`d / s`, normalized).
    pub fn stretched_sphere(
        &self,
        sink: &mut VertexSink,
        center: P3,
        radius: f32,
        color: P3,
        detail: usize,
        stretch: P3,
    ) {
        let rows = detail + 1;
        let cols = detail * 2;
        // `(color * (1 - warm) + rgb * warm) * grain` with warm 0 and grain 1, as in `plain_sphere`.
        let tint = scale(
            add(scale(color, 1.0 - 0.0), scale([0.97, 0.29, 0.105], 0.0)),
            1.0,
        );
        let mut grid: Vec<(P3, P3)> = Vec::with_capacity(rows * cols);
        for i in 0..rows {
            for j in 0..cols {
                let phi = PI * i as f32 / detail as f32;
                let theta = PI * j as f32 / detail as f32;
                let d = if i == 0 {
                    [0.0, 1.0, 0.0]
                } else if i == detail {
                    [0.0, -1.0, 0.0]
                } else {
                    [sinf(phi) * cosf(theta), cosf(phi), sinf(phi) * sinf(theta)]
                };
                let pos = [d[0] * stretch[0], d[1] * stretch[1], d[2] * stretch[2]];
                let normal = unit([d[0] / stretch[0], d[1] / stretch[1], d[2] / stretch[2]]);
                grid.push((add(center, scale(pos, radius)), normal));
            }
        }
        let at = |i: usize, j: usize| grid[i * cols + j];
        for i in 0..detail {
            for j in 0..cols {
                let k = (j + 1) % cols;
                let (a, b, c, d) = (at(i, j), at(i + 1, j), at(i + 1, k), at(i, k));
                for (p, n) in [a, b, c, a, c, d] {
                    self.emit(sink, p, n, tint);
                }
            }
        }
    }
}

/// Builds the clerk into `sink`.
pub fn build(b: &Clerk, sink: &mut VertexSink) {
    let pen = |material| Pen {
        optical_multiplier: blur_scale(b.blur_scale),
        material,
        anchor: Some(b.position),
    };
    let gel_pen = pen(CLERK_GEL);
    let fuzz = pen(EMBER_FUZZ);
    let cornea = pen(CORNEA);
    let catchlight = pen(CATCHLIGHT);
    let organelle = pen(ORGANELLE);
    let r = b.radius;
    let c = b.position;
    let mut rng = KotlinRandom::new(b.seed);
    let gel = [0.025, 0.95, 0.83];
    let face = [0.018, 1.03, 0.93];
    let paw = [1.22, 0.025, 0.49];
    let at = |x: f32, y: f32, z: f32| add(c, scale([x, y, z], r));

    let back = [-0.46, 0.03, 0.0];
    let neck = [0.79, 0.23, 0.0];
    let head = [1.45, 0.18, 0.0];
    let back_shape = [1.66, 1.10, 1.03];
    let neck_shape = [0.87, 0.89, 0.87];
    let head_shape = [0.67, 0.60, 0.62];
    let mut gummy = |x: f32, y: f32, z: f32, shape: P3, tint: P3, detail: usize| {
        gel_pen.stretched_sphere(sink, at(x, y, z), r, tint, detail, shape);
    };
    gummy(back[0], back[1], back[2], back_shape, gel, 22);
    gummy(neck[0], neck[1], neck[2], neck_shape, gel, 20);
    gummy(head[0], head[1], head[2], head_shape, face, 20);
    gummy(1.93, 0.04, 0.0, [0.34, 0.29, 0.40], face, 16);
    for side in [-1.0_f32, 1.0] {
        for x in [-1.34_f32, -0.28, 0.83] {
            let shoulder = at(x, -0.43, side * 0.60);
            let ankle = at(x + 0.13, -1.13, side * 0.91);
            let leg: Vec<P3> = (0..9)
                .map(|i| {
                    let t = i as f32 / 8.0;
                    add(
                        mix(shoulder, ankle, t),
                        scale([-0.13, 0.0, side * 0.10], r * sinf(PI * t)),
                    )
                })
                .collect();
            gel_pen.tube(sink, &leg, r * 0.29, paw, 12, b.keep_every, |t| {
                1.0 - 0.77 * t
            });
            for toe in -1..=1 {
                let tf = toe as f32;
                let root = add(ankle, scale([tf * 0.047, 0.015, 0.0], r));
                let knuckle = add(root, scale([0.035 + tf * 0.025, -0.083, side * 0.055], r));
                let tip = add(knuckle, scale([0.045, -0.020, side * 0.032], r));
                gel_pen.tube(
                    sink,
                    &[root, knuckle, tip],
                    r * 0.023,
                    [1.08, 0.48, 0.63],
                    5,
                    b.keep_every,
                    |u| 1.0 - 0.91 * u,
                );
            }
        }
        let eye = at(1.78, 0.38, side * 0.50);
        cornea.plain_sphere(sink, eye, r * 0.105, [0.014, 0.035, 0.069], 10);
        catchlight.plain_sphere(
            sink,
            add(eye, scale([0.04, 0.045, side * 0.078], r)),
            r * 0.026,
            [0.21, 0.85, 1.0],
            6,
        );
    }
    cornea.stretched_sphere(
        sink,
        at(2.25, 0.15, 0.0),
        r * 0.135,
        [0.23, 0.055, 0.15],
        10,
        [0.72, 0.77, 1.45],
    );

    // Sample the same ellipsoids as the skin so the coat follows the back, neck and crown.
    let mut coat = |center: P3, shape: P3, count: usize, coverage: f32| {
        for _ in 0..count {
            let longitudinal = (rng.next_float() * 2.0 - 1.0) * coverage;
            let angle = (rng.next_float() - 0.5) * 2.65;
            let ring = (1.0 - longitudinal * longitudinal).sqrt();
            let local = [longitudinal, ring * cosf(angle), ring * sinf(angle)];
            let root = add(
                c,
                scale(
                    add(
                        center,
                        [
                            local[0] * shape[0],
                            local[1] * shape[1],
                            local[2] * shape[2],
                        ],
                    ),
                    r,
                ),
            );
            let length = r * (0.115 + 0.19 * rng.next_float());
            let tip = add(root, scale([-0.22, cosf(angle), sinf(angle)], length));
            fuzz.tube(
                sink,
                &[root, tip],
                r * 0.0085,
                WARM_GLOW,
                3,
                b.keep_every,
                |t| 1.0 - 0.72 * t,
            );
        }
    };
    coat(back, back_shape, 1700, 0.889);
    coat(neck, neck_shape, 490, 0.94);
    coat(head, head_shape, 550, 0.98);
    // A clerk collecting carries the spores it is fetching: a small glowing bundle on its back.
    if b.collecting {
        for k in 0..5_i32 {
            let kf = k as f32;
            let spot = add(
                c,
                [
                    r * (0.4 + 0.45 * kf),
                    r * (1.15 + 0.22 * (k % 2) as f32),
                    r * 0.22 * (k - 2) as f32,
                ],
            );
            organelle.plain_sphere(sink, spot, r * 0.2, [1.1, 0.85, 0.3], 7);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn clerk(keep_every: usize, collecting: bool) -> usize {
        let mut sink = VertexSink::new();
        build(
            &Clerk {
                position: [1.0, 2.0, 3.0],
                radius: 0.5,
                seed: 21,
                blur_scale: 1.0,
                collecting,
                keep_every,
            },
            &mut sink,
        );
        assert_eq!(sink.vertex_count() % 3, 0);
        assert!(sink.to_vec().iter().all(|v| v.is_finite()));
        sink.vertex_count()
    }

    #[test]
    fn a_clerk_is_whole_and_finite() {
        assert!(clerk(1, false) > 0);
    }

    #[test]
    fn a_collecting_clerk_carries_a_bundle_and_a_leaner_world_builds_fewer_vertices() {
        assert!(clerk(1, true) > clerk(1, false));
        assert!(clerk(1, false) > clerk(2, false) && clerk(2, false) > clerk(3, false));
    }
}
