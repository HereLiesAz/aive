//! The life of a hive: what it still needs ([`blockers`]), the signs that it is reached ([`guidance`]), why it rested or
//! ended ([`endings`]), the lines of hers that are kept or said once ([`notes`]) and her own place in a swarm ([`seat`]).
//!
//! A note comes back as its id, the name of its voice, its slots and where it leads; the app holds the words.

use serde::{Deserialize, Serialize};

use crate::{read, unknown, write};

mod blockers;
mod endings;
mod guidance;
mod notes;
mod seat;

pub(crate) fn call(op: &str, json: &str) -> Result<String, String> {
    match op {
        "startingTemplate" => write(&blockers::starting_template_of(read(json)?)),
        "parseBlocker" => write(&blockers::parse(&read::<String>(json)?)),
        "nominatedBlockers" => write(&blockers::nominated(read(json)?)),
        "addBlocker" => write(&blockers::add_one(read(json)?)),
        "keeperMarks" => write(&read::<blockers::BlockerState>(json)?.settles()),
        "resolveBlockers" => write(&blockers::resolve(read(json)?)),
        "heldBlockers" => write(&blockers::from_held_steps(read(json)?)),
        "nannyBlockers" => write(&blockers::from_nanny(read(json)?)),
        "liveBlockers" => write(&blockers::live(read(json)?)),
        "carryForward" => write(&blockers::carry_forward(&read::<Vec<_>>(json)?)),
        "blockerStep" => write(&blockers::step_for(read(json)?)),
        "blockerNotes" => write(&blockers::notes(read(json)?)),
        "hiveSigns" => write(&guidance::parse(read(json)?)),
        "defaultSigns" => write(&guidance::default_for(&read::<Vec<Task>>(json)?)),
        "checkHive" => write(&guidance::check(read(json)?)),
        "hiveReached" => write(&guidance::reached(read(json)?)),
        "firstUnmetStep" => write(&guidance::first_unmet_step(read(json)?)),
        "hiveTransition" => write(&endings::transition(&read(json)?)),
        "hiveLifecycleNote" => write(&endings::lifecycle_note(&read(json)?)?),
        "tutorialFailureNotes" => write(&endings::failure_notes(read(json)?)),
        "tutorialNotesAfter" => write(&notes::tutorial_after(read(json)?)),
        "tutorialNotesShown" => write(&notes::tutorial_shown(read(json)?)),
        "revisionNotes" => write(&notes::revision(read(json)?)),
        "queenSeat" => write(&seat::seat(read(json)?)),
        "queenRunsOnModel" => write(&seat::runs_on_model(read(json)?)),
        _ => Err(unknown(op)),
    }
}

/// What a step's blocking reason says when the step is held for a required input that has no value.
const CONTRACT_INPUT_MISSING: &str = "CONTRACT_INPUT_MISSING";

/// What a step's blocking reason says when an optional step failed for good and was set aside.
const OPTIONAL_STEP_SKIPPED: &str = "OPTIONAL_STEP_SKIPPED";

/// Where one step of a run stands.
#[derive(Clone, Copy, PartialEq, Eq, Deserialize)]
enum TaskStatus {
    Created,
    Blocked,
    Ready,
    Planning,
    AwaitingApproval,
    Running,
    Verifying,
    Retrying,
    Completed,
    Failed,
    Escalated,
    Cancelled,
}

impl TaskStatus {
    fn terminal(self) -> bool {
        matches!(
            self,
            Self::Completed | Self::Failed | Self::Escalated | Self::Cancelled
        )
    }
}

/// Where a run stands.
#[derive(Clone, Copy, PartialEq, Eq, Deserialize)]
enum RunStatus {
    Created,
    Running,
    AwaitingHuman,
    Completed,
    Failed,
    Cancelled,
}

/// A step of the swarm, as these rules see it.
#[derive(Default, Deserialize)]
#[serde(rename_all = "camelCase", default)]
struct Task {
    id: String,
    name: String,
    depends_on: Vec<String>,
    optional: bool,
    /// The template the step's contract names.
    template_id: Option<String>,
    /// The app's sentence for what this step is held for, when it has a required input with no value.
    held_sentence: Option<String>,
}

/// A step's state in the run.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct TaskRun {
    /// The step it is filed under.
    key: String,
    /// The step it says it is of.
    task_definition_id: String,
    status: TaskStatus,
    blocking_code: Option<String>,
    blocking_message: Option<String>,
    has_artifacts: bool,
    attempt: i64,
    /// A blocked step that is waiting on the keeper.
    needs_keeper: bool,
}

/// A swarm and one run of it: the steps in their order, and their states in the run's order.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Swarm {
    definition_id: String,
    tasks: Vec<Task>,
    run_id: String,
    status: RunStatus,
    task_runs: Vec<TaskRun>,
    keeper_paused_at: Option<i64>,
    /// Stopped by a global pause or a spend cap.
    other_pause: bool,
}

impl Swarm {
    /// The state filed under step `id`.
    fn filed(&self, id: &str) -> Option<&TaskRun> {
        self.task_runs.iter().find(|r| r.key == id)
    }

