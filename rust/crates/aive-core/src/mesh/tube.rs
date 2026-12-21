//! Kotlin `SpatialMeshBuilder.tube` in full: one ring frame carried along a curve, with the options the creatures use
//! (a colour or material that changes along it, a radius that changes around it, a lateral offset, normals taken from the
//! surface, and the rings handed back).

use super::{
    add, cosf, cross, dot, finite, length, scale, sinf, sub, unit, Material, Pen, Sample,
    VertexSink, ORIGIN, P3,
};
use std::f32::consts::PI;

fn one(_: f32) -> f32 {
    1.0
}

/// A tube to build: its path, radius, colour and sides, and the optional per-ring and per-side shaping.
///
/// Every closure is Kotlin's: `tint_at(u)` and `material_at(u)` take the position along the path (`0..1`),
/// `radial_shape(ring, angle)` the factor on the radius at an angle round a ring, `radial_tint(ring, side)` a colour
/// for one point, `lateral_offset(ring)` the shift of a ring's centre, `profile(u)` the radius along the path.
#[derive(Clone, Copy)]
pub struct Tube<'a> {
    points: &'a [P3],
    width: f32,
    color: P3,
    sides: usize,
    material: Option<Material>,
    tint_at: Option<&'a dyn Fn(f32) -> P3>,
    follow_profile_normals: bool,
    radial_shape: Option<&'a dyn Fn(usize, f32) -> f32>,
    lateral_offset: Option<&'a dyn Fn(usize) -> P3>,
    radial_tint: Option<&'a dyn Fn(usize, usize) -> P3>,
    material_at: Option<&'a dyn Fn(f32) -> Material>,
    thinnable: bool,
    profile: &'a dyn Fn(f32) -> f32,
}

impl std::fmt::Debug for Tube<'_> {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("Tube")
            .field("points", &self.points.len())
            .field("width", &self.width)
            .field("sides", &self.sides)
            .finish_non_exhaustive()
    }
}

impl<'a> Tube<'a> {
    /// A tube along `points` of radius `width` and `sides` sides, with no shaping.
    pub fn new(points: &'a [P3], width: f32, color: P3, sides: usize) -> Self {
        Self {
            points,
            width,
            color,
            sides,
            material: None,
            tint_at: None,
            follow_profile_normals: false,
            radial_shape: None,
            lateral_offset: None,
            radial_tint: None,
            material_at: None,
            thinnable: true,
            profile: &one,
        }
    }

    /// The material of the whole tube (else the pen's).
    pub fn material(mut self, material: Material) -> Self {
        self.material = Some(material);
        self
    }

    /// A colour that changes along the path.
    pub fn tint_at(mut self, f: &'a dyn Fn(f32) -> P3) -> Self {
        self.tint_at = Some(f);
        self
    }

    /// Normals taken from the displaced surface rather than from the ring.
    pub fn follow_profile_normals(mut self) -> Self {
        self.follow_profile_normals = true;
        self
    }

    /// A factor on the radius that changes round each ring.
    pub fn radial_shape(mut self, f: &'a dyn Fn(usize, f32) -> f32) -> Self {
        self.radial_shape = Some(f);
        self
    }

    /// A shift of each ring's centre.
    pub fn lateral_offset(mut self, f: &'a dyn Fn(usize) -> P3) -> Self {
        self.lateral_offset = Some(f);
        self
    }

    /// A colour for each point of each ring.
    pub fn radial_tint(mut self, f: &'a dyn Fn(usize, usize) -> P3) -> Self {
        self.radial_tint = Some(f);
        self
    }

    /// A material that changes along the path.
    pub fn material_at(mut self, f: &'a dyn Fn(f32) -> Material) -> Self {
        self.material_at = Some(f);
        self
    }

    /// The caller reads the returned rings by index or joins them to another tube's: this tube is never thinned.
    pub fn not_thinnable(mut self) -> Self {
        self.thinnable = false;
        self
    }

