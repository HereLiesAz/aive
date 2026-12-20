//! The memory network's mycelium: Kotlin `SpatialMeshBuilder.mycelium` (`SpatialHiveMesh.kt`).
//!
//! A world draws up to 3,000 memory associations. Each is a thin gold tube along its points, a
//! bead where it bends, and along its length tufts of fine hairs and a few glowing beads; all of
//! it translucent. Built as vertices that is about a hundred megabytes (110 to 169 at the world's
//! budget), so none of it is: every part is an instance of a small template the renderer holds once.
//!
//! - a bead is four floats, `x, y, z, radius`, an instance of a unit octahedron (`vertex * radius + place`);
//! - a tube (the strand, and each tuft) is a segment per pair of rings, [`SEGMENT_FLOATS`] floats: two ring
//!   frames, an instance of a three-sided prism whose vertices the shader puts on the rings.
//!
//! Both reproduce the vertices the Kotlin builder built, to the tolerance in `docs/RUST-FLOAT-PARITY.md`.

use super::{add, kmax, scale, sub, substrate_noise, tube_segments, unit, P3};

/// `SPATIAL_MYCELIUM_MIN_RADIUS`.
const MIN_RADIUS: f32 = 0.012;

/// One strand: its points and its width (`.015 + .032 * weight` for an association).
#[derive(Clone, Copy, Debug)]
pub struct Strand<'a> {
    /// The strand's points, at least two.
    pub points: &'a [P3],
    /// `SpatialRenderCord.width`.
    pub width: f32,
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

/// What a world's strands are: tube segments (the strands), tuft segments (the fine hairs, another tint) and beads.
#[derive(Clone, Debug, Default, PartialEq)]
pub struct Instances {
    /// [`SEGMENT_FLOATS`](super::SEGMENT_FLOATS) floats a segment of a strand's own tube.
    pub tubes: Vec<f32>,
    /// The same for the tufts of hair along the strands.
    pub tufts: Vec<f32>,
    /// `x, y, z, radius` for each bead.
    pub beads: Vec<f32>,
}

/// Builds every strand, one after another, in the order the Kotlin builder meets them.
pub fn build(strands: &[Strand<'_>], build: Build) -> Instances {
    let mut out = Instances::default();
    for strand in strands {
        mycelium(strand, build, &mut out);
    }
    out
}

fn mycelium(c: &Strand<'_>, build: Build, out: &mut Instances) {
    let points = c.points;
    if points.len() < 2 {
        return;
    }
    tube_segments(
        points,
        radius(c.width),
        build.keep_every,
        |_| 1.0,
        &mut out.tubes,
    );
    let every: f32 = if build.cinematic { 0.4 } else { 0.7 };
    // Kotlin `Float.toInt()` saturates and maps NaN to 0, as `as` does.
    let seed = (points[0][0] * 977.0 + points[0][2] * 131.0) as i32;
    // Beaded joints, where the hypha bends.
    for &p in &points[1..points.len() - 1] {
        bead(&mut out.beads, p, 0.012 + c.width * 0.1);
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
                tube_segments(
                    &tuft,
                    c.width * 0.05,
                    build.keep_every,
                    |u| 1.0 - u * 0.8,
                    &mut out.tufts,
                );
            } else if substrate_noise(n.wrapping_add(4)) > 0.93 {
                bead(&mut out.beads, here, 0.008 + c.width * 0.07);
            }
            at += every * (0.6 + 0.8 * substrate_noise(n.wrapping_add(3)));
        }
        carried = (carried + span) % every;
    }
}

/// A bead, as an instance: `x, y, z, radius`.
fn bead(beads: &mut Vec<f32>, at: P3, radius: f32) {
    beads.extend_from_slice(&[at[0], at[1], at[2], radius]);
}

#[cfg(test)]
mod tests {
    use super::super::SEGMENT_FLOATS as SEGMENT;
    use super::*;

    fn hypha(from: P3, to: P3) -> Vec<P3> {
        (0..=12)
            .map(|i| {
                let t = i as f32 / 12.0;
                add(from, scale(sub(to, from), t))
            })
            .collect()
    }

    fn build_of(points: &[P3], width: f32, b: Build) -> Instances {
        build(&[Strand { points, width }], b)
    }

    const FULL: Build = Build {
        cinematic: false,
        keep_every: 1,
    };

