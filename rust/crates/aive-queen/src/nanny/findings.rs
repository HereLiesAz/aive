//! The findings of the Nanny's report as the queen receives them. The Nanny works for the next hive or swarm; when she
//! has a finding before the swarm ends she hands it over here, as an input to the queen's own judgement. It is never
//! applied: it becomes at most a candidate for the queen's closed suggestion menu (still paced, still decided by the
//! keeper's Go ahead or No thanks, still re-checked at accept time). Text from the report is bounded and never put in a
//! sentence.

use std::collections::HashMap;

use serde::{Deserialize, Serialize};

use super::{blank, same_ignoring_case, template, trim, Run, Step};
use crate::signals::suggestion_id;
use crate::text::line;

const SUMMARY_CHARS: i64 = 200;
const EVIDENCE_CHARS: i64 = 600;

/// One way of answering a finding.
#[derive(Deserialize)]
pub(crate) struct Solution {
    title: String,
    pub(super) action: String,
    pub(super) target: String,
}

/// One finding of the report.
#[derive(Deserialize)]
pub(crate) struct Finding {
    pub(super) id: String,
    subject: String,
    observation: String,
    pub(super) solutions: Vec<Solution>,
}

/// The Nanny's report, as far as these rules read it.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Report {
    report_id: String,
    pub(super) findings: Vec<Finding>,
}

/// A report read against a swarm's steps.
#[derive(Deserialize)]
pub(crate) struct Reading {
    steps: Vec<Step>,
    report: Report,
}

/// What a finding is about and what the queen could suggest from it.
#[derive(Serialize, Debug, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Placed {
    /// The step it is about, when the subject names one of the swarm's steps.
    task_id: Option<String>,
    /// The suggestion the queen could make from it, or null when it can only be carried to the next run.
    action: Option<&'static str>,
}

fn place(steps: &[Step], finding: &Finding) -> Placed {
    let task = steps.iter().find(|step| {
        step.id == finding.subject || same_ignoring_case(trim(&step.name), trim(&finding.subject))
    });
    // Only a rerouting of one named step has a place on the queen's menu (a Source change, on the creature's Mind).
    let reroute = task.is_some() && finding.solutions.iter().any(|s| s.action == "Reroute");
    Placed {
        task_id: task.map(|step| step.id.clone()),
        action: reroute.then_some("SwapSource"),
    }
}

pub(crate) fn place_all(reading: &Reading) -> Vec<Placed> {
    reading
        .report
        .findings
        .iter()
        .map(|finding| place(&reading.steps, finding))
        .collect()
}

/// A suggestion the queen could make; the app adds whether it rests on outside content.
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Candidate {
    action: &'static str,
    task_id: String,
    voice: &'static str,
    args: Vec<String>,
}

/// What the queen could suggest from the Nanny's findings: candidates only, which the pacing rules and the keeper decide.
pub(crate) fn candidates(reading: &Reading) -> Vec<Candidate> {
    place_all(reading)
        .into_iter()
        .filter_map(|placed| {
            let (task_id, action) = (placed.task_id?, placed.action?);
            let at = reading.steps.iter().position(|step| step.id == task_id);
            let name = at.map_or("", |i| reading.steps[i].name.as_str());
            Some(Candidate {
                action,
                voice: "SuggestNannyFinding",
                args: vec![at.map_or(0, |i| i + 1).to_string(), line(name, 40)],
                task_id,
            })
        })
        .collect()
}

/// A finding within its own report.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Numbered {
    report_id: String,
    id: String,
}

/// The ledger id of a carried finding: the same report and finding give the same id, so it is carried once.
pub(crate) fn carried_id(finding: &Numbered) -> String {
    format!("nanny:{}:{}", finding.report_id, finding.id)
}

/// Which finding a key names.
#[derive(Deserialize)]
pub(crate) struct Wanted {
    key: String,
    findings: Vec<Numbered>,
}

/// The finding `key` names, by its own number or by its report and number.
pub(crate) fn finding_for(wanted: &Wanted) -> Option<usize> {
    wanted
        .findings
        .iter()
        .position(|finding| finding.id == wanted.key || template::subject(finding) == wanted.key)
}

impl Numbered {
    pub(super) fn parts(&self) -> (&str, &str) {
        (&self.report_id, &self.id)
    }
}

/// A row already in the ledger.
#[derive(Deserialize)]
struct Existing {
    id: String,
    adopted: bool,
}

/// What a carry forward is asked with.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Carry {
    steps: Vec<Step>,
    run: Run,
    report: Report,
    /// The template each finding's subject names, in the findings' order.
    targets: Vec<Option<template::Target>>,
    existing: Vec<Existing>,
    aim_labels: HashMap<String, String>,
    max_tools: usize,
}

/// A new ledger row: a template revision when `draft` is set, otherwise a note.
#[derive(Serialize)]
pub(crate) struct Carried {
    id: String,
    target: String,
    summary: String,
    evidence: String,
    draft: Option<template::Draft>,
}

