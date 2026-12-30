//! How far Rust's `sin`, `cos` and the world's `substrate_noise` may sit from the JVM's, stated as a rule and checked
//! against what `StrictMath` (fdlibm, identical on every JVM) answers for 3,000 seeds and 3,000 arguments
//! (`RustFixtureTest` in `shared/src/desktopTest` checks the fixture against that Kotlin and writes it). The rule is in `docs/RUST-FLOAT-PARITY.md`.

use aive_core::mesh::substrate_noise;

const FIXTURE: &str = include_str!("data/jvm_trig_fixture.txt");

fn ulps(a: f64, b: f64) -> u64 {
    let key = |x: f64| {
        let bits = x.to_bits() as i64;
        if bits < 0 {
            i64::MIN - bits
        } else {
            bits
        }
    };
    key(a).abs_diff(key(b))
}

#[test]
fn f64_sin_and_cos_are_within_one_ulp_of_the_jvm() {
    let (mut n, mut max_ulp, mut f32_equal) = (0usize, 0u64, 0usize);
    for line in FIXTURE.lines().filter(|l| l.starts_with("T ")) {
        let f: Vec<&str> = line.split(' ').collect();
        let arg = f64::from(f32::from_bits(f[1].parse::<i32>().unwrap() as u32));
        let sin = f64::from_bits(f[2].parse::<i64>().unwrap() as u64);
        let cos = f64::from_bits(f[3].parse::<i64>().unwrap() as u64);
        max_ulp = max_ulp.max(ulps(arg.sin(), sin)).max(ulps(arg.cos(), cos));
        f32_equal += usize::from(arg.sin() as f32 == sin as f32);
        f32_equal += usize::from(arg.cos() as f32 == cos as f32);
        n += 1;
    }
    assert_eq!(n, 3_000);
    assert!(
        max_ulp <= 1,
        "Rust's sin or cos is {max_ulp} ulps from the JVM's"
    );
    // Rounded to the f32 the world uses, they agree except where a 1-ulp double difference straddles a rounding boundary.
    assert!(
        f32_equal * 1000 >= n * 2 * 999,
        "only {f32_equal} of {} f32 results agree",
        n * 2
    );
}

#[test]
fn substrate_noise_agrees_with_the_jvm_to_the_last_float_digit_or_so() {
    let (mut n, mut equal, mut worst) = (0usize, 0usize, 0f32);
    for line in FIXTURE.lines().filter(|l| l.starts_with("N ")) {
        let f: Vec<&str> = line.split(' ').collect();
        let seed: i32 = f[1].parse().unwrap();
        let jvm = f32::from_bits(f[2].parse::<i32>().unwrap() as u32);
        let rust = substrate_noise(seed);
        equal += usize::from(rust == jvm);
        worst = worst.max((rust - jvm).abs());
        n += 1;
    }
    assert_eq!(n, 3_000);
    // Measured on 2,000,000 seeds between the JVM's Math.sin and StrictMath.sin: 41 differ. Any that differ do so by one rounding.
    assert!(
        equal * 1000 >= n * 999,
        "only {equal} of {n} noise values are bit-equal"
    );
    assert!(worst < 1e-6, "noise differs by {worst}");
}

#[test]
fn hypha_points_agree_with_the_java_transcription_of_spatial_hypha_points() {
    use aive_core::mesh::hypha::hypha_points;
    let fixture = include_str!("data/jvm_hypha_fixture.txt");
    let mut cases = 0;
    for line in fixture.lines().filter(|l| l.starts_with("H ")) {
        let f: Vec<i64> = line[2..]
            .split(' ')
            .map(|v| v.parse::<i64>().unwrap())
            .collect();
        let float = |i: usize| f32::from_bits(f[i] as i32 as u32);
        let seed = f[0] as i32;
        let from = [float(1), float(2), float(3)];
        let to = [float(4), float(5), float(6)];
        let count = f[7] as usize;
        let got = hypha_points(seed, from, to);
        assert_eq!(got.len(), count, "seed {seed}");
        for (i, p) in got.iter().enumerate() {
            for (k, &v) in p.iter().enumerate() {
                let want = float(8 + i * 3 + k);
                assert!(
                    v == want || (v - want).abs() <= 2e-5 * want.abs().max(1.0),
                    "seed {seed} point {i}: {v} against {want}"
                );
            }
        }
        cases += 1;
    }
    assert_eq!(cases, 400);
}
