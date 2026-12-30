//! The one ledger kept in step with the other two mechanisms that propose (docs/architecture/SELF_IMPROVEMENT.md §3):
//! the role-instruction proposals made from run history, and the habits the swarm formed. A mirror only copies what
//! the mechanism already decided or proposed: it never decides anything.

use std::collections::{HashMap, HashSet};

use serde::{Deserialize, Serialize};

use super::{ledger, Id, NewProposal};
use crate::nanny::{blank, take};

const EVIDENCE_CHARS: usize = 600;

/// A habit offered while this share of its uses failed is mostly a habit of failing, and is not offered as a step.
const MAX_HABIT_FAILURE_SHARE: f64 = 1.0 / 3.0;

/// A proposal already in the ledger.
#[derive(Deserialize)]
struct Existing {
    id: String,
    status: String,
}

/// One observation behind a change.
#[derive(Deserialize)]
struct Observation {
    kind: String,
    detail: String,
}

/// One line a role-instruction proposal adds.
#[derive(Deserialize)]
struct Change {
    line: String,
    kind: String,
    evidence: Vec<Observation>,
}

/// A role-instruction proposal made from run history.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct RoleProposal {
    id: String,
    role_id: Id,
    status: String,
    changes: Vec<Change>,
    created_at_epoch_millis: i64,
    decided_at_epoch_millis: Option<i64>,
}

/// The ledger and the role-instruction proposals.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Roles {
    existing: Vec<Existing>,
    proposals: Vec<RoleProposal>,
    now_epoch_millis: i64,
}

/// What one role-instruction proposal does to the ledger.
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct RoleRow {
    /// The place of the role-instruction proposal it comes from.
    index: usize,
    /// The ledger id it is about.
    id: String,
    /// The record as drafted now, when it is new or was drafted again.
    drafted: Option<NewProposal>,
    /// The status it was decided to on the mechanism's own side.
    status: Option<&'static str>,
    decided_at_epoch_millis: Option<i64>,
    note: Option<&'static str>,
}

fn drafted(id: &str, p: &RoleProposal) -> NewProposal {
    let role = &p.role_id.value;
    let evidence: Vec<String> = p
        .changes
        .iter()
        .map(|change| {
            let seen: Vec<&str> = change
                .evidence
                .iter()
                .take(3)
                .map(|o| {
                    if blank(&o.detail) {
                        o.kind.as_str()
                    } else {
                        o.detail.as_str()
                    }
                })
                .collect();
            format!("{}: {}", change.kind, seen.join(" / "))
        })
        .collect();
    let count = p.changes.len();
    let lines: Vec<&str> = p
        .changes
        .iter()
        .map(|change| change.line.as_str())
        .collect();
    NewProposal {
        id: id.to_owned(),
        cycle_run_id: "role-history".to_owned(),
        kind: "RoleInstruction",
        target: role.clone(),
        summary: format!(
            "Add {count} lesson{} to {role}'s instructions",
            if count == 1 { "" } else { "s" }
        ),
        new_text: lines.join("\n"),
        expected_effect: "Fewer repeats of the same failures; measure the role's failed and retried steps over the next seven days".to_owned(),
        undo: "Revert restores the instructions as they were".to_owned(),
        meta: ledger::is_meta("RoleInstruction", role),
        created_at_epoch_millis: p.created_at_epoch_millis,
        source: "RoleHistory",
        source_ref: Some(p.id.clone()),
        evidence: take(&evidence.join("; "), EVIDENCE_CHARS),
    }
}

/// What the role-instruction proposals change in the ledger, in their order: a new pending one is added, one still
/// waiting follows what the mechanism did with it, and one already decided here is left alone.
pub(super) fn role_history(ask: &Roles) -> Vec<RoleRow> {
    let mut status: HashMap<String, String> = ask
        .existing
        .iter()
        .map(|p| (p.id.clone(), p.status.clone()))
        .collect();
    let mut rows = Vec::new();
    for (index, p) in ask.proposals.iter().enumerate() {
        let id = format!("role-history:{}", p.id);
        let decided = |to: &'static str, note: &'static str| RoleRow {
            index,
            id: id.clone(),
            drafted: None,
            status: Some(to),
            decided_at_epoch_millis: Some(
                p.decided_at_epoch_millis.unwrap_or(ask.now_epoch_millis),
            ),
            note: Some(note),
        };
        let draft = || RoleRow {
            index,
            id: id.clone(),
            drafted: Some(drafted(&id, p)),
            status: None,
            decided_at_epoch_millis: None,
            note: None,
        };
        let row = match status.get(&id).map(String::as_str) {
            None if p.status == "Pending" => draft(),
            // Decided, or drafted again, in the mechanism itself: follow it.
            Some("Proposed") => match p.status.as_str() {
                "Approved" => decided("Adopted", "Approved on the creature's own panel."),
                "Dismissed" => decided("Dismissed", "Dismissed on the creature's own panel."),
                _ => draft(),
            },
            _ => continue,
        };
        status.insert(id, row.status.unwrap_or("Proposed").to_owned());
        rows.push(row);
    }
    rows
}

/// A habit a bank has formed.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Habit {
    bank: String,
    operation: String,
    strength: String,
    uses: i32,
    completed_uses: i32,
    failed_uses: i32,
    last_used_at_epoch_millis: i64,
}

/// The habits already offered and the habits formed.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Habits {
    /// The targets of the ledger's habit proposals.
    offered: Vec<String>,
    habits: Vec<Habit>,
    now_epoch_millis: i64,
}