    /// The radius along the path.
    pub fn profile(mut self, f: &'a dyn Fn(f32) -> f32) -> Self {
        self.profile = f;
        self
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

/// The rings of Kotlin's `SpatialMeshBuilder.tube`: the points that are kept (when `thin`, every `keep_every`-th and the last once
/// there are more than eight; finite ones, none a hair from the one before) with the frame carried along them. The centres are the
/// points themselves; a lateral offset, if the tube has one, is added by the caller.
pub(crate) fn ring_frames(points: &[P3], keep_every: usize, thin: bool) -> Vec<Frame> {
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
        let tangent_sum = unit(add(incoming, outgoing));
        let tangent = if tangent_sum == ORIGIN {
            outgoing
        } else {
            tangent_sum
        };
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
        frames.push(Frame {
            center: p,
            right,
            up: cross(right, tangent),
        });
    }
    frames
}

/// The rings of a decorative tube (see [`ring_frames`]), thinned when `keep_every` is more than one, with Kotlin's `p + Origin` on
/// each centre.
pub fn tube_frames(points: &[P3], keep_every: usize) -> Vec<Frame> {
    let mut frames = ring_frames(points, keep_every, keep_every > 1);
    for f in &mut frames {
        f.center = add(f.center, ORIGIN);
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

impl Pen {
    /// Builds `t` into `sink` and returns its rings (empty when there is no tube to build).
    ///
    /// `keep_every` is the builder's detail (1, 2 or 3): a decorative tube (no per-ring shape, tint or material, none of
    /// its rings read back) keeps every `keep_every`th point, and fewer sides if it has many.
    pub fn tube_with(
        &self,
        sink: &mut VertexSink,
        keep_every: usize,
        t: &Tube<'_>,
    ) -> Vec<Vec<Sample>> {
        let width = t.width;
        if width <= 0.0 || !width.is_finite() {
            return Vec::new();
        }
        let thin = t.thinnable
            && keep_every > 1
            && t.radial_shape.is_none()
            && t.radial_tint.is_none()
            && t.material_at.is_none()
            && t.lateral_offset.is_none()
            && !t.follow_profile_normals;
        let sides = if thin && t.sides > 6 {
            (t.sides / 2).max(5)
        } else {
            t.sides
        };
        let frames = ring_frames(t.points, keep_every, thin);
        if frames.len() < 2 {
            return Vec::new();
        }
        let last = frames.len() - 1;
        // The angles round a ring are the same for every ring: their sines and cosines are taken once, not once a ring.
        let angles: Vec<(f32, f32, f32)> = (0..sides)
            .map(|j| {
                let angle = 2.0 * PI * j as f32 / sides as f32;
                (angle, cosf(angle), sinf(angle))
            })
            .collect();
        let mut samples: Vec<Vec<Sample>> = Vec::with_capacity(frames.len());
        for (i, frame) in frames.iter().enumerate() {
            let (right, up) = (frame.right, frame.up);
            // Kotlin adds the lateral offset, or the origin: `p + Origin` turns a -0 into +0.
            let center = add(frame.center, t.lateral_offset.map_or(ORIGIN, |f| f(i)));
            let u = i as f32 / last as f32;
            // The radius along the path does not change round the ring.
            let along = t.width * (t.profile)(u);
            let mut ring = Vec::with_capacity(sides);
            for (j, &(angle, cos, sin)) in angles.iter().enumerate() {
                let n = [
                    right[0] * cos + up[0] * sin,
                    right[1] * cos + up[1] * sin,
                    right[2] * cos + up[2] * sin,
                ];
                let radius = t.radial_shape.map_or(along, |f| along * f(i, angle));
                let tint = t
                    .radial_tint
                    .map(|f| f(i, j))
                    .or_else(|| t.tint_at.map(|f| f(u)));
                ring.push(Sample {
                    p: [
                        center[0] + n[0] * radius,
                        center[1] + n[1] * radius,
                        center[2] + n[2] * radius,
                    ],
                    n,
                    tint,
                    material: t.material_at.map(|f| f(u)),
                });
            }
            samples.push(ring);
        }
        let rings = if t.follow_profile_normals {
            let count = samples.len();
            let mut out = Vec::with_capacity(count);
            for (i, ring) in samples.iter().enumerate() {
                let previous = &samples[i.saturating_sub(1)];
                let next = &samples[(i + 1).min(count - 1)];
                let mut shaped = Vec::with_capacity(sides);
                for (j, &sample) in ring.iter().enumerate() {
                    let along = sub(next[j].p, previous[j].p);
                    let around = sub(ring[(j + 1) % sides].p, ring[(j + sides - 1) % sides].p);
                    let normal = unit(cross(around, along));
                    shaped.push(if normal == ORIGIN {
                        sample
                    } else if dot(normal, sample.n) < 0.0 {
                        Sample {
                            n: scale(normal, -1.0),
                            ..sample
                        }
                    } else {
                        Sample {
                            n: normal,
                            ..sample
                        }
                    });
                }
                out.push(shaped);
            }
            out
        } else {
            samples
        };
        sink.reserve(rings.len().saturating_sub(1) * sides * 6);
        for i in 1..rings.len() {
            for j in 0..sides {
                let k = (j + 1) % sides;
                let (a, b, c, d) = (rings[i - 1][j], rings[i][j], rings[i][k], rings[i - 1][k]);
                self.triangle(sink, [a, b, c], t.color, t.material);
                self.triangle(sink, [a, c, d], t.color, t.material);
            }
        }
        rings
    }
}
