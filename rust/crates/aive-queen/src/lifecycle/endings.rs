//! What happened to a hive that the keeper is told in words, with why, and the steps that could not do their work. The
//! spend stop, the review hold and a finished hive have their own notes.

use serde::{Deserialize, Serialize};

use super::{blank, Link, Note, RunStatus, Swarm, TaskRun, TaskStatus, OPTIONAL_STEP_SKIPPED};
use crate::text::{line, note_id};

/// The most failure lines one run shows at once.
const MAX_FAILURE_LINES: usize = 2;

/// What happened to a hive.
#[derive(Clone, Copy, Debug, PartialEq, Serialize)]
pub(super) enum Transition {
    Rested,
    Blocked,
    Stopped,
    Failed,
}

/// Which transition the run is in now, or none: the same state gives the same answer.
pub(super) fn transition(swarm: &Swarm) -> Option<Transition> {
    match swarm.status {
        RunStatus::Cancelled => Some(Transition::Stopped),
        RunStatus::Failed => failed_step(swarm)
            .filter(|r| r.blocking_code.is_some())
            .map(|_| Transition::Failed),
        RunStatus::Completed => None,
        _ if swarm.keeper_paused_at.is_some() => Some(Transition::Rested),
        _ if swarm.other_pause => None,
        _ => first_blocked_reason(swarm).map(|_| Transition::Blocked),
    }
}

/// The state of the swarm's first step that failed or was escalated.
fn failed_step(swarm: &Swarm) -> Option<&TaskRun> {
    swarm.tasks.iter().find_map(|t| {
        swarm
            .filed(&t.id)
            .filter(|r| matches!(r.status, TaskStatus::Failed | TaskStatus::Escalated))
    })
}

/// The reason of the first blocked step, when nothing else can move: every step still to do is blocked, none works, none
/// waits on the keeper.
fn first_blocked_reason(swarm: &Swarm) -> Option<&str> {
    let open: Vec<&TaskRun> = swarm
        .tasks
        .iter()
        .filter_map(|t| swarm.filed(&t.id))
        .filter(|r| !r.status.terminal())
        .collect();
    if open.is_empty()
        || open
            .iter()
            .any(|r| r.status != TaskStatus::Blocked || r.needs_keeper)
    {
        return None;
    }
    open.iter()
        .find_map(|r| r.blocking_message.as_deref().filter(|m| !blank(m)))
}

/// The one note for the hive's transition, with its reason. Its id is stable for the hive and the transition.
pub(super) fn lifecycle_note(swarm: &Swarm) -> Result<Option<Note>, String> {
    let id = swarm.run_id.as_str();
    let done = swarm
        .task_runs
        .iter()
        .filter(|r| r.status == TaskStatus::Completed)
        .count()
        .to_string();
    let total = swarm.tasks.len().to_string();
    let Some(now) = transition(swarm) else {
        return Ok(None);
    };
    let (parts, voice, args, link) = match now {
        Transition::Rested => (
            vec![
                "rested".to_owned(),
                swarm
                    .keeper_paused_at
                    .map_or_else(|| "null".to_owned(), |at| at.to_string()),
            ],
            "HiveRested",
            vec![done, total],
            Link::story(),
        ),
        Transition::Blocked => {
            let reason = first_blocked_reason(swarm).unwrap_or_default();
            let first = swarm.tasks.iter().find(|t| {
                swarm
                    .filed(&t.id)
                    .is_some_and(|r| r.status == TaskStatus::Blocked)
            });
            let code = swarm
                .task_runs
                .iter()
                .find_map(|r| r.blocking_code.clone())
                .unwrap_or_default();
            (
                vec!["blocked".to_owned(), code],
                "HiveBlocked",
                vec![line(reason, 160)],
                first.map_or_else(Link::story, |t| Link::creature(&t.id, "Needs")),
            )
        }
        Transition::Stopped => (
            vec!["stopped".to_owned()],
            "HiveStopped",
            vec![done, total],
            Link::story(),
        ),
        Transition::Failed => {
            let task_run = failed_step(swarm).ok_or("a failed hive has no failed step")?;
            let step = task_run.task_definition_id.as_str();
            let index = swarm
                .tasks
                .iter()
                .position(|t| t.id == step)
                .ok_or("the failed step is not in the swarm")?;
            (
                vec!["failed".to_owned(), step.to_owned()],
                "HiveFailedBecause",
                vec![
                    (index + 1).to_string(),
                    line(&swarm.tasks[index].name, 40),
                    line(
                        task_run.blocking_message.as_deref().unwrap_or_default(),
                        160,
                    ),
                ],
                Link::creature(step, "Needs"),
            )
        }
    };
    let mut id_parts = vec![id.to_owned(), "lifecycle".to_owned()];
    id_parts.extend(parts);
    Ok(Some(Note {
        id: note_id(&id_parts),
        voice,
        args,
        link: Some(link),
        quotes: Vec::new(),
    }))
}

/// A run that may have lines about steps that could not do their work.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Failures {
    swarm: Swarm,
    /// A workflow whose id starts with this and a hyphen is a teaching run.
    teaching_prefix: String,
}

