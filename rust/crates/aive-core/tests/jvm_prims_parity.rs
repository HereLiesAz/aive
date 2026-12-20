//! The creature-mesh primitives against Kotlin's, transcribed into Java (`scripts/gen-jvm-agent-fixture.java prims`): the generator's draws,
//! the colour helpers, the Catmull-Rom curve and the tube with every option. Vertex counts must be equal and every float within the tolerance
//! of `docs/RUST-FLOAT-PARITY.md` (relative `2e-5`, floor 1).

use aive_core::kotlin_random::KotlinRandom;
use aive_core::mesh::{
    catmull_rom, glowing, mix, Material, Pen, Tube, VertexSink, MEMBRANE, P3, SOLID, VERTEX_FLOATS,
};

fn f(bits: &str) -> f32 {
    f32::from_bits(bits.parse::<i32>().unwrap() as u32)
}

fn close(got: f32, want: f32) -> bool {
    (got - want).abs() <= 2e-5 * want.abs().max(1.0)
}

fn near(got: f32, want: f32, what: &str) {
    assert!(close(got, want), "{what}: rust {got}, kotlin {want}");
}

fn floats(parts: &[&str]) -> Vec<f32> {
    parts.iter().map(|p| f(p)).collect()
}

fn p3(v: &[f32]) -> P3 {
    [v[0], v[1], v[2]]
}

#[test]
fn the_generator_draws_what_kotlin_draws() {
    let fixture = include_str!("data/jvm_prims_fixture.txt");
    let mut cases = 0;
    for line in fixture.lines().filter(|l| l.starts_with("R ")) {
        let t: Vec<&str> = line.split(' ').collect();
        let seed: i32 = t[1].parse().unwrap();
        let mut r = KotlinRandom::new(seed);
        let mut at = 2;
        let want = |at: &mut usize| {
            let v = t[*at];
            *at += 1;
            v
        };
        for _ in 0..4 {
            assert_eq!(r.next_int().to_string(), want(&mut at), "seed {seed}");
        }
        for _ in 0..4 {
            assert_eq!(
                i32::from(r.next_boolean()).to_string(),
                want(&mut at),
                "seed {seed}"
            );
        }
        for (from, until) in [
            (0, 3),
            (0, 4),
            (0, 14),
            (0, 40),
            (0, 24),
            (5, 30),
            (0, 1),
            (0, 8),
            (0, 2),
            (3, 1_000_003),
            (-5, 11),
            (0, 3),
            (0, 26),
        ] {
            assert_eq!(
                r.next_int_range(from, until).to_string(),
                want(&mut at),
                "seed {seed} range {from}..{until}"
            );
        }
        assert_eq!(
            r.next_int_below(7).to_string(),
            want(&mut at),
            "seed {seed}"
        );
        for _ in 0..3 {
            let bits = (r.next_float().to_bits() as i32).to_string();
            assert_eq!(bits, want(&mut at), "seed {seed}");
        }
        cases += 1;
    }
    assert_eq!(cases, 8);
}

#[test]
fn colours_and_curves_match() {
    let fixture = include_str!("data/jvm_prims_fixture.txt");
    let (mut colours, mut curves) = (0, 0);
    for line in fixture.lines() {
        let t: Vec<&str> = line.split(' ').collect();
        if t[0] == "M" {
            let v = floats(&t[1..]);
            let (a, b, factor, k) = (p3(&v[0..3]), p3(&v[3..6]), v[6], v[7]);
            for (got, want) in glowing(a, factor).iter().zip(&v[8..11]) {
                near(*got, *want, "glowing");
            }
            for (got, want) in mix(a, b, k).iter().zip(&v[11..14]) {
                near(*got, *want, "mix");
            }
            colours += 1;
        } else if t[0] == "K" {
            let count: usize = t[1].parse().unwrap();
            let per: usize = t[2].parse().unwrap();
            let made: usize = t[3].parse().unwrap();
            let v = floats(&t[4..]);
            let pts: Vec<P3> = v[..count * 3].chunks(3).map(p3).collect();
            let curve = catmull_rom(&pts, per);
            assert_eq!(curve.len(), made);
            for (i, p) in curve.iter().enumerate() {
                for k in 0..3 {
                    near(p[k], v[count * 3 + i * 3 + k], "curve");
                }
            }
            curves += 1;
        }
    }
    assert_eq!((colours, curves), (24, 6));
}

