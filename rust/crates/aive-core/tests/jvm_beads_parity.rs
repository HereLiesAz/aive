//! `aive_core::mesh::beads` (the selection marker and the spore bead) against Kotlin's `marker` and `sporeBead`
//! (`RustFixtureTest` in `shared/src/desktopTest` checks the fixture against that Kotlin and writes it).
//! Vertex counts must be equal, and every sampled vertex within the tolerance of
//! `docs/RUST-FLOAT-PARITY.md` (relative `2e-5`, floor 1).

mod common;

use aive_core::mesh::beads::{marker, spore_bead, Bead};
use aive_core::mesh::VertexSink;
use common::{check_samples, f};

fn bead(t: &[&str], radius_scale: f32) -> Bead {
    Bead {
        position: [f(t[2]), f(t[3]), f(t[4])],
        radius: f(t[5]) * radius_scale,
        blur_scale: f(t[6]),
        keep_every: t[8].parse().unwrap(),
    }
}

#[test]
fn the_marker_matches_the_kotlin_transcription() {
    let fixture = include_str!("data/jvm_marker_fixture.txt");
    let mut lines = fixture.lines();
    let mut cases = 0;
    while let Some(head) = lines.next() {
        let t: Vec<&str> = head.split(' ').collect();
        assert_eq!(t[0], "M");
        let (count, sampled): (usize, usize) = (t[9].parse().unwrap(), t[10].parse().unwrap());
        let mut sink = VertexSink::new();
        marker(&bead(&t, 1.0), &mut sink);
        assert_eq!(sink.vertex_count(), count, "vertex count, seed {}", t[1]);
        check_samples(&mut lines, sampled, &sink.to_vec(), t[1]);
        cases += 1;
    }
    assert_eq!(cases, 6);
}

#[test]
fn the_spore_bead_matches_the_kotlin_transcription() {
    let fixture = include_str!("data/jvm_spore_fixture.txt");
    let mut lines = fixture.lines();
    let mut cases = 0;
    while let Some(head) = lines.next() {
        let t: Vec<&str> = head.split(' ').collect();
        assert_eq!(t[0], "S");
        // The transcription alternates the released spore and the blue bead, and draws a tenth of the printed radius.
        let color = if cases % 2 == 0 {
            [1.1, 0.8, 0.3]
        } else {
            [0.3, 0.55, 1.3]
        };
        let (counts, sampled): ((usize, usize), (usize, usize)) = (
            (t[8].parse().unwrap(), t[9].parse().unwrap()),
            (t[10].parse().unwrap(), t[11].parse().unwrap()),
        );
        let (mut opaque, mut glass) = (VertexSink::new(), VertexSink::new());
        let mut body = bead(&t, 0.1);
        body.keep_every = t[7].parse().unwrap();
        spore_bead(&body, color, &mut opaque, &mut glass);
        assert_eq!(
            opaque.vertex_count(),
            counts.0,
            "opaque count, seed {}",
            t[1]
        );
        assert_eq!(
            glass.vertex_count(),
            counts.1,
            "translucent count, seed {}",
            t[1]
        );
        check_samples(&mut lines, sampled.0, &opaque.to_vec(), t[1]);
        check_samples(&mut lines, sampled.1, &glass.to_vec(), t[1]);
        cases += 1;
    }
    assert_eq!(cases, 6);
}
