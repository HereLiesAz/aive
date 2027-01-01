//! End-to-end checks of the 240-tick `hygiene_cascade` scenario and replay.

use aive_core::lifecycle::{HygieneFlag, NodeLifecycle};
use aive_core::replay::{
    fork, read_replay, record_hygiene_cascade, rewind, verify, write_replay, Record, VerifyError,
};
use aive_core::sim::{Command, DomainEffect, Input, Rules, State};
use aive_core::synth::{inputs_for_tick, HYGIENE_CASCADE_TICKS};
use aive_core::{DetRng, FixedDt, NodeId};

const SEED: u64 = 424_242;

fn id(index: u32, generation: u32) -> NodeId {
    NodeId { index, generation }
}

/// Runs the scenario, returning each tick's effects and the state after it.
fn run(seed: u64, rules: Rules) -> Vec<(Vec<DomainEffect>, State)> {
    let mut rng = DetRng::new(seed);
    let mut state = State::new(rules);
    let mut out = Vec::new();
    let mut inputs = Vec::new();
    for t in 0..HYGIENE_CASCADE_TICKS {
        inputs_for_tick(t, &mut rng, &mut inputs);
        let fx = state.advance(&inputs, FixedDt::HZ20);
        out.push((fx, state.clone()));
    }
    out
}

fn first_tick_where(
    run: &[(Vec<DomainEffect>, State)],
    f: impl Fn(&DomainEffect) -> bool,
) -> Option<usize> {
    run.iter().position(|(fx, _)| fx.iter().any(&f))
}

fn hashes(replay: &aive_core::replay::Replay) -> Vec<String> {
    replay
        .records
        .iter()
        .filter_map(|r| match r {
            Record::Tick(t) => Some(t.hash.clone()),
            _ => None,
        })
        .collect()
}

#[test]
fn same_seed_same_hashes_different_seed_differs() {
    let a = record_hygiene_cascade(SEED, Rules::default(), 40);
    let b = record_hygiene_cascade(SEED, Rules::default(), 40);
    assert_eq!(a, b);
    assert_eq!(hashes(&a).len(), 240);
    let c = record_hygiene_cascade(SEED + 1, Rules::default(), 40);
    assert_ne!(
        hashes(&a),
        hashes(&c),
        "the spiral jitter depends on the seed"
    );
}

#[test]
fn scenario_reaches_documented_states_in_documented_windows() {
    let r = run(SEED, Rules::default());

    // 0..60 budding: root plus six buds, all active by tick 60.
    let s60 = &r[59].1;
    assert_eq!(s60.nodes.len(), 7);
    assert!(s60
        .nodes
        .iter()
        .all(|(_, n)| n.lifecycle == NodeLifecycle::Active));

    // 60..115 circular reasoning: all of 2, 3, 4 flagged CircularReasoning.
    let flagged: Vec<(usize, NodeId)> = r
        .iter()
        .enumerate()
        .flat_map(|(t, (fx, _))| {
            fx.iter().filter_map(move |e| match e {
                DomainEffect::NodeFlagged {
                    id,
                    reason: HygieneFlag::CircularReasoning,
                } => Some((t, *id)),
                _ => None,
            })
        })
        .collect();
    let ids: Vec<NodeId> = flagged.iter().map(|&(_, i)| i).collect();
    assert_eq!(ids, vec![id(2, 1), id(3, 1), id(4, 1)]);
    for (t, _) in &flagged {
        assert!((60..115).contains(t), "flagged at tick {t}");
    }
    let s114 = &r[114].1;
    for idx in 2..=4 {
        assert_eq!(
            s114.nodes.get(id(idx, 1)).unwrap().lifecycle,
            NodeLifecycle::Flagged {
                reason: HygieneFlag::CircularReasoning
            }
        );
    }
    assert_eq!(
        s114.nodes.get(id(1, 1)).unwrap().lifecycle,
        NodeLifecycle::Active
    );

    // 115..165 immunity wave expands from ~0.1 toward 2.4.
    let wave = first_tick_where(&r, |e| {
        matches!(e, DomainEffect::ImmunityWaveStarted { .. })
    });
    assert_eq!(wave, Some(116));
    assert_eq!(r[116].1.pulses.len(), 1);
    assert!(r[140].1.pulses[0].radius > r[120].1.pulses[0].radius);
    assert!(r[164].1.pulses.is_empty() || r[164].1.pulses[0].radius <= 2.4);
    assert!(r[170].1.pulses.is_empty(), "wave ended");

    // 165..220 culling then pruned.
    let cull = first_tick_where(&r, |e| matches!(e, DomainEffect::NodeCullingStarted { .. }));
    assert_eq!(cull, Some(166));
    let mid = r[190].1.nodes.get(id(2, 1)).unwrap().lifecycle;
    assert!(matches!(mid, NodeLifecycle::Culling { progress } if progress > 0 && progress < 255));
    let pruned = first_tick_where(&r, |e| matches!(e, DomainEffect::NodePruned { .. })).unwrap();
    assert!((165..220).contains(&pruned), "pruned at {pruned}");
    assert!(r[219].1.nodes.get(id(2, 1)).is_none());

    // 220..240 slot reuse: generation 2 in slot 2; stale gen-1 drift dropped.
    let end = &r[239].1;
    let reused = end
        .nodes
        .get(id(2, 2))
        .expect("slot 2 reused at generation 2");
    assert_eq!(
        reused.trust, 1.0,
        "stale -0.99 drift must not touch the new node"
    );
    assert!(end.nodes.get(id(2, 1)).is_none());
    assert!(r[224].0.contains(&DomainEffect::StaleRejected {
        target: id(2, 1),
        op: "InjectTrustDrift".into()
    }));
    assert!(end
        .log
        .iter()
        .any(|l| l.tick == 224 && matches!(l.effect, DomainEffect::StaleRejected { .. })));
}