    /// The first state that says it is of step `id`.
    fn of_step(&self, id: &str) -> Option<&TaskRun> {
        self.task_runs.iter().find(|r| r.task_definition_id == id)
    }

    fn has_step(&self, id: &str) -> bool {
        self.tasks.iter().any(|t| t.id == id)
    }
}

/// Where a note leads: a creature's tab, or with no step, the Story.
#[derive(Debug, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
struct Link {
    task_id: Option<String>,
    tab: Option<&'static str>,
}

impl Link {
    fn story() -> Self {
        Self {
            task_id: None,
            tab: None,
        }
    }

    fn creature(task_id: &str, tab: &'static str) -> Self {
        Self {
            task_id: Some(task_id.to_owned()),
            tab: Some(tab),
        }
    }
}

/// A quoted line on a note.
#[derive(Debug, PartialEq, Serialize)]
struct Quote {
    label: &'static str,
    text: String,
}

/// One thing she says: the app turns the voice's name into its words.
#[derive(Debug, PartialEq, Serialize)]
struct Note {
    id: String,
    voice: &'static str,
    args: Vec<String>,
    link: Option<Link>,
    quotes: Vec<Quote>,
}

/// The app's white space: Unicode's without U+0085, and the four ASCII separators U+001C to U+001F.
fn is_space(c: char) -> bool {
    (c.is_whitespace() && c != '\u{85}') || matches!(c, '\u{1c}'..='\u{1f}')
}

fn trim(s: &str) -> &str {
    s.trim_matches(is_space)
}

fn blank(s: &str) -> bool {
    s.chars().all(is_space)
}

/// Whether two characters are the same when case is not told apart, by the one-character case mappings.
fn same_char(a: char, b: char) -> bool {
    fn upper(c: char) -> char {
        let mut mapped = c.to_uppercase();
        match (mapped.next(), mapped.next()) {
            (Some(u), None) => u,
            _ => c,
        }
    }
    fn lower(c: char) -> char {
        if c == '\u{130}' {
            return 'i';
        }
        let mut mapped = c.to_lowercase();
        match (mapped.next(), mapped.next()) {
            (Some(l), None) => l,
            _ => c,
        }
    }
    a == b || upper(a) == upper(b) || lower(upper(a)) == lower(upper(b))
}

fn same_ignoring_case(a: &str, b: &str) -> bool {
    a.chars().count() == b.chars().count() && a.chars().zip(b.chars()).all(|(a, b)| same_char(a, b))
}

/// What follows `prefix` in `s`, when `s` starts with it in any case.
pub(crate) fn after_prefix<'a>(s: &'a str, prefix: &str) -> Option<&'a str> {
    let mut rest = s.chars();
    for wanted in prefix.chars() {
        if !same_char(rest.next()?, wanted) {
            return None;
        }
    }
    Some(rest.as_str())
}

#[cfg(test)]
mod fixtures {
    use super::*;

    pub(super) fn task(id: &str) -> Task {
        Task {
            id: id.to_owned(),
            name: format!("Task {id}"),
            ..Task::default()
        }
    }

    pub(super) fn state(id: &str, status: TaskStatus) -> TaskRun {
        TaskRun {
            key: id.to_owned(),
            task_definition_id: id.to_owned(),
            status,
            blocking_code: None,
            blocking_message: None,
            has_artifacts: false,
            attempt: 1,
            needs_keeper: false,
        }
    }

    pub(super) fn because(mut run: TaskRun, code: &str, message: &str) -> TaskRun {
        run.blocking_code = Some(code.to_owned());
        run.blocking_message = Some(message.to_owned());
        run
    }

    pub(super) fn left_artifact(mut run: TaskRun) -> TaskRun {
        run.has_artifacts = true;
        run
    }

    pub(super) fn swarm(tasks: Vec<Task>, status: RunStatus, task_runs: Vec<TaskRun>) -> Swarm {
        Swarm {
            definition_id: "d".to_owned(),
            tasks,
            run_id: "r1".to_owned(),
            status,
            task_runs,
            keeper_paused_at: None,
            other_pause: false,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn words_are_compared_as_the_app_compares_them() {
        assert!(same_ignoring_case(
            "A comparison TABLE",
            "a comparison table"
        ));
        assert!(!same_ignoring_case("table", "tables"));
        assert_eq!(after_prefix("Missing: it", "missing:"), Some(" it"));
        assert_eq!(after_prefix("miss", "missing:"), None);
        assert_eq!(trim("\u{1c} a\u{85}\u{a0}"), "a\u{85}");
    }

    #[test]
    fn a_swarm_crosses_as_json() {
        let json = r#"{"definitionId":"d","tasks":[{"id":"a","name":"A"}],"runId":"r","status":"Cancelled",
            "taskRuns":[{"key":"a","taskDefinitionId":"a","status":"Cancelled","blockingCode":null,"blockingMessage":null,
            "hasArtifacts":false,"attempt":1,"needsKeeper":false}],"keeperPausedAt":null,"otherPause":false}"#;
        assert_eq!(call("hiveTransition", json), Ok("\"Stopped\"".to_owned()));
        assert!(call("nothing", "null").is_err());
    }
}
