//! The mending of a swarm: which failed steps she repairs unasked, what the planner is told, what a repair may not do,
//! and what each step keeps when the repaired plan takes over.

use serde::{Deserialize, Serialize};
use serde_json::Value;

use crate::{read, write};

/// The most attempts a lesson gets before she stops mending it and leaves the decision to the keeper.
const MAX_MENDED_ATTEMPT: i64 = 6;

/// Why a step failed, as far as the app recorded it.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Failed {
    progress: Option<String>,
    blocking: Option<String>,
}

/// What the planner is told when it repairs a plan.
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct Brief {
    current_state: &'static str,
    instruction: &'static str,
    failure_summary: String,
}

fn brief(failed: Failed) -> Brief {
    Brief {
        current_state: "failure-escalation",
        instruction: "Repair the failed remainder of the plan. Every completed step must remain in the plan unchanged by id so its existing artifacts remain valid. Revise only work that has not completed.",
        failure_summary: failed
            .progress
            .or(failed.blocking)
            .unwrap_or_else(|| "Executor failed after retries".to_owned()),
    }
}

/// A repaired plan beside the one it replaces, each step whole as the app writes it.
#[derive(Deserialize)]
struct Repair {
    completed: Vec<String>,
    current: Vec<Value>,
    repaired: Vec<Value>,
}

fn id_of(step: &Value) -> &str {
    step.get("id").and_then(Value::as_str).unwrap_or_default()
}

/// Why a repaired plan is refused, or `None`: completed work is neither discarded nor rewritten.
fn problem(repair: &Repair) -> Option<String> {
    // Of two steps with one id, the later one counts.
    let repaired = |id: &str| repair.repaired.iter().rev().find(|step| id_of(step) == id);
    if repair.completed.iter().any(|id| repaired(id).is_none()) {
        return Some("Plan repair attempted to discard completed work".to_owned());
    }
    repair
        .current
        .iter()
        .filter(|step| repair.completed.iter().any(|id| id == id_of(step)))
        .find(|step| repaired(id_of(step)) != Some(*step))
        .map(|step| {
            format!(
                "Plan repair attempted to rewrite completed step {}",
                id_of(step)
            )
        })
}

/// A step of the repaired run, with what the run before it recorded of it.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Carried {
    id: String,
    prior_status: Option<String>,
    prior_attempt: Option<i64>,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Merge {
    failed_id: String,
    failed_attempt: i64,
    steps: Vec<Carried>,
}

/// What a step of the repaired run starts as: what it was, or new with this attempt (`None` for a new step's own).
#[derive(Debug, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
struct Start {
    keep_prior: bool,
    attempt: Option<i64>,
}

/// Completed steps stay as they are; the failed one counts a further attempt; every other keeps its count.
fn merge(merge: &Merge) -> Vec<Start> {
    merge
        .steps
        .iter()
        .map(|step| {
            if step.prior_status.as_deref() == Some("Completed") {
                Start {
                    keep_prior: true,
                    attempt: None,
                }
            } else {
                Start {
                    keep_prior: false,
                    attempt: if step.id == merge.failed_id {
                        Some(merge.failed_attempt + 1)
                    } else {
                        step.prior_attempt
                    },
                }
            }
        })
        .collect()
}

#[derive(Deserialize)]
struct Step {
    id: String,
    status: String,
    attempt: i64,
}

#[derive(Deserialize)]
struct Watched {
    tutorial: bool,
    untrusted: bool,
    steps: Vec<Step>,
}

/// The escalated steps she repairs herself: only in a swarm that teaches the app, asked for by the keeper's own words,
/// and only while the step has attempts left.
fn to_mend(watched: &Watched) -> Vec<&str> {
    if !watched.tutorial || watched.untrusted {
        return Vec::new();
    }
    watched
        .steps
        .iter()
        .filter(|step| step.status == "Escalated" && step.attempt < MAX_MENDED_ATTEMPT)
        .map(|step| step.id.as_str())
        .collect()
}

/// The operation, or `None` when it is not one of the mending ones.
pub(super) fn call(op: &str, json: &str) -> Option<Result<String, String>> {
    Some(match op {
        "repairBrief" => read(json).and_then(|f| write(&brief(f))),
        "repairProblem" => read(json).and_then(|r| write(&problem(&r))),
        "repairMerge" => read(json).and_then(|m| write(&merge(&m))),
        "toMend" => read::<Watched>(json).and_then(|w| write(&to_mend(&w))),
        _ => return None,
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    fn repair(completed: &[&str], repaired: Vec<Value>) -> Repair {
        Repair {
            completed: completed.iter().map(|c| (*c).to_owned()).collect(),
            current: vec![
                json!({"id": "a", "objective": "one"}),
                json!({"id": "b", "objective": "two"}),
            ],
            repaired,
        }
    }

    #[test]
    fn a_repair_neither_drops_nor_rewrites_completed_work() {
        let kept = vec![
            json!({"objective": "one", "id": "a"}),
            json!({"id": "b", "objective": "another way"}),
        ];
        assert_eq!(problem(&repair(&["a"], kept.clone())), None);
        assert_eq!(
            problem(&repair(&["b"], kept)).as_deref(),
            Some("Plan repair attempted to rewrite completed step b")
        );
        assert_eq!(
            problem(&repair(&["a"], Vec::new())).as_deref(),
            Some("Plan repair attempted to discard completed work")
        );
    }

    #[test]
    fn the_brief_names_the_failure_it_has() {
        let summary = |progress: Option<&str>, blocking: Option<&str>| {
            brief(Failed {
                progress: progress.map(str::to_owned),
                blocking: blocking.map(str::to_owned),
            })
            .failure_summary
        };
        assert_eq!(summary(Some("p"), Some("b")), "p");
        assert_eq!(summary(None, Some("b")), "b");
        assert_eq!(summary(None, None), "Executor failed after retries");
    }

    #[test]
    fn completed_steps_stay_and_the_failed_one_counts_another_attempt() {
        let carried = |id: &str, status: Option<&str>, attempt| Carried {
            id: id.to_owned(),
            prior_status: status.map(str::to_owned),
            prior_attempt: attempt,
        };
        let starts = merge(&Merge {
            failed_id: "b".to_owned(),
            failed_attempt: 2,
            steps: vec![
                carried("a", Some("Completed"), Some(1)),
                carried("b", Some("Escalated"), Some(2)),
                carried("c", Some("Blocked"), Some(1)),
                carried("d", None, None),
            ],
        });
        let new = |attempt| Start {
            keep_prior: false,
            attempt,
        };
        assert_eq!(
            starts,
            vec![
                Start {
                    keep_prior: true,
                    attempt: None
                },
                new(Some(3)),
                new(Some(1)),
                new(None),
            ]
        );
    }

    #[test]
    fn she_mends_only_a_teaching_swarm_and_only_so_often() {
        let watched = |tutorial, untrusted| Watched {
            tutorial,
            untrusted,
            steps: vec![
                Step {
                    id: "a".to_owned(),
                    status: "Escalated".to_owned(),
                    attempt: 5,
                },
                Step {
                    id: "b".to_owned(),
                    status: "Escalated".to_owned(),
                    attempt: 6,
                },
                Step {
                    id: "c".to_owned(),
                    status: "Running".to_owned(),
                    attempt: 1,
                },
            ],
        };
        assert_eq!(to_mend(&watched(true, false)), vec!["a"]);
        assert!(to_mend(&watched(false, false)).is_empty());
        assert!(to_mend(&watched(true, true)).is_empty());
    }
}
