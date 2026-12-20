//! The creature builders' working state, Kotlin `SpatialMeshBuilder` for one body: a pen, an opaque range and a translucent
//! range ("glass", added to what is behind and never written to depth), and the body's detail.

use super::{Detail, Material, Pen, Sample, Tube, VertexSink, P3};

/// What a body is built into: the opaque vertices, the translucent ones, and the pen and detail both are written with.
#[derive(Debug)]
pub struct Builder {
    /// The pen: optical multiplier and anchor, and the surface material tubes and spheres take unless given another.
    pub pen: Pen,
    /// How much of the body is kept.
    pub detail: Detail,
    /// The opaque vertices.
    pub opaque: VertexSink,
    /// The translucent vertices, joined after the opaque.
    pub glass: VertexSink,
    in_glass: bool,
}

impl Builder {
    /// A builder with nothing built.
    pub fn new(pen: Pen, detail: Detail) -> Self {
        Self {
            pen,
            detail,
            opaque: VertexSink::new(),
            glass: VertexSink::new(),
            in_glass: false,
        }
    }

    fn sink(&mut self) -> &mut VertexSink {
        if self.in_glass {
            &mut self.glass
        } else {
            &mut self.opaque
        }
    }

    /// Kotlin `glassly { ... }`: builds into the translucent range.
    pub fn glassly<R>(&mut self, build: impl FnOnce(&mut Self) -> R) -> R {
        let before = std::mem::replace(&mut self.in_glass, true);
        let out = build(self);
        self.in_glass = before;
        out
    }

    /// Kotlin `triangle(a, b, c, color, material)`.
    pub fn triangle(&mut self, tri: [Sample; 3], color: P3, material: Option<Material>) {
        let pen = self.pen;
        pen.triangle(self.sink(), tri, color, material);
    }

    /// Kotlin `tube(...)`: the rings are returned.
    pub fn tube(&mut self, t: &Tube<'_>) -> Vec<Vec<Sample>> {
        let (pen, keep) = (self.pen, self.detail.keep_every());
        pen.tube_with(self.sink(), keep, t)
    }

    /// Kotlin `sphere(center, radius, color, seed, "Eye", detail, material)`: a plain sphere of `detail` bands.
    pub fn sphere(
        &mut self,
        center: P3,
        radius: f32,
        color: P3,
        detail: usize,
        material: Material,
    ) {
        let pen = self.pen.with_material(material);
        pen.plain_sphere(self.sink(), center, radius, color, detail);
    }
}
