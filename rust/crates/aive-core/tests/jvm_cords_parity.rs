//! `aive_core::mesh::cords` (every cord kind but `Memory`) against Kotlin's `SpatialMeshBuilder.cord`
//! (`RustFixtureTest` in `shared/src/desktopTest` checks the fixture against that Kotlin and writes it).
//! Vertex counts must be equal, and every sampled vertex within the tolerance of
//! `docs/RUST-FLOAT-PARITY.md` (relative `2e-5`, floor 1).

mod common;

use aive_core::mesh::cords::{build, Cord, Kind};
use aive_core::mesh::VertexSink;
use common::{check_samples, f};

#[test]
fn the_cords_match_the_kotlin_transcription() {
    let fixture = include_str!("data/jvm_cords_fixture.txt");
    let mut lines = fixture.lines();
    let (mut cases, mut vertices, mut worst) = (0, 0, 0.0_f32);
    while let Some(head) = lines.next() {
        let t: Vec<&str> = head.split(' ').collect();
        assert_eq!(t[0], "K");
        let keep: usize = t[2].parse().unwrap();
        let (cords_n, count, sampled): (usize, usize, usize) = (
            t[3].parse().unwrap(),
            t[4].parse().unwrap(),
            t[5].parse().unwrap(),
        );
        let mut owned = Vec::new();
        for _ in 0..cords_n {
            let c: Vec<&str> = lines.next().unwrap().split(' ').collect();
            assert_eq!(c[0], "C");
            let n: usize = c[5].parse().unwrap();
            let points: Vec<[f32; 3]> = (0..n)
                .map(|i| [f(c[6 + i * 3]), f(c[7 + i * 3]), f(c[8 + i * 3])])
                .collect();
            owned.push((
                Kind::parse(c[1]).expect("not Memory"),
                c[2] == "1",
                f(c[3]),
                f(c[4]),
                points,
            ));
        }
        let cords: Vec<Cord<'_>> = owned
            .iter()
            .map(|(kind, tail, blur, width, points)| Cord {
                points,
                width: *width,
                kind: *kind,
                blur_scale: *blur,
                starts_at_tail: *tail,
            })
            .collect();
        let mut sink = VertexSink::new();
        build(&cords, keep, &mut sink);
        assert_eq!(sink.vertex_count(), count, "vertex count, case {}", t[1]);
        worst = worst.max(check_samples(&mut lines, sampled, &sink.to_vec(), t[1]));
        vertices += count;
        cases += 1;
    }
    assert_eq!(cases, 60);
    println!("{cases} cases, {vertices} vertices, worst relative difference {worst:e}");
}
