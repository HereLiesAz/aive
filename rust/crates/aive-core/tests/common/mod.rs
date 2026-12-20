//! Shared by the creature parity tests: reading a Java-transcription fixture (`scripts/gen-jvm-creature-fixtures.java`) and
//! holding sampled vertices to the tolerance of `docs/RUST-FLOAT-PARITY.md` (relative `2e-5`, floor 1).

use aive_core::mesh::VERTEX_FLOATS;

/// A float written as its raw bits.
pub(crate) fn f(bits: &str) -> f32 {
    f32::from_bits(bits.parse::<i32>().unwrap() as u32)
}

/// Checks the `sampled` vertex lines that follow a header against `all` (every float built), returning the worst relative difference.
pub(crate) fn check_samples<'a>(
    lines: &mut impl Iterator<Item = &'a str>,
    sampled: usize,
    all: &[f32],
    label: &str,
) -> f32 {
    let mut worst = 0.0_f32;
    for _ in 0..sampled {
        let v: Vec<&str> = lines.next().unwrap().split(' ').collect();
        assert_eq!(v[0], "V");
        let index: usize = v[1].parse().unwrap();
        for k in 0..VERTEX_FLOATS {
            let want = f(v[2 + k]);
            let got = all[index * VERTEX_FLOATS + k];
            let diff = (got - want).abs();
            worst = worst.max(diff / want.abs().max(1.0));
            assert!(
                diff <= 2e-5 * want.abs().max(1.0),
                "{label} vertex {index} float {k}: rust {got}, kotlin {want}"
            );
        }
    }
    worst
}
