//! The world's mesh, in Rust: the vertex format and the tube/speck primitives of Kotlin's
//! `SpatialMeshBuilder` (`shared/.../SpatialHiveMesh.kt`), and the memory network's mycelium
//! built from them ([`mycelium`]).
//!
//! The Kotlin builder allocates a `SpatialPoint`, a `Sample` and several lists for every vertex,
//! which is most of the cost of rebuilding the world. Here a vertex is sixteen floats written into
//! a chunk. The arithmetic follows Kotlin's operation order in `f32`, so the vertices agree with
//! the frozen fixtures recorded from Kotlin to within the tolerance in `docs/RUST-FLOAT-PARITY.md`
//! (the one place the two may differ is `sin`/`cos` of large arguments through `substrate_noise`).

pub mod agent;
pub mod agent_body;
pub mod antagonist;
pub mod beads;
pub mod builder;
pub mod cords;
pub mod hypha;
pub mod mycelium;
pub mod parts;
pub mod plumed;
pub mod queen;
pub mod sphere;
pub mod substrate;
pub mod tardigrade;
pub mod tube;
pub mod veins;

pub use builder::Builder;
pub use tube::{tube_frames, tube_segments, Frame, Tube, SEGMENT_FLOATS};

use std::f32::consts::PI;

/// Floats in one vertex (`SPATIAL_VERTEX_FLOATS`): position, normal, tint, optical anchor,
/// optical multiplier, roughness, transmission, emission.
pub const VERTEX_FLOATS: usize = 16;

/// Floats in one chunk of output: whole vertices, 4 MB (`FloatChunks.MAX_CHUNK_FLOATS`).
pub const CHUNK_FLOATS: usize = 1_048_576;

/// A point or direction in the world.
pub type P3 = [f32; 3];

pub(crate) const ORIGIN: P3 = [0.0, 0.0, 0.0];

pub(crate) fn add(a: P3, b: P3) -> P3 {
    [a[0] + b[0], a[1] + b[1], a[2] + b[2]]
}

pub(crate) fn sub(a: P3, b: P3) -> P3 {
    [a[0] - b[0], a[1] - b[1], a[2] - b[2]]
}

pub(crate) fn scale(a: P3, s: f32) -> P3 {
    [a[0] * s, a[1] * s, a[2] * s]
}

pub(crate) fn dot(a: P3, b: P3) -> f32 {
    a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
}

pub(crate) fn length(a: P3) -> f32 {
    (a[0] * a[0] + a[1] * a[1] + a[2] * a[2]).sqrt()
}

pub(crate) fn cross(a: P3, b: P3) -> P3 {
    [
        a[1] * b[2] - a[2] * b[1],
        a[2] * b[0] - a[0] * b[2],
        a[0] * b[1] - a[1] * b[0],
    ]
}

/// Kotlin `SpatialPoint.unit()`: the zero point when the length is under `.00001`.
pub(crate) fn unit(a: P3) -> P3 {
    let l = length(a);
    if l > 0.000_01 {
        scale(a, 1.0 / l)
    } else {
        ORIGIN
    }
}

pub(crate) fn finite(a: P3) -> bool {
    a.iter().all(|v| v.is_finite())
}

/// Sine and cosine in `f32`, which the compiler can vectorise (de-Java'd: Kotlin took the double function and rounded it, so
/// these differ from the Kotlin goldens by an `f32` ulp or two).
pub(crate) fn sinf(x: f32) -> f32 {
    x.sin()
}

pub(crate) fn cosf(x: f32) -> f32 {
    x.cos()
}

/// `x` to the power `y` in `f32` (de-Java'd: was the double function rounded).
pub fn powf(x: f32, y: f32) -> f32 {
    x.powf(y)
}

/// `e` to the `x` in `f32` (de-Java'd: was the double function rounded).
pub fn expf(x: f32) -> f32 {
    x.exp()
}

/// `atan2` in `f32` (de-Java'd: was the double function rounded).
pub fn atan2f(y: f32, x: f32) -> f32 {
    y.atan2(x)
}

/// Square root in `f32`, correctly rounded as the double square root rounded to `f32` was.
pub fn sqrtf(x: f32) -> f32 {
    x.sqrt()
}

/// Kotlin `Float.roundToInt()` for the values the builders round: `Math.round`, which rounds halves up.
pub fn round_to_int(x: f32) -> i32 {
    (f64::from(x) + 0.5).floor() as i32
}

/// Kotlin `kotlin.math.round(Float)`: halves to even.
pub fn round_even(x: f32) -> f32 {
    x.round_ties_even()
}

