//! `aive_core::mesh::substrate::layout` against Kotlin's `substrateLayoutInKotlin`
//! (`RustFixtureTest` in `shared/src/desktopTest` checks the fixture against that Kotlin and writes it).
//! The number of cells and their ids must be equal, and every position and size within the tolerance of `docs/RUST-FLOAT-PARITY.md`
//! (relative `2e-5`, floor 1).

use aive_core::mesh::substrate::layout;

/// A float written as its raw bits.
fn f(bits: &str) -> f32 {
    f32::from_bits(bits.parse::<i32>().unwrap() as u32)
}

#[test]
fn the_layout_matches_the_kotlin_transcription() {
    let fixture = include_str!("data/jvm_substrate_fixture.txt");
    let mut lines = fixture.lines();
    let (mut cases, mut cells, mut worst) = (0, 0, 0.0_f32);
    while let Some(head) = lines.next() {
        let t: Vec<&str> = head.split(' ').collect();
        assert_eq!(t[0], "L");
        let seed: i32 = t[1].parse().unwrap();
        let excluded: usize = t[2].parse().unwrap();
        let exclusions: Vec<[f32; 3]> = (0..excluded)
            .map(|k| [f(t[3 + k * 3]), f(t[4 + k * 3]), f(t[5 + k * 3])])
            .collect();
        let count: usize = t[3 + excluded * 3].parse().unwrap();
        let built = layout(&exclusions, seed);
        assert_eq!(built.len(), count, "cell count, seed {seed}");
        for cell in &built {
            let v: Vec<&str> = lines.next().unwrap().split(' ').collect();
            assert_eq!(v[0], "C");
            assert_eq!(cell.id, v[1].parse::<i32>().unwrap(), "id, seed {seed}");
            let want = [f(v[2]), f(v[3]), f(v[4]), f(v[5])];
            let got = [
                cell.position[0],
                cell.position[1],
                cell.position[2],
                cell.size,
            ];
            for k in 0..4 {
                let diff = (got[k] - want[k]).abs();
                worst = worst.max(diff / want[k].abs().max(1.0));
                assert!(
                    diff <= 2e-5 * want[k].abs().max(1.0),
                    "seed {seed} cell {} float {k}: rust {}, kotlin {}",
                    cell.id,
                    got[k],
                    want[k]
                );
            }
            cells += 1;
        }
        cases += 1;
    }
    assert_eq!(cases, 200);
    println!("{cases} layouts, {cells} cells, worst relative difference {worst:e}");
}
