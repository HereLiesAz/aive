//! The near biosphere's layout: Kotlin `substrateLayout` (`SpatialSubstrate.kt`), the cells of the three zones around the colony, spread
//! through the volume and kept clear of every real body. Deterministic from the launch seed. The layout is a few dozen cells, so unlike the
//! meshes it crosses the boundary as one flat list of floats.

use super::{add, cosf, length, powf, scale, sinf, sqrtf, sub, substrate_noise, P3};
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

/// Kotlin `SpatialQuality`, in its enum order (`Lean`, `Balanced`, `Cinematic`).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Quality {
    /// Kotlin `SpatialQuality.Lean`.
    Lean,
    /// Kotlin `SpatialQuality.Balanced`.
    Balanced,
    /// Kotlin `SpatialQuality.Cinematic`.
    Cinematic,
}

impl Quality {
    /// The ordinal Kotlin sends (`0` Lean, `1` Balanced, `2` Cinematic); anything else is `None`.
    pub fn from_ordinal(ordinal: i32) -> Option<Self> {
        match ordinal {
            0 => Some(Self::Lean),
            1 => Some(Self::Balanced),
            2 => Some(Self::Cinematic),
            _ => None,
        }
    }
}

/// Kotlin `DEEP_HUES.size` and `BOKEH_COLORS.size`.
const HUES: usize = 10;

/// Kotlin `(x).toInt().coerceIn(0, max)`.
fn index(x: f32, max: usize) -> usize {
    (x as i32).clamp(0, max as i32) as usize
}

/// Kotlin `DeepPocket`: a place where most of what hangs is the same few things.
#[derive(Clone, Debug, PartialEq)]
pub struct Pocket {
    /// Its middle.
    pub center: P3,
    /// Its radius.
    pub radius: f32,
    /// The hues most of it takes.
    pub hues: Vec<usize>,
    /// The body families most of it takes.
    pub families: Vec<usize>,
    /// How big the things in it are, relatively.
    pub size_scale: f32,
}

/// Kotlin `DeepVoid`: a great hollow with very little in it.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Void {
    /// Its middle.
    pub center: P3,
    /// Its radius.
    pub radius: f32,
}

/// Kotlin `DeepField`: how the deep water is arranged.
#[derive(Clone, Debug, PartialEq)]
pub struct Field {
    /// The nine pockets.
    pub pockets: Vec<Pocket>,
    /// The three hollows.
    pub voids: Vec<Void>,
}

impl Field {
    /// Kotlin `DeepField.inVoid`.
    pub fn in_void(&self, p: P3) -> bool {
        self.voids
            .iter()
            .any(|v| length(sub(v.center, p)) < v.radius)
    }
}

/// Kotlin `deepField(launchSeed)`.
pub fn field(launch_seed: i32) -> Field {
    let salt = launch_seed & 0xFFFF;
    let n = |k: i32| {
        substrate_noise(
            k.wrapping_mul(37)
                .wrapping_add(salt.wrapping_mul(11))
                .wrapping_add(5),
        )
    };
    let spot = |k: i32, min_r: f32, max_r: f32| -> P3 {
        let y = 2.0 * n(k) - 1.0;
        let theta = 2.0 * PI * n(k + 1);
        let r = min_r + (max_r - min_r) * n(k + 2);
        let radial = sqrtf(1.0 - y * y);
        [radial * cosf(theta) * r, y * r, radial * sinf(theta) * r]
    };
    let pockets = (0..9)
        .map(|i| {
            let k = 100 + i * 10;
            let first = index(n(k + 3) * HUES as f32, HUES - 1);
            let second = (first + 1 + index(n(k + 4) * (HUES - 1) as f32, HUES - 2)) % HUES;
            let family = index(n(k + 5) * 4.0, 3);
            Pocket {
                center: spot(k, 13.0, 32.0),
                radius: 4.5 + 5.5 * n(k + 6),
                hues: vec![first, second],
                families: if n(k + 7) < 0.4 {
                    vec![family, (family + 2) % 4]
                } else {
                    vec![family]
                },
                size_scale: 0.6 + 1.0 * n(k + 8),
            }
        })
        .collect();
    let voids = (0..3)
        .map(|i| {
            let k = 400 + i * 10;
            let radius = 9.0 + 6.0 * n(k + 3);
            Void {
                center: spot(k, radius + 9.0, 36.0),
                radius,
            }
        })
        .collect();
    Field { pockets, voids }
}

