//! `.aive-replay.jsonl`: one header, `tick` records holding inputs only (plus
//! the per-tick canonical state hash) and periodic `checkpoint` records holding
//! a full state blob. Derived values are never stored.

use crate::rng::DetRng;
use crate::sim::{FixedDt, Input, Rules, State};
use crate::synth;
use serde::{Deserialize, Serialize};
use std::fmt;
use std::io::{self, BufRead, Write};

/// Schema version written in every header.
pub const SCHEMA: u32 = 1;

/// Where a forked replay branched from.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct ParentFork {
    /// Checkpoint tick in the parent.
    pub tick: u64,
    /// State hash (hex) at that checkpoint.
    pub hash: String,
}

/// First line of a replay.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct Header {
    /// Schema version.
    pub schema: u32,
    /// Generator seed (informational once inputs are recorded).
    pub seed: u64,
    /// Timestep in milliseconds.
    pub dt_ms: u32,
    /// Scenario name.
    pub scenario: String,
    /// Fork origin, when this replay was branched.
    pub parent_fork: Option<ParentFork>,
}

/// Inputs applied at `tick` and the state hash after applying them.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct TickRecord {
    /// Tick whose inputs these are.
    pub tick: u64,
    /// Inputs in order.
    pub inputs: Vec<Input>,
    /// Hex state hash after the tick.
    pub hash: String,
}

/// The state just before `tick`'s inputs are applied.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct CheckpointRecord {
    /// Tick the state is at (inputs of this tick not yet applied).
    pub tick: u64,
    /// Hex state hash.
    pub hash: String,
    /// Base64 of [`State::to_blob`].
    pub arena_blob_b64: String,
}

/// A line after the header.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(tag = "kind", rename_all = "snake_case")]
pub enum Record {
    /// Inputs and hash for one tick.
    Tick(TickRecord),
    /// A restorable checkpoint.
    Checkpoint(CheckpointRecord),
}

#[derive(Serialize, Deserialize)]
#[serde(tag = "kind", rename_all = "snake_case")]
enum Line {
    Header(Header),
    Tick(TickRecord),
    Checkpoint(CheckpointRecord),
}

/// A whole replay in memory.
#[derive(Clone, Debug, PartialEq)]
pub struct Replay {
    /// Header.
    pub header: Header,
    /// Records after the header, in file order.
    pub records: Vec<Record>,
}

/// Replay failures.
#[derive(Debug)]
pub enum ReplayError {
    /// I/O failure.
    Io(io::Error),
    /// A line was not valid JSON for its kind.
    Json {
        /// 1-based line number.
        line: usize,
        /// Parser message.
        message: String,
    },
    /// Structurally wrong replay.
    Format(String),
}

impl fmt::Display for ReplayError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::Io(e) => write!(f, "io: {e}"),
            Self::Json { line, message } => write!(f, "line {line}: {message}"),
            Self::Format(m) => write!(f, "format: {m}"),
        }
    }
}

impl std::error::Error for ReplayError {}

impl From<io::Error> for ReplayError {
    fn from(e: io::Error) -> Self {
        Self::Io(e)
    }
}

/// 16 lowercase hex digits.
pub fn hex16(h: u64) -> String {
    format!("{h:016x}")
}

/// Streams records to any writer, one JSON object per line.
#[derive(Debug)]
pub struct ReplayWriter<W: Write> {
    out: W,
}

impl<W: Write> ReplayWriter<W> {
    /// Writes the header and returns the writer.
    pub fn new(mut out: W, header: &Header) -> Result<Self, ReplayError> {
        write_line(&mut out, &Line::Header(header.clone()))?;
        Ok(Self { out })
    }

    /// Appends a record.
    pub fn write(&mut self, record: &Record) -> Result<(), ReplayError> {
        let line = match record {
            Record::Tick(t) => Line::Tick(t.clone()),
            Record::Checkpoint(c) => Line::Checkpoint(c.clone()),
        };
        write_line(&mut self.out, &line)
    }

    /// Returns the inner writer.
    pub fn into_inner(self) -> W {
        self.out
    }
}

