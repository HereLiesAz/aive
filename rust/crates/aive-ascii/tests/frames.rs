//! Whole-frame golden snapshots (`AIVE_UPDATE_GOLDEN=1` regenerates them).

mod common;
use aive_ascii::{Camera, Layer};
use common::*;

fn cam(distance: f32) -> Camera {
    Camera {
        distance,
        ..Camera::default()
    }
}

fn single_sphere() -> aive_core::RenderSnapshot {
    let mut b = SceneBuilder::new();
    b.node([0.0, 0.0, 0.0], 1.5);
    b.build()
}

fn cluster() -> aive_core::RenderSnapshot {
    let mut b = SceneBuilder::new();
    let a = b.node([-3.0, -1.0, 0.0], 0.8);
    let c = b.node([0.0, 1.0, 0.0], 1.0);
    let d = b.node([3.0, -0.5, 0.5], 0.7);
    let e = b.node([0.4, 1.3, 0.2], 0.45); // budding next to c: smooth-min blend
    b.edge(a, c, 0.8);
    b.edge(c, d, 0.5);
    b.edge(a, d, 0.2);
    b.edge(c, e, 0.9);
    b.time(0.6).build()
}

#[test]
fn golden_single_sphere() {
    let t = render_text(&single_sphere(), &cam(10.0), Layer::All, 60, 20, 2.0);
    assert_golden("sphere_60x20.txt", &t);
}

#[test]
fn golden_cluster_all_layers() {
    let t = render_text(&cluster(), &cam(11.0), Layer::All, 72, 22, 2.0);
    assert_golden("cluster_all_72x22.txt", &t);
}

#[test]
fn golden_cluster_filaments_only() {
    let t = render_text(&cluster(), &cam(11.0), Layer::Filaments, 72, 22, 2.0);
    assert_golden("cluster_filaments_72x22.txt", &t);
}

#[test]
fn golden_immunity_wave() {
    let mut b = SceneBuilder::new();
    let a = b.node([-2.0, 0.0, 0.0], 0.9);
    let c = b.node([2.0, 0.5, 0.0], 0.9);
    b.edge(a, c, 0.6);
    b.pulse([-2.0, 0.0, 0.0], 3.0, 0.9);
    let s = b.build();
    let t = render_text(&s, &cam(11.0), Layer::All, 72, 22, 2.0);
    assert_golden("wave_all_72x22.txt", &t);
    let t = render_text(&s, &cam(11.0), Layer::Waves, 72, 22, 2.0);
    assert_golden("wave_only_72x22.txt", &t);
}

#[test]
fn golden_culling_erosion() {
    let mut b = SceneBuilder::new();
    b.node_full([-3.0, 0.0, 0.0], 1.3, 1, 0.9, 0.8, 0.0);
    b.node_full([0.0, 0.0, 0.0], 1.3, 6, 0.4, 0.3, 0.45);
    b.node_full([3.0, 0.0, 0.0], 1.3, 6, 0.2, 0.1, 0.85);
    let s = b.build();
    let t = render_text(&s, &cam(11.0), Layer::All, 72, 20, 2.0);
    assert_golden("culling_all_72x20.txt", &t);
    let t = render_text(&s, &cam(11.0), Layer::Culling, 72, 20, 2.0);
    assert_golden("culling_overlay_72x20.txt", &t);
}

#[test]
fn golden_random_swarm() {
    let s = random_scene(7, 60, 90, 3);
    let t = render_text(&s, &cam(15.0), Layer::All, 100, 30, 2.0);
    assert_golden("swarm_seed7_100x30.txt", &t);
}

#[test]
fn rendering_is_deterministic() {
    let s = random_scene(11, 40, 60, 2);
    let a = render_text(&s, &cam(14.0), Layer::All, 80, 24, 2.0);
    let b = render_text(&s, &cam(14.0), Layer::All, 80, 24, 2.0);
    assert_eq!(a, b);
}
