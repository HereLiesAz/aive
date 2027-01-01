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
    Synth { seed: u64, rng: DetRng },
    Recorded(Vec<Vec<Input>>),
}

/// A running simulation.
pub struct Session {
    state: State,
    rules: Rules,
    plan: Plan,
    /// The state the run starts from; scrubbing back steps from here again.
    origin: State,
    writer: Option<ReplayWriter<Box<dyn Write>>>,
    /// Ticks already in the journal: scrubbing back must not write them twice.
    journalled: u64,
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
    fn build(origin: State, state: State, rules: Rules, plan: Plan, last_tick: u64) -> Self {
        Self {
            snap: state.snapshot(),
            hash: state.state_hash(),
            state,
            rules,
            plan,
            origin,
            writer: None,
            journalled: 0,
            last_tick,
        }
    }

    /// A live synthetic run under `rules`, journalled to `out` when given.
    pub fn live(
        seed: u64,
        scenario: &str,
        rules: Rules,
        out: Option<Box<dyn Write>>,
    ) -> Result<Self, String> {
        if scenario != HYGIENE_CASCADE {
            return Err(format!(
                "unknown scenario `{scenario}` (known: {HYGIENE_CASCADE})"
            ));
        }
        let mut s = Self::build(
            State::new(rules),
            State::new(rules),
            rules,
            Plan::Synth {
                seed,
                rng: DetRng::new(seed),
            },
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
    /// the nearest checkpoint is restored and fast-forwarded to that tick. A
    /// forked replay starts at the tick it branched from.
    pub fn from_replay(
        replay: &Replay,
        from_tick: Option<u64>,
        rules: Rules,
    ) -> Result<Self, VerifyError> {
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
        let fork = replay.header.parent_fork.as_ref().map(|f| f.tick);
        let first = fork.unwrap_or(0);
        let last = (per_tick.len() as u64).max(first);
        let origin = match fork {
            Some(n) => rewind(replay, n, &rules)?,
            None => State::new(rules),
        };
        let state = match from_tick {
            Some(n) => {
                verify(replay, &rules)?;
                rewind(replay, n.clamp(first, last), &rules)?
            }
            None => origin.clone(),
        };
        Ok(Self::build(
            origin,
            state,
            rules,
            Plan::Recorded(per_tick),
            last,
        ))
    }

    /// Current tick (ticks stepped so far).
    pub fn tick(&self) -> u64 {
        self.state.tick
    }

    /// First tick of the run: 0, or where a forked replay branched.
    pub fn first_tick(&self) -> u64 {
        self.origin.tick
    }

    /// Last tick of the run.
    pub fn last_tick(&self) -> u64 {
        self.last_tick
    }

    /// Steps tick by tick to `target`, journalling each new tick. A target
    /// behind the current tick is reached by stepping again from the start.
    pub fn advance_to(&mut self, target: u64) -> io::Result<()> {
        let dt = FixedDt::from_ms(DT_MS);
        let target = target.clamp(self.first_tick(), self.last_tick);
        if target < self.state.tick {
            self.state = self.origin.clone();
            if let Plan::Synth { seed, rng } = &mut self.plan {
                *rng = DetRng::new(*seed);
            }
        }
        while self.state.tick < target {
            let t = self.state.tick;
            let new = t >= self.journalled;
            if let Some(w) = self.writer.as_mut().filter(|_| new) {
                if t > 0 && t.is_multiple_of(CHECKPOINT_EVERY) {
                    w.write(&Record::Checkpoint(checkpoint(&self.state)))
                        .map_err(io_err)?;
                }
            }
            let mut inputs = Vec::new();
            match &mut self.plan {
                Plan::Synth { rng, .. } => inputs_for_tick(t, rng, &mut inputs),
                Plan::Recorded(v) => {
                    if let Some(i) = v.get(t as usize) {
                        inputs.clone_from(i);
                    }
                }
            }
            self.state.advance(&inputs, dt);
            if let Some(w) = self.writer.as_mut().filter(|_| new) {
                w.write(&Record::Tick(TickRecord {
                    tick: t,
                    inputs,
                    hash: hex16(self.state.state_hash()),
                }))
                .map_err(io_err)?;
                self.journalled = t + 1;
            }
        }
        self.hash = self.state.state_hash();
        self.snap = self.state.snapshot();
        Ok(())
    }

    /// Finishes the journal (a closing checkpoint, like `record_run`) and
    /// flushes it.
    pub fn finish(mut self) -> io::Result<()> {
        // The closing checkpoint belongs at the journal's end, wherever the
        // view was scrubbed to.
        if self.writer.is_some() {
            self.advance_to(self.journalled)?;
        }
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
    let mut s = Session::live(seed, HYGIENE_CASCADE, Rules::default(), None).unwrap();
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
            let mut s = Session::live(
                7,
                HYGIENE_CASCADE,
                Rules::default(),
                Some(Box::new(Sink(shared.clone()))),
            )
            .unwrap();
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
        let mut s = Session::from_replay(&rep, None, Rules::default()).unwrap();
        s.advance_to(100).unwrap();
        let mut live = Session::live(3, HYGIENE_CASCADE, Rules::default(), None).unwrap();
        live.advance_to(100).unwrap();
        assert_eq!(s.hash, live.hash);
        assert_eq!(s.last_tick(), HYGIENE_CASCADE_TICKS);
    }

    #[test]
    fn from_tick_matches_stepping() {
        let rep = record_hygiene_cascade(3, Rules::default(), CHECKPOINT_EVERY);
        let s = Session::from_replay(&rep, Some(116), Rules::default()).unwrap();
        let mut live = Session::live(3, HYGIENE_CASCADE, Rules::default(), None).unwrap();
        live.advance_to(116).unwrap();
        assert_eq!((s.tick(), s.hash), (116, live.hash));
    }

    #[test]
    fn unknown_scenario_is_an_error() {
        assert!(Session::live(1, "nope", Rules::default(), None).is_err());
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

    #[test]
    fn scrubbing_back_reaches_the_same_state() {
        let mut s = Session::live(3, HYGIENE_CASCADE, Rules::default(), None).unwrap();
        s.advance_to(40).unwrap();
        let at_forty = s.hash;
        s.advance_to(120).unwrap();
        s.advance_to(40).unwrap();
        assert_eq!((s.tick(), s.hash), (40, at_forty));
    }

    #[test]
    fn a_forked_replay_plays_from_where_it_branched() {
        let rules = Rules {
            trust_floor: 0.9,
            ..Rules::default()
        };
        let parent = record_hygiene_cascade(3, Rules::default(), CHECKPOINT_EVERY);
        let forked = aive_core::replay::fork(&parent, 80, &rules, |_, _| {}).unwrap();
        let mut s = Session::from_replay(&forked, None, rules).unwrap();
        assert_eq!((s.tick(), s.first_tick()), (80, 80));
        s.advance_to(0).unwrap();
        assert_eq!(s.tick(), 80, "nothing before the fork");
        s.advance_to(100).unwrap();
        let mut again = Session::from_replay(&forked, Some(100), rules).unwrap();
        again.advance_to(100).unwrap();
        assert_eq!(s.hash, again.hash);
    }
}