fn write_line<W: Write>(out: &mut W, line: &Line) -> Result<(), ReplayError> {
    serde_json::to_writer(&mut *out, line).map_err(|e| ReplayError::Format(e.to_string()))?;
    out.write_all(b"\n")?;
    Ok(())
}

/// Writes a whole replay.
pub fn write_replay<W: Write>(out: W, replay: &Replay) -> Result<W, ReplayError> {
    let mut w = ReplayWriter::new(out, &replay.header)?;
    for r in &replay.records {
        w.write(r)?;
    }
    Ok(w.into_inner())
}

/// Reads a whole replay (blank lines are skipped).
pub fn read_replay<R: BufRead>(input: R) -> Result<Replay, ReplayError> {
    let mut header = None;
    let mut records = Vec::new();
    for (i, line) in input.lines().enumerate() {
        let line = line?;
        if line.trim().is_empty() {
            continue;
        }
        let parsed: Line = serde_json::from_str(&line).map_err(|e| ReplayError::Json {
            line: i + 1,
            message: e.to_string(),
        })?;
        match parsed {
            Line::Header(h) => {
                if header.replace(h).is_some() {
                    return Err(ReplayError::Format("more than one header".into()));
                }
            }
            Line::Tick(t) if header.is_some() => records.push(Record::Tick(t)),
            Line::Checkpoint(c) if header.is_some() => records.push(Record::Checkpoint(c)),
            _ => return Err(ReplayError::Format("record before header".into())),
        }
    }
    let header = header.ok_or_else(|| ReplayError::Format("missing header".into()))?;
    if header.schema != SCHEMA {
        return Err(ReplayError::Format(format!(
            "unsupported schema {}",
            header.schema
        )));
    }
    Ok(Replay { header, records })
}

/// Where and how a replay stopped matching.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum VerifyError {
    /// The first tick whose hash differs from the recording.
    Divergence {
        /// Tick.
        tick: u64,
        /// Hash in the file.
        expected: String,
        /// Hash recomputed now.
        actual: String,
    },
    /// A checkpoint disagrees with the state reached by stepping.
    CheckpointMismatch {
        /// Checkpoint tick.
        tick: u64,
        /// What disagreed.
        detail: String,
    },
    /// The replay is not well-formed.
    Malformed(String),
}

impl fmt::Display for VerifyError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::Divergence {
                tick,
                expected,
                actual,
            } => {
                write!(
                    f,
                    "diverged at tick {tick}: expected {expected}, got {actual}"
                )
            }
            Self::CheckpointMismatch { tick, detail } => {
                write!(f, "checkpoint at tick {tick}: {detail}")
            }
            Self::Malformed(m) => write!(f, "malformed replay: {m}"),
        }
    }
}

impl std::error::Error for VerifyError {}

fn dt_of(header: &Header) -> FixedDt {
    FixedDt::from_ms(header.dt_ms)
}

fn make_checkpoint(state: &State) -> CheckpointRecord {
    CheckpointRecord {
        tick: state.tick,
        hash: hex16(state.state_hash()),
        arena_blob_b64: base64_encode(&state.to_blob()),
    }
}

fn restore(c: &CheckpointRecord, rules: &Rules) -> Result<State, VerifyError> {
    let bytes = base64_decode(&c.arena_blob_b64)
        .ok_or_else(|| VerifyError::Malformed(format!("bad base64 at tick {}", c.tick)))?;
    let mut s = State::from_blob(&bytes)
        .map_err(|e| VerifyError::Malformed(format!("bad blob at tick {}: {e}", c.tick)))?;
    s.rules = *rules;
    if s.tick != c.tick || hex16(s.state_hash()) != c.hash {
        return Err(VerifyError::CheckpointMismatch {
            tick: c.tick,
            detail: "restored state does not match its recorded hash".into(),
        });
    }
    Ok(s)
}

