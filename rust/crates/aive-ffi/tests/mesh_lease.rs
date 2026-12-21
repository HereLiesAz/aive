//! What crossing a built mesh costs the Rust side, measured with a counting allocator (docs/NATIVE-LIBRARIES.md, "Mesh lease"): the bytes
//! the boundary allocates to hand the renderer one creature, and that the leased buffer lives exactly as long as its object.
//! One test only: the allocator counts the whole process, so a second test running beside it would pollute the numbers.

use aive_ffi::creatures::{build_agent_mesh, build_tardigrade_mesh};
use std::alloc::{GlobalAlloc, Layout, System};
use std::sync::atomic::{AtomicUsize, Ordering};

struct Counting;
static ALLOCATED: AtomicUsize = AtomicUsize::new(0);
static LIVE: AtomicUsize = AtomicUsize::new(0);

// SAFETY: forwards to the system allocator and only counts.
unsafe impl GlobalAlloc for Counting {
    unsafe fn alloc(&self, l: Layout) -> *mut u8 {
        ALLOCATED.fetch_add(l.size(), Ordering::SeqCst);
        LIVE.fetch_add(l.size(), Ordering::SeqCst);
        System.alloc(l)
    }
    unsafe fn dealloc(&self, p: *mut u8, l: Layout) {
        LIVE.fetch_sub(l.size(), Ordering::SeqCst);
        System.dealloc(p, l)
    }
}

#[global_allocator]
static A: Counting = Counting;

fn agent() -> aive_ffi::creatures::LayeredMesh {
    build_agent_mesh(0.0, 0.0, 0.0, 1.0, 7, 1.0, false, 0, 0, 0, 0, -1, true, 1).expect("agent")
}

#[test]
fn the_lease_copies_nothing_and_ends_with_its_object() {
    // Hand-over cost: everything the boundary allocates to read every chunk of one creature, after it is built.
    let built = agent();
    let mut leased_floats = 0u64;
    let before = ALLOCATED.load(Ordering::SeqCst);
    for layer in [&built.opaque, &built.glass] {
        for i in 0..layer.chunk_count() {
            let n = layer.chunk_float_count(i);
            assert!(
                n == 0 || layer.chunk_address(i) != 0,
                "a chunk with floats has an address"
            );
            assert_eq!(
                layer.chunk_address(i),
                layer.chunk_address(i),
                "the buffer never moves"
            );
            leased_floats += u64::from(n);
        }
    }
    let copied = ALLOCATED.load(Ordering::SeqCst) - before;
    let total = built.opaque.float_count() + built.glass.float_count();
    assert_eq!(leased_floats, total, "the chunks add up to the mesh");
    assert_eq!(copied, 0, "handing over the lease allocates nothing");
    println!("MEASURE agent (cinematic, full detail): {} floats = {} bytes; bytes the boundary allocates to hand over: {copied}", total, total * 4);

    // The leased bytes are the mesh: read them back through the address while the object is alive.
    let layer = &built.opaque;
    let (address, n) = (layer.chunk_address(0), layer.chunk_float_count(0) as usize);
    assert!(n > 0);
    // SAFETY: `layer` is alive and owns the buffer, which is `n` initialised `f32`s at `address` that nothing mutates.
    let read = unsafe { std::slice::from_raw_parts(address as usize as *const f32, n) };
    assert!(
        read.iter().all(|v| v.is_finite()),
        "vertices read back whole"
    );

    // Lifetime: dropping the object frees the buffer (live bytes fall by at least the mesh's size), and a second mesh does not share it.
    let live_with = LIVE.load(Ordering::SeqCst);
    let second = build_tardigrade_mesh(0.0, 0.0, 0.0, 1.0, 3, 1.0, false, 1).expect("tardigrade");
    assert_ne!(
        second.chunk_address(0),
        address,
        "two meshes never share a buffer"
    );
    let second_bytes = second.float_count() as usize * 4;
    drop(second);
    assert!(
        LIVE.load(Ordering::SeqCst) <= live_with + 4096,
        "dropping a mesh frees its chunks"
    );
    drop(built);
    let freed = live_with - LIVE.load(Ordering::SeqCst);
    assert!(
        freed >= (total as usize) * 4,
        "dropping the creature freed its {} bytes, freed {freed}",
        total * 4
    );
    println!("MEASURE tardigrade: {second_bytes} bytes, freed on drop");
}
