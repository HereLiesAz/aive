//! A bench, not a check: how long the world's mycelium takes to build in Rust at the budget the world draws (3,000 strands of
//! thirteen points, `SPATIAL_MAX_ASSOCIATIONS`), and how big it is. Run in CI with
//! `cargo test --release -p aive-core --test mesh_bench -- --ignored --nocapture`; it prints, it asserts only that the mesh is whole.

use aive_core::mesh::hypha::hypha_points;
use aive_core::mesh::mycelium::{build, Build, Strand};
use aive_core::mesh::{VertexSink, VERTEX_FLOATS};
use aive_core::DetRng;
use std::time::Instant;

fn ends(count: usize) -> Vec<([f32; 3], [f32; 3], i32)> {
    let mut rng = DetRng::new(7);
    let at = |rng: &mut DetRng| {
        [
            rng.unit_f32() * 40.0 - 20.0,
            rng.unit_f32() * 4.0 - 2.0,
            rng.unit_f32() * 40.0 - 20.0,
        ]
    };
    (0..count)
        .map(|i| (at(&mut rng), at(&mut rng), i as i32 * 7919))
        .collect()
}

#[test]
#[ignore = "a bench: run with --ignored --nocapture"]
fn mycelium_at_the_world_budget() {
    let ends = ends(3_000);
    println!(
        "mycelium of {} strands between spores (13 points each, made here), best of 5:",
        ends.len()
    );
    println!("world        | vertices   | MB    | ms (points and mesh) | beads (instances)");
    for (name, b) in [
        (
            "Lean crowd",
            Build {
                cinematic: false,
                keep_every: 3,
            },
        ),
        (
            "Lean",
            Build {
                cinematic: false,
                keep_every: 2,
            },
        ),
        (
            "Balanced",
            Build {
                cinematic: false,
                keep_every: 1,
            },
        ),
        (
            "Cinematic",
            Build {
                cinematic: true,
                keep_every: 1,
            },
        ),
    ] {
        let mut best = f64::MAX;
        let mut vertices = 0;
        let mut bead_count = 0;
        for _ in 0..5 {
            let mut sink = VertexSink::new();
            let mut beads = Vec::new();
            let t0 = Instant::now();
            let points: Vec<Vec<[f32; 3]>> = ends
                .iter()
                .map(|&(f, t, seed)| hypha_points(seed, f, t))
                .collect();
            let strands: Vec<Strand<'_>> = points
                .iter()
                .map(|p| Strand {
                    points: p,
                    width: 0.03,
                    blur_scale: 1.0,
                })
                .collect();
            build(&strands, b, &mut sink, &mut beads);
            best = best.min(t0.elapsed().as_secs_f64() * 1e3);
            vertices = sink.vertex_count();
            bead_count = beads.len() / 4;
            assert_eq!(sink.float_count() % VERTEX_FLOATS, 0);
        }
        // Before, each bead was an octahedron of 24 vertices; now it is four floats, and one octahedron is held once.
        let before = (vertices + bead_count * 24) * VERTEX_FLOATS * 4;
        let after = (vertices + 24) * VERTEX_FLOATS * 4 + bead_count * 16;
        println!(
            "{name:<12} | {vertices:>10} | {:>5.1} | {best:>6.1} | beads {bead_count:>7} | before {:>6.1} MB, after {:>6.1} MB",
            (vertices * VERTEX_FLOATS * 4) as f64 / 1e6,
            before as f64 / 1e6,
            after as f64 / 1e6
        );
    }
}

#[test]
#[ignore = "a bench: run with --ignored --nocapture"]
fn antagonist_per_creature() {
    use aive_core::mesh::antagonist::{build, Body};
    println!("one Antagonist (opaque), best of 5:");
    println!("detail | vertices | MB    | ms");
    for keep_every in [1, 2, 3] {
        let mut best = f64::MAX;
        let mut sink = VertexSink::new();
        for _ in 0..5 {
            sink = VertexSink::new();
            let start = Instant::now();
            build(
                &Body {
                    position: [1.0, 0.0, 2.0],
                    radius: 0.6,
                    seed: 1234,
                    blur_scale: 1.0,
                    keep_every,
                },
                &mut sink,
            );
            best = best.min(start.elapsed().as_secs_f64() * 1000.0);
        }
        println!(
            "{keep_every:6} | {:8} | {:5.2} | {best:.2}",
            sink.vertex_count(),
            (sink.float_count() * 4) as f64 / 1_048_576.0
        );
    }
}

