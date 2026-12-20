//! The Antagonist: Kotlin `SpatialMeshBuilder.antagonist` (`SpatialHiveMesh.kt`), a black ribbed worm with a toothed
//! mouth. One call builds the whole body; the vertices are opaque.

use super::mycelium::blur_scale;
use super::{add, cosf, cross, scale, sinf, sub, unit, Material, Pen, VertexSink, P3};
use crate::kotlin_random::KotlinRandom;
use std::f32::consts::PI;

/// `SpatialMaterials.Slick`: wet black chitin.
pub const SLICK: Material = Material {
    roughness: 0.14,
    transmission: 0.04,
    emission: 0.0,
};

/// `SpatialMaterials.Enamel`: the fangs.
pub const ENAMEL: Material = Material {
    roughness: 0.3,
    transmission: 0.1,
    emission: 0.0,
};

/// One body to build: `SpatialRenderBody`'s position, radius, seed and blur scale, and the builder's detail.
#[derive(Clone, Copy, Debug)]
pub struct Body {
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

/// Kotlin `ease`: a smoothstep from `a` to `b`.
pub(crate) fn ease(a: f32, b: f32, x: f32) -> f32 {
    let t = ((x - a) / (b - a)).clamp(0.0, 1.0);
    t * t * (3.0 - 2.0 * t)
}

fn axis_for(f: P3) -> P3 {
    if f[1].abs() > 0.9 {
        [1.0, 0.0, 0.0]
    } else {
        [0.0, 1.0, 0.0]
    }
}

/// Builds the Antagonist into `sink`.
pub fn build(b: &Body, sink: &mut VertexSink) {
    let pen = |material| Pen {
        optical_multiplier: blur_scale(b.blur_scale),
        material,
        anchor: Some(b.position),
    };
    let slick = pen(SLICK);
    let enamel_pen = pen(ENAMEL);
    let r = b.radius;
    let mut rng = KotlinRandom::new(b.seed);
    let length = r * 8.0;
    let phase = rng.next_float() * 2.0 * PI;
    let spine: Vec<P3> = (0..321)
        .map(|i| {
            let u = i as f32 / 320.0;
            add(
                b.position,
                [
                    length * (u - 0.5),
                    r * 0.85 * sinf(u * 2.0 * PI * 1.3 + phase),
                    r * 0.55 * cosf(u * 2.0 * PI * 1.3 + phase),
                ],
            )
        })
        .collect();
    let black = [0.045, 0.045, 0.055];
    let segments = 40.0_f32;
    let body_radius = r * 0.56;
    slick.tube(sink, &spine, body_radius, black, 16, b.keep_every, |u| {
        let taper = 0.24 + 0.76 * ease(0.0, 0.35, u);
        let ridge = 0.84 + 0.16 * cosf(u * segments * 2.0 * PI);
        taper * ridge
    });
    let head = spine[spine.len() - 1];
    let forward = unit(sub(head, spine[spine.len() - 2]));
    let side = unit(cross(forward, axis_for(forward)));
    let up = cross(forward, side);
    for ring in 0..3 {
        let rf = ring as f32;
        let thickness = r * (0.07 - 0.012 * rf);
        let radius = body_radius * (1.0 - 0.18 * rf) - thickness;
        let centre = sub(head, scale(forward, r * 0.12 * rf));
        let lp: Vec<P3> = (0..25)
            .map(|j| {
                let angle = 2.0 * PI * j as f32 / 24.0;
                add(
                    add(centre, scale(side, radius * cosf(angle))),
                    scale(up, radius * sinf(angle)),
                )
            })
            .collect();
        slick.tube(sink, &lp, thickness, black, 7, b.keep_every, |_| 1.0);
    }
    slick.plain_sphere(
        sink,
        sub(head, scale(forward, r * 0.4)),
        body_radius * 0.62,
        [0.0, 0.0, 0.0],
        12,
    );
    let enamel = [1.7, 1.5, 1.3];
    for (rank, (teeth, reach)) in [(18_usize, 1.0_f32), (13, 0.70), (9, 0.45)]
        .into_iter()
        .enumerate()
    {
        let rf = rank as f32;
        for tooth in 0..teeth {
            let angle = 2.0 * PI * (tooth as f32 + 0.5 * rf) / teeth as f32;
            let tooth_width = r * 0.046 * (0.7 + 0.3 * reach);
            let ring_radius = body_radius * (1.0 - 0.22 * rf) - tooth_width;
            let root = add(
                add(
                    sub(head, scale(forward, r * 0.135 * rf)),
                    scale(side, ring_radius * cosf(angle)),
                ),
                scale(up, ring_radius * sinf(angle)),
            );
            let inward = add(scale(side, -cosf(angle)), scale(up, -sinf(angle)));
            let fang: Vec<P3> = (0..=8)
                .map(|j| {
                    let t = j as f32 / 8.0;
                    add(
                        root,
                        scale(
                            add(scale(forward, 0.61 * t), scale(inward, 0.32 * t * t)),
                            r * reach,
                        ),
                    )
                })
                .collect();
            enamel_pen.tube(sink, &fang, tooth_width, enamel, 6, b.keep_every, |u| {
                1.0 - u * 0.96
            });
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_body_is_whole_and_finite() {
        let mut sink = VertexSink::new();
        build(
            &Body {
                position: [1.0, 2.0, 3.0],
                radius: 0.4,
                seed: 77,
                blur_scale: 1.0,
                keep_every: 1,
            },
            &mut sink,
        );
        assert!(sink.vertex_count() > 0);
        assert_eq!(sink.vertex_count() % 3, 0);
        assert!(sink.to_vec().iter().all(|v| v.is_finite()));
    }

    #[test]
    fn a_leaner_world_builds_fewer_vertices() {
        let n = |keep| {
            let mut sink = VertexSink::new();
            build(
                &Body {
                    position: [0.0; 3],
                    radius: 0.4,
                    seed: 5,
                    blur_scale: 1.0,
                    keep_every: keep,
                },
                &mut sink,
            );
            sink.vertex_count()
        };
        assert!(n(1) > n(2) && n(2) > n(3));
    }
}
