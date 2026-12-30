//! The signs that a hive is reached: closed, typed and observable in the run, never a model's opinion. The planner names
//! the ones it expects (as `done:step`, `artifact:step` or `nothing-failed`); she checks them against what the run holds.

use std::collections::HashSet;

use serde::{Deserialize, Serialize};

use super::blockers::{all_met, Blocker};
use super::{after_prefix, same_ignoring_case, trim, RunStatus, Swarm, Task, TaskStatus};

/// The most signs one hive is checked for.
const MAX: usize = 6;
const STEP_DONE: &str = "done:";
const STEP_ARTIFACT: &str = "artifact:";
const NOTHING_FAILED: &str = "nothing-failed";

/// One thing a run can show.
#[derive(Clone, Debug, PartialEq, Eq, Hash, Deserialize, Serialize)]
#[serde(tag = "type")]
pub(super) enum Sign {
    /// The step finished.
    StepDone {
        #[serde(rename = "taskId")]
        task_id: String,
    },
    /// The step finished and left at least one artifact.
    StepLeftArtifact {
        #[serde(rename = "taskId")]
        task_id: String,
    },
    /// No step failed, was escalated or was cancelled.
    NothingFailed,
}

impl Sign {
    fn task_id(&self) -> Option<&str> {
        match self {
            Self::StepDone { task_id } | Self::StepLeftArtifact { task_id } => Some(task_id),
            Self::NothingFailed => None,
        }
    }
}

/// One sign and whether the run shows it.
#[derive(Deserialize, Serialize)]
pub(super) struct Check {
    sign: Sign,
    met: bool,
}

/// The planner's words and the steps of its plan.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Words {
    raw: Vec<String>,
    step_ids: Vec<String>,
}

/// The planner's signs: unknown words and steps that are not in the plan are dropped, none repeated, at most [`MAX`].
pub(super) fn parse(ask: Words) -> Vec<Sign> {
    let steps: HashSet<&str> = ask.step_ids.iter().map(String::as_str).collect();
    let named = |rest: &str| {
        Some(trim(rest))
            .filter(|id| steps.contains(id))
            .map(str::to_owned)
    };
    let mut seen = HashSet::new();
    ask.raw
        .iter()
        .filter_map(|text| {
            let word = trim(text);
            if same_ignoring_case(word, NOTHING_FAILED) {
                Some(Sign::NothingFailed)
            } else if let Some(rest) = after_prefix(word, STEP_DONE) {
                named(rest).map(|task_id| Sign::StepDone { task_id })
            } else if let Some(rest) = after_prefix(word, STEP_ARTIFACT) {
                named(rest).map(|task_id| Sign::StepLeftArtifact { task_id })
            } else {
                None
            }
        })
        .filter(|sign| seen.insert(sign.clone()))
        .take(MAX)
        .collect()
}

/// What counts when the planner named nothing: every step nothing depends on is done, and nothing failed.
pub(super) fn default_for(tasks: &[Task]) -> Vec<Sign> {
    let needed: HashSet<&str> = tasks
        .iter()
        .flat_map(|t| t.depends_on.iter().map(String::as_str))
        .collect();
    tasks
        .iter()
        .filter(|t| !needed.contains(t.id.as_str()))
        .map(|t| Sign::StepDone {
            task_id: t.id.clone(),
        })
        // A plan with many last steps never crowds out the check that nothing failed.
        .take(MAX - 1)
        .chain([Sign::NothingFailed])
        .collect()
}

/// Whether the run shows each sign. A sign naming a step the swarm no longer has, or one the run holds no state for, is
/// left out; with none left, the default signs are checked the same way.
fn checks(swarm: &Swarm, signs: Vec<Sign>) -> Vec<Check> {
    let seen = |sign: &Sign| {
        sign.task_id()
            .is_none_or(|id| swarm.has_step(id) && swarm.filed(id).is_some())
    };
    let mut chosen: Vec<Sign> = signs.into_iter().filter(seen).collect();
    if chosen.is_empty() {
        chosen = default_for(&swarm.tasks).into_iter().filter(seen).collect();
    }
    chosen
        .into_iter()
        .map(|sign| {
            let done = |id: &str, artifact: bool| {
                swarm.task_runs.iter().any(|r| {
                    r.task_definition_id == id
                        && r.status == TaskStatus::Completed
                        && (!artifact || r.has_artifacts)
                })
            };
            let met = match &sign {
                Sign::StepDone { task_id } => done(task_id, false),
                Sign::StepLeftArtifact { task_id } => done(task_id, true),
                Sign::NothingFailed => !swarm.task_runs.iter().any(|r| {
                    matches!(
                        r.status,
                        TaskStatus::Failed | TaskStatus::Escalated | TaskStatus::Cancelled
                    )
                }),
            };
            Check { sign, met }
        })
        .collect()
}

/// A run and the signs to check it for.
#[derive(Deserialize)]
pub(super) struct Look {
    swarm: Swarm,
    signs: Vec<Sign>,
}

pub(super) fn check(ask: Look) -> Vec<Check> {
    checks(&ask.swarm, ask.signs)
}

/// A run, its signs and what the hive still needs.
#[derive(Deserialize)]
pub(super) struct Reach {
    swarm: Swarm,
    signs: Vec<Sign>,
    blockers: Vec<Blocker>,
}