#[test]
fn late_advance_cull_on_pruned_nodes_is_rejected_not_applied() {
    let r = run(SEED, Rules::default());
    // Culling finishes before the last scripted AdvanceCull ticks (214..=216).
    let stale: usize = r
        .iter()
        .flat_map(|(fx, _)| fx)
        .filter(|e| matches!(e, DomainEffect::StaleRejected { op, .. } if op == "AdvanceCull"))
        .count();
    assert!(stale > 0);
}

#[test]
fn snapshots_are_valid_every_tick() {
    for (_, s) in run(SEED, Rules::default()) {
        s.snapshot().validate().unwrap();
    }
}

#[test]
fn verify_passes_on_untouched_replay_and_through_jsonl() {
    let replay = record_hygiene_cascade(SEED, Rules::default(), 40);
    verify(&replay, &Rules::default()).unwrap();
    let bytes = write_replay(Vec::new(), &replay).unwrap();
    let text = String::from_utf8(bytes.clone()).unwrap();
    assert!(text.lines().next().unwrap().contains(r#""kind":"header""#));
    assert!(text.contains(r#""InjectTrustDrift""#));
    let back = read_replay(bytes.as_slice()).unwrap();
    assert_eq!(back, replay, "float inputs must round-trip bit-exactly");
    verify(&back, &Rules::default()).unwrap();
}

#[test]
fn verify_names_the_first_divergent_tick_when_a_rule_changes() {
    let replay = record_hygiene_cascade(SEED, Rules::default(), 40);
    // Echo accrual starts the tick the loop forms (tick 62), so a slower rate
    // diverges there, long before any flag.
    let altered = Rules {
        cycle_echo_per_tick: 200,
        ..Rules::default()
    };
    match verify(&replay, &altered) {
        Err(VerifyError::Divergence { tick, .. }) => assert_eq!(tick, 62),
        other => panic!("expected divergence, got {other:?}"),
    }
}

#[test]
fn a_flagged_node_with_no_cull_input_falls_silent_into_culling() {
    let mut state = State::new(Rules::default());
    let root = [Input::Command(Command::SpawnBud {
        parent: None,
        offset: [0.0; 3],
    })];
    state.advance(&root, FixedDt::HZ20);
    let target = id(0, 1);
    let drift = [Input::Event(aive_core::Event::InjectTrustDrift {
        target,
        delta: -0.9,
    })];
    state.advance(&[], FixedDt::HZ20);
    state.advance(&drift, FixedDt::HZ20);
    assert!(matches!(
        state.nodes.get(target).unwrap().lifecycle,
        NodeLifecycle::Flagged {
            reason: HygieneFlag::TrustDrift
        }
    ));
    let mut began = None;
    for _ in 0..200 {
        let fx = state.advance(&[], FixedDt::HZ20);
        if fx
            .iter()
            .any(|e| matches!(e, DomainEffect::NodeCullingStarted { .. }))
        {
            began = Some(state.tick);
            break;
        }
    }
    assert!(
        began.is_some(),
        "Resonance should reach zero and begin a cull"
    );
    assert!(matches!(
        state.nodes.get(target).unwrap().lifecycle,
        NodeLifecycle::Culling { progress: 0 }
    ));
}

#[test]
fn corrupted_hash_and_checkpoint_are_detected() {
    let mut replay = record_hygiene_cascade(SEED, Rules::default(), 40);
    let target = replay
        .records
        .iter_mut()
        .find_map(|r| match r {
            Record::Tick(t) if t.tick == 77 => Some(t),
            _ => None,
        })
        .unwrap();
    target.hash = "0000000000000000".into();
    assert!(matches!(
        verify(&replay, &Rules::default()),
        Err(VerifyError::Divergence { tick: 77, .. })
    ));

    let mut replay = record_hygiene_cascade(SEED, Rules::default(), 40);
    for r in &mut replay.records {
        if let Record::Checkpoint(c) = r {
            if c.tick == 80 {
                c.hash = "ffffffffffffffff".into();
            }
        }
    }
    assert!(matches!(
        verify(&replay, &Rules::default()),
        Err(VerifyError::CheckpointMismatch { tick: 80, .. })
    ));
}

#[test]
fn rewind_matches_straight_run_at_every_checkpoint_neighborhood() {
    let replay = record_hygiene_cascade(SEED, Rules::default(), 40);
    let straight = run(SEED, Rules::default());
    for t in [1u64, 39, 40, 41, 116, 119, 120, 200, 239] {
        let s = rewind(&replay, t, &Rules::default()).unwrap();
        assert_eq!(s, straight[(t - 1) as usize].1, "rewind to {t}");
    }
}

#[test]
fn fork_round_trip_same_rules_reproduces_parent_and_alt_rules_diverge() {
    let parent = record_hygiene_cascade(SEED, Rules::default(), 40);
    // Same rules, same inputs: the fork's hashes equal the parent's tail.
    let same = fork(&parent, 116, &Rules::default(), |_, _| {}).unwrap();
    assert_eq!(same.header.parent_fork.as_ref().unwrap().tick, 116);
    verify(&same, &Rules::default()).unwrap();
    assert_eq!(hashes(&same), hashes(&parent)[116..].to_vec());

    // Through JSONL and back it still verifies standalone.
    let text = write_replay(Vec::new(), &same).unwrap();
    let back = read_replay(text.as_slice()).unwrap();
    verify(&back, &Rules::default()).unwrap();

    // Alternate rule after the fork point: the fork is self-consistent but differs.
    let alt = Rules {
        wave_speed: 2.0,
        ..Rules::default()
    };
    let forked = fork(&parent, 116, &alt, |_, _| {}).unwrap();
    verify(&forked, &alt).unwrap();
    assert_ne!(hashes(&forked), hashes(&parent)[116..].to_vec());
    assert!(verify(&forked, &Rules::default()).is_err());

    // Editing inputs: drop the wave entirely.
    let no_wave = fork(&parent, 100, &Rules::default(), |_, inputs| {
        inputs.retain(|i| !matches!(i, Input::Command(Command::EmitImmunityWave { .. })));
    })
    .unwrap();
    verify(&no_wave, &Rules::default()).unwrap();
    assert_ne!(hashes(&no_wave), hashes(&parent)[100..].to_vec());
}

#[test]
fn tampered_fork_checkpoint_is_rejected() {
    let parent = record_hygiene_cascade(SEED, Rules::default(), 40);
    let mut f = fork(&parent, 80, &Rules::default(), |_, _| {}).unwrap();
    f.header.parent_fork.as_mut().unwrap().hash = "1234567890abcdef".into();
    assert!(matches!(
        verify(&f, &Rules::default()),
        Err(VerifyError::Malformed(_))
    ));
}
