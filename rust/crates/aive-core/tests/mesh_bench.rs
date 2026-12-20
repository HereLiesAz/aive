//! A bench, not a check: how long the world's mycelium takes to build in Rust at the budget the world draws (3,000 strands of
//! thirteen points, `SPATIAL_MAX_ASSOCIATIONS`), and how big it is. Run in CI with
//! `cargo test --release -p aive-core --test mesh_bench -- --ignored --nocapture`; it prints, it asserts only that the mesh is whole.

use aive_core::mesh::mycelium::{build, Build, Strand};
use aive_core::mesh::{VertexSink, VERTEX_FLOATS};
use aive_core::DetRng;
use std::time::Instant;

fn strands_points(count: usize) -> Vec<Vec<[f32; 3]>> {
    let mut rng = DetRng::new(7);
    (0..count)
        .map(|_| {
            let from = [
                rng.unit_f32() * 40.0 - 20.0,
                rng.unit_f32() * 4.0 - 2.0,
                rng.unit_f32() * 40.0 - 20.0,
            ];
            let to = [
                rng.unit_f32() * 40.0 - 20.0,
                rng.unit_f32() * 4.0 - 2.0,
                rng.unit_f32() * 40.0 - 20.0,
            ];
            (0..=12)
                .map(|i| {
                    let t = i as f32 / 12.0;
                    let bend = (std::f32::consts::PI * t).sin() * 0.4;
                    [
                        from[0] + (to[0] - from[0]) * t + bend,
                        from[1] + (to[1] - from[1]) * t,
                        from[2] + (to[2] - from[2]) * t - bend,
                    ]
                })
                .collect()
        })
        .collect()
}

#[test]
#[ignore = "a bench: run with --ignored --nocapture"]
fn mycelium_at_the_world_budget() {
    let points = strands_points(3_000);
    let strands: Vec<Strand<'_>> = points
        .iter()
        .map(|p| Strand {
            points: p,
            width: 0.03,
            blur_scale: 1.0,
        })
        .collect();
    println!(
        "mycelium of {} strands x 13 points, best of 5:",
        strands.len()
    );
    println!("world        | vertices   | MB    | ms");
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
        for _ in 0..5 {
            let mut sink = VertexSink::new();
            let t0 = Instant::now();
            build(&strands, b, &mut sink);
            best = best.min(t0.elapsed().as_secs_f64() * 1e3);
            vertices = sink.vertex_count();
            assert_eq!(sink.float_count() % VERTEX_FLOATS, 0);
        }
        println!(
            "{name:<12} | {vertices:>10} | {:>5.1} | {best:>6.1}",
            (vertices * VERTEX_FLOATS * 4) as f64 / 1e6
        );
    }
}
