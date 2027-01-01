//! Kotlin test cases ported to deterministic Rust tests. Each test names the
//! Kotlin test it mirrors (`EchoEffectsTest`, `ResonanceTest`, `CreatureNeedsTest`,
//! `HatcheryTest`). The Kotlin fixtures build whole workflow runs; here the
//! already-derived inputs (kinship, delivery, verdicts) are given directly, and
//! the arithmetic the Kotlin assertions pin is checked exactly.

use aive_core::hash::{hash_u64_slice, FNV_OFFSET};
use aive_core::hygiene::*;
use aive_core::lifecycle::{HygieneFlag, LifecycleTrigger};
use std::collections::{BTreeMap, BTreeSet};

const ENGINEER: u32 = 1;
const QA: u32 = 2;

fn cfg(provider: &str, instructions: &str, contract: u64) -> AgentConfig {
    AgentConfig {
        is_agent: true,
        provider: Some(provider.into()),
        model: Some("model-a".into()),
        instructions: instructions.into(),
        keeper_instructions: String::new(),
        contract,
    }
}

/// The Kotlin fixtures' engineer (provider `a`) and QA (provider `b`), same model.
fn engineer_qa_kinship() -> i32 {
    configuration_kinship(&cfg("a", "build", 1), &cfg("b", "review", 2)).unwrap()
}

fn step(
    time: u64,
    a: &str,
    role: u32,
    delta: i32,
    kind: EchoStepKind,
    source: Option<u32>,
) -> EchoStep {
    EchoStep {
        time,
        a: a.into(),
        b: String::new(),
        role,
        delta,
        kind,
        source,
    }
}

/// The engineer's two events in the Kotlin `base` reports: a read of its own plan.
fn own_plan_read() -> EchoStep {
    let d = read_delta(
        ENGINEER,
        ReadSource::Agent {
            role: ENGINEER,
            kinship: Some(100),
        },
    )
    .unwrap();
    step(2, "build", ENGINEER, d, EchoStepKind::Read, Some(ENGINEER))
}

fn engineer_echo(start: i32, steps: &[EchoStep]) -> i32 {
    let mut b = BTreeMap::from([(ENGINEER, start)]);
    advance_echo(&mut b, steps);
    b[&ENGINEER]
}

#[test]
fn kinship_weights_and_unknown_evidence() {
    // CreatureNeeds.kt:201-216 weights: provider 20, model 30, instructions 30, contract 20.
    let a = cfg("a", "x", 7);
    assert_eq!(configuration_kinship(&a, &a.clone()), Some(100));
    assert_eq!(configuration_kinship(&a, &cfg("b", "x", 7)), Some(80));
    assert_eq!(engineer_qa_kinship(), 30);
    let mut unknown = a.clone();
    unknown.model = Some("  ".into());
    assert_eq!(configuration_kinship(&a, &unknown), None);
    let mut reflex = a.clone();
    reflex.is_agent = false;
    assert_eq!(configuration_kinship(&a, &reflex), None);
}

#[test]
fn a_criticism_that_came_back_lowers_echo_by_difference_and_nothing_else() {
    // EchoEffectsTest.aCriticismThatCameBack...
    let k = engineer_qa_kinship();
    let fall = 15 * (90 - k).max(0);
    assert_eq!(criticism_delta(k), -fall);
    let crit = step(
        5,
        "build",
        ENGINEER,
        criticism_delta(k),
        EchoStepKind::Criticism,
        None,
    );
    assert_eq!(
        engineer_echo(5_000, &[own_plan_read(), crit]),
        5_000 + 60 - fall
    );
    // The verdict never reached the producer: only the read counts.
    assert_eq!(engineer_echo(5_000, &[own_plan_read()]), 5_060);
    // A near-clone reviewer's criticism is no step at all.
    assert_eq!(criticism_delta(95), 0);
    assert_eq!(criticism_delta(90), 0);
}

#[test]
fn a_fevered_creature_stops_responding_to_criticism() {
    // EchoEffectsTest.aFeveredCreatureStopsRespondingToCriticism
    let crit = step(
        5,
        "build",
        ENGINEER,
        criticism_delta(30),
        EchoStepKind::Criticism,
        None,
    );
    assert_eq!(
        engineer_echo(7_000, &[own_plan_read(), crit.clone()]),
        7_060
    );
    assert_eq!(
        engineer_echo(6_000, &[own_plan_read(), crit]),
        6_060,
        "at the threshold it already ignores it"
    );
}

