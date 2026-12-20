//! The near biosphere's layout: Kotlin `substrateLayout` (`SpatialSubstrate.kt`), the cells of the three zones around the colony, spread
//! through the volume and kept clear of every real body. Deterministic from the launch seed. The layout is a few dozen cells, so unlike the
//! meshes it crosses the boundary as one flat list of floats.

use super::{cosf, length, powf, sinf, sqrtf, sub, substrate_noise, P3};
use std::f32::consts::PI;

/// Kotlin `GOLDEN_ANGLE`.
pub const GOLDEN_ANGLE: f32 = 2.399_963;

/// Kotlin `SUBSTRATE_ZONES`: how many cells a zone has, and the radii it spans.
const ZONES: [(i32, f32, f32); 3] = [(19, 2.0, 4.8), (25, 4.8, 7.1), (24, 7.1, 10.5)];

/// Floats one cell takes on the wire: id, x, y, z, size, hue.
pub const CELL_FLOATS: usize = 6;

/// Kotlin `SubstrateCell`: where a cell hangs and how big it is. `hue` is `-1` for the near cells.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Cell {
    /// The cell's id (its place in the zones, with the skipped ones missing).
    pub id: i32,
    /// Where it is.
    pub position: P3,
    /// Its size.
    pub size: f32,
    /// An index into the deep hues, or `-1`.
    pub hue: i32,
}

/// Kotlin `substrateLayout(exclusions, launchSeed)`: cells spread through the volume, not on a shell, skipping any that would touch
/// something real in `exclusions`.
pub fn layout(exclusions: &[P3], launch_seed: i32) -> Vec<Cell> {
    let mut cells = Vec::new();
    let salt = launch_seed & 0xFFFF;
    let mut id = 0_i32;
    for (count, min, max) in ZONES {
        for i in 0..count {
            let key = id;
            id += 1;
            let y = 1.0 - 2.0 * (i as f32 + 0.5) / count as f32;
            let jitter = if salt != 0 {
                2.0 * PI * substrate_noise(salt)
                    + 0.8
                        * (substrate_noise(salt.wrapping_mul(31).wrapping_add(key).wrapping_add(7))
                            - 0.5)
            } else {
                0.0
            };
            let theta =
                key as f32 * GOLDEN_ANGLE + 0.38 * substrate_noise(key.wrapping_add(91)) + jitter;
            let along = if salt != 0 {
                substrate_noise(salt.wrapping_mul(17).wrapping_add(key).wrapping_add(411))
            } else {
                substrate_noise(key.wrapping_add(411))
            };
            let r = min + (max - min) * along;
            let radial = sqrtf(1.0 - y * y);
            let position = [radial * cosf(theta) * r, y * r, radial * sinf(theta) * r];
            let size = 0.12 + powf(substrate_noise(key.wrapping_add(712)), 1.7) * 0.40;
            if exclusions
                .iter()
                .any(|&e| length(sub(e, position)) < 1.05 + size)
            {
                continue;
            }
            cells.push(Cell {
                id: key,
                position,
                size,
                hue: -1,
            });
        }
    }
    cells
}

/// A layout as the boundary carries it: [`CELL_FLOATS`] floats a cell (id, x, y, z, size, hue; the id and hue exactly, as floats).
pub fn flatten(cells: &[Cell]) -> Vec<f32> {
    let mut out = Vec::with_capacity(cells.len() * CELL_FLOATS);
    for c in cells {
        out.extend_from_slice(&[
            c.id as f32,
            c.position[0],
            c.position[1],
            c.position[2],
            c.size,
            c.hue as f32,
        ]);
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_layout_is_deterministic_and_its_seed_matters() {
        assert_eq!(layout(&[], 7), layout(&[], 7));
        assert_ne!(layout(&[], 7), layout(&[], 8));
        let n = layout(&[], 0).len();
        assert!((40..=68).contains(&n), "{n} cells");
    }

    #[test]
    fn nothing_is_placed_on_a_real_body() {
        let real = [[0.0, 0.0, 0.0], [3.0, 1.0, -2.0], [-4.0, 0.5, 4.0]];
        let cells = layout(&real, 3);
        assert!(!cells.is_empty());
        for c in &cells {
            for e in real {
                assert!(length(sub(e, c.position)) >= 1.05 + c.size);
            }
        }
    }

    #[test]
    fn a_flat_layout_has_six_floats_a_cell() {
        let cells = layout(&[], 5);
        assert_eq!(flatten(&cells).len(), cells.len() * CELL_FLOATS);
    }
}
