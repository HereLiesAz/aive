//! External corrective anchors: a ruling is checked against evidence that did not come from the parties. Only two kinds
//! of entry anchor anything: a host-observed local test that started, and a research citation whose excerpt the host
//! matched to the source text. A match is by the normalized text of the listed fact: a correspondence, not a verdict.

use std::collections::{HashMap, HashSet};

use serde::{Deserialize, Serialize};

use super::ledger::{Kind, Relation};

/// A research citation, as far as anchoring reads it.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Cited {
    source_excerpt: String,
    matches_source_text: bool,
}

/// A ledger entry that could anchor a fact.
#[derive(Deserialize)]
pub(super) struct Entry {
    id: String,
    kind: Kind,
    text: String,
    /// Whether the local test behind the entry started; None when there is none.
    started: Option<bool>,
    citation: Option<Cited>,
}

/// An assessment the keeper recorded.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Review {
    target_id: String,
    relation: Relation,
}

/// The facts a ruling cited and the book to check them against.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Check {
    cited_fact_ids: Vec<String>,
    facts: HashMap<String, String>,
    entries: Vec<Entry>,
    reviews: Vec<Review>,
}

/// One cited fact and the evidence that anchors it, if any.
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Anchor {
    fact_id: String,
    evidence_id: Option<String>,
    kind: Option<Kind>,
}

/// Lower case with single spaces.
fn normal(text: &str) -> String {
    text.to_lowercase()
        .split([' ', '\t', '\n', '\u{B}', '\u{C}', '\r'])
        .filter(|w| !w.is_empty())
        .collect::<Vec<_>>()
        .join(" ")
}

/// Whether an entry is of a kind that anchors: a test that started, or a citation that matched its source.
fn anchors(entry: &Entry) -> bool {
    (entry.kind == Kind::Observation && entry.started == Some(true))
        || (entry.kind == Kind::CitedClaim
            && entry
                .citation
                .as_ref()
                .is_some_and(|c| c.matches_source_text))
}

/// For each distinct cited fact, the first entry that anchors it. A retraction by the keeper removes an entry, and an
/// unknown fact is unanchored.
pub(super) fn check(ask: Check) -> Vec<Anchor> {
    let retracted: HashSet<&str> = ask
        .reviews
        .iter()
        .filter(|r| r.relation == Relation::RetractedByKeeper)
        .map(|r| r.target_id.as_str())
        .collect();
    let usable: Vec<(&Entry, String, String)> = ask
        .entries
        .iter()
        .filter(|e| !retracted.contains(e.id.as_str()) && anchors(e))
        .map(|e| {
            let excerpt = e
                .citation
                .as_ref()
                .map_or("", |c| c.source_excerpt.as_str());
            (e, normal(&e.text), normal(excerpt))
        })
        .collect();
    let mut seen = HashSet::new();
    ask.cited_fact_ids
        .iter()
        .filter(|id| seen.insert(id.as_str()))
        .map(|id| {
            let fact = ask
                .facts
                .get(id)
                .map(|f| normal(f))
                .filter(|f| !f.is_empty());
            let hit = fact.and_then(|f| {
                usable
                    .iter()
                    .find(|(_, text, excerpt)| text.contains(&f) || excerpt.contains(&f))
            });
            Anchor {
                fact_id: id.clone(),
                evidence_id: hit.map(|h| h.0.id.clone()),
                kind: hit.map(|h| h.0.kind),
            }
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn entry(id: &str, kind: Kind, text: &str, started: Option<bool>, cite: Option<bool>) -> Entry {
        Entry {
            id: id.to_owned(),
            kind,
            text: text.to_owned(),
            started,
            citation: cite.map(|matches| Cited {
                source_excerpt: "Latency is under 50ms in the benchmark".to_owned(),
                matches_source_text: matches,
            }),
        }
    }

    fn run(cited: &[&str], entries: Vec<Entry>, reviews: Vec<Review>) -> Vec<Option<String>> {
        check(Check {
            cited_fact_ids: cited.iter().map(|s| (*s).to_owned()).collect(),
            facts: HashMap::from([
                ("f1".to_owned(), "The unit tests pass".to_owned()),
                ("f2".to_owned(), "The cache is warm".to_owned()),
                ("f3".to_owned(), "Latency is under 50ms".to_owned()),
            ]),
            entries,
            reviews,
        })
        .into_iter()
        .map(|a| a.evidence_id)
        .collect()
    }

    fn book() -> Vec<Entry> {
        vec![
            entry(
                "e1",
                Kind::Observation,
                "the unit  tests pass, exit 0",
                Some(true),
                None,
            ),
            entry("e2", Kind::Opinion, "The cache is warm", None, None),
            entry("e3", Kind::CitedClaim, "claim", None, Some(true)),
        ]
    }

    #[test]
    fn only_host_observations_and_source_checked_citations_anchor() {
        assert_eq!(
            run(&["f1", "f2", "f3", "nope"], book(), Vec::new()),
            [Some("e1".to_owned()), None, Some("e3".to_owned()), None]
        );
    }

    #[test]
    fn a_retraction_a_test_that_never_started_and_a_mismatch_do_not_anchor() {
        let retracted = Review {
            target_id: "e1".to_owned(),
            relation: Relation::RetractedByKeeper,
        };
        assert_eq!(run(&["f1"], book(), vec![retracted]), [None]);
        let weak = vec![
            entry(
                "e1",
                Kind::Observation,
                "The unit tests pass",
                Some(false),
                None,
            ),
            entry("e3", Kind::CitedClaim, "x", None, Some(false)),
        ];
        assert_eq!(run(&["f1", "f3"], weak, Vec::new()), [None, None]);
    }
}
