//! The effect loop with fake effects and with real supervised workers.

use aive_core::lifecycle::{HygieneFlag, NodeLifecycle};
use aive_core::replay::record_hygiene_cascade;
use aive_core::sim::{Command, DomainEffect, Event, Input, Rules, State};
use aive_core::synth::{inputs_for_tick, HYGIENE_CASCADE_TICKS};
use aive_core::{DetRng, FixedDt, NodeId};
use aive_runtime::{EffectExecutor, EventSink, ProcessSpec, RuntimeLoop, WorkerExecutor};
use std::sync::{Arc, Mutex};
use std::time::Duration;
use tokio_util::sync::CancellationToken;

#[derive(Clone, Default)]
struct Recorder(Arc<Mutex<Vec<DomainEffect>>>);

impl EffectExecutor for Recorder {
    fn execute(&mut self, effect: &DomainEffect, _sink: &EventSink) {
        self.0.lock().unwrap().push(effect.clone());
    }
}

fn spawn_root() -> Input {
    Input::Command(Command::SpawnBud {
        parent: None,
        offset: [0.0; 3],
    })
}

fn id(index: u32, generation: u32) -> NodeId {
    NodeId { index, generation }
}

#[tokio::test]
async fn inputs_sent_through_the_channel_reach_the_core_in_order_and_effects_reach_the_executor() {
    let rec = Recorder::default();
    let (mut lp, sink) =
        RuntimeLoop::new(State::new(Rules::default()), FixedDt::HZ20, rec.clone(), 16);
    sink.send(spawn_root()).await.unwrap();
    sink.send(Input::Event(Event::InjectTrustDrift {
        target: id(0, 9),
        delta: -0.1,
    }))
    .await
    .unwrap();
    let report = lp.tick(&[]);
    assert_eq!(report.inputs.len(), 2);
    assert_eq!(report.tick, 0);
    let seen = rec.0.lock().unwrap().clone();
    assert_eq!(seen[0], DomainEffect::NodeSpawned { id: id(0, 1) });
    assert!(
        matches!(seen[1], DomainEffect::StaleRejected { .. }),
        "wrong generation is dropped"
    );
    assert_eq!(report.effects, seen);
}

#[tokio::test]
async fn the_inbox_is_bounded_per_tick() {
    let (lp, sink) = RuntimeLoop::new(
        State::new(Rules::default()),
        FixedDt::HZ20,
        Recorder::default(),
        64,
    );
    let mut lp = lp.with_max_inputs_per_tick(3);
    for _ in 0..5 {
        sink.send(Input::Command(Command::EmitImmunityWave {
            origin: [0.0; 3],
            max_radius: 2.0,
        }))
        .await
        .unwrap();
    }
    assert_eq!(lp.tick(&[]).inputs.len(), 3);
    assert_eq!(lp.tick(&[]).inputs.len(), 2);
}

/// The whole scripted scenario, fed through the channel one tick at a time,
/// ends on exactly the hash the core's own recorder wrote.
#[tokio::test]
async fn the_loop_reproduces_the_core_replay_hash_for_hygiene_cascade() {
    let (mut lp, sink) = RuntimeLoop::new(
        State::new(Rules::default()),
        FixedDt::HZ20,
        Recorder::default(),
        64,
    );
    let mut rng = DetRng::new(424_242);
    let mut inputs = Vec::new();
    let mut reports = Vec::new();
    for t in 0..HYGIENE_CASCADE_TICKS {
        inputs_for_tick(t, &mut rng, &mut inputs);
        for i in &inputs {
            sink.send(*i).await.unwrap();
        }
        reports.push(lp.tick(&[]));
    }
    let replay = record_hygiene_cascade(424_242, Rules::default(), 40);
    let last = replay
        .records
        .iter()
        .rev()
        .find_map(|r| match r {
            aive_core::replay::Record::Tick(t) => Some(t.hash.clone()),
            _ => None,
        })
        .unwrap();
    assert_eq!(format!("{:016x}", reports.last().unwrap().hash), last);
    // The reports are a replay: stepping a fresh core with them gives the same hashes.
    let mut fresh = State::new(Rules::default());
    for r in &reports {
        fresh.advance(&r.inputs, FixedDt::HZ20);
        assert_eq!(fresh.state_hash(), r.hash, "tick {}", r.tick);
    }
}

#[tokio::test(start_paused = true)]
async fn run_ticks_on_a_fake_clock_and_stops_on_cancel() {
    let (lp, _sink) = RuntimeLoop::new(
        State::new(Rules::default()),
        FixedDt::HZ20,
        Recorder::default(),
        4,
    );
    let cancel = CancellationToken::new();
    let c = cancel.clone();
    let handle = tokio::spawn(lp.run(Duration::from_millis(50), c));
    tokio::time::sleep(Duration::from_millis(525)).await;
    cancel.cancel();
    let lp = handle.await.unwrap();
    assert_eq!(lp.state().tick, 11, "ticks at 0, 50, ..., 500 ms");
}

#[cfg(unix)]
mod workers {
    use super::*;

    fn sh(script: &str) -> ProcessSpec {
        let mut s = ProcessSpec::new(vec!["sh".into(), "-c".into(), script.into()]);
        s.timeout = Duration::from_secs(20);
        s
    }

