//! Row parallelism must not change a single glyph.
#![cfg(feature = "parallel")]

mod common;
use aive_ascii::{Camera, FrameBuffer, Layer, RenderConfig, Renderer};
use common::*;

#[test]
fn parallel_frames_equal_serial_frames() {
    let snap = random_scene(17, 70, 120, 2);
    let (w, h) = (160, 50); // 8000 cells > the 4800 parallel threshold
    let cam = Camera {
        distance: 15.0,
        yaw: 0.4,
        ..Camera::default()
    };
    let render = |threads: usize| {
        let mut r = Renderer::new(RenderConfig {
            threads: Some(threads),
            ..RenderConfig::default()
        });
        let mut fb = FrameBuffer::new(w, h);
        r.render(&snap, &cam, Layer::All, &mut fb);
        (fb.curr().to_vec(), r.stats().threads_used)
    };
    let (serial, used1) = render(1);
    let (par, used3) = render(3);
    assert_eq!(used1, 1);
    assert_eq!(used3, 3);
    assert_eq!(serial, par);
}

#[test]
fn small_frames_stay_single_threaded() {
    let snap = random_scene(17, 20, 20, 0);
    let mut r = Renderer::new(RenderConfig {
        threads: Some(3),
        ..RenderConfig::default()
    });
    let mut fb = FrameBuffer::new(80, 60); // exactly 4800 cells
    r.render(&snap, &Camera::default(), Layer::All, &mut fb);
    assert_eq!(r.stats().threads_used, 1);
}
