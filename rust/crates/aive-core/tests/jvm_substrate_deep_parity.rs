//! `aive_core::mesh::substrate::{deep_layout, bokeh}` against Kotlin's `substrateDeepLayoutInKotlin` and `substrateBokehInKotlin`
//! (`RustFixtureTest` in `shared/src/desktopTest` checks the fixture against that Kotlin and writes it).
//! The numbers of cells and discs and their ids and hues must be equal, and every float
//! within the tolerance of `docs/RUST-FLOAT-PARITY.md` (relative `2e-5`, floor 1).

use aive_core::mesh::substrate::{bokeh, deep_layout, Quality};

/// A float written as its raw bits.
fn f(bits: &str) -> f32 {
    f32::from_bits(bits.parse::<i32>().unwrap() as u32)
}

fn close(got: f32, want: f32, what: &str, worst: &mut f32) {
    let diff = (got - want).abs();
    *worst = worst.max(diff / want.abs().max(1.0));
    assert!(
        diff <= 2e-5 * want.abs().max(1.0),
        "{what}: rust {got}, kotlin {want}"
    );
}

#[test]
fn the_deep_layout_and_the_bokeh_match_the_kotlin_transcription() {
    let fixture = include_str!("data/jvm_substrate_deep_fixture.txt");
    let mut lines = fixture.lines();
    let (mut cases, mut cells, mut discs, mut worst) = (0, 0, 0, 0.0_f32);
    while let Some(head) = lines.next() {
        let t: Vec<&str> = head.split(' ').collect();
        assert_eq!(t[0], "D");
        let seed: i32 = t[1].parse().unwrap();
        let quality = Quality::from_ordinal(t[2].parse().unwrap()).unwrap();
        let excluded: usize = t[3].parse().unwrap();
        let exclusions: Vec<[f32; 3]> = (0..excluded)
            .map(|k| [f(t[4 + k * 3]), f(t[5 + k * 3]), f(t[6 + k * 3])])
            .collect();
        let count: usize = t[4 + excluded * 3].parse().unwrap();
        let built = deep_layout(&exclusions, seed, quality);
        assert_eq!(built.len(), count, "cell count, seed {seed} {quality:?}");
        for cell in &built {
            let v: Vec<&str> = lines.next().unwrap().split(' ').collect();
            assert_eq!(v[0], "C");
            assert_eq!(cell.id, v[1].parse::<i32>().unwrap(), "id, seed {seed}");
            assert_eq!(cell.hue, v[6].parse::<i32>().unwrap(), "hue, seed {seed}");
            let got = [
                cell.position[0],
                cell.position[1],
                cell.position[2],
                cell.size,
            ];
            for k in 0..4 {
                close(
                    got[k],
                    f(v[2 + k]),
                    &format!("seed {seed} cell {} float {k}", cell.id),
                    &mut worst,
                );
            }
            cells += 1;
        }
        let head: Vec<&str> = lines.next().unwrap().split(' ').collect();
        assert_eq!(head[0], "B");
        assert_eq!(head[1].parse::<i32>().unwrap(), seed);
        let count: usize = head[3].parse().unwrap();
        let made = bokeh(quality, seed);
        assert_eq!(made.len(), count, "disc count, seed {seed} {quality:?}");
        for disc in &made {
            let v: Vec<&str> = lines.next().unwrap().split(' ').collect();
            assert_eq!(v[0], "O");
            assert_eq!(
                disc.hue,
                v[5].parse::<i32>().unwrap(),
                "disc hue, seed {seed}"
            );
            let got = [
                disc.position[0],
                disc.position[1],
                disc.position[2],
                disc.radius,
            ];
            for k in 0..4 {
                close(
                    got[k],
                    f(v[1 + k]),
                    &format!("seed {seed} disc float {k}"),
                    &mut worst,
                );
            }
            close(
                disc.glow,
                f(v[6]),
                &format!("seed {seed} disc glow"),
                &mut worst,
            );
            discs += 1;
        }
        cases += 1;
    }
    assert_eq!(cases, 120);
    println!(
        "{cases} cases, {cells} deep cells, {discs} discs, worst relative difference {worst:e}"
    );
}
