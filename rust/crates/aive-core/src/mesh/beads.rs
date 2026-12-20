//! The two smallest creature builders: the selection marker (Kotlin `marker`, three crossed rings) and the spore bead
//! (Kotlin `sporeBead`, a lit bead with a faint translucent halo), both in `SpatialHiveMesh.kt`.

use super::mycelium::blur_scale;
use super::queen::MEMBRANE;
use super::tardigrade::ORGANELLE;
use super::{cosf, scale, sinf, Pen, VertexSink, P3};
use std::f32::consts::PI;

/// Where a body is and how it is drawn: `SpatialRenderBody`'s position, radius and blur scale, and the builder's detail.
#[derive(Clone, Copy, Debug)]
pub struct Bead {
    /// `position` (the optical anchor; the marker's rings are drawn about the origin, a mover places them).
    pub position: P3,
    /// `radius`.
    pub radius: f32,
    /// `blurScale` (before `spatialBlurScale`).
    pub blur_scale: f32,
    /// The builder's `keepEvery`: 1, 2 or 3.
    pub keep_every: usize,
}

fn pen(b: &Bead, material: super::Material) -> Pen {
    Pen {
        optical_multiplier: blur_scale(b.blur_scale),
        material,
        anchor: Some(b.position),
    }
}

/// Three crossed rings about the origin, in the selection yellow.
pub fn marker(b: &Bead, sink: &mut VertexSink) {
    let pen = pen(b, ORGANELLE);
    let r = b.radius;
    let yellow = [0.94, 0.83, 0.16];
    for axis in 0..3 {
        let ring: Vec<P3> = (0..33)
            .map(|i| {
                let a = 2.0 * PI * i as f32 / 32.0;
                match axis {
                    0 => [cosf(a) * r, sinf(a) * r, 0.0],
                    1 => [cosf(a) * r, 0.0, sinf(a) * r],
                    _ => [0.0, cosf(a) * r, sinf(a) * r],
                }
            })
            .collect();
        pen.tube(sink, &ring, 0.022, yellow, 5, b.keep_every, |_| 1.0);
    }
}

/// A small, wet, glowing spore of `color`: the opaque bead into `opaque`, its halo into `glass`.
pub fn spore_bead(b: &Bead, color: P3, opaque: &mut VertexSink, glass: &mut VertexSink) {
    pen(b, ORGANELLE).plain_sphere(opaque, b.position, b.radius, color, 9);
    pen(b, MEMBRANE).plain_sphere(glass, b.position, b.radius * 2.4, scale(color, 0.35), 8);
}

#[cfg(test)]
mod tests {
    use super::*;

    fn bead() -> Bead {
        Bead {
            position: [1.0, 2.0, 3.0],
            radius: 0.5,
            blur_scale: 1.0,
            keep_every: 1,
        }
    }

    #[test]
    fn a_marker_is_three_rings() {
        let mut sink = VertexSink::new();
        marker(&bead(), &mut sink);
        // 32 segments, 5 sides, two triangles each, three vertices each, three rings.
        assert_eq!(sink.vertex_count(), 3 * 32 * 5 * 6);
    }

    #[test]
    fn a_spore_has_a_bead_and_a_halo() {
        let (mut opaque, mut glass) = (VertexSink::new(), VertexSink::new());
        spore_bead(&bead(), [1.1, 0.8, 0.3], &mut opaque, &mut glass);
        assert_eq!(opaque.vertex_count(), 9 * 18 * 6);
        assert_eq!(glass.vertex_count(), 8 * 16 * 6);
    }
}