#[test]
fn a_tube_with_every_option_matches() {
    let fixture = include_str!("data/jvm_prims_fixture.txt");
    let mut lines = fixture.lines().peekable();
    let mut cases = 0;
    while let Some(head) = lines.next() {
        if !head.starts_with("C ") {
            continue;
        }
        let t: Vec<&str> = head.split(' ').collect();
        let n: usize = t[1].parse().unwrap();
        let mask: u32 = t[2].parse().unwrap();
        let detail: usize = t[3].parse().unwrap();
        let sides: usize = t[4].parse().unwrap();
        let opaque_count: usize = t[6].parse().unwrap();
        let glass_count: usize = t[7].parse().unwrap();
        let ring_points: usize = t[8].parse().unwrap();
        let point_count: usize = t[9].parse().unwrap();
        let v = floats(&t[10..]);
        let (width, color, multiplier, roughness) = (v[0], p3(&v[1..4]), v[4], v[5]);
        let anchor = (v[6] == 1.0).then(|| p3(&v[7..10]));
        let points: Vec<P3> = (0..point_count)
            .map(|_| {
                let l = lines.next().unwrap();
                let w: Vec<&str> = l.split(' ').collect();
                assert_eq!(w[0], "P");
                p3(&floats(&w[1..]))
            })
            .collect();
        let pen = Pen {
            optical_multiplier: multiplier,
            material: if (roughness - MEMBRANE.roughness).abs() < 1e-6 {
                MEMBRANE
            } else {
                SOLID
            },
            anchor,
        };
        let keep_every = [1, 2, 3][detail];

        let tint_at = |u: f32| [u, 1.0 - u, 0.5 * u];
        let radial_shape =
            |i: usize, a: f32| 1.0 + 0.2 * (f64::from(a * 3.0 + i as f32 * 0.7).sin() as f32);
        let lateral = |i: usize| {
            let i = i as f32;
            [0.05 * i, 0.02 * i * i, -0.03 * i]
        };
        let radial_tint = |i: usize, j: usize| [0.1 * j as f32, 0.05 * i as f32, 0.3];
        let material_at = |u: f32| Material {
            roughness: 0.1 + 0.5 * u,
            transmission: u,
            emission: 0.3 - 0.2 * u,
        };
        let profile = |u: f32| 1.0 - 0.6 * u;
        let mut tube = Tube::new(&points, width, color, sides);
        if mask & 1 != 0 {
            tube = tube.tint_at(&tint_at);
        }
        if mask & 2 != 0 {
            tube = tube.follow_profile_normals();
        }
        if mask & 4 != 0 {
            tube = tube.radial_shape(&radial_shape);
        }
        if mask & 8 != 0 {
            tube = tube.lateral_offset(&lateral);
        }
        if mask & 16 != 0 {
            tube = tube.radial_tint(&radial_tint);
        }
        if mask & 32 != 0 {
            tube = tube.material_at(&material_at);
        }
        if mask & 64 != 0 {
            tube = tube.not_thinnable();
        }
        if mask & 128 != 0 {
            tube = tube.material(MEMBRANE);
        }
        if mask & 256 != 0 {
            tube = tube.profile(&profile);
        }
        let mut sink = VertexSink::new();
        let rings = pen.tube_with(&mut sink, keep_every, &tube);
        let (mut opaque, mut glass) = (sink.to_vec(), Vec::new());
        if mask & 512 != 0 {
            std::mem::swap(&mut opaque, &mut glass);
        }
        assert_eq!(
            opaque.len() / VERTEX_FLOATS,
            opaque_count,
            "case {n}: opaque vertices"
        );
        assert_eq!(
            glass.len() / VERTEX_FLOATS,
            glass_count,
            "case {n}: translucent vertices"
        );
        for (tag, got, count) in [("V", &opaque, opaque_count), ("W", &glass, glass_count)] {
            for i in 0..count {
                let w: Vec<&str> = lines.next().unwrap().split(' ').collect();
                assert_eq!(w[0], tag);
                for (k, want) in floats(&w[1..]).iter().enumerate() {
                    near(
                        got[i * VERTEX_FLOATS + k],
                        *want,
                        &format!("case {n} vertex {i} float {k}"),
                    );
                }
            }
        }
        assert_eq!(
            rings.iter().map(Vec::len).sum::<usize>(),
            ring_points,
            "case {n}: ring points"
        );
        for (i, ring) in rings.iter().enumerate() {
            for (j, s) in ring.iter().enumerate() {
                let w: Vec<&str> = lines.next().unwrap().split(' ').collect();
                assert_eq!(
                    (w[0], w[1], w[2]),
                    ("Q", i.to_string().as_str(), j.to_string().as_str())
                );
                let want = floats(&w[3..]);
                for k in 0..3 {
                    near(s.p[k], want[k], &format!("case {n} ring {i}.{j} point"));
                    near(
                        s.n[k],
                        want[3 + k],
                        &format!("case {n} ring {i}.{j} normal"),
                    );
                }
            }
        }
        cases += 1;
    }
    assert_eq!(cases, 28);
}