/// Kotlin `a + (b - a) * t.coerceIn(0f, 1f)` (`mix` in the mesh builder).
pub fn mix(a: P3, b: P3, t: f32) -> P3 {
    add(a, scale(sub(b, a), t.clamp(0.0, 1.0)))
}

/// Kotlin `ease`: a smoothstep from `a` to `b`.
pub fn ease(a: f32, b: f32, x: f32) -> f32 {
    let t = ((x - a) / (b - a)).clamp(0.0, 1.0);
    t * t * (3.0 - 2.0 * t)
}

/// Kotlin `glowing`: a colour with its brightness scaled and no channel past full; what passes full spreads to the others.
pub fn glowing(color: P3, factor: f32) -> P3 {
    let raw = scale(color, factor);
    let over = kmax(0.0, kmax(raw[0], kmax(raw[1], raw[2])) - 1.0);
    [
        (raw[0] + over * 0.35).min(1.0),
        (raw[1] + over * 0.35).min(1.0),
        (raw[2] + over * 0.35).min(1.0),
    ]
}

/// Kotlin `catmullRom`: a smooth curve through `points`, `per_segment` samples between each pair.
pub fn catmull_rom(points: &[P3], per_segment: usize) -> Vec<P3> {
    if points.len() < 3 {
        return points.to_vec();
    }
    let mut out = Vec::with_capacity((points.len() - 1) * per_segment + 1);
    let last = points.len() - 1;
    for i in 0..last {
        let p0 = points[i.saturating_sub(1)];
        let p1 = points[i];
        let p2 = points[i + 1];
        let p3 = points[(i + 2).min(last)];
        for s in 0..per_segment {
            let t = s as f32 / per_segment as f32;
            let t2 = t * t;
            let t3 = t2 * t;
            let a = add(scale(p1, 2.0), scale(sub(p2, p0), t));
            let quad = sub(add(sub(scale(p0, 2.0), scale(p1, 5.0)), scale(p2, 4.0)), p3);
            let cubic = add(sub(sub(scale(p1, 3.0), p0), scale(p2, 3.0)), p3);
            out.push(scale(add(add(a, scale(quad, t2)), scale(cubic, t3)), 0.5));
        }
    }
    out.push(points[last]);
    out
}

/// How much of one body is built (`SpatialDetail`): everything, most of it, or a third of the decoration.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Detail {
    /// `Full`.
    Full,
    /// `Reduced`: a Lean world, or a crowd's less relevant bodies.
    Reduced,
    /// `Sparse`: a Lean crowd.
    Sparse,
}

impl Detail {
    /// Kotlin `keepEvery`: how many of a decorative tube's points are kept (all, every second, every third).
    pub fn keep_every(self) -> usize {
        match self {
            Detail::Sparse => 3,
            Detail::Reduced => 2,
            Detail::Full => 1,
        }
    }

    /// Kotlin `lean`.
    pub fn lean(self) -> bool {
        self != Detail::Full
    }

    /// Kotlin `sparse`.
    pub fn sparse(self) -> bool {
        self == Detail::Sparse
    }

    /// Kotlin `hairs(count)`: `count` hairs, or two thirds of them (Reduced) or a third (Sparse).
    pub fn hairs(self, count: usize) -> usize {
        match self {
            Detail::Sparse => count.div_ceil(3),
            Detail::Reduced => (count * 2).div_ceil(3),
            Detail::Full => count,
        }
    }
}

/// Kotlin `maxOf(Float, Float)` (`Math.max`): a NaN in either gives NaN.
pub(crate) fn kmax(a: f32, b: f32) -> f32 {
    if a.is_nan() || b.is_nan() {
        f32::NAN
    } else if a >= b {
        a
    } else {
        b
    }
}

/// Kotlin `Float.coerceAtLeast(minimum)`: a NaN stays a NaN.
pub fn at_least(x: f32, minimum: f32) -> f32 {
    if x < minimum {
        minimum
    } else {
        x
    }
}

/// Kotlin `Float.coerceAtMost(maximum)`: a NaN stays a NaN.
pub fn at_most(x: f32, maximum: f32) -> f32 {
    if x > maximum {
        maximum
    } else {
        x
    }
}

/// Kotlin `minOf(Float, Float)` (`Math.min`): a NaN in either gives NaN.
pub fn kmin(a: f32, b: f32) -> f32 {
    if a.is_nan() || b.is_nan() {
        f32::NAN
    } else if a <= b {
        a
    } else {
        b
    }
}