#[test]
fn memory_it_wrote_itself_is_feedback_from_the_self() {
    // EchoEffectsTest.memoryItWroteItselfIsFeedbackFromTheSelfAndOnlyThat: +60 on top of the read.
    let memory = step(
        3,
        "build",
        ENGINEER,
        ECHO_SELF_READ,
        EchoStepKind::Memory,
        None,
    );
    assert_eq!(engineer_echo(5_000, &[own_plan_read(), memory]), 5_120);
    assert_eq!(
        engineer_echo(5_000, &[own_plan_read()]),
        5_060,
        "no own memory, no step"
    );
}

#[test]
fn a_septic_producer_contaminates_its_readers_on_top_of_the_read() {
    // EchoEffectsTest.aSepticProducerContaminatesItsReaders...
    let k = configuration_kinship(&cfg("b", "review", 2), &cfg("a", "build", 1)).unwrap();
    let read = read_delta(
        QA,
        ReadSource::Agent {
            role: ENGINEER,
            kinship: Some(k),
        },
    )
    .unwrap();
    assert_eq!(read, -4 * (90 - 30));
    let s = [step(
        2,
        "review",
        QA,
        read,
        EchoStepKind::Read,
        Some(ENGINEER),
    )];
    let run = |engineer: i32| {
        let mut b = BTreeMap::from([(ENGINEER, engineer), (QA, 1_000)]);
        advance_echo(&mut b, &s);
        b[&QA]
    };
    assert_eq!(run(9_000), 1_000 + read + 300);
    assert_eq!(run(8_000), 1_000 + read);
    assert_eq!(run(ECHO_SEPTIC), 1_000 + read + 300, "85 exactly is septic");
}

#[test]
fn read_rates_and_bands() {
    // CreatureNeeds.kt:310-315: own +60, near-clone +40, stranger below 85 falls, 85..=94 neutral.
    let own = |k| {
        read_delta(
            ENGINEER,
            ReadSource::Agent {
                role: ENGINEER,
                kinship: k,
            },
        )
    };
    let other = |k| {
        read_delta(
            ENGINEER,
            ReadSource::Agent {
                role: QA,
                kinship: k,
            },
        )
    };
    assert_eq!(own(Some(10)), Some(60));
    assert_eq!(other(Some(95)), Some(40));
    assert_eq!(other(Some(94)), Some(0));
    assert_eq!(other(Some(85)), Some(0));
    assert_eq!(other(Some(84)), Some(-4 * 6));
    assert_eq!(other(None), None, "unknown kinship skips the path");
    assert_eq!(
        own(None),
        None,
        "even a self read needs known kinship in Kotlin"
    );
    assert_eq!(read_delta(ENGINEER, ReadSource::Reflex), Some(-360));
}

#[test]
fn echo_clamps_to_zero_and_ten_thousand() {
    assert_eq!(engineer_echo(9_990, &[own_plan_read()]), ECHO_MAX);
    let hard = step(1, "x", ENGINEER, -4 * 90, EchoStepKind::Read, None);
    assert_eq!(engineer_echo(100, &[hard]), 0);
}

#[test]
fn echo_states_and_exposure() {
    // CreatureNeeds.kt:75-80 thresholds, 30/60/85.
    for (p, s) in [
        (0, EchoState::Grounded),
        (29, EchoState::Grounded),
        (30, EchoState::SelfAbsorbed),
        (59, EchoState::SelfAbsorbed),
        (60, EchoState::Fevered),
        (84, EchoState::Fevered),
        (85, EchoState::Insane),
        (100, EchoState::Insane),
    ] {
        assert_eq!(echo_state_of(p), s, "{p}");
    }
    assert_eq!(echo_exposure_percent(&[]), 0);
    assert_eq!(echo_exposure_percent(&[100, 95, 40, 0]), 50);
}

#[test]
fn integrity_costs() {
    // CreatureNeedsTest.retriesAndFailureCostIntegrity: attempt 3 and failed = 30.
    assert_eq!(integrity(3, true, 0, 0), 30);
    // EchoEffectsTest.aSepticInputCostsTheReaderIntegrity: one septic input = 98.
    assert_eq!(integrity(1, false, 1, 0), 98);
    assert_eq!(integrity(1, false, 0, 0), 100);
    assert_eq!(integrity(1, false, 0, 3), 94);
    assert_eq!(integrity(9, true, 9, 9), 0);
}