/// Kotlin `substrateDeepLayout(exclusions, launchSeed, quality)`: many cells far out, mixed overall, in pockets of the same few things
/// and around a few hollows. Ids start past the near cells'; a pocket's body family is the id modulo four.
pub fn deep_layout(exclusions: &[P3], launch_seed: i32, quality: Quality) -> Vec<Cell> {
    let want: usize = match quality {
        Quality::Cinematic => 180,
        Quality::Lean => 48,
        Quality::Balanced => 120,
    };
    let salt = launch_seed & 0xFFFF;
    let field = field(launch_seed);
    let mut cells = Vec::new();
    let mut attempt = 0_usize;
    while cells.len() < want && attempt < want * 6 {
        let i = attempt as i32;
        attempt += 1;
        let n = |k: i32| {
            substrate_noise(
                (1000 + i)
                    .wrapping_mul(7)
                    .wrapping_add(k)
                    .wrapping_add(salt.wrapping_mul(13)),
            )
        };
        let clustered = n(1) < 0.62;
        let pocket = if clustered {
            Some(&field.pockets[index(n(2) * field.pockets.len() as f32, field.pockets.len() - 1)])
        } else {
            None
        };
        let position = if let Some(pocket) = pocket {
            // Three uniforms summed lean toward the middle of the pocket, so it is dense there and thins at the edge.
            let dx = (n(3) + n(4) + n(5) - 1.5) / 1.5;
            let dy = (n(6) + n(7) + n(8) - 1.5) / 1.5;
            let dz = (n(9) + n(10) + n(11) - 1.5) / 1.5;
            add(pocket.center, scale([dx, dy, dz], pocket.radius))
        } else {
            let y = 2.0 * n(12) - 1.0;
            let theta = 2.0 * PI * n(13);
            let r = 11.0 + 24.0 * powf(n(14), 0.8);
            let radial = sqrtf(1.0 - y * y);
            [radial * cosf(theta) * r, y * r, radial * sinf(theta) * r]
        };
        let distance = length(position);
        if !(10.5..=38.0).contains(&distance) {
            continue;
        }
        if field.in_void(position) && n(15) < 0.93 {
            continue;
        }
        let dialect = pocket.is_some() && n(16) < 0.8;
        let hue = match pocket {
            Some(p) if dialect => p.hues[index(n(17) * p.hues.len() as f32, p.hues.len() - 1)],
            _ => index(n(18) * HUES as f32, HUES - 1),
        };
        let family = match pocket {
            Some(p) if dialect => {
                p.families[index(n(19) * p.families.len() as f32, p.families.len() - 1)]
            }
            _ => index(n(20) * 4.0, 3),
        };
        let key = 1000 + i * 4 + family as i32;
        // Bigger with distance, so what is far still reads as a body and not a speck; the ones in a pocket are alike in size.
        let spread = (0.5 + 2.2 * powf(n(21), 1.8)) * (0.7 + distance / 28.0);
        let size = match pocket {
            Some(p) if dialect => spread * (0.3 + 0.7 * p.size_scale),
            _ => spread,
        };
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
            hue: hue as i32,
        });
    }
    cells
}

/// Kotlin `SubstrateBokeh`: a soft round light out of focus.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Bokeh {
    /// Where it hangs.
    pub position: P3,
    /// How big.
    pub radius: f32,
    /// An index into the bokeh colours.
    pub hue: i32,
    /// How brightly it burns (1 is the hue as it is).
    pub glow: f32,
}

