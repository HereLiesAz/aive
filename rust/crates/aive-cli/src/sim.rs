//! The simulation session: drives `aive-core`'s pure `State` from either the
//! seeded synthetic generator or a recorded replay, optionally journalling the
//! run in `aive-core`'s `.aive-replay.jsonl` format.

use aive_core::replay::{
    base64_encode, hex16, read_replay, rewind, verify, CheckpointRecord, Header, Record, Replay,
    ReplayError, ReplayWriter, TickRecord, VerifyError, SCHEMA,
};
use aive_core::synth::{inputs_for_tick, HYGIENE_CASCADE, HYGIENE_CASCADE_TICKS};
use aive_core::{DetRng, FixedDt, Input, RenderSnapshot, Rules, State};
use std::io::{self, BufReader, Write};

/// Checkpoint cadence while recording (blueprint: every 40 ticks).
pub const CHECKPOINT_EVERY: u64 = 40;
/// Fixed timestep in milliseconds (20 Hz).
pub const DT_MS: u32 = 50;
/// Milliseconds of wall time per sim tick.
pub const TICK_MS: u64 = DT_MS as u64;

/// Where each tick's inputs come from.
#[derive(Debug)]
enum Plan {
    Synth(DetRng),
    Recorded(Vec<Vec<Input>>),
}

/// A running simulation.
pub struct Session {
    state: State,
    rules: Rules,
    plan: Plan,
    writer: Option<ReplayWriter<Box<dyn Write>>>,
    last_tick: u64,
    /// Snapshot at the current tick.
    pub snap: RenderSnapshot,
    /// State hash at the current tick.
    pub hash: u64,
}

impl std::fmt::Debug for Session {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("Session")
            .field("tick", &self.state.tick)
            .field("last_tick", &self.last_tick)
            .finish_non_exhaustive()
    }
}

fn io_err(e: ReplayError) -> io::Error {
    io::Error::other(e.to_string())
}

impl Session {
    fn build(state: State, rules: Rules, plan: Plan, last_tick: u64) -> Self {
        Self {
            snap: state.snapshot(),
            hash: state.state_hash(),
            state,
            rules,
            plan,
            writer: None,
            last_tick,
        }
    }

    /// A live synthetic run, journalled to `out` when given.
    pub fn live(seed: u64, scenario: &str, out: Option<Box<dyn Write>>) -> Result<Self, String> {
        if scenario != HYGIENE_CASCADE {
            return Err(format!(
                "unknown scenario `{scenario}` (known: {HYGIENE_CASCADE})"
            ));
        }
        let rules = Rules::default();
        let mut s = Self::build(
            State::new(rules),
            rules,
            Plan::Synth(DetRng::new(seed)),
            HYGIENE_CASCADE_TICKS,
        );
        if let Some(out) = out {
            let header = Header {
                schema: SCHEMA,
                seed,
                dt_ms: DT_MS,
                scenario: scenario.to_string(),
                parent_fork: None,
            };
            s.writer = Some(ReplayWriter::new(out, &header).map_err(|e| e.to_string())?);
        }
        Ok(s)
    }

    /// Plays back `replay`. With `from_tick`, the whole file is verified, then
    /// the nearest checkpoint is restored and fast-forwarded to that tick.
    pub fn from_replay(replay: &Replay, from_tick: Option<u64>) -> Result<Self, VerifyError> {
        let rules = Rules::default();
        let mut per_tick: Vec<Vec<Input>> = Vec::new();
        for r in &replay.records {
            if let Record::Tick(t) = r {
                let i = t.tick as usize;
                if per_tick.len() <= i {
                    per_tick.resize(i + 1, Vec::new());
                }
                per_tick[i] = t.inputs.clone();
            }
        }
        let last = per_tick.len() as u64;
        let state = match from_tick {
            Some(n) => {
                verify(replay, &rules)?;
                rewind(replay, n.min(last), &rules)?
            }
            None => State::new(rules),
        };
        Ok(Self::build(state, rules, Plan::Recorded(per_tick), last))
    }

    /// Current tick (ticks stepped so far).
    pub fn tick(&self) -> u64 {
        self.state.tick
    }

    /// Last tick of the run.
    pub fn last_tick(&self) -> u64 {
        self.last_tick
    }