#[test]
fn inherited_echo_from_a_birth() {
    // HatcheryTest.aChildOfThreeParentsInheritsEchoFromItsPairAlone
    let (a, b, c) = (10, 11, 12);
    let mut seed = EchoBirthSeed {
        contributors: BTreeSet::from([a, b, c]),
        balances: BTreeMap::from([(a, 1_000), (b, 2_000), (c, 9_000)]),
        kinships: BTreeMap::from([((a, b), 100), ((a, c), 50), ((b, c), 50)]),
    };
    assert_eq!(seed.inherited(&[a, b, c]), Some(9_000));
    seed.kinships.insert((a, b), 40);
    assert_eq!(seed.inherited(&[a, b, c]), Some(12_000 / 12));
    seed.kinships.clear();
    assert_eq!(seed.inherited(&[a, b, c]), None);

    // CreatureNeedsTest.hybridEchoInheritsActualBirthEvidence...
    let close = EchoBirthSeed {
        contributors: BTreeSet::from([a, b]),
        balances: BTreeMap::from([(a, 7_000), (b, 6_000)]),
        kinships: BTreeMap::from([((a, b), 100)]),
    };
    assert_eq!(close.inherited(&[a, b]), Some(10_000));
    assert_eq!(close.inherited(&[a, a]), None);
    let hybrid = EchoBirthSeed {
        contributors: BTreeSet::from([a, b, c]),
        balances: BTreeMap::from([(a, 1_200), (b, 2_400), (c, 3_600)]),
        kinships: BTreeMap::from([((a, b), 80)]),
    };
    assert_eq!(hybrid.inherited(&[a, b]), Some(3_600));
    assert_eq!(hybrid.inherited(&[a, c]), None);
    let mut missing = hybrid.clone();
    missing.balances.remove(&c);
    assert_eq!(missing.inherited(&[a, b]), None);
    // Parents add nothing for being alike up to a 60% match, then more the closer they are.
    let added = [0, 60, 61, 70, 80, 100].map(inbreeding_echo);
    assert_eq!(added, [0, 0, 150, 1_500, 3_000, 6_000]);
    // A solo copy needs a sole contributor.
    assert_eq!(hybrid.inherited(&[a]), None);
    let solo = EchoBirthSeed {
        contributors: BTreeSet::from([a]),
        balances: BTreeMap::from([(a, 777)]),
        kinships: BTreeMap::new(),
    };
    assert_eq!(solo.inherited(&[a]), Some(777));
}

// ------------------------------------------------------------- Resonance

fn path(role: u32, consumer: u32, outcome: ResonanceOutcome, reviewer: bool) -> ResonancePath {
    ResonancePath {
        role,
        consumer,
        outcome,
        reviewer,
    }
}

#[test]
fn a_completed_consumer_accepts_a_read_and_an_approval_outranks_it() {
    // ResonanceTest.aCompletedConsumerAcceptsAReadAndAnApprovalOutranksIt
    let read = resonance_evidence(&[path(ENGINEER, 1, ResonanceOutcome::Accepted, false)]);
    assert_eq!(
        read[&ENGINEER],
        ResonanceRunEvidence {
            reads: 1,
            approvals: 0,
            barren: false,
            credit: 400
        }
    );
    let both = resonance_evidence(&[
        path(ENGINEER, 1, ResonanceOutcome::Accepted, false),
        path(ENGINEER, 2, ResonanceOutcome::Accepted, true),
    ]);
    assert_eq!((both[&ENGINEER].reads, both[&ENGINEER].approvals), (1, 1));
    let mut bal = BTreeMap::new();
    advance_resonance(&mut bal, &both);
    assert_eq!(bal[&ENGINEER], 5_000 + 400 + 800);
}

#[test]
fn outcome_classification() {
    // Resonance.kt:49-76 / ResonanceTest.deliveryAloneIsNeitherCreditNorBarren, ...NotPassedOver.
    use ConsumerStatus::*;
    use ResonanceOutcome::*;
    assert_eq!(resonance_outcome(None, Completed, false, None), Unknown);
    assert_eq!(
        resonance_outcome(Some(false), Pending, false, None),
        Unknown
    );
    assert_eq!(
        resonance_outcome(Some(false), Completed, false, None),
        Ignored
    );
    assert_eq!(resonance_outcome(Some(false), Failed, false, None), Ignored);
    assert_eq!(
        resonance_outcome(Some(true), Failed, false, None),
        Delivered
    );
    assert_eq!(
        resonance_outcome(Some(true), Pending, false, None),
        Delivered
    );
    assert_eq!(
        resonance_outcome(Some(true), Completed, false, None),
        Accepted
    );
    assert_eq!(
        resonance_outcome(Some(true), Completed, true, None),
        Consumed
    );
    assert_eq!(
        resonance_outcome(Some(true), Completed, true, Some(Verdict::Approve)),
        Accepted
    );
    assert_eq!(
        resonance_outcome(Some(true), Completed, true, Some(Verdict::Revise)),
        Rejected
    );
    assert_eq!(
        resonance_outcome(Some(true), Failed, true, Some(Verdict::Reject)),
        Rejected
    );
}