#[test]
#[ignore = "a bench: run with --ignored --nocapture"]
fn tardigrade_per_creature() {
    use aive_core::mesh::tardigrade::{build, Clerk};
    println!("one memory clerk (opaque, collecting), best of 5:");
    println!("detail | vertices | MB    | ms");
    for keep_every in [1, 2, 3] {
        let mut best = f64::MAX;
        let mut sink = VertexSink::new();
        for _ in 0..5 {
            sink = VertexSink::new();
            let start = Instant::now();
            build(
                &Clerk {
                    position: [1.0, 0.0, 2.0],
                    radius: 0.3,
                    seed: 1234,
                    blur_scale: 1.0,
                    collecting: true,
                    keep_every,
                },
                &mut sink,
            );
            best = best.min(start.elapsed().as_secs_f64() * 1000.0);
        }
        println!(
            "{keep_every:6} | {:8} | {:5.2} | {best:.2}",
            sink.vertex_count(),
            (sink.float_count() * 4) as f64 / 1_048_576.0
        );
    }
}

#[test]
#[ignore = "a bench: run with --ignored --nocapture"]
fn queen_per_creature() {
    use aive_core::mesh::queen::{build, Queen};
    println!("one queen (opaque + translucent), best of 5:");
    println!("detail | vertices | MB    | ms");
    for keep_every in [1, 2, 3] {
        let mut best = f64::MAX;
        let (mut opaque, mut glass) = (VertexSink::new(), VertexSink::new());
        for _ in 0..5 {
            (opaque, glass) = (VertexSink::new(), VertexSink::new());
            let start = Instant::now();
            build(
                &Queen {
                    position: [1.0, 0.0, 2.0],
                    radius: 0.6,
                    seed: 1234,
                    blur_scale: 1.0,
                    keep_every,
                },
                &mut opaque,
                &mut glass,
            );
            best = best.min(start.elapsed().as_secs_f64() * 1000.0);
        }
        println!(
            "{keep_every:6} | {:8} | {:5.2} | {best:.2}",
            opaque.vertex_count() + glass.vertex_count(),
            ((opaque.float_count() + glass.float_count()) * 4) as f64 / 1_048_576.0
        );
    }
}

#[test]
#[ignore = "a bench: run with --ignored --nocapture"]
fn agent_per_creature() {
    use aive_core::mesh::agent::{build, Body};
    use aive_core::mesh::Detail;
    println!("one agent per model (opaque + translucent), best of 5:");
    println!("model     | detail  | vertices | MB    | ms");
    // A seed for each model: its slot in Kotlin's `SpatialNeuronModel.forSeed`.
    for (name, seed) in [
        ("Pear", 0),
        ("Saucer", 1),
        ("Cluster", 2),
        ("TwinEye", 3),
        ("Eyestalk", 13),
        ("ManyEye", 14),
        ("Plumed", 15),
        ("Sail", 21),
        ("Fan", 22),
    ] {
        for (label, detail) in [
            ("Full", Detail::Full),
            ("Reduced", Detail::Reduced),
            ("Sparse", Detail::Sparse),
        ] {
            let mut best = f64::MAX;
            let mut built = None;
            for _ in 0..5 {
                let start = Instant::now();
                let b = build(&Body {
                    position: [1.0, 0.0, 2.0],
                    radius: 0.6,
                    seed,
                    blur_scale: 1.0,
                    genome: None,
                    detail,
                    cinematic: false,
                });
                best = best.min(start.elapsed().as_secs_f64() * 1000.0);
                built = Some(b);
            }
            let b = built.unwrap();
            println!(
                "{name:<9} | {label:<7} | {:8} | {:5.2} | {best:.2}",
                b.opaque.vertex_count() + b.glass.vertex_count(),
                ((b.opaque.float_count() + b.glass.float_count()) * 4) as f64 / 1_048_576.0
            );
        }
    }
}
