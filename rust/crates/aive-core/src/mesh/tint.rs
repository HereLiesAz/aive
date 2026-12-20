//! A tube whose tint changes along it (Kotlin `tube(..., tintAt = ...)`), and the vertex write the sculpt-free creature
//! builders share. `Pen::tube` in the parent module is the same walk with one colour; this one gives every ring its own.

use super::{
    add, cosf, cross, dot, finite, length, scale, sinf, sub, unit, Pen, VertexSink, ORIGIN, P3,
};
use std::f32::consts::PI;

impl Pen {
    /// One vertex: where it is, which way it faces and its tint.
    pub(super) fn emit(&self, sink: &mut VertexSink, p: P3, n: P3, tint: P3) {
        let anchor = self.anchor.unwrap_or(p);
        sink.vertex([
            p[0],
            p[1],
            p[2],
            n[0],
            n[1],
            n[2],
            tint[0],
            tint[1],
            tint[2],
            anchor[0],
            anchor[1],
            anchor[2],
            self.optical_multiplier,
            self.material.roughness,
            self.material.transmission,
            self.material.emission,
        ]);
    }

    /// Kotlin `tube` with `tintAt`: the tint of each ring is `tint(i / last)`. Thinned like a decorative tube.
    #[allow(clippy::too_many_arguments)]
    pub fn tube_tinted(
        &self,
        sink: &mut VertexSink,
        points: &[P3],
        width: f32,
        sides: usize,
        keep_every: usize,
        tint: impl Fn(f32) -> P3,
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
            return;
        }
        let last = path.len() - 1;
        let mut right = ORIGIN;
        // (position, normal, tint) of every point of every ring.
        let mut rings: Vec<Vec<(P3, P3, P3)>> = Vec::with_capacity(path.len());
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
            let center = add(p, ORIGIN);
            let u = i as f32 / last as f32;
            let ring_tint = tint(u);
            let mut ring = Vec::with_capacity(sides);
            for j in 0..sides {
                let angle = 2.0 * PI * j as f32 / sides as f32;
                let n = add(scale(right, cosf(angle)), scale(up, sinf(angle)));
                ring.push((
                    add(center, scale(n, width * profile(u) * 1.0)),
                    n,
                    ring_tint,
                ));
            }
            rings.push(ring);
        }
        for i in 1..rings.len() {
            for j in 0..sides {
                let k = (j + 1) % sides;
                let (a, b, c, d) = (rings[i - 1][j], rings[i][j], rings[i][k], rings[i - 1][k]);
                for tri in [[a, b, c], [a, c, d]] {
                    for (p, n, ti) in tri {
                        self.emit(sink, p, n, ti);
                    }
                }
            }
        }
    }
}
