//! `aive_core::mesh::queen` against Kotlin's `SpatialMeshBuilder.queen`
//! (`RustFixtureTest` in `shared/src/desktopTest` checks the fixture against that Kotlin and writes it).
//! The opaque and the translucent vertex counts must each be equal, and every
//! sampled vertex within the tolerance of `docs/RUST-FLOAT-PARITY.md` (relative `2e-5`, floor 1).

mod common;

use aive_core::mesh::queen::{build, Queen};
use aive_core::mesh::VertexSink;
use common::{check_samples, f};

#[test]
fn the_queen_matches_the_kotlin_transcription() {
    let fixture = include_str!("data/jvm_queen_fixture.txt");
    let mut lines = fixture.lines();
    let mut cases = 0;
    let mut worst = 0.0_f32;
    while let Some(head) = lines.next() {
        let t: Vec<&str> = head.split(' ').collect();
        assert_eq!(t[0], "Q");
        let seed: i32 = t[1].parse().unwrap();
        let queen = Queen {
            position: [f(t[2]), f(t[3]), f(t[4])],
            radius: f(t[5]),
            seed,
            blur_scale: f(t[6]),
            keep_every: t[7].parse().unwrap(),
        };
        let (opaque_count, glass_count): (usize, usize) =
            (t[8].parse().unwrap(), t[9].parse().unwrap());
        let (opaque_sampled, glass_sampled): (usize, usize) =
            (t[10].parse().unwrap(), t[11].parse().unwrap());
        let (mut opaque, mut glass) = (VertexSink::new(), VertexSink::new());
        build(&queen, &mut opaque, &mut glass);
        assert_eq!(
            opaque.vertex_count(),
            opaque_count,
            "opaque count, seed {seed}"
        );
        assert_eq!(
            glass.vertex_count(),
            glass_count,
            "translucent count, seed {seed}"
        );
        worst = worst.max(check_samples(
            &mut lines,
            opaque_sampled,
            &opaque.to_vec(),
            &format!("opaque, seed {seed}"),
        ));
        worst = worst.max(check_samples(
            &mut lines,
            glass_sampled,
            &glass.to_vec(),
            &format!("translucent, seed {seed}"),
        ));
        cases += 1;
    }
    assert_eq!(cases, 6);
    println!("worst relative difference: {worst:e}");
}