/// Runs `total_ticks` ticks, asking `inputs_for(tick, out)` for each tick's
/// inputs, and records everything. A checkpoint is written before tick `T`
/// whenever `T > 0` and `T % checkpoint_every == 0`, and once at the end.
pub fn record_run(
    header: Header,
    rules: Rules,
    total_ticks: u64,
    checkpoint_every: u64,
    mut inputs_for: impl FnMut(u64, &mut Vec<Input>),
) -> Replay {
    let dt = dt_of(&header);
    let mut state = State::new(rules);
    let mut records = Vec::new();
    let mut inputs = Vec::new();
    for t in 0..total_ticks {
        if checkpoint_every > 0 && t > 0 && t % checkpoint_every == 0 {
            records.push(Record::Checkpoint(make_checkpoint(&state)));
        }
        inputs.clear();
        inputs_for(t, &mut inputs);
        state.advance(&inputs, dt);
        records.push(Record::Tick(TickRecord {
            tick: t,
            inputs: inputs.clone(),
            hash: hex16(state.state_hash()),
        }));
    }
    if checkpoint_every > 0 && total_ticks > 0 {
        records.push(Record::Checkpoint(make_checkpoint(&state)));
    }
    Replay { header, records }
}

/// Records the built-in `hygiene_cascade` scenario.
pub fn record_hygiene_cascade(seed: u64, rules: Rules, checkpoint_every: u64) -> Replay {
    let header = Header {
        schema: SCHEMA,
        seed,
        dt_ms: 50,
        scenario: synth::HYGIENE_CASCADE.to_string(),
        parent_fork: None,
    };
    let mut rng = DetRng::new(seed);
    record_run(
        header,
        rules,
        synth::HYGIENE_CASCADE_TICKS,
        checkpoint_every,
        |t, out| synth::inputs_for_tick(t, &mut rng, out),
    )
}

/// Re-simulates the replay under `rules`; fails at the first divergent tick.
pub fn verify(replay: &Replay, rules: &Rules) -> Result<(), VerifyError> {
    let dt = dt_of(&replay.header);
    let mut state = State::new(*rules);
    let mut records = replay.records.iter().peekable();
    if let Some(pf) = &replay.header.parent_fork {
        match records.next() {
            Some(Record::Checkpoint(c)) if c.tick == pf.tick && c.hash == pf.hash => {
                state = restore(c, rules)?;
            }
            _ => {
                return Err(VerifyError::Malformed(
                    "a forked replay must start with its fork checkpoint".into(),
                ))
            }
        }
    }
    for r in records {
        match r {
            Record::Tick(t) => {
                if t.tick != state.tick {
                    return Err(VerifyError::Malformed(format!(
                        "tick record {} out of order (state at {})",
                        t.tick, state.tick
                    )));
                }
                state.advance(&t.inputs, dt);
                let actual = hex16(state.state_hash());
                if actual != t.hash {
                    return Err(VerifyError::Divergence {
                        tick: t.tick,
                        expected: t.hash.clone(),
                        actual,
                    });
                }
            }
            Record::Checkpoint(c) => {
                if c.tick != state.tick {
                    return Err(VerifyError::CheckpointMismatch {
                        tick: c.tick,
                        detail: format!("state is at tick {}", state.tick),
                    });
                }
                if hex16(state.state_hash()) != c.hash {
                    return Err(VerifyError::CheckpointMismatch {
                        tick: c.tick,
                        detail: "hash differs from the stepped state".into(),
                    });
                }
                restore(c, rules)?;
            }
        }
    }
    Ok(())
}

/// Restores the nearest checkpoint at or before `tick` and fast-forwards using
/// the recorded inputs, returning the state at exactly `tick`.
pub fn rewind(replay: &Replay, tick: u64, rules: &Rules) -> Result<State, VerifyError> {
    let dt = dt_of(&replay.header);
    let mut best: Option<&CheckpointRecord> = None;
    for r in &replay.records {
        if let Record::Checkpoint(c) = r {
            if c.tick <= tick && best.is_none_or(|b| c.tick >= b.tick) {
                best = Some(c);
            }
        }
    }
    let mut state = match best {
        Some(c) => restore(c, rules)?,
        None if replay.header.parent_fork.is_none() => State::new(*rules),
        None => return Err(VerifyError::Malformed("no checkpoint to rewind to".into())),
    };
    for r in &replay.records {
        if let Record::Tick(t) = r {
            if t.tick == state.tick && state.tick < tick {
                state.advance(&t.inputs, dt);
            }
        }
    }
    if state.tick != tick {
        return Err(VerifyError::Malformed(format!(
            "cannot reach tick {tick} (stopped at {})",
            state.tick
        )));
    }
    Ok(state)
}