/// What she says when a step could not do its work and nothing else says so: an optional step set aside, and in a
/// teaching run the first lesson that failed. One plain line each, leading to where it is fixed.
pub(super) fn failure_notes(ask: Failures) -> Vec<Note> {
    let swarm = &ask.swarm;
    let teaching = swarm
        .definition_id
        .starts_with(&format!("{}-", ask.teaching_prefix));
    let mut notes: Vec<Note> = Vec::new();
    for (index, task) in swarm.tasks.iter().enumerate() {
        let Some(task_run) = swarm.filed(&task.id) else {
            continue;
        };
        let number = (index + 1).to_string();
        let skipped = task_run.status == TaskStatus::Failed
            && task_run.blocking_code.as_deref() == Some(OPTIONAL_STEP_SKIPPED);
        let lesson_failed = teaching
            && !task.optional
            && matches!(task_run.status, TaskStatus::Failed | TaskStatus::Escalated);
        if skipped {
            notes.push(Note {
                id: note_id(&[&swarm.run_id, "step-skipped", &task.id]),
                voice: "StepSkipped",
                args: vec![number, line(&task.name, 40)],
                link: Some(Link::creature(&task.id, "Work")),
                quotes: Vec::new(),
            });
        } else if lesson_failed && !notes.iter().any(|n| n.voice == "TutorialLessonFailed") {
            let attempt = task_run.attempt.to_string();
            notes.push(Note {
                id: note_id(&[&swarm.run_id, "lesson-failed", &task.id, &attempt]),
                voice: "TutorialLessonFailed",
                args: vec![number, attempt],
                link: Some(Link::creature(&task.id, "Needs")),
                quotes: Vec::new(),
            });
        }
    }
    notes.truncate(MAX_FAILURE_LINES);
    notes
}

#[cfg(test)]
mod tests {
    use super::super::fixtures::*;
    use super::super::Task;
    use super::*;

    fn run(status: RunStatus, a: TaskRun, b: TaskRun) -> Swarm {
        swarm(vec![task("a"), task("b")], status, vec![a, b])
    }

    fn note(swarm: &Swarm) -> Option<Note> {
        lifecycle_note(swarm).unwrap()
    }

    #[test]
    fn a_rested_hive_says_so_with_how_far_it_got() {
        let mut rested = run(
            RunStatus::Running,
            state("a", TaskStatus::Completed),
            state("b", TaskStatus::Ready),
        );
        rested.keeper_paused_at = Some(5);
        let said = note(&rested).unwrap();
        assert_eq!(said.voice, "HiveRested");
        assert_eq!(said.args, ["1", "2"]);
        assert_eq!(note(&rested).unwrap().id, said.id);
    }

    #[test]
    fn a_hive_with_every_open_step_blocked_says_the_first_reason() {
        let blocked = |id: &str| {
            because(
                state(id, TaskStatus::Blocked),
                "no-source",
                "No Source can take this step",
            )
        };
        let said = note(&run(RunStatus::Running, blocked("a"), blocked("b"))).unwrap();
        assert_eq!(said.voice, "HiveBlocked");
        assert_eq!(said.args, ["No Source can take this step"]);
        assert_eq!(said.link, Some(Link::creature("a", "Needs")));
        let mut waiting = blocked("a");
        waiting.needs_keeper = true;
        assert_eq!(note(&run(RunStatus::Running, waiting, blocked("b"))), None);
    }

    #[test]
    fn a_working_hive_and_a_finished_one_say_nothing() {
        let working = run(
            RunStatus::Running,
            state("a", TaskStatus::Running),
            because(state("b", TaskStatus::Blocked), "x", "y"),
        );
        assert_eq!(note(&working), None);
        let finished = run(
            RunStatus::Completed,
            state("a", TaskStatus::Completed),
            state("b", TaskStatus::Completed),
        );
        assert_eq!(note(&finished), None);
    }

    #[test]
    fn a_stopped_hive_and_a_failed_one_say_which_and_why() {
        let stopped = run(
            RunStatus::Cancelled,
            state("a", TaskStatus::Completed),
            state("b", TaskStatus::Cancelled),
        );
        let said = note(&stopped).unwrap();
        assert_eq!(said.voice, "HiveStopped");
        assert_eq!(said.args, ["1", "2"]);
        let failed = run(
            RunStatus::Failed,
            state("a", TaskStatus::Completed),
            because(
                state("b", TaskStatus::Failed),
                "quota",
                "The Source ran out of allowance",
            ),
        );
        let said = note(&failed).unwrap();
        assert_eq!(said.voice, "HiveFailedBecause");
        assert_eq!(
            said.args,
            ["2", "Task b", "The Source ran out of allowance"]
        );
    }

    fn lessons(prefix: &str, optional: bool, b: TaskRun) -> Vec<Note> {
        let second = Task {
            optional,
            ..task("b")
        };
        let mut swarm = swarm(
            vec![task("a"), second],
            RunStatus::Running,
            vec![state("a", TaskStatus::Completed), b],
        );
        swarm.definition_id = format!("{prefix}-1");
        failure_notes(Failures {
            swarm,
            teaching_prefix: "tutorial".to_owned(),
        })
    }

    #[test]
    fn a_failed_lesson_is_one_line_in_a_teaching_run_only() {
        let mut escalated = state("b", TaskStatus::Escalated);
        escalated.attempt = 3;
        let said = lessons("tutorial", false, escalated);
        assert_eq!(said.len(), 1);
        assert_eq!(said[0].voice, "TutorialLessonFailed");
        assert_eq!(said[0].args, ["2", "3"]);
        assert_eq!(said[0].link, Some(Link::creature("b", "Needs")));
        assert!(lessons("workflow", false, state("b", TaskStatus::Escalated)).is_empty());
    }

    #[test]
    fn an_optional_step_set_aside_is_said_in_any_run() {
        let skipped = because(state("b", TaskStatus::Failed), OPTIONAL_STEP_SKIPPED, "no");
        let said = lessons("workflow", true, skipped);
        assert_eq!(said[0].voice, "StepSkipped");
        assert_eq!(said[0].link, Some(Link::creature("b", "Work")));
    }
}