#[test]
fn delivery_alone_is_neither_credit_nor_barren() {
    // A role whose only paths are Delivered/Consumed/Unknown has no evidence at all.
    for o in [
        ResonanceOutcome::Delivered,
        ResonanceOutcome::Consumed,
        ResonanceOutcome::Unknown,
    ] {
        assert!(
            resonance_evidence(&[path(ENGINEER, 1, o, false)]).is_empty(),
            "{o:?}"
        );
    }
    // One unknown path next to an ignored one: not every path is known-bad, so not barren.
    assert!(resonance_evidence(&[
        path(ENGINEER, 1, ResonanceOutcome::Ignored, false),
        path(ENGINEER, 2, ResonanceOutcome::Unknown, false),
    ])
    .is_empty());
}

#[test]
fn output_nobody_was_handed_and_a_turned_back_review_are_barren() {
    // ResonanceTest.outputNobodyWasHandedIsBarren... and aReviewerTurningWorkBack...
    let e = resonance_evidence(&[path(ENGINEER, 1, ResonanceOutcome::Ignored, false)]);
    assert_eq!(
        e[&ENGINEER],
        ResonanceRunEvidence {
            reads: 0,
            approvals: 0,
            barren: true,
            credit: 0
        }
    );
    let mut bal = BTreeMap::new();
    advance_resonance(&mut bal, &e);
    assert_eq!(bal[&ENGINEER], 4_000);
    assert!(
        resonance_evidence(&[path(ENGINEER, 1, ResonanceOutcome::Rejected, true)])[&ENGINEER]
            .barren
    );
    let mixed = resonance_evidence(&[
        path(ENGINEER, 1, ResonanceOutcome::Accepted, false),
        path(ENGINEER, 2, ResonanceOutcome::Rejected, true),
    ]);
    assert_eq!(
        (mixed[&ENGINEER].reads, mixed[&ENGINEER].barren),
        (1, false)
    );
}

#[test]
fn history_clamps_and_five_barren_runs_silence() {
    // ResonanceTest.historyIsIdempotentClampedAndSilenceReachesZero
    let feed = resonance_evidence(&[
        path(ENGINEER, 1, ResonanceOutcome::Accepted, false),
        path(ENGINEER, 2, ResonanceOutcome::Accepted, true),
    ]);
    let mut full = BTreeMap::from([(ENGINEER, 9_500)]);
    advance_resonance(&mut full, &feed);
    assert_eq!(full[&ENGINEER], RESONANCE_MAX);

    let barren = resonance_evidence(&[path(ENGINEER, 1, ResonanceOutcome::Ignored, false)]);
    let mut bal = BTreeMap::new();
    let states: Vec<ResonanceState> = (0..5)
        .map(|_| {
            advance_resonance(&mut bal, &barren);
            resonance_state_of(bal[&ENGINEER])
        })
        .collect();
    use ResonanceState::*;
    assert_eq!(states, vec![Faint, Faint, Faint, Fading, Silent]);
    assert_eq!(bal[&ENGINEER], 0);
    advance_resonance(&mut bal, &BTreeMap::new());
    assert_eq!(bal[&ENGINEER], 0, "no evidence, no change");
}

#[test]
fn a_consumers_supply_is_shared_among_the_producers_it_accepted() {
    // ResonanceTest.aConsumersSupplyIsSharedAmongTheProducersItAccepted
    let (p1, p2) = (ENGINEER, 3);
    let both = resonance_evidence(&[
        path(p1, 9, ResonanceOutcome::Accepted, false),
        path(p2, 9, ResonanceOutcome::Accepted, false),
    ]);
    assert_eq!((both[&p1].credit, both[&p2].credit), (200, 200));
    let mut bal = BTreeMap::new();
    advance_resonance(&mut bal, &both);
    assert_eq!(bal[&p1], 5_200);
    let one = resonance_evidence(&[
        path(p1, 9, ResonanceOutcome::Accepted, false),
        path(p2, 9, ResonanceOutcome::Ignored, false),
    ]);
    assert_eq!(one[&p1].credit, 400);
    assert!(one[&p2].barren);
    assert_eq!(one[&p2].credit, 0);
    // Three producers: 400 / 3 rounds down.
    let three = resonance_evidence(&[
        path(1, 9, ResonanceOutcome::Accepted, false),
        path(2, 9, ResonanceOutcome::Accepted, false),
        path(3, 9, ResonanceOutcome::Accepted, false),
    ]);
    assert_eq!(three[&1].credit, 133);
}

