//! `aive_core::frame` against Kotlin's `spatialFramePartsInKotlin` and the functions it calls (`drawnMemoryInKotlin`,
//! `outgoingTissueOrigin`, `spatialHyphaPoints`, `spatialSeed`, `withoutAntagonist`)
//! (`RustFixtureTest` in `shared/src/desktopTest` checks the fixture against that Kotlin and writes it).
//! The counts and indices must be equal, and every float within the tolerance of
//! `docs/RUST-FLOAT-PARITY.md` (relative `2e-5`, floor 1).

use aive_core::frame::{
    build_frame, AssociationIn, AttackedIn, BodyIn, BodyOut, BranchIn, ConnectionIn, CordOut, Form,
    FrameIn, Hypha, Knot, LinkKind, SporeOut,
};
use aive_core::memory_draw::Spore;
use aive_core::mesh::agent::{Genome, Signal};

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

fn close3(got: [f32; 3], want: [f32; 3], what: &str, worst: &mut f32) {
    for k in 0..3 {
        close(got[k], want[k], what, worst);
    }
}

fn opt<T: std::str::FromStr>(s: &str) -> Option<T>
where
    T::Err: std::fmt::Debug,
{
    (s != "-").then(|| s.parse().unwrap())
}

const FORMS: [Form; 7] = [
    Form::Nucleus,
    Form::Creature,
    Form::ProgrammaticNeuron,
    Form::Egg,
    Form::WitheredEgg,
    Form::Site,
    Form::Antagonist,
];
const KINDS: [LinkKind; 6] = [
    LinkKind::Burrowed,
    LinkKind::Attacked,
    LinkKind::ConditionalFailure,
    LinkKind::ConditionalAny,
    LinkKind::Transfer,
    LinkKind::Dependency,
];

