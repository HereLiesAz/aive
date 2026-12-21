//! A bench, not a check: the median time of the mesh builders' hot paths, before and after the f32-order relaxation of
//! `docs/RUST-DE-JAVA.md` ("Mesh builders"). Run with
//! `cargo test --release -p aive-core --test mesh_builders_bench -- --ignored --nocapture`; it prints ns per operation (median of
//! eleven runs) and asserts only that something was built.

use aive_core::mesh::agent::{build as agent, Body, Genome, Signal};
use aive_core::mesh::antagonist::{build as antagonist, Body as Ant};
use aive_core::mesh::beads::{marker, spore_bead, Bead};
use aive_core::mesh::queen::{build as queen, Queen};
use aive_core::mesh::{Detail, Material, Pen, VertexSink, P3};
use std::hint::black_box;
use std::time::Instant;

fn median_ns(mut run: impl FnMut() -> usize, ops: usize) -> (f64, usize) {
    let mut times = Vec::new();
    let mut size = 0;
    for _ in 0..11 {
        let t0 = Instant::now();
        size = run();
        times.push(t0.elapsed().as_secs_f64() * 1e9 / ops as f64);
    }
    times.sort_by(f64::total_cmp);
    (times[5], size)
}

fn report(name: &str, ns: f64, floats: usize) {
    println!("{name:<34} {ns:>12.0} ns/op  {floats:>10} floats");
    assert!(floats > 0);
}

fn path(n: usize) -> Vec<P3> {
    (0..n)
        .map(|i| {
            let t = i as f32 * 0.37;
            [t.sin() * 2.0 + t * 0.1, t.cos() + i as f32 * 0.05, t * 0.3]
        })
        .collect()
}

fn pen() -> Pen {
    Pen {
        optical_multiplier: 1.0,
        material: Material {
            roughness: 0.5,
            transmission: 0.2,
            emission: 0.0,
        },
        anchor: Some([0.0, 0.0, 0.0]),
    }
}

#[test]
#[ignore = "a bench: run with --ignored --nocapture"]
fn builders() {
    println!("mesh builders, median of 11 (ns per op; the op is named):");
    let points = path(200);
    let tint = |u: f32| [u, 0.5, 1.0 - u];
    let shape = |_i: usize, a: f32| 1.0 + 0.1 * a.sin();
    let (ns, n) = median_ns(
        || {
            let mut s = VertexSink::new();
            for _ in 0..50 {
                pen().tube(&mut s, &points, 0.05, [0.3, 0.4, 0.5], 12, 1, |_| 1.0);
            }
            black_box(s.float_count())
        },
        50,
    );
    report("tube, plain, 200 pts x 12 sides", ns, n / 50);
    let (ns, n) = median_ns(
        || {
            let mut s = VertexSink::new();
            for _ in 0..50 {
                let t = aive_core::mesh::Tube::new(&points, 0.05, [0.3, 0.4, 0.5], 12)
                    .tint_at(&tint)
                    .radial_shape(&shape)
                    .follow_profile_normals();
                pen().tube_with(&mut s, 1, &t);
            }
            black_box(s.float_count())
        },
        50,
    );
    report("tube, shaped+normals, 200x12", ns, n / 50);
    let (ns, n) = median_ns(
        || {
            let mut s = VertexSink::new();
            for _ in 0..50 {
                pen().plain_sphere(&mut s, [0.0; 3], 1.0, [0.5, 0.5, 0.5], 24);
            }
            black_box(s.float_count())
        },
        50,
    );
    report("plain sphere, 24 bands", ns, n / 50);
    let (ns, n) = median_ns(
        || {
            let mut s = VertexSink::new();
            for _ in 0..2000 {
                pen().speck(&mut s, [1.0, 2.0, 3.0], 0.1, [1.0, 1.0, 0.5]);
            }
            black_box(s.float_count())
        },
        2000,
    );
    report("speck", ns, n / 2000);

    // The agent builder: 90 creatures (ten of each model), a third with a genome, all details.
    let bodies: Vec<Body> = (0..90)
        .map(|i| Body {
            position: [i as f32, 0.0, 1.0],
            radius: 0.6 + (i % 5) as f32 * 0.1,
            seed: i * 7919 + 3,
            blur_scale: 1.0,
            genome: (i % 3 == 0).then_some(Genome {
                body_seed: i * 31,
                arbor_seed: i * 17,
                tail_seed: i * 13,
                pigment: Signal::Excitatory,
                accent: None,
            }),
            detail: [Detail::Full, Detail::Reduced, Detail::Sparse][(i % 3) as usize],
            cinematic: i % 2 == 0,
        })
        .collect();
    let (ns, n) = median_ns(
        || {
            let mut floats = 0;
            for b in &bodies {
                let built = agent(b);
                floats += built.opaque.float_count() + built.glass.float_count();
            }
            black_box(floats)
        },
        bodies.len(),
    );
    report("agent builder (per creature)", ns, n / bodies.len());
    let (ns, n) = median_ns(
        || {
            let mut s = VertexSink::new();
            for i in 0..20 {
                antagonist(
                    &Ant {
                        position: [0.0; 3],
                        radius: 1.0,
                        seed: i,
                        blur_scale: 1.0,
                        keep_every: 1,
                    },
                    &mut s,
                );
            }
            black_box(s.float_count())
        },
        20,
    );
    report("antagonist (per body)", ns, n / 20);
    let (ns, n) = median_ns(
        || {
            let (mut o, mut g) = (VertexSink::new(), VertexSink::new());
            for i in 0..20 {
                queen(
                    &Queen {
                        position: [0.0; 3],
                        radius: 1.0,
                        seed: i,
                        blur_scale: 1.0,
                        keep_every: 1,
                    },
                    &mut o,
                    &mut g,
                );
            }
            black_box(o.float_count() + g.float_count())
        },
        20,
    );
    report("queen (per body)", ns, n / 20);
    let bead = Bead {
        position: [1.0, 2.0, 3.0],
        radius: 0.5,
        blur_scale: 1.0,
        keep_every: 1,
    };
    let (ns, n) = median_ns(
        || {
            let (mut o, mut g) = (VertexSink::new(), VertexSink::new());
            for _ in 0..200 {
                marker(&bead, &mut o);
                spore_bead(&bead, [0.5, 0.6, 0.7], &mut o, &mut g);
            }
            black_box(o.float_count() + g.float_count())
        },
        200,
    );
    report("marker + spore bead", ns, n / 200);
}
