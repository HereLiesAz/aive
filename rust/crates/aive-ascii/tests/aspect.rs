//! Monospace aspect correction: a world-space circle renders round.

mod common;
use aive_ascii::{Camera, FrameBuffer, Layer, RenderConfig, Renderer};
use common::*;

/// Bounding box of the hit mask: (columns, rows).
fn extent(depth: &[f32], w: usize) -> (usize, usize) {
    let (mut x0, mut x1, mut y0, mut y1) = (usize::MAX, 0, usize::MAX, 0);
    for (i, d) in depth.iter().enumerate() {
        if d.is_finite() {
            let (x, y) = (i % w, i / w);
            x0 = x0.min(x);
            x1 = x1.max(x);
            y0 = y0.min(y);
            y1 = y1.max(y);
        }
    }
    (x1 - x0 + 1, y1 - y0 + 1)
}

#[test]
fn a_sphere_is_round_at_every_cell_aspect() {
    let mut b = SceneBuilder::new();
    b.node([0.0, 0.0, 0.0], 3.0);
    let snap = b.build();
    for aspect in [1.0_f32, 1.8, 2.0, 2.2] {
        let (w, h) = (120, 56);
        let mut r = Renderer::new(RenderConfig {
            threads: Some(1),
            ..RenderConfig::default().with_cell_aspect(aspect)
        });
        let mut fb = FrameBuffer::new(w, h);
        r.render(
            &snap,
            &Camera {
                distance: 14.0,
                ..Camera::default()
            },
            Layer::All,
            &mut fb,
        );
        let (cols, rows) = extent(r.depth(), w);
        // Physical size: a column is 1 unit wide, a row is `aspect` tall.
        let phys_w = cols as f32;
        let phys_h = rows as f32 * aspect;
        let ratio = phys_w / phys_h;
        assert!(
            (ratio - 1.0).abs() < 0.07,
            "aspect {aspect}: {cols} cols x {rows} rows -> ratio {ratio:.3}"
        );
        assert!(
            rows >= 20,
            "sphere should be large enough to judge ({rows} rows)"
        );
    }
}

#[test]
fn ignoring_aspect_would_flatten_the_sphere() {
    // Render with aspect 2.0 but judge the result as if cells were square:
    // the figure is about twice as wide as it is tall in cell counts.
    let mut b = SceneBuilder::new();
    b.node([0.0, 0.0, 0.0], 3.0);
    let snap = b.build();
    let (w, h) = (120, 56);
    let mut r = Renderer::new(RenderConfig {
        threads: Some(1),
        ..RenderConfig::default().with_cell_aspect(2.0)
    });
    let mut fb = FrameBuffer::new(w, h);
    r.render(
        &snap,
        &Camera {
            distance: 14.0,
            ..Camera::default()
        },
        Layer::All,
        &mut fb,
    );
    let (cols, rows) = extent(r.depth(), w);
    assert!(cols as f32 / rows as f32 > 1.8, "{cols}x{rows}");
}

#[test]
fn horizontal_and_vertical_world_distances_match_on_screen() {
    // Two nodes 4 world units apart horizontally, then vertically: the
    // on-screen separation in *physical* units must agree.
    let sep = |dx: f32, dy: f32| {
        let mut b = SceneBuilder::new();
        b.node([-dx / 2.0, -dy / 2.0, 0.0], 0.5);
        b.node([dx / 2.0, dy / 2.0, 0.0], 0.5);
        let snap = b.build();
        let (w, h) = (120, 56);
        let mut r = Renderer::new(RenderConfig {
            threads: Some(1),
            ..RenderConfig::default()
        });
        let mut fb = FrameBuffer::new(w, h);
        r.render(
            &snap,
            &Camera {
                distance: 14.0,
                ..Camera::default()
            },
            Layer::All,
            &mut fb,
        );
        let (cols, rows) = extent(r.depth(), w);
        (cols as f32, rows as f32 * 2.0)
    };
    let (hw, _) = sep(6.0, 0.0);
    let (_, vh) = sep(0.0, 6.0);
    assert!((hw - vh).abs() / hw < 0.08, "{hw} vs {vh}");
}
