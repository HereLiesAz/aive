//! Steady-state frames allocate nothing on the single-threaded path.

mod common;
use aive_ascii::{Camera, ColorMode, DiffWriter, FrameBuffer, Layer, RenderConfig, Renderer};
use common::*;
use std::alloc::{GlobalAlloc, Layout, System};
use std::cell::Cell;

thread_local! {
    static ALLOCS: Cell<usize> = const { Cell::new(0) };
}

struct Counting;

// SAFETY: forwards to the system allocator unchanged; only counts per thread.
unsafe impl GlobalAlloc for Counting {
    unsafe fn alloc(&self, l: Layout) -> *mut u8 {
        ALLOCS.with(|c| c.set(c.get() + 1));
        System.alloc(l)
    }
    unsafe fn dealloc(&self, p: *mut u8, l: Layout) {
        System.dealloc(p, l)
    }
    unsafe fn realloc(&self, p: *mut u8, l: Layout, n: usize) -> *mut u8 {
        ALLOCS.with(|c| c.set(c.get() + 1));
        System.realloc(p, l, n)
    }
}

#[global_allocator]
static A: Counting = Counting;

fn allocs() -> usize {
    ALLOCS.with(Cell::get)
}

#[test]
fn steady_state_render_and_encode_do_not_allocate() {
    let snap = random_scene(31, 80, 140, 3);
    let (w, h) = (100, 30);
    let mut r = Renderer::new(RenderConfig {
        threads: Some(1),
        ..RenderConfig::default()
    });
    let mut fb = FrameBuffer::new(w, h);
    let mut wr = DiffWriter::with_capacity(256 * 1024);
    let cam = |i: usize| Camera {
        distance: 14.0,
        yaw: i as f32 * 0.05,
        ..Camera::default()
    };
    // Warm up: grow every scratch buffer to its working size.
    let cold = allocs();
    for i in 0..4 {
        r.render(&snap, &cam(i), Layer::All, &mut fb);
        wr.encode(&mut fb, ColorMode::TrueColor);
    }
    assert!(
        allocs() > cold,
        "the counting allocator must see the warm-up"
    );
    let before = allocs();
    for i in 4..24 {
        r.render(&snap, &cam(i), Layer::All, &mut fb);
        wr.encode(&mut fb, ColorMode::TrueColor);
    }
    let used = allocs() - before;
    assert_eq!(used, 0, "{used} allocations in 20 steady-state frames");
}