/// Branches a new replay at `from_tick` under `rules`. The original inputs are
/// reused unless `edit` changes them; hashes are recomputed. The fork starts
/// with its own checkpoint and a `parent_fork` header, so it verifies alone.
pub fn fork(
    replay: &Replay,
    from_tick: u64,
    rules: &Rules,
    mut edit: impl FnMut(u64, &mut Vec<Input>),
) -> Result<Replay, VerifyError> {
    let dt = dt_of(&replay.header);
    let mut state = rewind(replay, from_tick, rules)?;
    let checkpoint = make_checkpoint(&state);
    let end = replay
        .records
        .iter()
        .filter_map(|r| match r {
            Record::Tick(t) => Some(t.tick + 1),
            _ => None,
        })
        .max()
        .unwrap_or(from_tick);
    let mut header = replay.header.clone();
    header.parent_fork = Some(ParentFork {
        tick: from_tick,
        hash: checkpoint.hash.clone(),
    });
    let mut records = vec![Record::Checkpoint(checkpoint)];
    for t in from_tick..end {
        let mut inputs: Vec<Input> = replay
            .records
            .iter()
            .find_map(|r| match r {
                Record::Tick(tr) if tr.tick == t => Some(tr.inputs.clone()),
                _ => None,
            })
            .unwrap_or_default();
        edit(t, &mut inputs);
        state.advance(&inputs, dt);
        records.push(Record::Tick(TickRecord {
            tick: t,
            inputs,
            hash: hex16(state.state_hash()),
        }));
    }
    Ok(Replay { header, records })
}

const B64: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";

/// Standard base64 with padding.
pub fn base64_encode(data: &[u8]) -> String {
    let mut out = String::with_capacity(data.len().div_ceil(3) * 4);
    for chunk in data.chunks(3) {
        let b = [
            chunk[0],
            *chunk.get(1).unwrap_or(&0),
            *chunk.get(2).unwrap_or(&0),
        ];
        let n = (u32::from(b[0]) << 16) | (u32::from(b[1]) << 8) | u32::from(b[2]);
        for i in 0..4 {
            if i <= chunk.len() {
                out.push(B64[((n >> (18 - 6 * i)) & 63) as usize] as char);
            } else {
                out.push('=');
            }
        }
    }
    out
}

/// Inverse of [`base64_encode`]; `None` on malformed input.
pub fn base64_decode(text: &str) -> Option<Vec<u8>> {
    let bytes = text.as_bytes();
    if !bytes.len().is_multiple_of(4) {
        return None;
    }
    let mut out = Vec::with_capacity(bytes.len() / 4 * 3);
    for quad in bytes.chunks(4) {
        let pad = quad.iter().rev().take_while(|&&c| c == b'=').count();
        if pad > 2 {
            return None;
        }
        let mut n = 0u32;
        for (i, &c) in quad.iter().enumerate() {
            let v = if c == b'=' {
                if i < 4 - pad {
                    return None;
                }
                0
            } else {
                B64.iter().position(|&x| x == c)? as u32
            };
            n = (n << 6) | v;
        }
        let triple = [(n >> 16) as u8, (n >> 8) as u8, n as u8];
        out.extend_from_slice(&triple[..3 - pad]);
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn base64_round_trips_all_lengths() {
        for len in 0..40usize {
            let data: Vec<u8> = (0..len).map(|i| (i * 37 + 11) as u8).collect();
            assert_eq!(base64_decode(&base64_encode(&data)).unwrap(), data);
        }
        assert_eq!(base64_encode(b"Man"), "TWFu");
        assert_eq!(base64_encode(b"Ma"), "TWE=");
        assert_eq!(base64_encode(b"M"), "TQ==");
        assert!(base64_decode("TW=u").is_none());
        assert!(base64_decode("abc").is_none());
    }
}