#[test]
fn only_a_hatched_enabled_agent_with_a_spent_reserve_is_retired_and_the_antagonist_never() {
    // ResonanceTest.onlyAHatched... and theAntagonistNeverFallsSilentOrIsRetired
    let r = |id, enabled, is_agent, is_antagonist, hatched| RoleInfo {
        id,
        enabled,
        is_agent,
        is_antagonist,
        hatched,
    };
    let roles = [
        r(1, true, true, false, false), // founder
        r(2, true, true, false, true),  // hatched, silent
        r(3, true, true, false, true),  // hatched, still heard
        r(4, false, true, false, true), // disabled
        r(5, true, false, false, true), // programmatic
        r(6, true, true, true, true),   // antagonist
    ];
    let balances = BTreeMap::from([(1, 0), (2, 0), (3, 4_000), (4, 0), (5, 0), (6, 0)]);
    assert_eq!(silent_roles(&roles, &balances), vec![2]);
    assert!(silent_roles(&roles[1..2], &BTreeMap::new()).is_empty());
    assert_eq!(
        resonance_state_of(RESONANCE_FAINT - 1),
        ResonanceState::Fading
    );
}

// ------------------------------------------------- replay-style ledger

/// A deterministic Echo/Resonance "run" over many settled runs, as a stream of
/// steps. Hashing the ledger after each run is the replay check.
fn ledger_hashes() -> Vec<u64> {
    let mut steps = Vec::new();
    for t in 0..60u64 {
        let role = 1 + (t % 3) as u32;
        let source = 1 + ((t * 7 + 1) % 3) as u32;
        let kinship = [100, 95, 80, 30, 88][(t % 5) as usize];
        let d = read_delta(
            role,
            ReadSource::Agent {
                role: source,
                kinship: Some(kinship),
            },
        )
        .unwrap();
        steps.push(step(
            t,
            &format!("t{t}"),
            role,
            d,
            EchoStepKind::Read,
            Some(source),
        ));
        if t % 7 == 0 {
            steps.push(step(
                t,
                &format!("t{t}"),
                role,
                criticism_delta(30),
                EchoStepKind::Criticism,
                None,
            ));
        }
    }
    let mut balances = BTreeMap::new();
    let mut out = Vec::new();
    for chunk in steps.chunks(20) {
        advance_echo(&mut balances, chunk);
        let flat: Vec<u64> = balances
            .iter()
            .flat_map(|(k, v)| [u64::from(*k), *v as u64])
            .collect();
        out.push(hash_u64_slice(FNV_OFFSET, &flat));
    }
    out
}

#[test]
fn echo_ledger_replays_identically_and_is_order_insensitive_within_a_batch() {
    assert_eq!(ledger_hashes(), ledger_hashes());
    // advance_echo sorts by (time, a, b, kind), so the order steps arrive in
    // within one call does not matter.
    let mut steps: Vec<EchoStep> = (0..40u64)
        .map(|t| {
            step(
                t / 3,
                &format!("t{t}"),
                1 + (t % 2) as u32,
                if t % 2 == 0 { 60 } else { -120 },
                EchoStepKind::Read,
                Some(1 + (t % 2) as u32),
            )
        })
        .collect();
    let mut fwd = BTreeMap::new();
    advance_echo(&mut fwd, &steps);
    steps.reverse();
    let mut rev = BTreeMap::new();
    advance_echo(&mut rev, &steps);
    assert_eq!(fwd, rev);
}

#[test]
fn steps_round_trip_through_jsonl() {
    let steps = vec![
        own_plan_read(),
        step(
            5,
            "b",
            QA,
            criticism_delta(30),
            EchoStepKind::Criticism,
            None,
        ),
    ];
    let text: Vec<String> = steps
        .iter()
        .map(|s| serde_json::to_string(s).unwrap())
        .collect();
    let back: Vec<EchoStep> = text
        .iter()
        .map(|l| serde_json::from_str(l).unwrap())
        .collect();
    assert_eq!(back, steps);
}

#[test]
fn bridge_maps_septic_echo_to_a_flag_and_silence_to_culling() {
    // Port mapping, not Kotlin behaviour.
    assert_eq!(flag_for_echo(8_499), None);
    assert_eq!(flag_for_echo(8_500), Some(HygieneFlag::CircularReasoning));
    assert_eq!(cull_trigger_for_resonance(1), None);
    assert_eq!(
        cull_trigger_for_resonance(0),
        Some(LifecycleTrigger::BeginCull)
    );
}
