//! The run journal's UI-event record: what the spatial world showed during a run (a card or control that appeared, where it
//! stood, a keeper widget that changed), written beside the run's own events so the run can be replayed as the keeper saw it.
//!
//! The record is deliberately generic: a `kind` string, a JSON `payload` the emitter owns, and a position. The journal never
//! reads a payload's meaning; it checks that a record is well formed, numbers it, and gives it the canonical text the event
//! store hashes (`chain`). `tick` is the position in the run's journal: the number of run events written before the record.

use serde::{Deserialize, Serialize};
use serde_json::Value;
use std::fmt;

/// One UI event of a run.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct UiRecord {
    /// This record's number among the run's UI records, from 0, without gaps.
    pub seq: u64,
    /// The run journal position it was written at: how many run events came before it.
    pub tick: u64,
    /// What happened, in the emitter's words: lower-case ASCII letters, digits, `_`, `.` and `-` (for example `card.shown`).
    pub kind: String,
    /// The emitter's payload: a JSON object, kept as text so it round-trips byte for byte.
    pub payload: String,
    /// Where in the world, x.
    pub x: f64,
    /// Where in the world, y.
    pub y: f64,
}

/// Why a record or a journal of records is refused.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum UiJournalError {
    /// The kind is empty or uses a character outside the allowed set.
    BadKind(String),
    /// The payload is not a JSON object.
    BadPayload(String),
    /// A coordinate is not a finite number.
    BadPosition,
    /// The record is not the next number, or its tick is before the last one.
    OutOfOrder {
        /// What the journal expected.
        expected_seq: u64,
        /// What the record carried.
        got_seq: u64,
    },
    /// The text is not an encoded record.
    BadText(String),
}

impl fmt::Display for UiJournalError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::BadKind(k) => write!(
                f,
                "ui record kind {k:?} is empty or has a character outside a-z 0-9 _ . -"
            ),
            Self::BadPayload(why) => write!(f, "ui record payload is not a JSON object: {why}"),
            Self::BadPosition => f.write_str("ui record position is not finite"),
            Self::OutOfOrder {
                expected_seq,
                got_seq,
            } => {
                write!(f, "ui record {got_seq} out of order, expected {expected_seq} with a tick no earlier than the last")
            }
            Self::BadText(why) => write!(f, "not an encoded ui record: {why}"),
        }
    }
}

impl std::error::Error for UiJournalError {}

/// Checks a record's own fields (not its place in a journal).
pub fn check(record: &UiRecord) -> Result<(), UiJournalError> {
    let kind_ok = !record.kind.is_empty()
        && record.kind.bytes().all(|b| {
            b.is_ascii_lowercase() || b.is_ascii_digit() || matches!(b, b'_' | b'.' | b'-')
        });
    if !kind_ok {
        return Err(UiJournalError::BadKind(record.kind.clone()));
    }
    match serde_json::from_str::<Value>(&record.payload) {
        Ok(Value::Object(_)) => {}
        Ok(_) => return Err(UiJournalError::BadPayload("not an object".into())),
        Err(e) => return Err(UiJournalError::BadPayload(e.to_string())),
    }
    if !record.x.is_finite() || !record.y.is_finite() {
        return Err(UiJournalError::BadPosition);
    }
    Ok(())
}

/// The canonical text of a record: the text the event store keeps and the chain hashes. Checked first.
pub fn encode(record: &UiRecord) -> Result<String, UiJournalError> {
    check(record)?;
    serde_json::to_string(record).map_err(|e| UiJournalError::BadText(e.to_string()))
}

/// The record a canonical text stands for. Checked, so a hand-edited text is refused.
pub fn decode(text: &str) -> Result<UiRecord, UiJournalError> {
    let record: UiRecord =
        serde_json::from_str(text).map_err(|e| UiJournalError::BadText(e.to_string()))?;
    check(&record)?;
    Ok(record)
}

/// A run's UI records, in order: the numbering and tick rules in one place.
#[derive(Clone, Debug, Default, PartialEq)]
pub struct UiJournal {
    records: Vec<UiRecord>,
}

impl UiJournal {
    /// An empty journal.
    pub fn new() -> Self {
        Self::default()
    }

    /// A journal over stored records, refused unless they are numbered from 0 without gaps and no tick goes back.
    pub fn from_records(records: Vec<UiRecord>) -> Result<Self, UiJournalError> {
        let mut journal = Self::new();
        for record in records {
            journal.push(record)?;
        }
        Ok(journal)
    }