/// Floats one disc takes on the wire: x, y, z, radius, hue, glow.
pub const BOKEH_FLOATS: usize = 6;

/// Kotlin `substrateBokeh(quality, launchSeed)`: large defocused discs, gathered in the pockets and out of the hollows.
pub fn bokeh(quality: Quality, launch_seed: i32) -> Vec<Bokeh> {
    let want: usize = match quality {
        Quality::Cinematic => 110,
        Quality::Lean => 24,
        Quality::Balanced => 70,
    };
    let salt = launch_seed & 0xFFFF;
    let field = field(launch_seed);
    let mut discs = Vec::new();
    let mut attempt = 0_usize;
    while discs.len() < want && attempt < want * 6 {
        let i = attempt as i32;
        attempt += 1;
        let key = 7100_i32.wrapping_add(i.wrapping_mul(23)).wrapping_add(salt);
        let n = |k: i32| substrate_noise(key.wrapping_add(k));
        let pocket = if n(5) < 0.55 {
            Some(&field.pockets[index(n(6) * field.pockets.len() as f32, field.pockets.len() - 1)])
        } else {
            None
        };
        let position = if let Some(pocket) = pocket {
            add(
                pocket.center,
                scale(
                    [n(7) + n(8) - 1.0, n(9) + n(10) - 1.0, n(11) + n(12) - 1.0],
                    pocket.radius * 1.3,
                ),
            )
        } else {
            [
                (n(0) - 0.5) * 56.0,
                (n(1) - 0.5) * 34.0,
                (n(2) - 0.5) * 56.0,
            ]
        };
        if field.in_void(position) && n(13) < 0.96 {
            continue;
        }
        let hue = match pocket {
            Some(p) if n(14) < 0.8 => {
                p.hues[index(n(15) * p.hues.len() as f32, p.hues.len() - 1)] % HUES
            }
            _ => index(n(4) * HUES as f32, HUES - 1),
        };
        // Most are dim, as the far lights of the references are; a few burn well past the colour they are.
        discs.push(Bokeh {
            position,
            radius: 0.3 + 0.9 * powf(n(3), 1.6),
            hue: hue as i32,
            glow: 0.5 + 1.2 * powf(n(16), 2.2),
        });
    }
    discs
}

/// A bokeh list as the boundary carries it: [`BOKEH_FLOATS`] floats a disc (x, y, z, radius, hue, glow; the hue exactly, as a float).
pub fn flatten_bokeh(discs: &[Bokeh]) -> Vec<f32> {
    let mut out = Vec::with_capacity(discs.len() * BOKEH_FLOATS);
    for d in discs {
        out.extend_from_slice(&[
            d.position[0],
            d.position[1],
            d.position[2],
            d.radius,
            d.hue as f32,
            d.glow,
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

    #[test]
    fn the_deep_field_is_many_far_cells_and_the_bokeh_many_discs() {
        let deep = deep_layout(&[], 5, Quality::Balanced);
        assert!((100..=120).contains(&deep.len()), "{}", deep.len());
        assert!(deep_layout(&[], 5, Quality::Cinematic).len() > deep.len());
        assert_eq!(deep, deep_layout(&[], 5, Quality::Balanced));
        assert!(deep.iter().all(|c| length(c.position) >= 10.0));
        let real = [[14.0, 2.0, 3.0]];
        for c in deep_layout(&real, 5, Quality::Balanced) {
            assert!(length(sub(real[0], c.position)) >= 1.05 + c.size);
        }
        let discs = bokeh(Quality::Balanced, 5);
        assert!(discs.len() >= 60);
        assert_eq!(discs, bokeh(Quality::Balanced, 5));
        assert_eq!(flatten_bokeh(&discs).len(), discs.len() * BOKEH_FLOATS);
        assert_eq!(Quality::from_ordinal(2), Some(Quality::Cinematic));
        assert_eq!(Quality::from_ordinal(3), None);
    }
}
