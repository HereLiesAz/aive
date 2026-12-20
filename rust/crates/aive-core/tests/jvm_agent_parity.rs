//! The agent builders (`aive_core::mesh::agent`, `agent_body` and `plumed`) against Kotlin's `SpatialMeshBuilder.agent` and `plumedAgent`,
//! transcribed into Java (`scripts/gen-jvm-agent-fixture.java agents`, drawing from the real Kotlin `Random`). Seventy-two creatures: eight
//! of each of the nine models, a third with a genome, the three details, some on Cinematic. The vertex counts of both ranges must be
//! equal, the sum of every float of every vertex within `1e-4` of the sum of their magnitudes, and every sampled vertex within the
//! tolerance of `docs/RUST-FLOAT-PARITY.md` (relative `2e-5`, floor 1).

use aive_core::mesh::agent::{build, has_hitchhikers, has_pores, Body, Genome, Model, Signal};
use aive_core::mesh::{Detail, VERTEX_FLOATS};

fn f(bits: &str) -> f32 {
    f32::from_bits(bits.parse::<i32>().unwrap() as u32)
}

fn signal(n: i32) -> Signal {
    [
        Signal::Excitatory,
        Signal::Inhibitory,
        Signal::Modulatory,
        Signal::Unclassified,
    ][n as usize]
}

#[test]
fn the_agents_match_the_kotlin_transcription() {
    let fixture = include_str!("data/jvm_agents_fixture.txt");
    let mut lines = fixture.lines().peekable();
    let mut cases = 0;
    let mut by_model = [0_usize; 9];
    let (mut pores, mut riders, mut glass_cases) = (0, 0, 0);
    let mut worst = 0.0_f32;
    while let Some(head) = lines.next() {
        let t: Vec<&str> = head.split(' ').collect();
        assert_eq!(t[0], "G");
        let n: usize = t[1].parse().unwrap();
        let detail =
            [Detail::Full, Detail::Reduced, Detail::Sparse][t[2].parse::<usize>().unwrap()];
        let seed: i32 = t[3].parse().unwrap();
        let genome = (t[5] == "1").then(|| Genome {
            body_seed: t[6].parse().unwrap(),
            arbor_seed: t[7].parse().unwrap(),
            tail_seed: t[8].parse().unwrap(),
            pigment: signal(t[9].parse().unwrap()),
            accent: match t[10].parse::<i32>().unwrap() {
                -1 => None,
                a => Some(signal(a)),
            },
        });
        let input: Vec<&str> = lines.next().unwrap().split(' ').collect();
        assert_eq!(input[0], "I");
        let body = Body {
            position: [f(input[1]), f(input[2]), f(input[3])],
            radius: f(input[4]),
            seed,
            blur_scale: f(input[5]),
            genome,
            detail,
            cinematic: t[4] == "1",
        };
        let b = build(&body);
        let name = format!("agent {n} (seed {seed}, {:?})", Model::for_seed(seed));
        let x: Vec<&str> = lines.next().unwrap().split(' ').collect();
        assert_eq!((x[0], x[1]), ("X", "agent"));
        let (want_opaque, want_glass): (usize, usize) =
            (x[3].parse().unwrap(), x[4].parse().unwrap());
        assert_eq!(
            b.opaque.vertex_count(),
            want_opaque,
            "{name}: opaque vertices"
        );
        assert_eq!(
            b.glass.vertex_count(),
            want_glass,
            "{name}: translucent vertices"
        );
        let opaque = b.opaque.to_vec();
        let glass = b.glass.to_vec();
        for (tag, got) in [("SO", &opaque), ("SG", &glass)] {
            let w: Vec<&str> = lines.next().unwrap().split(' ').collect();
            assert_eq!(w[0], tag);
            for k in 0..VERTEX_FLOATS {
                let want_sum: f64 = w[1 + 2 * k].parse().unwrap();
                let want_abs: f64 = w[2 + 2 * k].parse().unwrap();
                let sum: f64 = got.chunks(VERTEX_FLOATS).map(|v| f64::from(v[k])).sum();
                assert!(
                    (sum - want_sum).abs() <= 1e-4 * want_abs.max(1.0),
                    "{name} {tag} float {k}: rust sum {sum}, kotlin {want_sum}"
                );
            }
        }
        while let Some(line) = lines.next_if(|l| l.starts_with("V ") || l.starts_with("W ")) {
            let w: Vec<&str> = line.split(' ').collect();
            let index: usize = w[1].parse().unwrap();
            let got = if w[0] == "V" { &opaque } else { &glass };
            for k in 0..VERTEX_FLOATS {
                let want = f(w[2 + k]);
                let have = got[index * VERTEX_FLOATS + k];
                let diff = (have - want).abs();
                worst = worst.max(diff / want.abs().max(1.0));
                assert!(
                    diff <= 2e-5 * want.abs().max(1.0),
                    "{name} {} vertex {index} float {k}: rust {have}, kotlin {want}",
                    w[0]
                );
            }
        }
        cases += 1;
        by_model[Model::for_seed(seed).ordinal()] += 1;
        pores += usize::from(has_pores(seed) && detail != Detail::Sparse);
        riders += usize::from(has_hitchhikers(seed) && detail == Detail::Full);
        glass_cases += usize::from(want_glass > 0);
    }
    assert_eq!(cases, 72);
    assert_eq!(by_model, [8; 9]);
    // The optional parts are exercised: pores, hitchhikers and the translucent range turn up in several creatures.
    assert!(
        pores >= 4 && riders >= 2 && glass_cases >= 12,
        "{pores} {riders} {glass_cases}"
    );
    println!("agents: worst relative difference {worst:e} over {cases} creatures");
}
