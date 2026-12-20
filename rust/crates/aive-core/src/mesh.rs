//! The world's mesh, in Rust: the vertex format and the tube/speck primitives of Kotlin's
//! `SpatialMeshBuilder` (`shared/.../SpatialHiveMesh.kt`), and the memory network's mycelium
//! built from them ([`mycelium`]).
//!
//! The Kotlin builder allocates a `SpatialPoint`, a `Sample` and several lists for every vertex,
//! which is most of the cost of rebuilding the world. Here a vertex is sixteen floats written into
//! a chunk. The arithmetic follows Kotlin's operation order in `f32`, so the vertices agree with
//! the Kotlin oracle to within the tolerance in `docs/RUST-FLOAT-PARITY.md` (the one place the two
//! may differ is `sin`/`cos` of large arguments through `substrate_noise`).

pub mod antagonist;
pub mod hypha;
pub mod mycelium;
pub mod sphere;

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

/// Kotlin `Float.sin`/`cos`: the double function, rounded to `f32`.
pub(crate) fn sinf(x: f32) -> f32 {
    f64::from(x).sin() as f32
}

pub(crate) fn cosf(x: f32) -> f32 {
    f64::from(x).cos() as f32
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

    fn vertex(&mut self, v: [f32; VERTEX_FLOATS]) {
        if self
            .chunks
            .last()
            .is_none_or(|c| c.len() + VERTEX_FLOATS > CHUNK_FLOATS)
        {
            self.chunks
                .push(Vec::with_capacity(if self.chunks.is_empty() {
                    4_096
                } else {
                    CHUNK_FLOATS
                }));
        }
        if let Some(c) = self.chunks.last_mut() {
            c.extend_from_slice(&v);
        }
        self.floats += VERTEX_FLOATS;
    }
}

/// One ring of a tube: where it is and the two directions its points run along (`right` and `up`, at right angles to the tube).
#[derive(Clone, Copy, Debug)]
pub struct Frame {
    /// The ring's centre.
    pub center: P3,
    /// Direction of the ring's angle 0.
    pub right: P3,
    /// Direction of the ring's angle a quarter turn on.
    pub up: P3,
}

/// The rings of Kotlin's `SpatialMeshBuilder.tube` (a decorative tube): the points that are kept (every `keep_every`-th and the last once
/// there are more than eight, finite ones, none a hair from the one before) with the frame carried along them.
pub fn tube_frames(points: &[P3], keep_every: usize) -> Vec<Frame> {
    let thin = keep_every > 1;
    let last_source = points.len().saturating_sub(1);
    let mut path: Vec<P3> = Vec::with_capacity(points.len());
    for (i, &p) in points.iter().enumerate() {
        if thin && points.len() > 8 && !(i % keep_every == 0 || i == last_source) {
            continue;
        }
        if finite(p)
            && path
                .last()
                .is_none_or(|&prev| length(sub(p, prev)) > 0.000_01)
        {
            path.push(p);
        }
    }
    if path.len() < 2 {
        return Vec::new();
    }
    let last = path.len() - 1;
    let mut right = ORIGIN;
    let mut frames = Vec::with_capacity(path.len());
    for (i, &p) in path.iter().enumerate() {
        let incoming = if i > 0 {
            unit(sub(p, path[i - 1]))
        } else {
            ORIGIN
        };
        let outgoing = if i < last {
            unit(sub(path[i + 1], p))
        } else {
            ORIGIN
        };
        let t = unit(add(incoming, outgoing));
        let tangent = if t == ORIGIN { outgoing } else { t };
        let projected = unit(sub(right, scale(tangent, dot(right, tangent))));
        right = if projected != ORIGIN {
            projected
        } else {
            unit(cross(
                tangent,
                if tangent[1].abs() > 0.9 {
                    [1.0, 0.0, 0.0]
                } else {
                    [0.0, 1.0, 0.0]
                },
            ))
        };
        let up = cross(right, tangent);
        // Kotlin adds the lateral offset, here none: `p + Origin`, which turns a -0 into +0.
        frames.push(Frame {
            center: add(p, ORIGIN),
            right,
            up,
        });
    }
    frames
}

/// Floats in one tube segment, as an instance: the near ring's centre, radius, right and up, then the far ring's, each of the six a
/// `vec4` (`SPATIAL_VERTEX_SHADER`'s `iSeg0` to `iSeg5`: the centre and radius, the right, the up, three floats and a spare).
pub const SEGMENT_FLOATS: usize = 24;

