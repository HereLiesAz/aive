//! Performance smoke test. Ignored by default (debug builds are slow); run
//! `cargo test -p aive-ascii --release --test perf -- --ignored --nocapture`.

mod common;
use aive_ascii::{Camera, ColorMode, DiffWriter, FrameBuffer, Layer, RenderConfig, Renderer};
use common::*;
use std::time::Instant;

#[test]
#[ignore = "timing; run with --release -- --ignored"]
fn full_budget_frame_fits_the_time_budget() {
    // 120 nodes (96 drawn + spores), 200 edges (160 drawn), 3 waves, 160x50.
    let snap = random_scene(1, 120, 200, 3);
    let (w, h) = (160, 50);
    let mut r = Renderer::new(RenderConfig {
        threads: Some(1),
        ..RenderConfig::default()
    });
    let mut fb = FrameBuffer::new(w, h);
    let mut wr = DiffWriter::new();
    let cam = |i: usize| Camera {
        distance: 15.0,
        yaw: i as f32 * 0.03,
        ..Camera::default()
    };
    for i in 0..3 {
        r.render(&snap, &cam(i), Layer::All, &mut fb);
        wr.encode(&mut fb, ColorMode::TrueColor);
    }
    let frames = 40;
    let t = Instant::now();
    let mut bytes = 0;
    for i in 0..frames {
        r.render(&snap, &cam(i + 3), Layer::All, &mut fb);
        bytes += wr.encode(&mut fb, ColorMode::TrueColor).len();
    }
    let ms = t.elapsed().as_secs_f64() * 1000.0 / frames as f64;
    println!(
        "160x50 full budget: {ms:.2} ms/frame, {} bytes/frame, {:?}",
        bytes / frames,
        r.stats()
    );
    // Generous: the target is a steady 30 FPS on one core (33 ms).
    assert!(ms < 33.0, "{ms:.2} ms per frame exceeds the 33 ms budget");
}
