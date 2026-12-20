//! `aive_core::mesh::antagonist` against Kotlin's `SpatialMeshBuilder.antagonist`, transcribed into Java
//! (`scripts/gen-jvm-antagonist-fixture.java`). The vertex count must be equal, and every sampled vertex within the
//! tolerance of `docs/RUST-FLOAT-PARITY.md` (relative `2e-5`, floor 1).

use aive_core::mesh::antagonist::{build, Body};
use aive_core::mesh::{VertexSink, VERTEX_FLOATS};

fn f(bits: &str) -> f32 {
    f32::from_bits(bits.parse::<i32>().unwrap() as u32)
}

#[test]
fn the_antagonist_matches_the_kotlin_transcription() {
    let fixture = include_str!("data/jvm_antagonist_fixture.txt");
    let mut lines = fixture.lines();
    let mut cases = 0;
    let mut worst = 0.0_f32;
    while let Some(head) = lines.next() {
        let t: Vec<&str> = head.split(' ').collect();
        assert_eq!(t[0], "A");
        let seed: i32 = t[1].parse().unwrap();
        let body = Body {
            position: [f(t[2]), f(t[3]), f(t[4])],
            radius: f(t[5]),
            seed,
            blur_scale: f(t[6]),
            keep_every: t[7].parse().unwrap(),
        };
        let count: usize = t[8].parse().unwrap();
        let sampled: usize = t[9].parse().unwrap();
        let mut sink = VertexSink::new();
        build(&body, &mut sink);
        assert_eq!(sink.vertex_count(), count, "vertex count, seed {seed}");
        let all = sink.to_vec();
        for _ in 0..sampled {
            let v: Vec<&str> = lines.next().unwrap().split(' ').collect();
            assert_eq!(v[0], "V");
            let index: usize = v[1].parse().unwrap();
            for k in 0..VERTEX_FLOATS {
                let want = f(v[2 + k]);
                let got = all[index * VERTEX_FLOATS + k];
                let tolerance = 2e-5 * want.abs().max(1.0);
                let diff = (got - want).abs();
                worst = worst.max(diff / want.abs().max(1.0));
                assert!(
                    diff <= tolerance,
                    "seed {seed} vertex {index} float {k}: rust {got}, kotlin {want}"
                );
            }
        }
        cases += 1;
    }
    assert_eq!(cases, 6);
    println!("worst relative difference: {worst:e}");
}