/// The hive is reached: the run completed, every sign shows and no blocker is open.
pub(super) fn reached(ask: Reach) -> bool {
    ask.swarm.status == RunStatus::Completed
        && checks(&ask.swarm, ask.signs).iter().all(|c| c.met)
        && all_met(ask.blockers, &ask.swarm)
}

/// A run and what its checks said.
#[derive(Deserialize)]
pub(super) struct Unmet {
    swarm: Swarm,
    checks: Vec<Check>,
}

/// The place of the step to look at first when a sign is unmet: the sign's own step, or for nothing-failed the first
/// step that failed.
pub(super) fn first_unmet_step(ask: Unmet) -> Option<usize> {
    let unmet = ask.checks.iter().find(|c| !c.met)?;
    if let Some(named) = unmet.sign.task_id() {
        return ask.swarm.tasks.iter().position(|t| t.id == named);
    }
    ask.swarm.tasks.iter().position(|t| {
        ask.swarm.filed(&t.id).is_some_and(|r| {
            matches!(
                r.status,
                TaskStatus::Failed | TaskStatus::Escalated | TaskStatus::Cancelled
            )
        })
    })
}

#[cfg(test)]
mod tests {
    use super::super::fixtures::*;
    use super::*;

    fn done(id: &str) -> Sign {
        Sign::StepDone {
            task_id: id.to_owned(),
        }
    }

    fn left(id: &str) -> Sign {
        Sign::StepLeftArtifact {
            task_id: id.to_owned(),
        }
    }

    fn words(raw: &[&str], steps: &[&str]) -> Words {
        Words {
            raw: raw.iter().map(|s| (*s).to_owned()).collect(),
            step_ids: steps.iter().map(|s| (*s).to_owned()).collect(),
        }
    }

    fn two_steps() -> Vec<Task> {
        let b = Task {
            depends_on: vec!["a".to_owned()],
            ..task("b")
        };
        vec![task("a"), b]
    }

    fn run(artifact: bool, b: TaskStatus, status: RunStatus) -> Swarm {
        let mut second = state("b", b);
        if artifact {
            second = left_artifact(second);
        }
        swarm(
            two_steps(),
            status,
            vec![state("a", TaskStatus::Completed), second],
        )
    }

    fn finished() -> Swarm {
        run(true, TaskStatus::Completed, RunStatus::Completed)
    }

    fn is_reached(swarm: Swarm, signs: Vec<Sign>) -> bool {
        reached(Reach {
            swarm,
            signs,
            blockers: Vec::new(),
        })
    }

    #[test]
    fn the_signs_are_read_from_the_words_she_knows_and_nothing_else() {
        let signs = parse(words(
            &[
                "done:a",
                "artifact:b",
                "nothing-failed",
                "DONE:a",
                "done:zzz",
                "bogus",
                "artifact:",
            ],
            &["a", "b"],
        ));
        assert_eq!(signs, [done("a"), left("b"), Sign::NothingFailed]);
        let many: Vec<String> = (1..=20).map(|i| format!("done:s{i}")).collect();
        let steps: Vec<String> = (1..=20).map(|i| format!("s{i}")).collect();
        assert_eq!(
            parse(Words {
                raw: many,
                step_ids: steps
            })
            .len(),
            MAX
        );
    }

    #[test]
    fn with_no_nomination_the_last_steps_are_done_and_nothing_failed() {
        assert_eq!(default_for(&two_steps()), [done("b"), Sign::NothingFailed]);
        assert_eq!(
            default_for(&[task("a"), task("c")]),
            [done("a"), done("c"), Sign::NothingFailed]
        );
    }

    #[test]
    fn the_hive_is_reached_only_when_the_run_is_complete_and_every_sign_shows() {
        assert!(is_reached(finished(), Vec::new()));
        assert!(is_reached(finished(), vec![left("b")]));
        assert!(!is_reached(
            run(true, TaskStatus::Completed, RunStatus::Running),
            Vec::new()
        ));
        assert!(!is_reached(
            run(false, TaskStatus::Completed, RunStatus::Completed),
            vec![left("b")]
        ));
        assert!(!is_reached(
            run(true, TaskStatus::Failed, RunStatus::Completed),
            Vec::new()
        ));
    }

    #[test]
    fn a_failed_step_breaks_nothing_failed_even_when_the_named_step_is_done() {
        let run = || {
            swarm(
                two_steps(),
                RunStatus::Completed,
                vec![
                    state("a", TaskStatus::Failed),
                    state("b", TaskStatus::Completed),
                ],
            )
        };
        let found = checks(&run(), vec![done("b"), Sign::NothingFailed]);
        assert_eq!(
            found.iter().map(|c| c.met).collect::<Vec<_>>(),
            [true, false]
        );
        let first = first_unmet_step(Unmet {
            swarm: run(),
            checks: found,
        });
        assert_eq!(first, Some(0));
    }

    #[test]
    fn a_sign_for_a_step_with_no_state_is_left_out() {
        let run = || {
            swarm(
                two_steps(),
                RunStatus::Completed,
                vec![state("a", TaskStatus::Completed)],
            )
        };
        let found = checks(&run(), vec![done("a"), done("gone"), done("b")]);
        assert_eq!(
            found.into_iter().map(|c| c.sign).collect::<Vec<_>>(),
            [done("a")]
        );
        assert!(is_reached(run(), vec![done("gone")]));
    }
}
