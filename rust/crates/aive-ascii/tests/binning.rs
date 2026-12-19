//! Tile binning: equivalence with brute force, LOD budget, empty-tile skip.

mod common;
use aive_ascii::{Camera, FrameBuffer, Layer, RenderConfig, Renderer};
use common::*;

fn run(
    snap: &aive_core::RenderSnapshot,
    cam: &Camera,
    brute: bool,
) -> (FrameBuffer, Vec<f32>, Renderer) {
    let mut r = Renderer::new(RenderConfig {
        threads: Some(1),
        brute_force: brute,
        max_steps: 64,
        ..RenderConfig::default()
    });
    let mut fb = FrameBuffer::new(100, 30);
    r.render(snap, cam, Layer::All, &mut fb);
    let depth = r.depth().to_vec();
    (fb, depth, r)
}

#[test]
fn binned_equals_brute_force_on_random_scenes() {
    for seed in 1..=12u64 {
        let nodes = 10 + (seed as usize * 5) % 60;
        let snap = random_scene(seed, nodes, nodes * 2, (seed % 3) as usize);
        let cam = Camera {
            distance: 14.0,
            yaw: seed as f32 * 0.37,
            pitch: (seed as f32 * 0.21).sin() * 0.6,
            ..Camera::default()
        };
        let (fa, da, ra) = run(&snap, &cam, false);
        let (fb, db, _) = run(&snap, &cam, true);
        assert_eq!(
            ra.stats().scene.tile_overflow,
            0,
            "seed {seed} overflowed a tile"
        );
        let mut same_ch = 0;
        let mut far_apart = 0;
        for i in 0..da.len() {
            // The hit mask must agree exactly (both runs use a generous step
            // budget so step-count differences cannot decide a grazing ray).
            assert_eq!(da[i].is_finite(), db[i].is_finite(), "seed {seed} cell {i}");
            if da[i].is_finite() && (da[i] - db[i]).abs() > 0.12 {
                // A ray grazing a silhouette can land on a neighbouring
                // surface when the step sequence differs; it must be rare.
                far_apart += 1;
            }
            if fa.curr()[i].ch == fb.curr()[i].ch {
                same_ch += 1;
            }
        }
        assert!(
            far_apart <= 2,
            "seed {seed}: {far_apart} cells differ in depth"
        );
        // Glyphs may flip where a hit point moves by less than eps.
        let ratio = same_ch as f32 / da.len() as f32;
        assert!(ratio >= 0.995, "seed {seed}: glyph agreement {ratio:.4}");
    }
}

#[test]
fn empty_tiles_are_skipped_and_marched_cells_shrink() {
    let mut b = SceneBuilder::new();
    b.node([-4.0, 0.0, 0.0], 0.8);
    let snap = b.build();
    let (fb, depth, r) = run(&snap, &Camera::default(), false);
    let s = r.stats();
    assert!(s.scene.occupied_tiles > 0);
    assert!(
        s.scene.occupied_tiles < s.scene.total_tiles / 4,
        "{:?}",
        s.scene
    );
    assert!(s.cells_marched < 100 * 30 / 4);
    // Cells in unoccupied tiles are untouched background.
    let mut bg = 0;
    for (i, d) in depth.iter().enumerate() {
        if !d.is_finite() {
            bg += 1;
            assert_eq!(fb.curr()[i].ch, ' ');
        }
    }
    assert!(bg > 100 * 30 / 2);
}

#[test]
fn tile_lists_are_fixed_capacity_and_report_overflow() {
    let mut b = SceneBuilder::new();
    for i in 0..30 {
        b.node([0.0, 0.0, i as f32 * 0.01], 1.0);
    }
    let snap = b.build();
    let mut r = Renderer::new(RenderConfig {
        threads: Some(1),
        scene: aive_ascii::scene::SceneConfig {
            tile_cap: 8,
            ..Default::default()
        },
        ..RenderConfig::default()
    });
    let mut fb = FrameBuffer::new(60, 20);
    r.render(&snap, &Camera::default(), Layer::All, &mut fb);
    assert!(r.stats().scene.tile_overflow > 0);
    for ty in 0..r.scene().bins.tiles_y() {
        for tx in 0..r.scene().bins.tiles_x() {
            assert!(r.scene().bins.list(tx, ty).len() <= 8);
        }
    }
}

#[test]
fn lod_budget_caps_nodes_edges_and_collapses_idle_nodes_into_spores() {
    // 400 nodes: 20 flagged/culling, the rest a mix of active and idle.
    let mut b = SceneBuilder::new();
    let mut rng = aive_core::DetRng::new(99);
    for i in 0..400 {
        let p = [
            rng.unit_f32() * 14.0 - 7.0,
            rng.unit_f32() * 8.0 - 4.0,
            rng.unit_f32() * 8.0 - 4.0,
        ];
        let (tag, act) = if i < 10 {
            (2, 0.5)
        } else if i < 20 {
            (6, 0.2)
        } else if i % 3 == 0 {
            (1, 0.9)
        } else {
            (1, 0.02) // idle
        };
        b.node_full(p, 0.3, tag, 0.7, act, if tag == 6 { 0.3 } else { 0.0 });
    }
    for i in 0..399 {
        b.edge(i, i + 1, (i % 50) as f32 / 50.0);
    }
    let snap = b.build();
    let (_, _, r) = run(
        &snap,
        &Camera {
            distance: 24.0,
            ..Camera::default()
        },
        false,
    );
    let st = r.stats().scene;
    assert_eq!(st.nodes, 96);
    assert_eq!(st.collapsed_nodes, 400 - 96);
    assert!(st.spores > 0 && st.spores <= 48, "{st:?}");
    assert_eq!(st.edges, 160);
    assert_eq!(st.edges_dropped, 399 - 160);
    // All flagged / culling nodes survived the cut.
    let kept_special = r
        .scene()
        .prims
        .iter()
        .filter(|p| matches!(p, aive_ascii::scene::Prim::Sphere(s) if s.kind == aive_ascii::scene::SphereKind::Node && (s.erosion > 0.0 || s.rgb[0] == 1.0 && s.rgb[1] == 0.45)))
        .count();
    assert_eq!(kept_special, 20);
    // The kept filaments are the 160 highest-flux ones.
    let min_kept = r
        .scene()
        .prims
        .iter()
        .filter_map(|p| match p {
            aive_ascii::scene::Prim::Capsule(c) => Some(c.flux),
            _ => None,
        })
        .fold(f32::INFINITY, f32::min);
    assert!(min_kept >= 0.3, "min kept flux {min_kept}");
}

#[test]
fn pruned_and_fully_dissolved_nodes_are_not_drawn() {
    let mut b = SceneBuilder::new();
    b.node_full([0.0, 0.0, 0.0], 1.0, 7, 0.5, 0.5, 1.0);
    b.node_full([2.0, 0.0, 0.0], 1.0, 6, 0.5, 0.5, 1.0);
    let snap = b.build();
    let (fb, _, r) = run(&snap, &Camera::default(), false);
    assert_eq!(r.stats().scene.nodes, 0);
    assert!(fb.curr().iter().all(|c| c.ch == ' '));
}

#[test]
fn invalid_edges_and_short_arrays_do_not_panic() {
    let mut snap = random_scene(5, 10, 10, 1);
    snap.edge_from.push(99);
    snap.edge_to.push(0);
    snap.edge_flux.push(1.0);
    snap.edge_age.push(0.0);
    snap.pos_z.pop(); // deliberately inconsistent
    let (_, _, r) = run(&snap, &Camera::default(), false);
    assert!(r.stats().scene.nodes <= 9);
}
