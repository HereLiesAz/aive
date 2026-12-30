//! How a dispute's end counts, and what the endings suggest about how disputes are decided. It changes nothing: the
//! keeper adopts a proposal and can put the old value back.

use serde::{Deserialize, Serialize};

/// Disputes that must have ended without agreement, under one value of the rule, before the record suggests anything.
const MIN_NOT_AGREED: usize = 3;

/// How a dispute was settled.
#[derive(Deserialize)]
pub(super) struct Settlement {
    agreed: bool,
    /// Why the dispute went to the keeper.
    reason: Option<String>,
    objections: usize,
    /// Whether an approach was stated.
    approach: bool,
}

/// Whether a settlement is an ending, and if so whether the two agreed: agreed, or not agreed after they answered a
/// stated approach. None when it ended for another reason (no model, no approach, an objection already open), which says
/// nothing about the number of rounds.
pub(super) fn ending(ask: Settlement) -> Option<bool> {
    if ask.agreed {
        return Some(true);
    }
    (ask.reason.as_deref() == Some("NotAgreed") && ask.objections > 0 && ask.approach)
        .then_some(false)
}

/// How one dispute ended under its rounds.
#[derive(Deserialize)]
pub(super) struct Ending {
    rounds: i64,
    agreed: bool,
}

/// The rule in force and what has been seen of it.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Record {
    /// The rounds in force.
    rounds: i64,
    min_rounds: i64,
    max_rounds: i64,
    /// The name of the rule a proposal changes.
    target: String,
    endings: Vec<Ending>,
    /// The ids of the proposals already made.
    existing: Vec<String>,
}

/// The change the endings suggest.
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Proposal {
    id: String,
    next: i64,
    not_agreed: usize,
    of: usize,
}

/// One more round, when at least [`MIN_NOT_AGREED`] disputes under the rounds in force went to the keeper without
/// agreement and they are at least half of the endings. None otherwise, past the range, or when that value was proposed
/// before.
pub(super) fn proposal(ask: Record) -> Option<Proposal> {
    let next = ask.rounds.checked_add(1)?;
    if !(ask.min_rounds..=ask.max_rounds).contains(&next) {
        return None;
    }
    let mine: Vec<&Ending> = ask
        .endings
        .iter()
        .filter(|e| e.rounds == ask.rounds)
        .collect();
    let not_agreed = mine.iter().filter(|e| !e.agreed).count();
    if not_agreed < MIN_NOT_AGREED || not_agreed * 2 < mine.len() {
        return None;
    }
    let id = format!("decision:{}:{next}", ask.target);
    (!ask.existing.contains(&id)).then_some(Proposal {
        id,
        next,
        not_agreed,
        of: mine.len(),
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn run(rounds: i64, agreed: &[bool], existing: &[&str]) -> Option<Proposal> {
        proposal(Record {
            rounds,
            min_rounds: 2,
            max_rounds: 4,
            target: "dispute-rounds".to_owned(),
            endings: agreed
                .iter()
                .map(|&agreed| Ending { rounds, agreed })
                .collect(),
            existing: existing.iter().map(|s| (*s).to_owned()).collect(),
        })
    }

    #[test]
    fn a_round_is_proposed_only_when_disputes_keep_ending_without_agreement() {
        assert!(run(2, &[false, false], &[]).is_none());
        assert!(run(2, &[false, false, false, true, true, true, true], &[]).is_none());
        let made = run(2, &[false, false, false, true], &[]).expect("a proposal");
        assert_eq!((made.next, made.not_agreed, made.of), (3, 3, 4));
        assert_eq!(made.id, "decision:dispute-rounds:3");
        assert!(run(2, &[false; 3], &["decision:dispute-rounds:3"]).is_none());
        assert!(run(4, &[false; 3], &[]).is_none());
    }

    #[test]
    fn only_an_answered_approach_counts_as_an_ending() {
        let run = |reason: &str, objections, approach| {
            ending(Settlement {
                agreed: false,
                reason: Some(reason.to_owned()),
                objections,
                approach,
            })
        };
        assert_eq!(run("NotAgreed", 1, true), Some(false));
        assert_eq!(run("NotAgreed", 1, false), None);
        assert_eq!(run("QueenUnavailable", 0, true), None);
    }
}
