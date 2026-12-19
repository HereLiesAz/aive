//! Golden tests for the aspect-corrected Sobel tangent glyphs and the
//! filament bypass, across cell aspects 1.8, 2.0 and 2.2.

mod common;
use aive_ascii::{
    detect_edges, filament_glyph, pick_directional_glyph, Camera, EdgeConfig, FrameBuffer, Layer,
    RenderConfig, Renderer,
};
use common::*;

const ASPECTS: [f32; 3] = [1.8, 2.0, 2.2];

/// Analytic orthographic sphere of physical radius `r` (cell widths) on a
/// grid with the given cell aspect: depth and normals.
fn sphere_buffers(w: usize, h: usize, aspect: f32, r: f32) -> (Vec<f32>, Vec<[f32; 3]>) {
    let mut depth = vec![f32::INFINITY; w * h];
    let mut normals = vec![[0.0, 0.0, 1.0]; w * h];
    for y in 0..h {
        for x in 0..w {
            let px = x as f32 + 0.5 - w as f32 * 0.5;
            let py = (y as f32 + 0.5 - h as f32 * 0.5) * aspect;
            let q = r * r - px * px - py * py;
            if q > 0.0 {
                let s = q.sqrt();
                depth[y * w + x] = 40.0 - s / r * 3.0; // world radius 3
                normals[y * w + x] = [px / r, py / r, s / r];
            }
        }
    }
    (depth, normals)
}

/// Fraction of detected edge cells (away from bucket boundaries) whose glyph
/// equals the glyph of the true circle tangent.
fn tangent_match(aspect_grid: f32, aspect_cfg: f32) -> (f32, usize) {
    let (w, h) = (60, 28);
    let r = 14.0;
    let (depth, normals) = sphere_buffers(w, h, aspect_grid, r);
    let cfg = EdgeConfig {
        cell_aspect: aspect_cfg,
        ..EdgeConfig::default()
    };
    let (mut s, mut out) = (Vec::new(), Vec::new());
    detect_edges(w, h, &depth, &normals, cfg, &mut s, &mut out);
    let (mut ok, mut total) = (0, 0);
    for y in 0..h {
        for x in 0..w {
            let Some(g) = out[y * w + x] else { continue };
            let px = x as f32 + 0.5 - w as f32 * 0.5;
            let py = (y as f32 + 0.5 - h as f32 * 0.5) * aspect_grid;
            // True contour tangent of a circle centred at the origin.
            let (tx, ty) = (-py, px);
            let fold = if tx < 0.0 { (-tx, -ty) } else { (tx, ty) };
            let deg = fold.1.atan2(fold.0).to_degrees().abs();
            if (deg - 20.0).abs() < 5.0 || (deg - 70.0).abs() < 5.0 {
                continue; // too close to a bucket boundary to judge
            }
            total += 1;
            if g == pick_directional_glyph(tx, ty) {
                ok += 1;
            }
        }
    }
    (ok as f32 / total.max(1) as f32, total)
}

#[test]
fn sphere_rims_follow_the_true_tangent_at_every_aspect() {
    for aspect in ASPECTS {
        let (ratio, total) = tangent_match(aspect, aspect);
        assert!(total >= 40, "aspect {aspect}: only {total} rim cells");
        assert!(
            ratio >= 0.75,
            "aspect {aspect}: match {ratio:.3} over {total}"
        );
    }
}

#[test]
fn ignoring_the_aspect_visibly_breaks_the_rim() {
    // Sobel computed as if cells were square on a 2:1 grid.
    let (good, _) = tangent_match(2.0, 2.0);
    let (bad, _) = tangent_match(2.0, 1.0);
    assert!(good > bad + 0.10, "good {good:.3} vs uncorrected {bad:.3}");
}

#[test]
fn sphere_quadrants_pick_the_expected_glyphs() {
    for aspect in ASPECTS {
        let (w, h) = (60, 28);
        let (depth, normals) = sphere_buffers(w, h, aspect, 14.0);
        let (mut s, mut out) = (Vec::new(), Vec::new());
        let cfg = EdgeConfig {
            cell_aspect: aspect,
            ..EdgeConfig::default()
        };
        detect_edges(w, h, &depth, &normals, cfg, &mut s, &mut out);
        // Walk the rim by polar angle (y up) and check the dominant glyph per sector.
        let dominant = |lo: f32, hi: f32| -> char {
            let mut counts = std::collections::BTreeMap::new();
            for y in 0..h {
                for x in 0..w {
                    let Some(g) = out[y * w + x] else { continue };
                    let px = x as f32 + 0.5 - w as f32 * 0.5;
                    let py = (y as f32 + 0.5 - h as f32 * 0.5) * aspect;
                    let ang = (-py).atan2(px).to_degrees().rem_euclid(360.0);
                    if ang >= lo && ang < hi {
                        *counts.entry(g).or_insert(0) += 1;
                    }
                }
            }
            counts
                .into_iter()
                .max_by_key(|&(_, n)| n)
                .map(|(g, _)| g)
                .unwrap()
        };
        assert_eq!(dominant(35.0, 55.0), '\\', "upper right @ {aspect}");
        assert_eq!(dominant(125.0, 145.0), '/', "upper left @ {aspect}");
        assert_eq!(dominant(215.0, 235.0), '\\', "lower left @ {aspect}");
        assert_eq!(dominant(305.0, 325.0), '/', "lower right @ {aspect}");
        assert_eq!(dominant(80.0, 100.0), '-', "top @ {aspect}");
        assert_eq!(dominant(260.0, 280.0), '-', "bottom @ {aspect}");
        assert_eq!(dominant(-5.0 + 360.0, 360.0), '|', "right @ {aspect}");
        assert_eq!(dominant(175.0, 185.0), '|', "left @ {aspect}");
    }
}