/// Kotlin `substrateNoise`: a hash of an integer to `0..1`, in double precision.
///
/// This is the one place the two languages' `sin` can matter: the product with 43758.5453 and
/// the fractional part magnify a last-bit difference in `sin`, so a seed may very rarely round to
/// a neighbouring `f32` (measured: 41 in 2,000,000 between the JVM's `Math.sin` and `StrictMath.sin`).
pub fn substrate_noise(seed: i32) -> f32 {
    let x = (f64::from(seed) * 999.0).sin() * 43_758.545_3;
    (x - x.floor()) as f32
}

/// How a surface looks to the shader: roughness, transmission, emission.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Material {
    /// Roughness.
    pub roughness: f32,
    /// Transmission.
    pub transmission: f32,
    /// Emission.
    pub emission: f32,
}

/// `SpatialMaterials.Mycelium`: roughness `SPATIAL_MYCELIUM_ROUGHNESS`, no transmission, a faint glow.
pub const MYCELIUM: Material = Material {
    roughness: 0.805,
    transmission: 0.0,
    emission: 0.05,
};

/// `SpatialMaterials.Solid`.
pub const SOLID: Material = Material {
    roughness: 0.58,
    transmission: 0.0,
    emission: 0.0,
};

/// `SpatialMaterials.Membrane`.
pub const MEMBRANE: Material = Material {
    roughness: 0.23,
    transmission: 0.72,
    emission: 0.0,
};

/// `SpatialMaterials.Tissue`.
pub const TISSUE: Material = Material {
    roughness: 0.27,
    transmission: 0.58,
    emission: 0.0,
};

/// `SpatialMaterials.NeuronSkin`.
pub const NEURON_SKIN: Material = Material {
    roughness: 0.17,
    transmission: 0.86,
    emission: 0.0,
};

/// `SpatialMaterials.PlumedSkin`.
pub const PLUMED_SKIN: Material = Material {
    roughness: 0.86,
    transmission: 0.08,
    emission: 0.0,
};

/// `SpatialMaterials.FixedHueHair`.
pub const FIXED_HUE_HAIR: Material = Material {
    roughness: 0.38,
    transmission: 0.0,
    emission: 1.05,
};

/// `SpatialMaterials.NeonHair`.
pub const NEON_HAIR: Material = Material {
    roughness: 0.38,
    transmission: 0.0,
    emission: 0.83,
};

/// `SpatialMaterials.Cornea`.
pub const CORNEA: Material = Material {
    roughness: 0.09,
    transmission: 0.16,
    emission: 0.0,
};

/// `SpatialMaterials.Iris`.
pub const IRIS: Material = Material {
    roughness: 0.12,
    transmission: 0.1,
    emission: 0.55,
};

/// `SpatialMaterials.Hair`.
pub const HAIR: Material = Material {
    roughness: 0.38,
    transmission: 0.22,
    emission: 0.0,
};

/// `SpatialMaterials.Organelle`.
pub const ORGANELLE: Material = Material {
    roughness: 0.29,
    transmission: 0.24,
    emission: 2.1,
};

/// `SpatialMaterials.Spore`.
pub const SPORE: Material = Material {
    roughness: 0.32,
    transmission: 0.32,
    emission: 0.35,
};

/// `SpatialMaterials.Catchlight`.
pub const CATCHLIGHT: Material = Material {
    roughness: 0.1,
    transmission: 0.0,
    emission: 1.6,
};

/// `SpatialMaterials.Veil`.
pub const VEIL: Material = Material {
    roughness: 0.21,
    transmission: 0.93,
    emission: 0.0,
};

/// `SpatialMaterials.Frill`.
pub const FRILL: Material = Material {
    roughness: 0.201,
    transmission: 0.93,
    emission: 0.0,
};

/// `SpatialMaterials.Armour`.
pub const ARMOUR: Material = Material {
    roughness: 0.19,
    transmission: 0.06,
    emission: 0.0,
};

/// `SpatialMaterials.Pore`.
pub const PORE: Material = Material {
    roughness: 0.42,
    transmission: 0.18,
    emission: 0.0,
};

/// Vertices written so far, in whole-vertex chunks of at most [`CHUNK_FLOATS`] floats.
#[derive(Debug, Default)]
pub struct VertexSink {
    chunks: Vec<Vec<f32>>,
    floats: usize,
}

impl VertexSink {
    /// An empty sink.
    pub fn new() -> Self {
        Self::default()
    }

    /// How many floats have been written.
    pub fn float_count(&self) -> usize {
        self.floats
    }

    /// How many vertices have been written.
    pub fn vertex_count(&self) -> usize {
        self.floats / VERTEX_FLOATS
    }

