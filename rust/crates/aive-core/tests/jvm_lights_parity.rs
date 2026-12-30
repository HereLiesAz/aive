//! `aive_core::lights` against Kotlin's `spatialLights` (`SpatialLights.kt`) and the functions it calls (`blueGlow`, `blueSpores`,
//! `beatLight`, `pulsesInFlight`, `burstLight`, `pointAlong`, `spatialHyphaPoints`), transcribed into
//! Java. The Kotlin `spatialLights` and the generator are gone and the fixture is frozen. The counts must be equal and every float within the tolerance of `docs/RUST-FLOAT-PARITY.md`
//! (relative `2e-5`, floor 1).

use aive_core::lights::{
    build_lights, BodyIn, BurstIn, Light, LightsIn, PulseIn, SporeIn, UseIn, MAX_LIGHTS,
};

fn f(bits: &str) -> f32 {
    f32::from_bits(bits.parse::<i32>().unwrap() as u32)
}

fn p(t: &[&str]) -> [f32; 3] {
    [f(t[0]), f(t[1]), f(t[2])]
}

fn close(got: f32, want: f32, what: &str, worst: &mut f32) {
    if got.is_nan() && want.is_nan() {
        return;
    }
    let tolerance = 2e-5 * want.abs().max(1.0);
    let diff = (got - want).abs();
    *worst = worst.max(diff / want.abs().max(1.0));
    assert!(diff <= tolerance, "{what}: rust {got}, kotlin {want}");
}

#[test]
fn the_lights_match_the_kotlin_transcription() {
    let fixture = include_str!("data/jvm_lights_fixture.txt");
    let mut lines = fixture.lines();
    let mut cases = 0;
    let mut worst = 0.0_f32;
    // Lights by what made them, to be sure the fixture reaches every kind: blue, beat, pulse, burst, mark.
    let mut kinds = [0usize; 5];
    let mut capped = 0;
    while let Some(head) = lines.next() {
        let t: Vec<&str> = head.split(' ').collect();
        assert_eq!(t[0], "W");
        let counts: Vec<usize> = t[1..9].iter().map(|c| c.parse().unwrap()).collect();
        let mut input = LightsIn {
            now_millis: t[10].parse().unwrap(),
            ..LightsIn::default()
        };
        assert_eq!(
            counts.len(),
            8,
            "bodies, spores, connections, uses, pulses, rates, phases, pulse rates"
        );
        for line in lines.by_ref() {
            if line == "=" {
                break;
            }
            let v: Vec<&str> = line.split(' ').collect();
            match v[0] {
                "B" => input.bodies.push(BodyIn {
                    id: v[1].to_owned(),
                    position: p(&v[2..5]),
                    radius: f(v[5]),
                    queen: v[6] == "1",
                    insane: v[7] == "1",
                    surface: v[8] == "1",
                }),
                "S" => input.spores.push(SporeIn {
                    id: v[1].to_owned(),
                    position: p(&v[2..5]),
                    radius: f(v[5]),
                }),
                "C" => input.connections.push((v[1].to_owned(), v[2].to_owned())),
                "U" => input.uses.push(UseIn {
                    spore: v[1].to_owned(),
                    at_millis: v[2].parse().unwrap(),
                }),
                "P" => input.pulses.push(PulseIn {
                    from: v[1].to_owned(),
                    to: v[2].to_owned(),
                    at_millis: v[3].parse().unwrap(),
                }),
                "R" => input.rates.push((v[1].to_owned(), f(v[2]))),
                "H" => input.phases.push((v[1].to_owned(), f(v[2]))),
                "Q" => input.pulse_rates.push((v[1].to_owned(), f(v[2]))),
                "X" => input.bursts.push(BurstIn {
                    task: v[1].to_owned(),
                    at_millis: v[2].parse().unwrap(),
                }),
                other => panic!("unknown line {other}"),
            }
        }
        assert_eq!(input.bodies.len(), counts[0]);
        assert_eq!(input.spores.len(), counts[1]);
        assert_eq!(input.uses.len(), counts[3]);
        assert_eq!(input.pulses.len(), counts[4]);
        let got = build_lights(&input);
        let mut want: Vec<Light> = Vec::new();
        for line in lines.by_ref() {
            if line == "end" {
                break;
            }
            let w: Vec<&str> = line.split(' ').collect();
            assert_eq!(w[0], "l");
            want.push(Light {
                at: p(&w[1..4]),
                radius: f(w[4]),
                color: p(&w[5..8]),
                strength: f(w[8]),
            });
        }
        let case = format!("case {cases}");
        assert_eq!(got.len(), want.len(), "{case} light count");
        if want.len() == MAX_LIGHTS {
            capped += 1;
        }
        for (i, (g, w)) in got.iter().zip(&want).enumerate() {
            let at = format!("{case} light {i}");
            for k in 0..3 {
                close(g.at[k], w.at[k], &format!("{at} position"), &mut worst);
                close(g.color[k], w.color[k], &format!("{at} colour"), &mut worst);
            }
            close(g.radius, w.radius, &format!("{at} radius"), &mut worst);
            close(
                g.strength,
                w.strength,
                &format!("{at} strength"),
                &mut worst,
            );
            let kind = match g.color {
                [r, ..] if (r - 0.25).abs() < 1e-6 => 0,
                [_, g2, _] if (g2 - 0.72).abs() < 1e-6 => 1,
                [_, g2, _] if (g2 - 0.86).abs() < 1e-6 => 2,
                [_, g2, _] if (g2 - 0.85).abs() < 1e-6 => 3,
                _ => 4,
            };
            kinds[kind] += 1;
        }
        cases += 1;
    }
    assert_eq!(cases, 80);
    println!("blue {} beat {} pulse {} burst {} mark {}, capped cases {capped}, worst relative difference: {worst:e}", kinds[0], kinds[1], kinds[2], kinds[3], kinds[4]);
    assert!(
        kinds.iter().all(|&c| c > 10),
        "the fixture must exercise every kind of light: {kinds:?}"
    );
    assert!(capped > 0, "the fixture must reach the cap");
}
