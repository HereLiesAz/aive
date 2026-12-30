//! The creature parts (`aive_core::mesh::parts`: eye, filament, veil, perforated sail, trumpet) against the frozen reference the Kotlin
//! builder left (it is gone, so the data is never regenerated). The vertex counts of both ranges must be equal, the sum of every float of every vertex
//! within `1e-4` of the sum of their magnitudes, and every sampled vertex within the tolerance of `docs/RUST-FLOAT-PARITY.md` (relative `2e-5`, floor 1).

use aive_core::kotlin_random::KotlinRandom;
use aive_core::mesh::parts::{eye, filament, perforated_sail, trumpet, veil, EyeSpec, Filament};
use aive_core::mesh::{Builder, Detail, Pen, MEMBRANE, NEON_HAIR, P3, VERTEX_FLOATS};

fn f(bits: &str) -> f32 {
    f32::from_bits(bits.parse::<i32>().unwrap() as u32)
}

fn floats(parts: &[&str]) -> Vec<f32> {
    parts.iter().map(|p| f(p)).collect()
}

fn p3(v: &[f32]) -> P3 {
    [v[0], v[1], v[2]]
}

fn detail(n: usize) -> Detail {
    [Detail::Full, Detail::Reduced, Detail::Sparse][n]
}

fn builder(detail: Detail, multiplier: f32, anchor: Option<P3>) -> Builder {
    Builder::new(
        Pen {
            optical_multiplier: multiplier,
            material: MEMBRANE,
            anchor,
        },
        detail,
    )
}

/// What a case built, against the report the Java transcription printed.
fn compare<'a>(
    name: &str,
    n: usize,
    b: &Builder,
    lines: &mut std::iter::Peekable<std::str::Lines<'a>>,
) {
    let head: Vec<&str> = lines.next().unwrap().split(' ').collect();
    assert_eq!((head[0], head[1]), ("X", name));
    assert_eq!(head[2], n.to_string());
    let (want_opaque, want_glass): (usize, usize) =
        (head[3].parse().unwrap(), head[4].parse().unwrap());
    assert_eq!(
        b.opaque.vertex_count(),
        want_opaque,
        "{name} {n}: opaque vertices"
    );
    assert_eq!(
        b.glass.vertex_count(),
        want_glass,
        "{name} {n}: translucent vertices"
    );
    let opaque = b.opaque.to_vec();
    let glass = b.glass.to_vec();
    for (tag, got) in [("SO", &opaque), ("SG", &glass)] {
        let line = lines.next().unwrap();
        let w: Vec<&str> = line.split(' ').collect();
        assert_eq!(w[0], tag);
        for k in 0..VERTEX_FLOATS {
            let want_sum: f64 = w[1 + 2 * k].parse().unwrap();
            let want_abs: f64 = w[2 + 2 * k].parse().unwrap();
            let sum: f64 = got.chunks(VERTEX_FLOATS).map(|v| f64::from(v[k])).sum();
            assert!(
                (sum - want_sum).abs() <= 1e-4 * want_abs.max(1.0),
                "{name} {n} {tag} float {k}: rust sum {sum}, kotlin {want_sum}"
            );
        }
    }
    while let Some(line) = lines.next_if(|l| l.starts_with("V ") || l.starts_with("W ")) {
        let w: Vec<&str> = line.split(' ').collect();
        let index: usize = w[1].parse().unwrap();
        let got = if w[0] == "V" { &opaque } else { &glass };
        for (k, want) in floats(&w[2..]).iter().enumerate() {
            let have = got[index * VERTEX_FLOATS + k];
            assert!(
                (have - want).abs() <= 2e-5 * want.abs().max(1.0),
                "{name} {n} {} vertex {index} float {k}: rust {have}, kotlin {want}",
                w[0]
            );
        }
    }
}

fn parse(line: &str) -> Vec<f32> {
    let w: Vec<&str> = line.split(' ').collect();
    assert_eq!(w[0], "I");
    floats(&w[1..])
}

#[test]
fn the_parts_match_the_kotlin_transcription() {
    let fixture = include_str!("data/jvm_parts_fixture.txt");
    let mut lines = fixture.lines().peekable();
    let mut seen = [0_usize; 5];
    while let Some(head) = lines.next() {
        let t: Vec<&str> = head.split(' ').collect();
        let n: usize = t[1].parse().unwrap();
        let det = detail(t[2].parse().unwrap());
        let i = parse(lines.next().unwrap());
        match t[0] {
            "E" => {
                let seed: i32 = t[3].parse().unwrap();
                let socketed = t[4] == "1";
                let (center, d, r, membrane) = (p3(&i[0..3]), p3(&i[3..6]), i[6], p3(&i[7..10]));
                let mut b = builder(det, 1.5, n.is_multiple_of(2).then_some(center));
                let socket = |p: P3| {
                    let k = r * 0.06;
                    [
                        (p[0] - d[0] * k) * 0.97,
                        (p[1] - d[1] * k) * 0.97,
                        (p[2] - d[2] * k) * 0.97,
                    ]
                };
                let mut spec = EyeSpec::new(center, d, r, seed, membrane);
                if socketed {
                    spec.aperture_width = 0.55;
                    spec.aperture_height = 1.21;
                    spec.round_aperture = true;
                    spec.socket = Some(&socket);
                }
                eye(&mut b, &spec);
                compare("eye", n, &b, &mut lines);
                seen[0] += 1;
            }
            "F" => {
                let seed: i32 = t[3].parse().unwrap();
                let (root, dir) = (p3(&i[0..3]), p3(&i[3..6]));
                let mut h =
                    Filament::new(root, dir, i[6], i[7], p3(&i[8..11]), i[11], p3(&i[12..15]));
                h.fork = t[4] == "1";
                h.dew = i[15];
                h.material = NEON_HAIR;
                let mut b = builder(det, 1.0, Some(root));
                let mut rng = KotlinRandom::new(seed);
                for _ in 0..6 {
                    filament(&mut b, &h, &mut rng);
                }
                // The generator is left where Kotlin's was.
                assert_eq!((rng.next_int() as f32).to_bits(), i[16].to_bits());
                compare("filament", n, &b, &mut lines);
                seen[1] += 1;
            }
            "L" => {
                let root = p3(&i[0..3]);
                let mut b = builder(det, 1.0, Some(root));
                veil(
                    &mut b,
                    root,
                    p3(&i[3..6]),
                    [0.0, 1.0, 0.0],
                    i[6],
                    i[7],
                    i[8],
                    p3(&i[9..12]),
                    p3(&i[12..15]),
                );
                compare("veil", n, &b, &mut lines);
                seen[2] += 1;
            }
            "A" => {
                let root = p3(&i[0..3]);
                let mut b = builder(det, 1.0, Some(root));
                perforated_sail(&mut b, root, p3(&i[3..6]), p3(&i[6..9]), i[9], i[10]);
                compare("sail", n, &b, &mut lines);
                seen[3] += 1;
            }
            "T" => {
                let root = p3(&i[0..3]);
                let mut b = builder(det, 1.0, Some(root));
                trumpet(&mut b, root, p3(&i[3..6]), i[6], i[7], i[8], p3(&i[9..12]));
                compare("trumpet", n, &b, &mut lines);
                seen[4] += 1;
            }
            other => panic!("unknown case {other}"),
        }
    }
    assert_eq!(seen, [9, 9, 6, 6, 6]);
}