    /// The chunks, in order.
    pub fn chunks(&self) -> &[Vec<f32>] {
        &self.chunks
    }

    /// Every float in order, in one vector (a copy: for tests and small meshes).
    pub fn to_vec(&self) -> Vec<f32> {
        let mut out = Vec::with_capacity(self.floats);
        for c in &self.chunks {
            out.extend_from_slice(c);
        }
        out
    }

    /// Consumes the sink, leaving its chunks.
    pub fn into_chunks(self) -> Vec<Vec<f32>> {
        self.chunks
    }

    /// Makes room for `vertices` more vertices in the chunk being filled (as many as fit in it), so a builder that knows how many it
    /// will write does not grow the chunk by doubling and copying.
    pub(crate) fn reserve(&mut self, vertices: usize) {
        let want = (vertices * VERTEX_FLOATS).min(CHUNK_FLOATS);
        match self.chunks.last_mut() {
            Some(c) if c.len() + VERTEX_FLOATS <= CHUNK_FLOATS => {
                c.reserve_exact(
                    want.min(CHUNK_FLOATS - c.len())
                        .saturating_sub(c.capacity() - c.len()),
                );
            }
            _ => self.chunks.push(Vec::with_capacity(want.max(4_096))),
        }
    }

    #[inline]
    pub(crate) fn vertex(&mut self, v: [f32; VERTEX_FLOATS]) {
        if let Some(c) = self.chunks.last_mut() {
            if c.len() + VERTEX_FLOATS <= CHUNK_FLOATS {
                c.extend_from_slice(&v);
                self.floats += VERTEX_FLOATS;
                return;
            }
        }
        let mut c = Vec::with_capacity(if self.chunks.is_empty() {
            4_096
        } else {
            CHUNK_FLOATS
        });
        c.extend_from_slice(&v);
        self.chunks.push(c);
        self.floats += VERTEX_FLOATS;
    }
}

/// One point on a ring of a tube, or an end of a speck: where it is and which way it faces, and the colour and
/// material it carries instead of the triangle's (Kotlin's `Sample`).
#[derive(Clone, Copy, Debug)]
pub struct Sample {
    /// Where.
    pub p: P3,
    /// Which way it faces.
    pub n: P3,
    /// The colour of this point, if it has one of its own.
    pub tint: Option<P3>,
    /// The material of this point, if it has one of its own.
    pub material: Option<Material>,
}

impl Sample {
    /// A point with neither a colour nor a material of its own.
    pub fn new(p: P3, n: P3) -> Self {
        Self {
            p,
            n,
            tint: None,
            material: None,
        }
    }

    /// A point with a colour of its own.
    pub fn tinted(p: P3, n: P3, tint: P3) -> Self {
        Self {
            tint: Some(tint),
            ..Self::new(p, n)
        }
    }
}

/// What a builder carries between vertices (Kotlin's `opticalMultiplier` and the current material).
#[derive(Clone, Copy, Debug)]
pub struct Pen {
    /// How strongly the optics treat this geometry (`spatialBlurScale` of the element's blur).
    pub optical_multiplier: f32,
    /// The surface material.
    pub material: Material,
    /// The optical anchor of every vertex (Kotlin's `opticalAnchor`): a body's position, or `None` for the vertex itself.
    pub anchor: Option<P3>,
}

impl Pen {
    /// This pen with another surface material (Kotlin's `surfaceMaterial = ...`).
    pub fn with_material(self, material: Material) -> Self {
        Self { material, ..self }
    }

    /// Kotlin `triangle(a, b, c, color, material)`: each vertex takes its own colour and material if it has one, else
    /// `color` and `material` (the pen's surface material when `material` is `None`).
    pub fn triangle(
        &self,
        sink: &mut VertexSink,
        [a, b, c]: [Sample; 3],
        color: P3,
        material: Option<Material>,
    ) {
        let fallback = material.unwrap_or(self.material);
        for s in [a, b, c] {
            let tint = s.tint.unwrap_or(color);
            let m = s.material.unwrap_or(fallback);
            // Null in Kotlin for cords: the vertex itself.
            let anchor = self.anchor.unwrap_or(s.p);
            sink.vertex([
                s.p[0],
                s.p[1],
                s.p[2],
                s.n[0],
                s.n[1],
                s.n[2],
                tint[0],
                tint[1],
                tint[2],
                anchor[0],
                anchor[1],
                anchor[2],
                self.optical_multiplier,
                m.roughness,
                m.transmission,
                m.emission,
            ]);
        }
    }