/// Findings the queen did not use in this run, as rows of the one improvement ledger (source Nanny), the place the next
/// hive or swarm's planning already reads (the loop's evidence lists every source). A finding is used when a queen row
/// made from it was adopted; every other one is carried, once. Meant for a run that has ended.
pub(crate) fn carry_forward(carry: &Carry) -> Vec<Carried> {
    if !carry.run.finished() {
        return Vec::new();
    }
    let held = |id: &str| carry.existing.iter().any(|row| row.id == id);
    let mut rows = Vec::new();
    for (index, finding) in carry.report.findings.iter().enumerate() {
        let id = carried_id(&Numbered {
            report_id: carry.report.report_id.clone(),
            id: finding.id.clone(),
        });
        if held(&id) {
            continue;
        }
        // A finding about a template or a role becomes a revision of its lineage, not a note.
        if let Some(target) = carry.targets.get(index).and_then(Option::as_ref) {
            let made = template::proposal(&template::Proposing {
                target,
                finding_id: &finding.id,
                observation: &finding.observation,
                report: &carry.report,
                steps: &carry.steps,
                run: &carry.run,
                aim_labels: &carry.aim_labels,
                max_tools: carry.max_tools,
            });
            if let Some(made) = made {
                rows.push(Carried {
                    id,
                    target: target.key.clone(),
                    summary: made.summary,
                    evidence: made.evidence,
                    draft: Some(made.draft),
                });
                continue;
            }
        }
        let placed = place(&carry.steps, finding);
        let used = placed
            .task_id
            .as_deref()
            .zip(placed.action)
            .map(|(task, action)| suggestion_id(&carry.run.id, action, task));
        if used.is_some_and(|used| carry.existing.iter().any(|r| r.id == used && r.adopted)) {
            continue;
        }
        let solutions: Vec<&str> = finding.solutions.iter().map(|s| s.title.as_str()).collect();
        let mut solutions = solutions.join("; ");
        if blank(&solutions) {
            solutions = "none".to_owned();
        }
        rows.push(Carried {
            id,
            target: placed.task_id.unwrap_or_else(|| line(&finding.subject, 60)),
            summary: line(&format!("Nanny: {}", finding.observation), SUMMARY_CHARS),
            evidence: line(
                &format!("Not used in the run that found it. Solutions: {solutions}"),
                EVIDENCE_CHARS,
            ),
            draft: None,
        });
    }
    rows
}

#[cfg(test)]
pub(super) mod tests {
    use super::super::fixtures::*;
    use super::*;

    pub(crate) fn finding(id: &str, subject: &str, actions: &[&str]) -> Finding {
        Finding {
            id: id.to_owned(),
            subject: subject.to_owned(),
            observation: format!("Observation {id}."),
            solutions: actions
                .iter()
                .map(|action| Solution {
                    title: format!("Solution {action}"),
                    action: (*action).to_owned(),
                    target: "t".to_owned(),
                })
                .collect(),
        }
    }

    pub(crate) fn report(findings: Vec<Finding>) -> Report {
        Report {
            report_id: "rep".to_owned(),
            findings,
        }
    }

    fn reading(findings: Vec<Finding>) -> Reading {
        Reading {
            steps: vec![step("work", "engineer"), step("nanny", "hall-monitor")],
            report: report(findings),
        }
    }

    fn carry(status: &str, existing: Vec<Existing>) -> Carry {
        let mut scene = scene(None);
        scene.run.status = status.to_owned();
        Carry {
            steps: scene.steps,
            run: scene.run,
            report: report(vec![
                finding("f1", "work", &["Reroute", "Rewrite"]),
                finding("f2", "elsewhere", &["Rewrite", "Split"]),
            ]),
            targets: vec![None, None],
            existing,
            aim_labels: HashMap::new(),
            max_tools: 50,
        }
    }

    #[test]
    fn a_reroute_of_a_named_step_is_a_candidate() {
        let asked = reading(vec![finding("f1", " task WORK ", &["Reroute", "Rewrite"])]);
        assert_eq!(
            place_all(&asked),
            [Placed {
                task_id: Some("work".to_owned()),
                action: Some("SwapSource")
            }]
        );
        let found = candidates(&asked);
        assert_eq!(found[0].voice, "SuggestNannyFinding");
        assert_eq!(found[0].args, ["1", "Task work"]);
    }

    #[test]
    fn other_findings_have_no_action_and_no_candidate() {
        let asked = reading(vec![
            finding("f1", "work", &["Rewrite", "Split"]),
            finding("f2", "elsewhere", &["Reroute", "Rewrite"]),
        ]);
        let placed = place_all(&asked);
        assert!(placed.iter().all(|p| p.action.is_none()));
        assert_eq!(placed[1].task_id, None);
        assert!(candidates(&asked).is_empty());
    }

    #[test]
    fn unused_findings_are_carried_once_after_the_run_ends() {
        let carried = carry_forward(&carry("Completed", Vec::new()));
        assert_eq!(carried.len(), 2);
        assert_eq!(carried[0].id, "nanny:rep:f1");
        assert_eq!(carried[0].target, "work");
        assert_eq!(carried[0].summary, "Nanny: Observation f1.");
        assert_eq!(
            carried[0].evidence,
            "Not used in the run that found it. Solutions: Solution Reroute; Solution Rewrite"
        );
        let held = carried
            .iter()
            .map(|row| Existing {
                id: row.id.clone(),
                adopted: false,
            })
            .collect();
        assert!(carry_forward(&carry("Completed", held)).is_empty());
        assert!(carry_forward(&carry("Running", Vec::new())).is_empty());
    }

    #[test]
    fn a_finding_the_keeper_adopted_through_the_queen_is_not_carried() {
        let adopted = vec![Existing {
            id: suggestion_id("r1", "SwapSource", "work"),
            adopted: true,
        }];
        let carried = carry_forward(&carry("Completed", adopted));
        assert_eq!(carried.len(), 1);
        assert_eq!(carried[0].id, "nanny:rep:f2");
    }

    #[test]
    fn a_key_finds_a_finding_by_number_or_by_report_and_number() {
        let wanted = |key: &str| Wanted {
            key: key.to_owned(),
            findings: vec![Numbered {
                report_id: "rep".to_owned(),
                id: "f1".to_owned(),
            }],
        };
        assert_eq!(finding_for(&wanted("f1")), Some(0));
        assert_eq!(finding_for(&wanted("rep:f1")), Some(0));
        assert_eq!(finding_for(&wanted("missing")), None);
    }
}