/// A decorative tube as segments: for each pair of neighbouring rings, [`SEGMENT_FLOATS`] floats pushed onto `out`. The renderer draws a
/// three-sided prism template for each, each of its vertices at `centre + (right * cos a + up * sin a) * radius` of its ring, which is
/// the vertex `Pen::tube` would have written, from a tenth of the memory. `profile` is the tube's radius along it (`0..1` along the path).
pub fn tube_segments(
    points: &[P3],
    width: f32,
    keep_every: usize,
    profile: impl Fn(f32) -> f32,
    out: &mut Vec<f32>,
) {
    if width <= 0.0 || !width.is_finite() {
        return;
    }
    let frames = tube_frames(points, keep_every);
    if frames.len() < 2 {
        return;
    }
    let last = frames.len() - 1;
    let radius = |i: usize| width * profile(i as f32 / last as f32) * 1.0;
    for i in 1..frames.len() {
        let (a, b) = (frames[i - 1], frames[i]);
        for (frame, r) in [(a, radius(i - 1)), (b, radius(i))] {
            out.extend_from_slice(&[frame.center[0], frame.center[1], frame.center[2], r]);
            out.extend_from_slice(&[frame.right[0], frame.right[1], frame.right[2], 0.0]);
            out.extend_from_slice(&[frame.up[0], frame.up[1], frame.up[2], 0.0]);
        }
    }
}

/// One point on a ring of a tube, or an end of a speck: where it is and which way it faces.
#[derive(Clone, Copy)]
struct Sample {
    p: P3,
    n: P3,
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
    fn triangle(&self, sink: &mut VertexSink, a: Sample, b: Sample, c: Sample, color: P3) {
        for s in [a, b, c] {
            // Null in Kotlin for cords: the vertex itself.
            let anchor = self.anchor.unwrap_or(s.p);
            sink.vertex([
                s.p[0],
                s.p[1],
                s.p[2],
                s.n[0],
                s.n[1],
                s.n[2],
                color[0],
                color[1],
                color[2],
                anchor[0],
                anchor[1],
                anchor[2],
                self.optical_multiplier,
                self.material.roughness,
                self.material.transmission,
                self.material.emission,
            ]);
        }
    }

    /// Kotlin `SpatialMeshBuilder.tube` for a decorative tube: no per-ring shape, tint or material.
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
        if width <= 0.0 || !width.is_finite() {
            return;
        }
        let thin = keep_every > 1;
        let sides = if thin && sides > 6 {
            (sides / 2).max(5)
        } else {
            sides
        };
        let frames = tube_frames(points, keep_every);
        if frames.len() < 2 {
            return;
        }
        let last = frames.len() - 1;
        let mut rings: Vec<Vec<Sample>> = Vec::with_capacity(frames.len());
        for (i, frame) in frames.iter().enumerate() {
            let (center, right, up) = (frame.center, frame.right, frame.up);
            let u = i as f32 / last as f32;
            let mut ring = Vec::with_capacity(sides);
            for j in 0..sides {
                let angle = 2.0 * PI * j as f32 / sides as f32;
                let n = add(scale(right, cosf(angle)), scale(up, sinf(angle)));
                ring.push(Sample {
                    p: add(center, scale(n, width * profile(u) * 1.0)),
                    n,
                });
            }
            rings.push(ring);
        }
        for i in 1..rings.len() {
            for j in 0..sides {
                let k = (j + 1) % sides;
                let (a, b, c, d) = (rings[i - 1][j], rings[i][j], rings[i][k], rings[i - 1][k]);
                self.triangle(sink, a, b, c, color);
                self.triangle(sink, a, c, d, color);
            }
        }
    }

    /// Kotlin `speck`: a small octahedron of light.
    pub fn speck(&self, sink: &mut VertexSink, c: P3, r: f32, color: P3) {
        let top = Sample {
            p: add(c, [0.0, r, 0.0]),
            n: [0.0, 1.0, 0.0],
        };
        let bottom = Sample {
            p: add(c, [0.0, -r, 0.0]),
            n: [0.0, -1.0, 0.0],
        };
        let ring: Vec<Sample> = (0..4)
            .map(|k| {
                let a = PI / 2.0 * k as f32;
                let d = [cosf(a), 0.0, sinf(a)];
                Sample {
                    p: add(c, scale(d, r)),
                    n: d,
                }
            })
            .collect();
        for k in 0..4 {
            let a = ring[k];
            let b = ring[(k + 1) % 4];
            self.triangle(sink, top, a, b, color);
            self.triangle(sink, bottom, b, a, color);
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