    /// Steps tick by tick up to `target`, journalling each tick.
    pub fn advance_to(&mut self, target: u64) -> io::Result<()> {
        let dt = FixedDt::from_ms(DT_MS);
        while self.state.tick < target.min(self.last_tick) {
            let t = self.state.tick;
            if let Some(w) = self.writer.as_mut() {
                if t > 0 && t.is_multiple_of(CHECKPOINT_EVERY) {
                    w.write(&Record::Checkpoint(checkpoint(&self.state)))
                        .map_err(io_err)?;
                }
            }
            let mut inputs = Vec::new();
            match &mut self.plan {
                Plan::Synth(rng) => inputs_for_tick(t, rng, &mut inputs),
                Plan::Recorded(v) => {
                    if let Some(i) = v.get(t as usize) {
                        inputs.clone_from(i);
                    }
                }
            }
            self.state.advance(&inputs, dt);
            self.hash = self.state.state_hash();
            if let Some(w) = self.writer.as_mut() {
                w.write(&Record::Tick(TickRecord {
                    tick: t,
                    inputs,
                    hash: hex16(self.hash),
                }))
                .map_err(io_err)?;
            }
        }
        self.snap = self.state.snapshot();
        Ok(())
    }

    /// Finishes the journal (a closing checkpoint, like `record_run`) and
    /// flushes it.
    pub fn finish(mut self) -> io::Result<()> {
        if let Some(mut w) = self.writer.take() {
            if self.state.tick > 0 {
                w.write(&Record::Checkpoint(checkpoint(&self.state)))
                    .map_err(io_err)?;
            }
            w.into_inner().flush()?;
        }
        Ok(())
    }

    /// The rules in force.
    #[allow(dead_code)] // for rule-editing screens that will build on the session
    pub fn rules(&self) -> &Rules {
        &self.rules
    }
}

fn checkpoint(state: &State) -> CheckpointRecord {
    CheckpointRecord {
        tick: state.tick,
        hash: hex16(state.state_hash()),
        arena_blob_b64: base64_encode(&state.to_blob()),
    }
}

/// Reads a replay file; the error says whether it was I/O or format.
pub fn read_file(path: &str) -> Result<Replay, ReplayError> {
    let f = std::fs::File::open(path)?;
    read_replay(BufReader::new(f))
}

/// Snapshot after `ticks` ticks of the seeded scenario (test helper).
#[cfg(test)]
pub fn snapshot_at(seed: u64, ticks: u64) -> RenderSnapshot {
    let mut s = Session::live(seed, HYGIENE_CASCADE, None).unwrap();
    s.advance_to(ticks).unwrap();
    s.snap
}

#[cfg(test)]
mod tests {
    use super::*;
    use aive_core::replay::record_hygiene_cascade;

    #[test]
    fn live_run_matches_core_record() {
        let mut buf: Vec<u8> = Vec::new();
        {
            // Write into a shared buffer via a leaked Vec wrapper.
            struct Sink(std::rc::Rc<std::cell::RefCell<Vec<u8>>>);
            impl Write for Sink {
                fn write(&mut self, b: &[u8]) -> io::Result<usize> {
                    self.0.borrow_mut().extend_from_slice(b);
                    Ok(b.len())
                }
                fn flush(&mut self) -> io::Result<()> {
                    Ok(())
                }
            }
            let shared = std::rc::Rc::new(std::cell::RefCell::new(Vec::new()));
            let mut s =
                Session::live(7, HYGIENE_CASCADE, Some(Box::new(Sink(shared.clone())))).unwrap();
            s.advance_to(10_000).unwrap();
            assert_eq!(s.tick(), HYGIENE_CASCADE_TICKS);
            s.finish().unwrap();
            buf.extend(shared.borrow().iter());
        }
        let ours = read_replay(&buf[..]).unwrap();
        let theirs = record_hygiene_cascade(7, Rules::default(), CHECKPOINT_EVERY);
        assert_eq!(ours, theirs, "journal is byte-compatible with aive-core's");
        verify(&ours, &Rules::default()).unwrap();
    }

    #[test]
    fn replay_playback_reaches_the_same_hashes() {
        let rep = record_hygiene_cascade(3, Rules::default(), CHECKPOINT_EVERY);
        let mut s = Session::from_replay(&rep, None).unwrap();
        s.advance_to(100).unwrap();
        let mut live = Session::live(3, HYGIENE_CASCADE, None).unwrap();
        live.advance_to(100).unwrap();
        assert_eq!(s.hash, live.hash);
        assert_eq!(s.last_tick(), HYGIENE_CASCADE_TICKS);
    }

    #[test]
    fn from_tick_matches_stepping() {
        let rep = record_hygiene_cascade(3, Rules::default(), CHECKPOINT_EVERY);
        let s = Session::from_replay(&rep, Some(116)).unwrap();
        let mut live = Session::live(3, HYGIENE_CASCADE, None).unwrap();
        live.advance_to(116).unwrap();
        assert_eq!((s.tick(), s.hash), (116, live.hash));
    }

    #[test]
    fn unknown_scenario_is_an_error() {
        assert!(Session::live(1, "nope", None).is_err());
    }

    #[test]
    fn scenario_has_flagged_and_culling_nodes() {
        let flagged = (60..230).any(|t| {
            snapshot_at(1, t)
                .lifecycle
                .iter()
                .any(|l| (2..=5).contains(l))
        });
        assert!(flagged);
    }
}