    fn push(&mut self, record: UiRecord) -> Result<(), UiJournalError> {
        check(&record)?;
        let expected = self.records.len() as u64;
        let last_tick = self.records.last().map_or(0, |r| r.tick);
        if record.seq != expected || record.tick < last_tick {
            return Err(UiJournalError::OutOfOrder {
                expected_seq: expected,
                got_seq: record.seq,
            });
        }
        self.records.push(record);
        Ok(())
    }

    /// Writes the next record at `tick`; returns it. A `tick` before the last record's is refused.
    pub fn append(
        &mut self,
        tick: u64,
        kind: &str,
        payload: &str,
        x: f64,
        y: f64,
    ) -> Result<&UiRecord, UiJournalError> {
        let record = UiRecord {
            seq: self.records.len() as u64,
            tick,
            kind: kind.to_owned(),
            payload: payload.to_owned(),
            x,
            y,
        };
        self.push(record)?;
        Ok(&self.records[self.records.len() - 1])
    }

    /// Every record, in order.
    pub fn records(&self) -> &[UiRecord] {
        &self.records
    }

    /// The records written at or before `tick`: what the world had shown by then.
    pub fn up_to(&self, tick: u64) -> &[UiRecord] {
        let end = self.records.partition_point(|r| r.tick <= tick);
        &self.records[..end]
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn rec(seq: u64, tick: u64) -> UiRecord {
        UiRecord {
            seq,
            tick,
            kind: "card.shown".into(),
            payload: r#"{"id":"c1"}"#.into(),
            x: 1.5,
            y: -2.0,
        }
    }

    #[test]
    fn a_record_round_trips_byte_for_byte() {
        let r = rec(0, 3);
        let text = encode(&r).unwrap();
        assert_eq!(
            text,
            r#"{"seq":0,"tick":3,"kind":"card.shown","payload":"{\"id\":\"c1\"}","x":1.5,"y":-2.0}"#
        );
        assert_eq!(decode(&text).unwrap(), r);
        assert_eq!(encode(&decode(&text).unwrap()).unwrap(), text);
    }

    #[test]
    fn malformed_records_are_refused() {
        let mut r = rec(0, 0);
        r.kind = "Card Shown".into();
        assert!(matches!(check(&r), Err(UiJournalError::BadKind(_))));
        r.kind = String::new();
        assert!(matches!(check(&r), Err(UiJournalError::BadKind(_))));
        let mut r = rec(0, 0);
        r.payload = "[1]".into();
        assert!(matches!(check(&r), Err(UiJournalError::BadPayload(_))));
        r.payload = "{".into();
        assert!(matches!(check(&r), Err(UiJournalError::BadPayload(_))));
        let mut r = rec(0, 0);
        r.x = f64::NAN;
        assert_eq!(check(&r), Err(UiJournalError::BadPosition));
        assert!(matches!(decode("{}"), Err(UiJournalError::BadText(_))));
    }

    #[test]
    fn the_journal_numbers_records_and_refuses_a_tick_going_back() {
        let mut j = UiJournal::new();
        assert_eq!(j.append(2, "card.shown", "{}", 0.0, 0.0).unwrap().seq, 0);
        assert_eq!(j.append(2, "widget.set", "{}", 0.0, 0.0).unwrap().seq, 1);
        assert!(j.append(1, "card.shown", "{}", 0.0, 0.0).is_err());
        assert_eq!(j.records().len(), 2, "a refused append writes nothing");
        assert_eq!(j.append(5, "card.hidden", "{}", 0.0, 0.0).unwrap().seq, 2);
    }

    #[test]
    fn stored_records_must_be_numbered_without_gaps() {
        assert!(UiJournal::from_records(vec![rec(0, 0), rec(1, 1)]).is_ok());
        assert!(UiJournal::from_records(vec![rec(0, 0), rec(2, 1)]).is_err());
        assert!(UiJournal::from_records(vec![rec(1, 0)]).is_err());
        assert!(UiJournal::from_records(vec![rec(0, 4), rec(1, 3)]).is_err());
    }

    #[test]
    fn up_to_is_what_the_world_had_shown_by_a_tick() {
        let j = UiJournal::from_records(vec![rec(0, 1), rec(1, 3), rec(2, 3), rec(3, 7)]).unwrap();
        assert_eq!(j.up_to(0).len(), 0);
        assert_eq!(j.up_to(3).len(), 3);
        assert_eq!(j.up_to(100).len(), 4);
    }
}
