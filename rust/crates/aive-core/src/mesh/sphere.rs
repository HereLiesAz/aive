//! Kotlin `SpatialMeshBuilder.sphere` for a form that is not sculpted (`form` not `Nucleus`, `Creature` or
//! `ProgrammaticNeuron`) and has no stretch: a unit-direction latitude/longitude sphere, tinted by `color` alone.

use super::{add, cosf, scale, sinf, Pen, VertexSink, P3};
use std::f32::consts::PI;

/// The sculpted forms' warm underside is not applied to a plain sphere (`warm` is 0 and `grain` 1 in Kotlin); the
/// arithmetic is kept so a colour's own rounding is the same.
fn tint(color: P3) -> P3 {
    let warm = 0.0_f32;
    let rgb = [0.97_f32, 0.29, 0.105];
    let grain = 1.0_f32;
    let a = scale(color, 1.0 - warm);
    let b = scale(rgb, warm);
    scale(add(a, b), grain)
}

impl Pen {
    /// A plain sphere of `detail` bands (Kotlin `sphere(center, radius, color, seed, form, detail, material)`).
    pub fn plain_sphere(
        &self,
        sink: &mut VertexSink,
        center: P3,
        radius: f32,
        color: P3,
        detail: usize,
    ) {
        let rows = detail + 1;
        let cols = detail * 2;
        let tint = tint(color);
        // A band's sine and cosine are the same all the way round: taken once a band, not once a vertex.
        let bands: Vec<(f32, f32)> = (0..rows)
            .map(|i| {
                let phi = PI * i as f32 / detail as f32;
                (sinf(phi), cosf(phi))
            })
            .collect();
        let turns: Vec<(f32, f32)> = (0..cols)
            .map(|j| {
                let theta = PI * j as f32 / detail as f32;
                (cosf(theta), sinf(theta))
            })
            .collect();
        let mut grid: Vec<(P3, P3)> = Vec::with_capacity(rows * cols);
        for (i, &(sin_phi, cos_phi)) in bands.iter().enumerate() {
            for &(cos_theta, sin_theta) in &turns {
                let d = if i == 0 {
                    [0.0, 1.0, 0.0]
                } else if i == detail {
                    [0.0, -1.0, 0.0]
                } else {
                    [sin_phi * cos_theta, cos_phi, sin_phi * sin_theta]
                };
                grid.push((add(center, scale(d, radius)), d));
            }
        }
        sink.reserve(detail * cols * 6);
        let at = |i: usize, j: usize| grid[i * cols + j];
        for i in 0..detail {
            for j in 0..cols {
                let k = (j + 1) % cols;
                let (a, b, c, d) = (at(i, j), at(i + 1, j), at(i + 1, k), at(i, k));
                self.vertices(sink, [a, b, c], tint);
                self.vertices(sink, [a, c, d], tint);
            }
        }
    }

    fn vertices(&self, sink: &mut VertexSink, tri: [(P3, P3); 3], tint: P3) {
        for (p, n) in tri {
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
    }
}
