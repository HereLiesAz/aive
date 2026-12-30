//! `aive_core::mesh::tardigrade` against Kotlin's `SpatialMeshBuilder.tardigrade`
//! (`RustFixtureTest` in `shared/src/desktopTest` checks the fixture against that Kotlin and writes it).
//! The vertex count must be equal, and every sampled vertex within the
//! tolerance of `docs/RUST-FLOAT-PARITY.md` (relative `2e-5`, floor 1).

mod common;

use aive_core::mesh::tardigrade::{build, Clerk};
use aive_core::mesh::VertexSink;
use common::{check_samples, f};

#[test]
fn the_clerk_matches_the_kotlin_transcription() {
    let fixture = include_str!("data/jvm_tardigrade_fixture.txt");
    let mut lines = fixture.lines();
    let mut cases = 0;
    let mut worst = 0.0_f32;
    while let Some(head) = lines.next() {
        let t: Vec<&str> = head.split(' ').collect();
        assert_eq!(t[0], "T");
        let seed: i32 = t[1].parse().unwrap();
        let clerk = Clerk {
            position: [f(t[2]), f(t[3]), f(t[4])],
            radius: f(t[5]),
            seed,
            blur_scale: f(t[6]),
            collecting: t[7] == "1",
            keep_every: t[8].parse().unwrap(),
        };
        let count: usize = t[9].parse().unwrap();
        let sampled: usize = t[10].parse().unwrap();
        let mut sink = VertexSink::new();
        build(&clerk, &mut sink);
        assert_eq!(sink.vertex_count(), count, "vertex count, seed {seed}");
        worst = worst.max(check_samples(
            &mut lines,
            sampled,
            &sink.to_vec(),
            &format!("seed {seed}"),
        ));
        cases += 1;
    }
    assert_eq!(cases, 6);
    println!("worst relative difference: {worst:e}");
}