    async fn wait_until(mut f: impl FnMut() -> bool) {
        for _ in 0..100 {
            if f() {
                return;
            }
            tokio::time::sleep(Duration::from_millis(50)).await;
        }
        panic!("condition not reached in 5 s");
    }

    #[tokio::test]
    async fn a_failing_worker_becomes_a_trust_drift_on_its_node() {
        let exec = WorkerExecutor::new(|_id| Some(sh("exit 2")), CancellationToken::new());
        let (mut lp, _sink) =
            RuntimeLoop::new(State::new(Rules::default()), FixedDt::HZ20, exec, 8);
        lp.tick(&[spawn_root()]);
        tokio::time::sleep(Duration::from_millis(400)).await;
        let report = lp.tick(&[]);
        assert_eq!(
            report.inputs,
            vec![Input::Event(Event::InjectTrustDrift {
                target: id(0, 1),
                delta: -0.2
            })]
        );
        let trust = lp.state().nodes.get(id(0, 1)).unwrap().trust;
        assert!((trust - 0.8).abs() < 1e-6, "{trust}");
    }

    #[tokio::test]
    async fn a_clean_worker_reports_nothing() {
        let exec = WorkerExecutor::new(|_id| Some(sh("exit 0")), CancellationToken::new());
        let (mut lp, _sink) =
            RuntimeLoop::new(State::new(Rules::default()), FixedDt::HZ20, exec, 8);
        lp.tick(&[spawn_root()]);
        tokio::time::sleep(Duration::from_millis(400)).await;
        assert!(lp.tick(&[]).inputs.is_empty());
    }

    #[tokio::test]
    async fn flagging_a_node_kills_its_worker_and_that_is_not_a_failure() {
        let pidfile = std::env::temp_dir().join(format!("aive-rt-{}-flag", std::process::id()));
        let script = format!("echo $$ > {}; exec sleep 60", pidfile.display());
        let exec = WorkerExecutor::new(move |_id| Some(sh(&script)), CancellationToken::new());
        let (mut lp, _sink) =
            RuntimeLoop::new(State::new(Rules::default()), FixedDt::HZ20, exec, 8);
        lp.tick(&[spawn_root()]);
        wait_until(|| {
            std::fs::read_to_string(&pidfile).is_ok_and(|s| s.trim().parse::<i32>().is_ok())
        })
        .await;
        let pid: i32 = std::fs::read_to_string(&pidfile)
            .unwrap()
            .trim()
            .parse()
            .unwrap();
        let alive = || nix_alive(pid);
        assert!(alive());
        // Activate (two ticks), then drive trust below the floor so hygiene flags it.
        lp.tick(&[]);
        lp.tick(&[Input::Event(Event::InjectTrustDrift {
            target: id(0, 1),
            delta: -0.9,
        })]);
        assert!(matches!(
            lp.state().nodes.get(id(0, 1)).unwrap().lifecycle,
            NodeLifecycle::Flagged {
                reason: HygieneFlag::TrustDrift
            }
        ));
        wait_until(|| !alive()).await;
        tokio::time::sleep(Duration::from_millis(300)).await;
        let after = lp.tick(&[]);
        assert!(
            after.inputs.is_empty(),
            "a cancelled worker must not report a failure"
        );
        let _ = std::fs::remove_file(&pidfile);
    }

    /// Running or sleeping; a killed process awaiting reaping (zombie) is dead.
    fn nix_alive(pid: i32) -> bool {
        std::fs::read_to_string(format!("/proc/{pid}/stat"))
            .map(|s| {
                s.rsplit(") ")
                    .next()
                    .is_some_and(|rest| !rest.starts_with('Z'))
            })
            .unwrap_or(false)
    }

    #[tokio::test]
    async fn cancelling_the_parent_stops_every_worker() {
        let parent = CancellationToken::new();
        let mut exec = WorkerExecutor::new(|_id| Some(sh("exec sleep 60")), parent.clone());
        let (tx, mut rx) = tokio::sync::mpsc::channel(4);
        exec.execute(&DomainEffect::NodeSpawned { id: id(0, 1) }, &tx);
        exec.execute(&DomainEffect::NodeSpawned { id: id(1, 1) }, &tx);
        assert_eq!(exec.tracked(), 2);
        parent.cancel();
        tokio::time::sleep(Duration::from_millis(300)).await;
        assert!(rx.try_recv().is_err(), "cancelled workers send no failure");
    }

    #[tokio::test]
    async fn a_late_failure_for_a_recycled_slot_is_dropped_as_stale() {
        // Node 0 is pruned and its slot reused at generation 2 while the old worker's
        // failure report is still in flight: the report names generation 1.
        let mut state = State::new(Rules::default());
        state.advance(&[spawn_root()], FixedDt::HZ20);
        let old = id(0, 1);
        state.nodes.remove(old);
        state.advance(&[spawn_root()], FixedDt::HZ20);
        assert!(state.nodes.contains(id(0, 2)));
        let (mut lp, sink) = RuntimeLoop::new(state, FixedDt::HZ20, Recorder::default(), 4);
        sink.send(Input::Event(Event::InjectTrustDrift {
            target: old,
            delta: -0.2,
        }))
        .await
        .unwrap();
        let r = lp.tick(&[]);
        assert!(r
            .effects
            .iter()
            .any(|e| matches!(e, DomainEffect::StaleRejected { target, .. } if *target == old)));
        assert_eq!(lp.state().nodes.get(id(0, 2)).unwrap().trust, 1.0);
    }
}
