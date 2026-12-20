//! The memory network's mycelium: Kotlin `SpatialMeshBuilder.mycelium` (`SpatialHiveMesh.kt`).
//!
//! A world draws up to 3,000 memory associations. Each is a thin gold tube along its points, a
//! bead where it bends, and along its length tufts of fine hairs and a few glowing beads; all of
//! it translucent. At a few hundred vertices a strand this is about a hundred megabytes of
//! vertices, built (in Kotlin) from an object per vertex. One call builds every strand.

use super::{add, kmax, scale, sub, substrate_noise, unit, Pen, VertexSink, MYCELIUM, P3};

/// `SPATIAL_MYCELIUM_MIN_RADIUS`.
const MIN_RADIUS: f32 = 0.012;

/// One strand: its points, its width (`.015 + .032 * weight` for an association) and its blur scale.
#[derive(Clone, Copy, Debug)]
pub struct Strand<'a> {
    /// The strand's points, at least two.
    pub points: &'a [P3],
    /// `SpatialRenderCord.width`.
    pub width: f32,
    /// `SpatialRenderCord.blurScale` (before `spatialBlurScale`).
    pub blur_scale: f32,
}

/// How the world is built: the quality's spacing and how many points a decorative tube keeps.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Build {
    /// A Cinematic world puts a tuft or a bead every `.4` along a strand, any other every `.7`.
    pub cinematic: bool,
    /// How many of a tube's points are kept: 1 (all), 2 (Lean) or 3 (a Lean crowd).
    pub keep_every: usize,
}

/// `spatialBlurScale`: `0..4`, and `1` when it is not a number.
pub fn blur_scale(value: f32) -> f32 {
    if value.is_finite() {
        value.clamp(0.0, 4.0)
    } else {
        1.0
    }
}

/// `spatialMyceliumRadius`: a strand never gets thinner than a few pixels at the overview.
pub fn radius(width: f32) -> f32 {
    kmax(width * 0.22, MIN_RADIUS)
}