    #[test]
    fn a_strand_is_a_tube_beads_at_its_bends_and_hairs_along_it() {
        let pts = hypha([0.0, 0.0, 0.0], [6.0, 1.0, 2.0]);
        let made = build_of(&pts, 0.03, FULL);
        // Twelve segments of the strand's own tube, a bead at each of the eleven bends, a tuft at the first stop.
        assert_eq!(made.tubes.len(), 12 * SEGMENT);
        assert!(made.beads.len() / 4 >= 11);
        assert_eq!(made.beads.len() % 4, 0);
        assert!(!made.tufts.is_empty() && made.tufts.len().is_multiple_of(2 * SEGMENT));
        for v in made.tubes.iter().chain(&made.tufts).chain(&made.beads) {
            assert!(v.is_finite());
        }
    }

    #[test]
    fn a_lean_world_keeps_fewer_tube_points() {
        let pts = hypha([0.0, 0.0, 0.0], [6.0, 1.0, 2.0]);
        let full = build_of(&pts, 0.03, FULL).tubes.len();
        let lean = build_of(
            &pts,
            0.03,
            Build {
                cinematic: false,
                keep_every: 2,
            },
        )
        .tubes
        .len();
        assert!(lean < full);
    }

    #[test]
    fn a_cinematic_world_has_more_along_a_strand() {
        let pts = hypha([0.0, 0.0, 0.0], [60.0, 10.0, 20.0]);
        let plain = build_of(&pts, 0.03, FULL);
        let cine = build_of(
            &pts,
            0.03,
            Build {
                cinematic: true,
                keep_every: 1,
            },
        );
        assert!(cine.tufts.len() + cine.beads.len() > plain.tufts.len() + plain.beads.len());
    }

    #[test]
    fn a_segment_is_two_rings_of_a_centre_a_radius_and_two_directions() {
        let made = build_of(&[[0.0, 0.0, 0.0], [0.0, 0.0, 2.0]], 0.1, FULL);
        assert_eq!(made.tubes.len(), SEGMENT);
        let s = &made.tubes;
        // The near ring is at the first point, the far one at the second, both of radius radius(0.1) = .022 floored at .012.
        assert_eq!(&s[0..3], &[0.0, 0.0, 0.0]);
        assert_eq!(&s[12..15], &[0.0, 0.0, 2.0]);
        assert_eq!(s[3], radius(0.1));
        assert_eq!(s[15], radius(0.1));
        // Right and up are unit, at right angles to each other and to the tube (along z).
        for ring in [4, 16] {
            let right = [s[ring], s[ring + 1], s[ring + 2]];
            let up = [s[ring + 4], s[ring + 5], s[ring + 6]];
            assert!((super::super::length(right) - 1.0).abs() < 1e-6);
            assert!((super::super::length(up) - 1.0).abs() < 1e-6);
            assert!(super::super::dot(right, up).abs() < 1e-6);
            assert!(right[2].abs() < 1e-6 && up[2].abs() < 1e-6);
        }
    }

    #[test]
    fn a_tuft_tapers_to_a_fifth_of_its_width() {
        let pts = hypha([0.0, 0.0, 0.0], [6.0, 1.0, 2.0]);
        let made = build_of(&pts, 0.03, FULL);
        // A tuft is two segments over three rings of radius w, .6w and .2w.
        let t = &made.tufts[..2 * SEGMENT];
        let w = 0.03 * 0.05;
        assert_eq!(t[3], w * 1.0);
        assert!((t[SEGMENT - 9] - w * 0.6).abs() < 1e-7);
        assert!((t[2 * SEGMENT - 9] - w * (1.0 - 0.8)).abs() < 1e-7);
    }

    #[test]
    fn a_bead_is_a_place_and_a_radius_in_the_order_the_builder_meets_them() {
        let pts = hypha([0.0, 0.0, 0.0], [6.0, 1.0, 2.0]);
        let made = build_of(&pts, 0.03, FULL);
        // The joints come first, at the interior points, each of radius .012 + width * .1.
        for (k, p) in pts[1..pts.len() - 1].iter().enumerate() {
            assert_eq!(&made.beads[k * 4..k * 4 + 3], p);
            assert_eq!(made.beads[k * 4 + 3], 0.012 + 0.03 * 0.1);
        }
    }

    #[test]
    fn one_point_or_none_draws_nothing_and_a_nan_blur_is_one() {
        assert_eq!(build_of(&[[0.0; 3]], 0.03, FULL), Instances::default());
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
    fn the_same_strands_build_the_same_instances_every_time() {
        let pts = hypha([1.0, -2.0, 0.5], [-4.0, 0.3, 7.0]);
        assert_eq!(build_of(&pts, 0.04, FULL), build_of(&pts, 0.04, FULL));
    }
}