#[test]
fn the_frame_matches_the_kotlin_transcription() {
    let fixture = include_str!("data/jvm_frame_fixture.txt");
    let mut lines = fixture.lines();
    let mut cases = 0;
    let mut cords = [0usize; 3];
    let mut worst = 0.0_f32;
    while let Some(head) = lines.next() {
        let t: Vec<&str> = head.split(' ').collect();
        assert_eq!(t[0], "F");
        let n = |i: usize| t[i].parse::<usize>().unwrap();
        let (nb, nc, nbr, ns, na) = (n(1), n(2), n(3), n(4), n(5));
        let mut input = FrameIn {
            bodies: vec![],
            connections: vec![],
            attacked: None,
            branches: vec![],
            spores: vec![],
            associations: vec![],
            preview: None,
            focus: (t[8] == "1").then(|| [f(t[9]), f(t[10]), f(t[11])]),
            workflow_id: t[12].to_owned(),
            max_spores: n(6),
            max_associations: n(7),
        };
        for line in lines.by_ref() {
            if line == "=" {
                break;
            }
            let v: Vec<&str> = line.split(' ').collect();
            match v[0] {
                "B" => input.bodies.push(BodyIn {
                    id: v[1].to_owned(),
                    form: FORMS[v[2].parse::<usize>().unwrap()],
                    position: p(&v[3..6]),
                    seed: v[6].parse().unwrap(),
                    growth: f(v[7]),
                    genome: (v[8] == "1").then(|| Genome {
                        body_seed: v[9].parse().unwrap(),
                        arbor_seed: v[10].parse().unwrap(),
                        tail_seed: v[11].parse().unwrap(),
                        pigment: Signal::Excitatory,
                        accent: None,
                    }),
                }),
                "C" => input.connections.push(ConnectionIn {
                    from: v[1].to_owned(),
                    to: v[2].to_owned(),
                    knot: [Knot::Success, Knot::OnFailure, Knot::OnAnyOutcome]
                        [v[3].parse::<usize>().unwrap()],
                    active_transfer: v[4] == "1",
                }),
                "T" => {
                    input.attacked = Some(AttackedIn {
                        from: v[1].to_owned(),
                        to: v[2].to_owned(),
                        burrowed: v[3] == "1",
                    })
                }
                "P" => input.preview = Some((v[1].to_owned(), v[2].to_owned())),
                "R" => input.branches.push(BranchIn {
                    id: v[1].parse().unwrap(),
                    from_organism: opt(v[2]),
                    from_branch: opt(v[3]),
                    to_organism: opt(v[4]),
                    to_branch: opt(v[5]),
                }),
                "S" => input.spores.push(Spore {
                    id: v[1].to_owned(),
                    weight: f(v[2]),
                    position: p(&v[3..6]),
                }),
                "L" => input.associations.push(AssociationIn {
                    id: v[1].to_owned(),
                    from: v[2].to_owned(),
                    to: v[3].to_owned(),
                    weight: f(v[4]),
                    hypha_ends: (v[5] == "1").then(|| (p(&v[6..9]), p(&v[9..12]))),
                }),
                other => panic!("unknown input line {other}"),
            }
        }
        assert_eq!(
            (
                input.bodies.len(),
                input.connections.len(),
                input.branches.len(),
                input.spores.len(),
                input.associations.len()
            ),
            (nb, nc, nbr, ns, na)
        );
        let got = build_frame(&input);
        let (mut bodies, mut spores, mut want_cords) = (vec![], vec![], vec![]);
        let mut substrate = None;
        for line in lines.by_ref() {
            if line == "end" {
                break;
            }
            let v: Vec<&str> = line.split(' ').collect();
            match v[0] {
                "ob" => bodies.push((v[1].parse::<usize>().unwrap(), f(v[2]))),
                "os" => spores.push((
                    v[1].parse::<usize>().unwrap(),
                    v[2].parse::<i32>().unwrap(),
                    f(v[3]),
                )),
                "sub" => substrate = Some(v[1].parse::<i32>().unwrap()),
                _ => want_cords.push(v.iter().map(|s| s.to_string()).collect::<Vec<_>>()),
            }
        }
        let case = format!("case {cases}");
        assert_eq!(
            got.substrate_seed,
            substrate.unwrap(),
            "{case} substrate seed"
        );
        assert_eq!(got.bodies.len(), bodies.len(), "{case} bodies");
        for (g, w) in got.bodies.iter().zip(&bodies) {
            let BodyOut { source, radius } = *g;
            assert_eq!(source, w.0, "{case} body source");
            close(radius, w.1, &format!("{case} body radius"), &mut worst);
        }
        assert_eq!(got.spores.len(), spores.len(), "{case} spores");
        for (g, w) in got.spores.iter().zip(&spores) {
            let SporeOut {
                source,
                seed,
                radius,
            } = *g;
            assert_eq!(source, w.0, "{case} spore source");
            assert_eq!(seed, w.1, "{case} spore seed");
            close(radius, w.2, &format!("{case} spore radius"), &mut worst);
        }
        assert_eq!(got.cords.len(), want_cords.len(), "{case} cord count");
        for (g, w) in got.cords.iter().zip(&want_cords) {
            let source: usize = w[1].parse().unwrap();
            match (g, w[0].as_str()) {
                (CordOut::Branch { source: s }, "cb") => {
                    assert_eq!(*s, source, "{case} branch");
                    cords[0] += 1;
                }
                (
                    CordOut::Link {
                        source: s,
                        kind,
                        width,
                        points,
                        starts_at_tail,
                    },
                    "cl",
                ) => {
                    assert_eq!(*s, source, "{case} link source");
                    assert_eq!(
                        *kind,
                        KINDS[w[2].parse::<usize>().unwrap()],
                        "{case} link kind"
                    );
                    close(*width, f(&w[3]), &format!("{case} link width"), &mut worst);
                    assert_eq!(*starts_at_tail, w[4] == "1", "{case} starts at tail");
                    let count: usize = w[5].parse().unwrap();
                    assert_eq!(points.len(), count, "{case} link points");
                    for (i, q) in points.iter().enumerate() {
                        let want = [f(&w[6 + 3 * i]), f(&w[7 + 3 * i]), f(&w[8 + 3 * i])];
                        close3(*q, want, &format!("{case} link point {i}"), &mut worst);
                    }
                    cords[1] += 1;
                }
                (
                    CordOut::Memory {
                        source: s,
                        width,
                        hypha,
                    },
                    "cm",
                ) => {
                    assert_eq!(*s, source, "{case} memory source");
                    close(
                        *width,
                        f(&w[2]),
                        &format!("{case} memory width"),
                        &mut worst,
                    );
                    let want = (w[3] == "1").then(|| Hypha {
                        from: [f(&w[4]), f(&w[5]), f(&w[6])],
                        to: [f(&w[7]), f(&w[8]), f(&w[9])],
                        seed: w[10].parse().unwrap(),
                    });
                    assert_eq!(hypha.is_some(), want.is_some(), "{case} hypha");
                    if let (Some(g), Some(w)) = (hypha, want) {
                        assert_eq!(g.seed, w.seed, "{case} hypha seed");
                        close3(g.from, w.from, "hypha from", &mut worst);
                        close3(g.to, w.to, "hypha to", &mut worst);
                    }
                    cords[2] += 1;
                }
                (other, tag) => panic!("{case}: rust {other:?}, kotlin {tag}"),
            }
        }
        cases += 1;
    }
    assert_eq!(cases, 60);
    println!(
        "branches {} links {} memory {}, worst relative difference: {worst:e}",
        cords[0], cords[1], cords[2]
    );
    assert!(
        cords.iter().all(|&c| c > 20),
        "the fixture must exercise every kind of cord: {cords:?}"
    );
}
