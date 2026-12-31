//! Fossils (docs/Procedural-Ecosystem.md, section 3): the shape of a real failure without its content: what was lost,
//! at what depth, under what condition. None is stored: they are worked out from the record each time they are asked
//! for, so a verdict taken back takes its fossil with it.
//!
//! What counts is a step of an ended swarm that failed for good (a line, where another line of its place arrived), and
//! a result your latest verdict calls poor. Not a doubt, which only marks, and not the queen's review, which is an
//! agent's. Two conditions are read from the record: a Source that stopped answering (drought), and you changing what
//! was asked and running again (season). Any other is unknown, which is not the same as calm.

use std::collections::BTreeMap;

use serde::{Deserialize, Serialize};

use super::Condition;
use crate::scoring::{verdict_on, Verdict};

/// What was lost.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub(crate) enum Lost {
    /// A step no other line stood in for.
    Step,
    /// A line, where another line of its place arrived.
    Line,
    /// The swarm's result, judged poor.
    Result,
}

/// One real failure's shape. Nothing in it says which swarm it was or what it was about.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub(crate) struct Fossil {
    pub(crate) lost: Lost,
    /// How many steps rest one on another below what was lost; 0 for a step that waited on nothing.
    pub(crate) depth: u32,
    #[serde(default)]
    pub(crate) condition: Option<Condition>,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Step {
    id: String,
    depends_on: Vec<String>,
    place: Option<String>,
    status: String,
    /// A Source of its own failed it at least once.
    source_failed: bool,
    /// You changed what was asked, and it was run again under that.
    ask_changed: bool,
}

#[derive(Deserialize)]
struct Run {
    id: String,
    status: String,
    steps: Vec<Step>,
}

/// The real swarms, and your verdicts on them, oldest first.
#[derive(Deserialize)]
pub(super) struct Record {
    runs: Vec<Run>,
    verdicts: Vec<Verdict>,
}

/// The depth of every step: the longest chain of steps below it. A loop in the record ends.
fn depths(steps: &[Step]) -> BTreeMap<&str, u32> {
    let mut depth: BTreeMap<&str, u32> = steps.iter().map(|s| (s.id.as_str(), 0)).collect();
    for _ in 1..steps.len() {
        let mut moved = false;
        for step in steps {
            let below = step
                .depends_on
                .iter()
                .filter_map(|on| depth.get(on.as_str()))
                .map(|d| d + 1)
                .max()
                .unwrap_or(0);
            if below > depth[step.id.as_str()] {
                depth.insert(step.id.as_str(), below);
                moved = true;
            }
        }
        if !moved {
            break;
        }
    }
    depth
}

/// The condition the record shows. A Source that stopped is told first: it is what was met, whatever was asked.
fn condition(dry: bool, changed: bool) -> Option<Condition> {
    if dry {
        Some(Condition::Drought)
    } else {
        changed.then_some(Condition::Season)
    }
}

pub(super) fn fossils(record: &Record) -> Vec<Fossil> {
    let mut found = Vec::new();
    for run in &record.runs {
        if !matches!(run.status.as_str(), "Completed" | "Failed" | "Cancelled") {
            continue;
        }
        let depth = depths(&run.steps);
        for step in &run.steps {
            if !matches!(step.status.as_str(), "Failed" | "Escalated") {
                continue;
            }
            let held = step.place.is_some()
                && run.steps.iter().any(|other| {
                    other.id != step.id && other.place == step.place && other.status == "Completed"
                });
            found.push(Fossil {
                lost: if held { Lost::Line } else { Lost::Step },
                depth: depth[step.id.as_str()],
                condition: condition(step.source_failed, step.ask_changed),
            });
        }
        if verdict_on(&record.verdicts, &run.id) == Some(false) {
            found.push(Fossil {
                lost: Lost::Result,
                depth: depth.values().copied().max().unwrap_or(0),
                condition: condition(
                    run.steps.iter().any(|s| s.source_failed),
                    run.steps.iter().any(|s| s.ask_changed),
                ),
            });
        }
    }
    found
}

#[cfg(test)]
mod tests {
    use serde_json::{json, Value};

    use super::*;

    fn step(id: &str, on: &[&str], place: Option<&str>, status: &str, dry: bool) -> Value {
        json!({"id": id, "dependsOn": on, "place": place, "status": status, "sourceFailed": dry, "askChanged": false})
    }

    fn of(status: &str, steps: &[Value], verdicts: &[bool]) -> Vec<Fossil> {
        let verdicts: Vec<Value> = verdicts
            .iter()
            .map(|approved| json!({"runId": "r", "approved": approved}))
            .collect();
        let record = json!({
            "runs": [{"id": "r", "status": status, "steps": steps}],
            "verdicts": verdicts,
        });
        fossils(&serde_json::from_value(record).expect("a record"))
    }

    fn fossil(lost: Lost, depth: u32, condition: Option<Condition>) -> Fossil {
        Fossil {
            lost,
            depth,
            condition,
        }
    }

    #[test]
    fn a_lost_step_and_a_lost_line_are_told_apart() {
        let steps = [
            step("plan", &[], None, "Completed", false),
            step("a", &["plan"], Some("p"), "Failed", true),
            step("b", &["plan"], Some("p"), "Completed", false),
            step("use", &["a", "b"], None, "Failed", false),
        ];
        assert_eq!(
            of("Failed", &steps, &[]),
            [
                fossil(Lost::Line, 1, Some(Condition::Drought)),
                fossil(Lost::Step, 2, None),
            ]
        );
        // A swarm that has not ended has lost nothing yet.
        assert!(of("Running", &steps, &[]).is_empty());
    }

    #[test]
    fn a_result_judged_poor_is_a_fossil_until_the_verdict_is_taken_back() {
        let steps = [
            step("a", &[], None, "Completed", false),
            step("b", &["a"], None, "Completed", false),
        ];
        assert_eq!(
            of("Completed", &steps, &[false]),
            [fossil(Lost::Result, 1, None)]
        );
        assert!(of("Completed", &steps, &[false, true]).is_empty());
        assert!(of("Completed", &steps, &[]).is_empty());
    }

    #[test]
    fn a_step_lost_under_a_changed_ask_is_a_season_unless_its_source_stopped() {
        let mut changed = step("a", &[], None, "Failed", false);
        changed["askChanged"] = json!(true);
        assert_eq!(
            of("Failed", &[changed.clone()], &[]),
            [fossil(Lost::Step, 0, Some(Condition::Season))]
        );
        changed["sourceFailed"] = json!(true);
        assert_eq!(
            of("Failed", &[changed], &[]),
            [fossil(Lost::Step, 0, Some(Condition::Drought))]
        );
    }

    #[test]
    fn a_loop_in_the_record_ends() {
        let steps = [
            step("a", &["b"], None, "Failed", false),
            step("b", &["a"], None, "Cancelled", false),
        ];
        assert_eq!(of("Failed", &steps, &[]).len(), 1);
    }
}