/// Builds every strand into `sink`, one after another, as the Kotlin builder does.
pub fn build(strands: &[Strand<'_>], build: Build, sink: &mut VertexSink) {
    for strand in strands {
        mycelium(strand, build, sink);
    }
}

fn mycelium(c: &Strand<'_>, build: Build, sink: &mut VertexSink) {
    let points = c.points;
    if points.len() < 2 {
        return;
    }
    let pen = Pen {
        optical_multiplier: blur_scale(c.blur_scale),
        material: MYCELIUM,
        anchor: None,
    };
    let gold = [0.6, 0.26, 0.03];
    let bead = [0.45, 0.24, 0.05];
    let fuzz = [0.22, 0.08, 0.22];
    pen.tube(
        sink,
        points,
        radius(c.width),
        gold,
        3,
        build.keep_every,
        |_| 1.0,
    );
    let every: f32 = if build.cinematic { 0.4 } else { 0.7 };
    // Kotlin `Float.toInt()` saturates and maps NaN to 0, as `as` does.
    let seed = (points[0][0] * 977.0 + points[0][2] * 131.0) as i32;
    // Beaded joints, where the hypha bends.
    for &p in &points[1..points.len() - 1] {
        pen.speck(sink, p, 0.012 + c.width * 0.1, bead);
    }
    let mut carried = substrate_noise(seed) * every;
    let mut count: usize = 0;
    for pair in points.windows(2) {
        let (a, b) = (pair[0], pair[1]);
        let span = super::length(sub(b, a));
        let mut at = every - carried;
        while at < span {
            let k = at / span;
            let n = seed.wrapping_add((at * 100.0) as i32);
            let here = add(a, scale(sub(b, a), k));
            // A tuft of fine violet-pink hairs leaning off the strand, on every other stop.
            let this = count;
            count += 1;
            if this.is_multiple_of(6) {
                let d = unit([
                    substrate_noise(n) - 0.5,
                    substrate_noise(n.wrapping_add(1)) - 0.5,
                    substrate_noise(n.wrapping_add(2)) - 0.5,
                ]);
                let tuft = [
                    here,
                    add(add(here, scale(d, 0.07)), [0.0, 0.02, 0.0]),
                    add(here, scale(d, 0.13)),
                ];
                pen.tube(
                    sink,
                    &tuft,
                    c.width * 0.05,
                    fuzz,
                    3,
                    build.keep_every,
                    |u| 1.0 - u * 0.8,
                );
            } else if substrate_noise(n.wrapping_add(4)) > 0.93 {
                pen.speck(sink, here, 0.008 + c.width * 0.07, bead);
            }
            at += every * (0.6 + 0.8 * substrate_noise(n.wrapping_add(3)));
        }
        carried = (carried + span) % every;
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::mesh::VERTEX_FLOATS;

    fn hypha(from: P3, to: P3) -> Vec<P3> {
        (0..=12)
            .map(|i| {
                let t = i as f32 / 12.0;
                add(from, scale(sub(to, from), t))
            })
            .collect()
    }

    fn build_of(points: &[P3], width: f32, b: Build) -> VertexSink {
        let mut sink = VertexSink::new();
        build_strands(
            &[Strand {
                points,
                width,
                blur_scale: 1.0,
            }],
            b,
            &mut sink,
        );
        sink
    }

    fn build_strands(strands: &[Strand<'_>], b: Build, sink: &mut VertexSink) {
        super::build(strands, b, sink);
    }

    const FULL: Build = Build {
        cinematic: false,
        keep_every: 1,
    };

    #[test]
    fn a_strand_is_a_tube_beads_at_its_bends_and_hairs_along_it() {
        let pts = hypha([0.0, 0.0, 0.0], [6.0, 1.0, 2.0]);
        let sink = build_of(&pts, 0.03, FULL);
        // 12 segments of a 3-sided tube is 216 vertices, 11 interior beads of 24 is 264, and the first stop is a tuft.
        assert!(sink.vertex_count() > 216 + 264);
        assert!(sink.to_vec().iter().all(|v| v.is_finite()));
    }

    #[test]
    fn a_lean_world_keeps_fewer_tube_points() {
        let pts = hypha([0.0, 0.0, 0.0], [6.0, 1.0, 2.0]);
        let full = build_of(&pts, 0.03, FULL).vertex_count();
        let lean = build_of(
            &pts,
            0.03,
            Build {
                cinematic: false,
                keep_every: 2,
            },
        )
        .vertex_count();
        assert!(lean < full);
    }

    #[test]
    fn a_cinematic_world_has_more_along_a_strand() {
        let pts = hypha([0.0, 0.0, 0.0], [60.0, 10.0, 20.0]);
        let plain = build_of(&pts, 0.03, FULL).vertex_count();
        let cine = build_of(
            &pts,
            0.03,
            Build {
                cinematic: true,
                keep_every: 1,
            },
        )
        .vertex_count();
        assert!(cine > plain);
    }

    #[test]
    fn every_vertex_carries_the_mycelium_material_and_its_blur() {
        let pts = hypha([0.0, 0.0, 0.0], [2.0, 0.0, 0.0]);
        let mut sink = VertexSink::new();
        build_strands(
            &[Strand {
                points: &pts,
                width: 0.02,
                blur_scale: 9.0,
            }],
            FULL,
            &mut sink,
        );
        for v in sink.to_vec().chunks(VERTEX_FLOATS) {
            assert_eq!(v[12], 4.0, "blur is clamped to 4");
            assert_eq!(v[13], 0.805);
            assert_eq!(v[14], 0.0);
            assert_eq!(v[15], 0.05);
            // The optical anchor is the vertex itself.
            assert_eq!(&v[0..3], &v[9..12]);
        }
    }

    #[test]
    fn one_point_or_none_draws_nothing_and_a_nan_blur_is_one() {
        let sink = build_of(&[[0.0; 3]], 0.03, FULL);
        assert_eq!(sink.vertex_count(), 0);
        assert_eq!(blur_scale(f32::NAN), 1.0);
        assert_eq!(blur_scale(-3.0), 0.0);
    }

    #[test]
    fn the_radius_has_a_floor_and_passes_nan() {
        assert_eq!(radius(0.0), 0.012);
        assert_eq!(radius(0.1), 0.1 * 0.22);
        assert!(radius(f32::NAN).is_nan());
    }

    #[test]
    fn the_same_strands_build_the_same_vertices_every_time() {
        let pts = hypha([1.0, -2.0, 0.5], [-4.0, 0.3, 7.0]);
        let a = build_of(&pts, 0.04, FULL).to_vec();
        let b = build_of(&pts, 0.04, FULL).to_vec();
        assert_eq!(a, b);
    }
}