#[test]
fn filament_bypass_uses_aspect_corrected_vector() {
    // Same 3:1 cell vector reads differently at different cell aspects.
    let p0 = (0.0, 0.0);
    let p1 = (6.0, 3.0); // 6 cols right, 3 rows down
    assert_eq!(filament_glyph(p0, p1, 2.0), '\\'); // 45 degrees physical
    assert_eq!(filament_glyph(p0, p1, 1.0), '\\'); // 26.6 degrees
    assert_eq!(filament_glyph(p0, (10.0, 3.0), 1.0), '-'); // 16.7 degrees
    assert_eq!(filament_glyph(p0, (10.0, 3.0), 2.2), '\\'); // 33.4 degrees
    assert_eq!(filament_glyph(p1, p0, 2.0), '\\'); // direction does not matter
    assert_eq!(filament_glyph(p0, (0.0, 4.0), 2.0), '|');
    assert_eq!(filament_glyph(p0, (4.0, 0.0), 2.0), '-');
    assert_eq!(filament_glyph(p0, (6.0, -3.0), 2.0), '/');
}

fn expected_for_world_slope(deg: f32) -> char {
    // World line rising to the right at `deg`; screen y is down.
    let a = deg.to_radians();
    pick_directional_glyph(a.cos(), -a.sin())
}

/// Renders one filament at world slope `deg` and returns the frame cells.
fn render_strand(deg: f32, aspect: f32) -> (FrameBuffer, usize, usize) {
    let (w, h) = (80, 30);
    let a = deg.to_radians();
    let (dx, dy) = (3.0 * a.cos(), 3.0 * a.sin());
    let mut b = SceneBuilder::new();
    let n0 = b.node([-dx, -dy, 0.0], 0.3);
    let n1 = b.node([dx, dy, 0.0], 0.3);
    b.edge(n0, n1, 0.5);
    let snap = b.build();
    let mut r = Renderer::new(RenderConfig {
        threads: Some(1),
        ..RenderConfig::default().with_cell_aspect(aspect)
    });
    let mut fb = FrameBuffer::new(w, h);
    r.render(
        &snap,
        &Camera {
            distance: 10.0,
            ..Camera::default()
        },
        Layer::Filaments,
        &mut fb,
    );
    (fb, w, h)
}

#[test]
fn strands_keep_their_world_slope_glyph_and_stay_connected() {
    for aspect in ASPECTS {
        for deg in [
            0.0_f32, 15.0, 30.0, 45.0, 60.0, 75.0, 90.0, -30.0, -45.0, -75.0,
        ] {
            let want = expected_for_world_slope(deg);
            let (fb, w, h) = render_strand(deg, aspect);
            let mut cols = vec![false; w];
            let mut rows = vec![false; h];
            let mut n = 0;
            for (i, c) in fb.curr().iter().enumerate() {
                if c.ch == ' ' {
                    continue;
                }
                n += 1;
                assert_eq!(c.ch, want, "slope {deg} aspect {aspect} cell {i}");
                cols[i % w] = true;
                rows[i / w] = true;
            }
            assert!(n >= 8, "slope {deg} aspect {aspect}: only {n} cells");
            let span = |v: &[bool]| {
                let lo = v.iter().position(|&b| b).unwrap();
                let hi = v.iter().rposition(|&b| b).unwrap();
                v[lo..=hi].iter().all(|&b| b)
            };
            let (cmin, cmax) = (
                cols.iter().position(|&b| b).unwrap(),
                cols.iter().rposition(|&b| b).unwrap(),
            );
            let (rmin, rmax) = (
                rows.iter().position(|&b| b).unwrap(),
                rows.iter().rposition(|&b| b).unwrap(),
            );
            // Major axis in cell units must have no gap.
            if (cmax - cmin) as f32 >= (rmax - rmin) as f32 {
                assert!(span(&cols), "gap in columns, slope {deg} aspect {aspect}");
            } else {
                assert!(span(&rows), "gap in rows, slope {deg} aspect {aspect}");
            }
        }
    }
}

#[test]
fn golden_spheres_per_aspect() {
    let mut b = SceneBuilder::new();
    b.node([0.0, 0.0, 0.0], 2.0);
    let snap = b.build();
    for (aspect, name) in [(1.8, "1.8"), (2.0, "2.0"), (2.2, "2.2")] {
        let t = render_text(
            &snap,
            &Camera {
                distance: 12.0,
                ..Camera::default()
            },
            Layer::All,
            56,
            22,
            aspect,
        );
        assert_golden(&format!("sphere_aspect_{name}.txt"), &t);
    }
}

#[test]
fn golden_filament_fan_per_aspect() {
    // Strands at 0, 30, 45, 60 and 90 degrees from one hub.
    let mut b = SceneBuilder::new();
    let hub = b.node([0.0, 0.0, 0.0], 0.4);
    for deg in [0.0_f32, 30.0, 45.0, 60.0, 90.0, 150.0, 225.0, 300.0] {
        let a = deg.to_radians();
        let n = b.node([4.0 * a.cos(), 4.0 * a.sin(), 0.0], 0.3);
        b.edge(hub, n, 0.5);
    }
    let snap = b.build();
    for (aspect, name) in [(1.8, "1.8"), (2.0, "2.0"), (2.2, "2.2")] {
        let t = render_text(
            &snap,
            &Camera {
                distance: 12.0,
                ..Camera::default()
            },
            Layer::Filaments,
            64,
            26,
            aspect,
        );
        assert_golden(&format!("fan_aspect_{name}.txt"), &t);
    }
}