    /// Kotlin `tube` for a decorative tube: no per-ring shape, tint or material of its own (see [`Tube`] for the rest).
    ///
    /// `keep_every` thins the points the way a Lean or crowded world does; `profile` is the tube's
    /// radius along it (`0..1` along the path).
    #[allow(clippy::too_many_arguments)]
    pub fn tube(
        &self,
        sink: &mut VertexSink,
        points: &[P3],
        width: f32,
        color: P3,
        sides: usize,
        keep_every: usize,
        profile: impl Fn(f32) -> f32,
    ) {
        self.tube_with(
            sink,
            keep_every,
            &Tube::new(points, width, color, sides).profile(&profile),
        );
    }

    /// Kotlin `speck`: a small octahedron of light.
    pub fn speck(&self, sink: &mut VertexSink, c: P3, r: f32, color: P3) {
        let top = Sample::new(add(c, [0.0, r, 0.0]), [0.0, 1.0, 0.0]);
        let bottom = Sample::new(add(c, [0.0, -r, 0.0]), [0.0, -1.0, 0.0]);
        let ring: Vec<Sample> = (0..4)
            .map(|k| {
                let a = PI / 2.0 * k as f32;
                let d = [cosf(a), 0.0, sinf(a)];
                Sample::new(add(c, scale(d, r)), d)
            })
            .collect();
        for k in 0..4 {
            let a = ring[k];
            let b = ring[(k + 1) % 4];
            self.triangle(sink, [top, a, b], color, None);
            self.triangle(sink, [bottom, b, a], color, None);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_tube_of_two_points_is_two_triangles_a_side() {
        let pen = Pen {
            optical_multiplier: 1.0,
            material: MYCELIUM,
            anchor: None,
        };
        let mut sink = VertexSink::new();
        pen.tube(
            &mut sink,
            &[[0.0, 0.0, 0.0], [0.0, 0.0, 1.0]],
            0.1,
            [1.0, 0.0, 0.0],
            3,
            1,
            |_| 1.0,
        );
        // Three sides, two triangles each, three vertices each.
        assert_eq!(sink.vertex_count(), 3 * 2 * 3);
        assert!(sink.to_vec().iter().all(|v| v.is_finite()));
    }

    #[test]
    fn a_speck_is_eight_triangles() {
        let pen = Pen {
            optical_multiplier: 1.0,
            material: MYCELIUM,
            anchor: None,
        };
        let mut sink = VertexSink::new();
        pen.speck(&mut sink, [1.0, 2.0, 3.0], 0.01, [0.5; 3]);
        assert_eq!(sink.vertex_count(), 24);
    }

    #[test]
    fn degenerate_tubes_write_nothing() {
        let pen = Pen {
            optical_multiplier: 1.0,
            material: MYCELIUM,
            anchor: None,
        };
        let mut sink = VertexSink::new();
        pen.tube(
            &mut sink,
            &[[0.0; 3], [0.0; 3]],
            0.1,
            [1.0; 3],
            3,
            1,
            |_| 1.0,
        );
        pen.tube(
            &mut sink,
            &[[0.0; 3], [1.0, 0.0, 0.0]],
            0.0,
            [1.0; 3],
            3,
            1,
            |_| 1.0,
        );
        pen.tube(
            &mut sink,
            &[[0.0; 3], [1.0, 0.0, 0.0]],
            f32::NAN,
            [1.0; 3],
            3,
            1,
            |_| 1.0,
        );
        pen.tube(
            &mut sink,
            &[[f32::NAN; 3], [1.0, 0.0, 0.0]],
            0.1,
            [1.0; 3],
            3,
            1,
            |_| 1.0,
        );
        assert_eq!(sink.vertex_count(), 0);
    }

    #[test]
    fn noise_is_in_unit_range_and_deterministic() {
        for seed in [-7, 0, 1, 12345, i32::MIN, i32::MAX] {
            let a = substrate_noise(seed);
            assert!((0.0..1.0).contains(&a));
            assert_eq!(a.to_bits(), substrate_noise(seed).to_bits());
        }
    }

    #[test]
    fn chunks_hold_whole_vertices() {
        let pen = Pen {
            optical_multiplier: 1.0,
            material: MYCELIUM,
            anchor: None,
        };
        let mut sink = VertexSink::new();
        for _ in 0..3_000 {
            pen.speck(&mut sink, [0.0; 3], 0.01, [1.0; 3]);
        }
        assert!(sink.chunks().len() >= 2);
        assert!(sink
            .chunks()
            .iter()
            .all(|c| c.len() % VERTEX_FLOATS == 0 && c.len() <= CHUNK_FLOATS));
        assert_eq!(sink.to_vec().len(), sink.float_count());
    }
}
