//! A bench, not a check: how long the world's mycelium takes to build in Rust at the budget the world draws (3,000 strands of
//! thirteen points, `SPATIAL_MAX_ASSOCIATIONS`), and how big it is. Run in CI with
//! `cargo test --release -p aive-core --test mesh_bench -- --ignored --nocapture`; it prints, it asserts only that the mesh is whole.

use aive_core::mesh::hypha::hypha_points;
use aive_core::mesh::mycelium::{build, Build, Instances, Strand};
use aive_core::mesh::{VertexSink, SEGMENT_FLOATS, VERTEX_FLOATS};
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
    println!("world        | instances (tube segments, tuft segments, beads) | ms (points and instances) | memory as vertices and as instances");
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
        let mut made = Instances::default();
        for _ in 0..5 {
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
                })
                .collect();
            made = build(&strands, b);
            best = best.min(t0.elapsed().as_secs_f64() * 1e3);
        }
        // Built as vertices (what the world held before) each segment is 18 vertices of a sixteen-float vertex and each bead 24.
        let (tubes, tufts, beads) = (
            made.tubes.len() / SEGMENT_FLOATS,
            made.tufts.len() / SEGMENT_FLOATS,
            made.beads.len() / 4,
        );
        let before = ((tubes + tufts) * 18 + beads * 24) * VERTEX_FLOATS * 4;
        // Now: the instances, and the three templates (18 + 18 + 24 vertices) held once.
        let after = (made.tubes.len() + made.tufts.len() + made.beads.len()) * 4
            + (18 + 18 + 24) * VERTEX_FLOATS * 4;
        println!(
            "{name:<12} | segments {:>7} + tufts {:>7} | beads {beads:>7} | {best:>6.1} ms | before {:>6.1} MB, after {:>5.1} MB ({:.0}x)",
            tubes,
            tufts,
            before as f64 / 1e6,
            after as f64 / 1e6,
            before as f64 / after as f64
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

#[test]
#[ignore = "a bench: run with --ignored --nocapture"]
fn substrate_layout_per_world() {
    use aive_core::mesh::substrate::layout;
    println!("the near biosphere's layout (three zones, 68 cells at most), best of 5:");
    println!("bodies kept clear of | cells | microseconds");
    for bodies in [0_usize, 20, 200] {
        let mut rng = DetRng::new(11);
        let exclusions: Vec<[f32; 3]> = (0..bodies)
            .map(|_| {
                [
                    rng.unit_f32() * 14.0 - 7.0,
                    rng.unit_f32() * 4.0 - 2.0,
                    rng.unit_f32() * 14.0 - 7.0,
                ]
            })
            .collect();
        let mut best = f64::MAX;
        let mut cells = 0;
        for seed in 0..5 {
            let t0 = Instant::now();
            cells = layout(&exclusions, 1 + seed).len();
            best = best.min(t0.elapsed().as_secs_f64() * 1e6);
        }
        println!("{bodies:>20} | {cells:>5} | {best:>12.1}");
        assert!(cells <= 68);
    }
}

#[test]
#[ignore = "a bench: run with --ignored --nocapture"]
fn substrate_deep_and_bokeh_per_world() {
    use aive_core::mesh::substrate::{bokeh, deep_layout, Quality};
    println!("the deep water's cells and the bokeh, best of 5:");
    println!("quality   | bodies | cells | discs | deep us | bokeh us");
    for (name, quality) in [
        ("Lean", Quality::Lean),
        ("Balanced", Quality::Balanced),
        ("Cinematic", Quality::Cinematic),
    ] {
        for bodies in [0_usize, 200] {
            let mut rng = DetRng::new(13);
            let exclusions: Vec<[f32; 3]> = (0..bodies)
                .map(|_| {
                    [
                        rng.unit_f32() * 40.0 - 20.0,
                        rng.unit_f32() * 20.0 - 10.0,
                        rng.unit_f32() * 40.0 - 20.0,
                    ]
                })
                .collect();
            let (mut deep_best, mut bokeh_best) = (f64::MAX, f64::MAX);
            let (mut cells, mut discs) = (0, 0);
            for seed in 0..5 {
                let t0 = Instant::now();
                cells = deep_layout(&exclusions, 1 + seed, quality).len();
                deep_best = deep_best.min(t0.elapsed().as_secs_f64() * 1e6);
                let t1 = Instant::now();
                discs = bokeh(quality, 1 + seed).len();
                bokeh_best = bokeh_best.min(t1.elapsed().as_secs_f64() * 1e6);
            }
            println!("{name:<9} | {bodies:>6} | {cells:>5} | {discs:>5} | {deep_best:>7.1} | {bokeh_best:>8.1}");
            assert!(cells <= 180 && discs <= 110);
        }
    }
}

#[test]
#[ignore = "a bench: run with --ignored --nocapture"]
fn tissue_cords_at_the_world_budget() {
    use aive_core::mesh::cords::{build, Cord, Kind};
    let mut rng = DetRng::new(5);
    let kinds = [
        Kind::Cord,
        Kind::Dependency,
        Kind::Transfer,
        Kind::ConditionalAny,
        Kind::Attacked,
        Kind::Burrowed,
    ];
    let lines: Vec<Vec<[f32; 3]>> = (0..2_000)
        .map(|_| {
            let from = [
                rng.unit_f32() * 20.0,
                rng.unit_f32() * 3.0,
                rng.unit_f32() * 20.0,
            ];
            (0..16)
                .map(|i| {
                    [
                        from[0] + i as f32 * 0.2,
                        from[1] + (i as f32 * 0.7).sin() * 0.1,
                        from[2],
                    ]
                })
                .collect()
        })
        .collect();
    let cords: Vec<Cord<'_>> = lines
        .iter()
        .enumerate()
        .map(|(i, p)| Cord {
            points: p,
            width: 0.03,
            kind: kinds[i % kinds.len()],
            blur_scale: 1.0,
            starts_at_tail: i % 2 == 0,
        })
        .collect();
    println!("2,000 tissue cords of 16 points, best of 5:");
    println!("detail | vertices | MB    | ms");
    for keep in [1, 2, 3] {
        let mut best = f64::MAX;
        let mut vertices = 0;
        for _ in 0..5 {
            let t0 = Instant::now();
            let mut sink = VertexSink::new();
            build(&cords, keep, &mut sink);
            best = best.min(t0.elapsed().as_secs_f64() * 1e3);
            vertices = sink.vertex_count();
        }
        println!(
            "{keep:>6} | {vertices:>8} | {:>5.1} | {best:>6.1}",
            (vertices * VERTEX_FLOATS * 4) as f64 / 1e6
        );
        assert!(vertices > 0);
    }
}

#[test]
#[ignore = "a bench: run with --ignored --nocapture"]
fn lights_per_frame() {
    use aive_core::lights::{build_lights, BodyIn, BurstIn, LightsIn, PulseIn, SporeIn, UseIn};
    println!("one frame's lights (every kind at once), best of 200:");
    println!("bodies | spores | pulses | lights | microseconds");
    for (bodies, spores, pulses) in [(8_usize, 200_usize, 4_usize), (60, 1_200, 40)] {
        let mut rng = DetRng::new(5);
        let mut at = |span: f32| {
            [
                rng.unit_f32() * span,
                rng.unit_f32() * 4.0,
                rng.unit_f32() * span,
            ]
        };
        let ids: Vec<String> = (0..bodies).map(|i| format!("b{i}")).collect();
        let now = 1_700_000_000_000_i64;
        let input = LightsIn {
            now_millis: now,
            bodies: ids
                .iter()
                .enumerate()
                .map(|(i, id)| BodyIn {
                    id: id.clone(),
                    position: at(14.0),
                    radius: 0.4,
                    queen: i == 0,
                    insane: i % 5 == 0,
                    surface: i % 7 == 0,
                })
                .collect(),
            spores: (0..spores)
                .map(|i| SporeIn {
                    id: format!("s{i}"),
                    position: at(16.0),
                    radius: 0.1,
                })
                .collect(),
            connections: (0..pulses)
                .map(|i| (ids[i % bodies].clone(), ids[(i + 1) % bodies].clone()))
                .collect(),
            uses: (0..spores / 4)
                .map(|i| UseIn {
                    spore: format!("s{}", i * 3),
                    at_millis: now - (i as i64 * 7) % 2_400,
                })
                .collect(),
            pulses: (0..pulses)
                .map(|i| PulseIn {
                    from: ids[i % bodies].clone(),
                    to: ids[(i + 1) % bodies].clone(),
                    at_millis: now - (i as i64 * 97) % 5_000,
                })
                .collect(),
            rates: ids.iter().map(|id| (id.clone(), 2.0)).collect(),
            phases: ids.iter().map(|id| (id.clone(), 0.2)).collect(),
            pulse_rates: ids.iter().map(|id| (id.clone(), 3.0)).collect(),
            bursts: ids
                .iter()
                .take(bodies / 4)
                .map(|id| BurstIn {
                    task: id.clone(),
                    at_millis: now - 300,
                })
                .collect(),
        };
        let mut best = f64::MAX;
        let mut lights = 0;
        for _ in 0..200 {
            let t0 = Instant::now();
            lights = build_lights(&input).len();
            best = best.min(t0.elapsed().as_secs_f64() * 1e6);
        }
        println!("{bodies:>6} | {spores:>6} | {pulses:>6} | {lights:>6} | {best:>12.1}");
        assert!(lights > 0);
    }
}
