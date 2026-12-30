//! The rules of the deliberation records: sealed assessments that are revealed only together, dissent that only its
//! own party or the keeper closes, the rotation of who facilitates, the pacing of a settlement, and what checking a
//! claim again says about it.

use std::collections::{HashMap, HashSet};

use serde::{Deserialize, Serialize};

use super::{Dissent, DissentStatus, Outcome, Replicated, Resolution};
use crate::nanny::trim;
use crate::scoring::cut;

/// Who has committed an assessment, whether they were revealed, and who is asked about.
#[derive(Deserialize)]
pub(super) struct Ledger {
    committed: Vec<String>,
    revealed: bool,
    #[serde(default)]
    party: String,
    #[serde(default)]
    expected: Vec<String>,
}

/// First write wins; a second assessment from the same party, or any after the reveal, is refused.
pub(super) fn ledger_record(ask: &Ledger) -> bool {
    !ask.revealed && !ask.committed.contains(&ask.party)
}

/// Revealing is allowed once, and only when every expected party has committed.
pub(super) fn ledger_reveal(ask: &Ledger) -> bool {
    !ask.revealed && ask.expected.iter().all(|p| ask.committed.contains(p))
}

/// The expected parties that have not committed.
pub(super) fn ledger_missing(ask: Ledger) -> Vec<String> {
    let committed = ask.committed;
    ask.expected
        .into_iter()
        .filter(|p| !committed.contains(p))
        .collect()
}

