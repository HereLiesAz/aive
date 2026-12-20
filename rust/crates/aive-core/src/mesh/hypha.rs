//! Kotlin `spatialHyphaPoints` (`SpatialHiveGeometry.kt`): the thirteen points of a strand between two spores, bent by a seeded
//! transverse wave that vanishes at both ends so the strand stays attached.

use super::{add, cosf, cross, length, scale, sinf, sub, unit, ORIGIN, P3};
use crate::kotlin_random::KotlinRandom;
use std::f32::consts::PI;

/// The strand's points from `from` to `to`; `seed` is Kotlin's `spatialSeed("hypha\u0000" + id)`.
pub fn hypha_points(seed: i32, from: P3, to: P3) -> Vec<P3> {
    let direction = unit(sub(to, from));
    if direction == ORIGIN {
        return vec![from, to];
    }
    let reference = if direction[1].abs() < 0.8 {
        [0.0, 1.0, 0.0]
    } else {
        [1.0, 0.0, 0.0]
    };
    let a = unit(cross(direction, reference));
    let b = unit(cross(direction, a));
    let phase = KotlinRandom::new(seed).next_float() * 2.0 * PI;
    // Kotlin `minOf(Float, Float)` is `Math.min`: NaN in either gives NaN.
    let reach = length(sub(to, from)) * 0.17;
    let amplitude = if reach.is_nan() {
        f32::NAN
    } else {
        reach.min(0.55)
    };
    (0..=12)
        .map(|i| {
            if i == 0 {
                from
            } else if i == 12 {
                to
            } else {
                let t = i as f32 / 12.0;
                let envelope = sinf(PI * t) * amplitude;
                let along = add(from, scale(sub(to, from), t));
                let bent = add(along, scale(a, sinf(phase + t * 5.0) * envelope));
                add(bent, scale(b, cosf(phase + t * 7.0) * envelope * 0.55))
            }
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_strand_with_no_length_is_its_two_ends() {
        let p = [1.0, 2.0, 3.0];
        assert_eq!(hypha_points(5, p, p), vec![p, p]);
    }

    #[test]
    fn a_strand_has_thirteen_points_and_stays_attached() {
        let (from, to) = ([0.0, 0.0, 0.0], [8.0, 1.0, -2.0]);
        let pts = hypha_points(99, from, to);
        assert_eq!(pts.len(), 13);
        assert_eq!(pts[0], from);
        assert_eq!(pts[12], to);
    }
}
