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
        let points = t.points;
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
        let mut samples: Vec<Vec<Sample>> = Vec::with_capacity(path.len());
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
            let up = cross(right, tangent);
            // Kotlin adds the lateral offset, or the origin: `p + Origin` turns a -0 into +0.
            let center = add(p, t.lateral_offset.map_or(ORIGIN, |f| f(i)));
            let u = i as f32 / last as f32;
            let mut ring = Vec::with_capacity(sides);
            for j in 0..sides {
                let angle = 2.0 * PI * j as f32 / sides as f32;
                let n = add(scale(right, cosf(angle)), scale(up, sinf(angle)));
                let radial = t.radial_shape.map_or(1.0, |f| f(i, angle));
                let tint = t
                    .radial_tint
                    .map(|f| f(i, j))
                    .or_else(|| t.tint_at.map(|f| f(u)));
                ring.push(Sample {
                    p: add(center, scale(n, width * (t.profile)(u) * radial)),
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