/// What someone would do to a dissent entry.
#[derive(Deserialize)]
#[serde(tag = "type", rename_all_fields = "camelCase")]
enum Action {
    Withdraw { by_party_id: String },
    Resolve { by_keeper: bool, accepted: bool },
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Change {
    party_id: String,
    status: DissentStatus,
    action: Action,
}

/// The status an entry takes, or none when the action is refused: only an open entry changes; only its own party
/// withdraws it; only the keeper, or that party's acceptance, resolves it.
pub(super) fn dissent_change(change: &Change) -> Option<DissentStatus> {
    if change.status != DissentStatus::Open {
        return None;
    }
    match &change.action {
        Action::Withdraw { by_party_id } => {
            (*by_party_id == change.party_id).then_some(DissentStatus::Withdrawn)
        }
        Action::Resolve {
            by_keeper,
            accepted,
        } => (*by_keeper || *accepted).then_some(DissentStatus::Resolved),
    }
}

/// The positions of the material objections still open: while there is one, consensus must not close.
pub(super) fn unresolved(entries: &[Dissent]) -> Vec<usize> {
    entries
        .iter()
        .enumerate()
        .filter(|(_, d)| d.material && d.status == DissentStatus::Open)
        .map(|(i, _)| i)
        .collect()
}

/// Who facilitates, and why, for the log.
#[derive(Debug, PartialEq, Serialize)]
pub(super) struct Rotation {
    pub(super) facilitator: String,
    pub(super) reason: String,
}

/// The eligible party who has facilitated least; ties go to the earliest. An excluded party never facilitates.
pub(super) fn chosen<S: AsRef<str>>(
    candidates: &[S],
    prior: &HashMap<String, i64>,
    excluded: &[String],
) -> Option<Rotation> {
    let count = |id: &str| prior.get(id).copied().unwrap_or(0);
    let eligible: Vec<&str> = candidates
        .iter()
        .map(AsRef::as_ref)
        .filter(|c| !excluded.iter().any(|e| e == c))
        .collect();
    let pick = eligible.iter().copied().min_by_key(|id| count(id))?;
    let mut left_out: Vec<&str> = excluded.iter().map(String::as_str).collect();
    left_out.sort_by(|a, b| a.encode_utf16().cmp(b.encode_utf16()));
    Some(Rotation {
        facilitator: pick.to_owned(),
        reason: format!(
            "{pick} chosen to facilitate: {} prior facilitation(s), fewest among {} eligible; excluded=[{}]",
            count(pick),
            eligible.len(),
            left_out.join(", ")
        ),
    })
}

#[derive(Deserialize)]
pub(super) struct Candidates {
    candidates: Vec<String>,
    prior: HashMap<String, i64>,
    excluded: Vec<String>,
}

pub(super) fn facilitator(ask: &Candidates) -> Option<Rotation> {
    chosen(&ask.candidates, &ask.prior, &ask.excluded)
}

/// Whether a settlement may close: every expected party's assessment committed and revealed, and the minimum rounds
/// gone by.
pub(super) fn may_close(
    committed: &[&str],
    revealed: bool,
    expected: &[&str],
    rounds: i64,
    minimum: i64,
) -> bool {
    revealed && rounds >= minimum && expected.iter().all(|p| committed.contains(p))
}

#[derive(Deserialize)]
pub(super) struct Pace {
    committed: Vec<String>,
    revealed: bool,
    expected: Vec<String>,
    rounds: i64,
    minimum: i64,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Pacing {
    may_close: bool,
    missing: Vec<String>,
    remaining: i64,
    unrevealed: bool,
}

pub(super) fn pacing(ask: Pace) -> Pacing {
    fn borrowed(ids: &[String]) -> Vec<&str> {
        ids.iter().map(String::as_str).collect()
    }
    let may_close = may_close(
        &borrowed(&ask.committed),
        ask.revealed,
        &borrowed(&ask.expected),
        ask.rounds,
        ask.minimum,
    );
    let remaining = ask.minimum.saturating_sub(ask.rounds).max(0);
    let unrevealed = !ask.revealed;
    let missing = ledger_missing(Ledger {
        committed: ask.committed,
        revealed: ask.revealed,
        party: String::new(),
        expected: ask.expected,
    });
    Pacing {
        may_close,
        missing,
        remaining,
        unrevealed,
    }
}

/// What the ruling made on findings says about the option a party named before them. A comparison of outcomes, not a
/// judgement of truth: anything that is not an agreed ruling is inconclusive.
pub(super) fn replication_of(before: &str, after: &Resolution) -> Replicated {
    match after {
        Resolution::Agreed {
            outcome: Outcome::Ruled(ruled),
            ..
        } => {
            if ruled.option_id == before {
                Replicated::Confirmed
            } else {
                Replicated::Failed
            }
        }
        _ => Replicated::Inconclusive,
    }
}

#[derive(Deserialize)]
pub(super) struct Compared {
    before: String,
    after: Resolution,
}

pub(super) fn replication_call(ask: &Compared) -> Replicated {
    replication_of(&ask.before, &ask.after)
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Receipt {
    exit_code: i64,
    timed_out: bool,
    started: bool,
    checkout_commit: Option<String>,
}

/// An entry of the evidence book, as much of it as a test claim is read from.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Entry {
    id: String,
    kind: String,
    recorded_by_keeper: bool,
    source: String,
    local_test: Option<Receipt>,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Review {
    target_id: String,
    relation: String,
}

#[derive(Deserialize)]
pub(super) struct Book {
    entries: Vec<Entry>,
    reviews: Vec<Review>,
}

/// The claim a local test receipt makes: how this step's tests end on this commit. None for a receipt without a
/// checked-out commit.
fn claim(entry: &Entry) -> Option<String> {
    let commit = entry.local_test.as_ref()?.checkout_commit.as_deref()?;
    if entry.kind != "Observation" || entry.recorded_by_keeper {
        return None;
    }
    let after = entry
        .source
        .split_once("| task run ")
        .map_or("", |(_, rest)| rest);
    let step = trim(after.split(" | ").next().unwrap_or_default());
    (!step.is_empty()).then(|| format!("test:{step}@{}", cut(commit, 12)))
}

/// One test run again.
#[derive(Debug, Serialize)]
pub(super) struct Rerun {
    /// The position of the later receipt.
    entry: usize,
    claim: String,
    result: Replicated,
}

#[derive(Serialize)]
pub(super) struct Reruns {
    /// Each entry's claim.
    claims: Vec<Option<String>>,
    replications: Vec<Rerun>,
    /// For each entry, whether a later run of its claim ended otherwise.
    changed: Vec<bool>,
}

/// For each step and commit, the first receipt that finished is the claim and every later one confirms it (the same
/// pass or fail), fails it (the other one) or is inconclusive (it did not start, or ran out of time). A retracted
/// receipt counts for nothing.
pub(super) fn reruns(book: &Book) -> Reruns {
    let retracted: HashSet<&str> = book
        .reviews
        .iter()
        .filter(|r| r.relation == "RetractedByKeeper")
        .map(|r| r.target_id.as_str())
        .collect();
    let claims: Vec<Option<String>> = book.entries.iter().map(claim).collect();
    let mut first: HashMap<&str, bool> = HashMap::new();
    let mut replications = Vec::new();
    for (at, (entry, claim)) in book.entries.iter().zip(&claims).enumerate() {
        if retracted.contains(entry.id.as_str()) {
            continue;
        }
        let (Some(claim), Some(receipt)) = (claim, &entry.local_test) else {
            continue;
        };
        let passed = (receipt.started && !receipt.timed_out).then_some(receipt.exit_code == 0);
        let Some(&before) = first.get(claim.as_str()) else {
            if let Some(passed) = passed {
                first.insert(claim, passed);
            }
            continue;
        };
        let result = match passed {
            None => Replicated::Inconclusive,
            Some(p) if p == before => Replicated::Confirmed,
            Some(_) => Replicated::Failed,
        };
        replications.push(Rerun {
            entry: at,
            claim: claim.clone(),
            result,
        });
    }
    let failed: HashSet<&str> = replications
        .iter()
        .filter(|r| r.result == Replicated::Failed)
        .map(|r| r.claim.as_str())
        .collect();
    let changed = claims
        .iter()
        .map(|c| c.as_deref().is_some_and(|c| failed.contains(c)))
        .collect();
    Reruns {
        claims,
        replications,
        changed,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn ids(list: &[&str]) -> Vec<String> {
        list.iter().map(|s| (*s).to_owned()).collect()
    }

    #[test]
    fn a_ledger_refuses_a_rewrite_and_an_early_reveal() {
        let mut ask = Ledger {
            committed: ids(&["a"]),
            revealed: false,
            party: "a".to_owned(),
            expected: ids(&["a", "b"]),
        };
        assert!(!ledger_record(&ask));
        assert!(!ledger_reveal(&ask));
        ask.party = "b".to_owned();
        assert!(ledger_record(&ask));
        ask.committed.push("b".to_owned());
        assert!(ledger_reveal(&ask));
        ask.revealed = true;
        ask.party = "c".to_owned();
        assert!(!ledger_record(&ask));
        assert!(!ledger_reveal(&ask));
    }

    #[test]
    fn dissent_is_closed_only_by_its_party_or_the_keeper() {
        let change = |status, action| {
            dissent_change(&Change {
                party_id: "a".to_owned(),
                status,
                action,
            })
        };
        let open = DissentStatus::Open;
        let withdraw = |by: &str| Action::Withdraw {
            by_party_id: by.to_owned(),
        };
        let resolve = |by_keeper| Action::Resolve {
            by_keeper,
            accepted: false,
        };
        assert_eq!(change(open, withdraw("b")), None);
        assert_eq!(change(open, resolve(false)), None);
        assert_eq!(change(open, resolve(true)), Some(DissentStatus::Resolved));
        assert_eq!(change(open, withdraw("a")), Some(DissentStatus::Withdrawn));
        assert_eq!(change(DissentStatus::Resolved, withdraw("a")), None);
    }

    #[test]
    fn rotation_is_deterministic_and_accountable() {
        let prior = HashMap::from([
            ("a".to_owned(), 2),
            ("b".to_owned(), 1),
            ("c".to_owned(), 1),
        ]);
        let pick = chosen(&["a", "b", "c"], &prior, &ids(&["a"])).expect("one");
        assert_eq!(pick.facilitator, "b");
        assert!(pick.reason.contains("1 prior"));
        assert!(pick.reason.ends_with("excluded=[a]"));
        assert_eq!(chosen(&["a"], &HashMap::new(), &ids(&["a"])), None);
    }

    #[test]
    fn a_settlement_waits_for_every_assessment_and_the_minimum_rounds() {
        let early = pacing(Pace {
            committed: ids(&["a"]),
            revealed: false,
            expected: ids(&["a", "b"]),
            rounds: 5,
            minimum: 2,
        });
        assert!(!early.may_close && early.unrevealed);
        assert_eq!(early.missing, ["b"]);
        assert!(!may_close(&["a", "b"], true, &["a", "b"], 1, 2));
        assert!(may_close(&["a", "b"], true, &["a", "b"], 2, 2));
    }

    fn receipt(id: &str, step: &str, exit: i64, commit: Option<String>, timed_out: bool) -> Entry {
        Entry {
            id: id.to_owned(),
            kind: "Observation".to_owned(),
            recorded_by_keeper: false,
            source: format!("Run r | task run {step} | artifact {id}"),
            local_test: Some(Receipt {
                exit_code: exit,
                timed_out,
                started: true,
                checkout_commit: commit,
            }),
        }
    }

    #[test]
    fn tests_run_again_on_the_same_commit_confirm_or_fail_the_first_result() {
        let c = || Some("c".repeat(40));
        let mut book = Book {
            entries: vec![
                receipt("1", "t", 0, c(), false),
                receipt("2", "t", 0, c(), false),
                receipt("3", "t", 1, c(), false),
                receipt("4", "t", 0, c(), true),
                receipt("5", "u", 1, c(), false),
                receipt("6", "t", 1, Some("d".repeat(40)), false),
                receipt("7", "t", 1, None, false),
            ],
            reviews: Vec::new(),
        };
        let found = reruns(&book);
        let results: Vec<_> = found.replications.iter().map(|r| r.result).collect();
        assert_eq!(
            results,
            [
                Replicated::Confirmed,
                Replicated::Failed,
                Replicated::Inconclusive
            ]
        );
        let claim = format!("test:t@{}", "c".repeat(12));
        assert!(found.replications.iter().all(|r| r.claim == claim));
        assert_eq!(found.changed, [true, true, true, true, false, false, false]);
        book.reviews.push(Review {
            target_id: "3".to_owned(),
            relation: "RetractedByKeeper".to_owned(),
        });
        assert_eq!(reruns(&book).replications.len(), 2);
    }
}
