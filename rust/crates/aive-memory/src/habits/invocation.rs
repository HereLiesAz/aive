//! Turns a habit into a step someone may add to a workflow (`HabitInvocation.kt`). This is invocation in its
//! governed form: it runs nothing and has no executor of its own. The result is an ordinary step, so the
//! workflow engine, its executor integrations, its approval gates and its context-taint gate decide whether
//! and how it runs; the human-approval task that holds it is added by the composition service when the
//! proposal is added to a workflow, not here.
//!
//! Only what a receipt can name is rebuilt. The workflow, environment, operation or service comes from the
//! habit's operation; the git ref and any inputs come from the caller and must be the same kind of short
//! typed value a receipt keeps. A habit's slot register is advice about what has been used; it is never
//! copied in, because a receipt cannot restore an input's exact name.

use super::formation::FormedHabit;
use super::redactor::{slots_of, TaskExecutor};
use super::sequences::FormedSequence;
use crate::text::{is_ascii_space, is_blank};
use std::collections::BTreeMap;

/// An ordinary task a proposal would add: the human-approval task in front of it is the composition
/// service's act. It carries a human-approval policy.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ProposedTask {
    pub id: String,
    pub name: String,
    pub objective: String,
    pub executor: TaskExecutor,
    pub depends_on: Vec<String>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Proposal {
    Proposed(ProposedTask),
    Refused(String),
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum SequenceProposal {
    Proposed(Vec<ProposedTask>),
    Refused(String),
}

pub fn propose(
    habit: &FormedHabit,
    task_id: &str,
    git_ref: Option<&str>,
    inputs: &BTreeMap<String, String>,
) -> Proposal {
    if habit.executor_kind == "Distributed" {
        return Proposal::Refused(
            "Its placement on another node is not recorded, so it cannot be rebuilt faithfully."
                .into(),
        );
    }
    let Some(executor) = executor_of(&habit.operation, git_ref, inputs) else {
        return Proposal::Refused(format!(
            "No executor can be rebuilt from {}.",
            habit.operation
        ));
    };
    if matches!(executor, TaskExecutor::GitHubAction { .. }) {
        let kept: Vec<String> = slots_of(&executor).into_iter().map(|s| s.name).collect();
        let mut offered: Vec<String> = Vec::new();
        if git_ref.is_some() {
            offered.push("ref".into());
        }
        offered.extend(inputs.keys().map(|k| k.to_lowercase().replace('-', "_")));
        if !offered.iter().all(|o| kept.contains(o)) {
            return Proposal::Refused(
                "Only short numbers, flags and plain words are accepted as a ref or an input."
                    .into(),
            );
        }
    } else if git_ref.is_some() || !inputs.is_empty() {
        return Proposal::Refused("A ref and inputs apply to a GitHub Action only.".into());
    }
    Proposal::Proposed(ProposedTask {
        id: task_id.into(),
        name: format!("Habit: {}", habit.operation),
        objective: objective_of(habit),
        executor,
        depends_on: Vec::new(),
    })
}

/// A sequence as ordinary tasks, each depending on the one before so they run in the order they were seen.
/// Refused if any step cannot be rebuilt or was placed on another node. No refs or inputs are carried.
pub fn propose_sequence(
    sequence: &FormedSequence,
    habits: &[FormedHabit],
    id_prefix: &str,
) -> SequenceProposal {
    if is_blank(id_prefix) {
        return SequenceProposal::Refused("Tasks need an id prefix.".into());
    }
    let mut tasks: Vec<ProposedTask> = Vec::new();
    for (index, operation) in sequence.operations.iter().enumerate() {
        let Some(habit) = habits.iter().find(|h| h.operation == *operation) else {
            return SequenceProposal::Refused(format!("No habit has formed for {operation}."));
        };
        match propose(
            habit,
            &format!("{id_prefix}-{}", index + 1),
            None,
            &BTreeMap::new(),
        ) {
            Proposal::Refused(why) => return SequenceProposal::Refused(why),
            Proposal::Proposed(mut task) => {
                task.name = format!(
                    "Habit step {} of {}: {operation}",
                    index + 1,
                    sequence.operations.len()
                );
                task.depends_on = tasks.last().map(|t| vec![t.id.clone()]).unwrap_or_default();
                tasks.push(task);
            }
        }
    }
    SequenceProposal::Proposed(tasks)
}

fn executor_of(
    operation: &str,
    git_ref: Option<&str>,
    inputs: &BTreeMap<String, String>,
) -> Option<TaskExecutor> {
    let (kind, rest) = operation.split_once(':').unwrap_or((operation, ""));
    if is_blank(rest) {
        return None;
    }
    Some(match kind {
        "github-action" => TaskExecutor::GitHubAction {
            workflow: rest.into(),
            git_ref: git_ref.map(Into::into),
            context_input: Some("aive_context".into()),
            inputs: inputs.clone(),
        },
        "deployment" => TaskExecutor::Deployment {
            environment: rest.into(),
        },
        "repository" => TaskExecutor::RepositoryOperation {
            operation: rest.into(),
        },
        "service" => {
            let (service, op) = rest.split_once(':').unwrap_or((rest, ""));
            TaskExecutor::ExternalService {
                service: service.into(),
                operation: (!is_blank(op)).then(|| op.to_string()),
            }
        }
        "nested-workflow" => TaskExecutor::NestedWorkflow {
            workflow_definition_id: rest.into(),
        },
        _ => return None,
    })
}

fn objective_of(habit: &FormedHabit) -> String {
    let mut text = format!(
        "Carry out {} as it has been done before: {} of {} earlier uses completed.",
        habit.operation, habit.completed_uses, habit.uses
    );
    if let Some(o) = &habit.habit_override {
        text.push_str(&format!(
            " An override stands ({}): {} Instead: {}",
            o.author,
            squash_spaces_keep(&o.text),
            squash_spaces_keep(&o.alternative)
        ));
    }
    text
}

/// `replace(Regex("\\s+"), " ")` with no trim: the objective keeps the text's own edges.
fn squash_spaces_keep(text: &str) -> String {
    let mut out = String::with_capacity(text.len());
    let mut in_gap = false;
    for c in text.chars() {
        if is_ascii_space(c) {
            if !in_gap {
                out.push(' ');
            }
            in_gap = true;
        } else {
            out.push(c);
            in_gap = false;
        }
    }
    out
}

#[cfg(test)]
mod tests;