/// The formed habits to offer, each once, as a step to add to a hive. One already offered (by any bank, under any id
/// the ledger has used) is never offered again, and one that mostly failed is not offered at all. One habit is one
/// proposal, however many banks can see it.
pub(super) fn habits(ask: &Habits) -> Vec<NewProposal> {
    let mut have: HashSet<&str> = ask.offered.iter().map(String::as_str).collect();
    ask.habits
        .iter()
        .filter_map(|habit| {
            // Only a habit used often enough to be offered; one still forming is not a proposal.
            if habit.strength == "Forming" {
                return None;
            }
            // "Done N times" must not describe an operation that mostly failed.
            if f64::from(habit.failed_uses) > f64::from(habit.uses) * MAX_HABIT_FAILURE_SHARE {
                return None;
            }
            if !have.insert(&habit.operation) {
                return None;
            }
            let operation = &habit.operation;
            Some(NewProposal {
                id: format!("habit:{operation}"),
                cycle_run_id: "habits".to_owned(),
                kind: "HabitTask",
                target: operation.clone(),
                summary: format!("Make {operation} a step in a hive: done {} times", habit.uses),
                new_text: String::new(),
                expected_effect: "The operation becomes a step of a hive instead of being done by hand; measure its uses outside a hive".to_owned(),
                undo: "Revert takes the added step out of the hive, with the approval in front of it when it has one".to_owned(),
                meta: false,
                created_at_epoch_millis: ask.now_epoch_millis,
                source: "Habit",
                source_ref: Some(habit.bank.clone()),
                evidence: take(
                    &format!(
                        "{} uses ({} completed, {} failed), last used {}.",
                        habit.uses,
                        habit.completed_uses,
                        habit.failed_uses,
                        habit.last_used_at_epoch_millis
                    ),
                    EVIDENCE_CHARS,
                ),
            })
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn role(id: &str, role: &str, status: &str, decided: Option<i64>) -> RoleProposal {
        RoleProposal {
            id: id.to_owned(),
            role_id: Id {
                value: role.to_owned(),
            },
            status: status.to_owned(),
            changes: vec![Change {
                line: "- Quote the failing command.".to_owned(),
                kind: "RepeatedFailure".to_owned(),
                evidence: vec![],
            }],
            created_at_epoch_millis: 10,
            decided_at_epoch_millis: decided,
        }
    }

    fn mirrored(existing: Option<&str>, proposal: RoleProposal) -> Vec<RoleRow> {
        role_history(&Roles {
            existing: existing
                .map(|status| Existing {
                    id: format!("role-history:{}", proposal.id),
                    status: status.to_owned(),
                })
                .into_iter()
                .collect(),
            proposals: vec![proposal],
            now_epoch_millis: 9_000,
        })
    }

    #[test]
    fn a_pending_proposal_is_drafted_and_the_nannys_is_about_the_loop() {
        let rows = mirrored(None, role("rip-1", "qa-engineer", "Pending", None));
        let made = rows[0].drafted.as_ref().expect("drafted");
        assert_eq!(made.source_ref.as_deref(), Some("rip-1"));
        assert_eq!(made.new_text, "- Quote the failing command.");
        assert!(!made.meta);
        let rows = mirrored(None, role("rip-2", "hall-monitor", "Pending", None));
        assert!(rows[0].drafted.as_ref().expect("drafted").meta);
    }

    #[test]
    fn a_decision_is_followed_and_old_history_is_not_resurrected() {
        let rows = mirrored(
            Some("Proposed"),
            role("rip-1", "qa-engineer", "Approved", Some(250)),
        );
        assert_eq!(rows[0].status, Some("Adopted"));
        assert_eq!(rows[0].decided_at_epoch_millis, Some(250));
        let rows = mirrored(
            Some("Proposed"),
            role("rip-1", "qa-engineer", "Dismissed", None),
        );
        assert_eq!(rows[0].status, Some("Dismissed"));
        assert_eq!(rows[0].decided_at_epoch_millis, Some(9_000));
        assert!(mirrored(None, role("rip-9", "qa-engineer", "Dismissed", None)).is_empty());
        assert!(mirrored(
            Some("Adopted"),
            role("rip-1", "qa-engineer", "Dismissed", None)
        )
        .is_empty());
    }

    fn habit(operation: &str, strength: &str, uses: i32, failed: i32) -> Habit {
        Habit {
            bank: "bank".to_owned(),
            operation: operation.to_owned(),
            strength: strength.to_owned(),
            uses,
            completed_uses: uses - failed,
            failed_uses: failed,
            last_used_at_epoch_millis: 2,
        }
    }

    #[test]
    fn a_formed_habit_is_offered_once_and_a_failing_or_forming_one_never() {
        let offered = habits(&Habits {
            offered: vec!["old.yml".to_owned()],
            habits: vec![
                habit("flaky.yml", "Low", 9, 8),
                habit("ci.yml", "Low", 9, 1),
                habit("ci.yml", "Low", 9, 1),
                habit("edge.yml", "Low", 9, 3),
                habit("new.yml", "Forming", 1, 0),
                habit("old.yml", "Low", 4, 0),
            ],
            now_epoch_millis: 100,
        });
        let targets: Vec<&str> = offered.iter().map(|p| p.target.as_str()).collect();
        assert_eq!(targets, ["ci.yml", "edge.yml"]);
        assert_eq!(
            offered[0].evidence,
            "9 uses (8 completed, 1 failed), last used 2."
        );
    }
}
