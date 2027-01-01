//! What the queen counts in a run with no model ([`counting`]), what she suggests from it ([`suggestions`]) and
//! everything she says about a run, in order ([`update`]).
//!
//! The app sends what it alone knows of the run (who waits on the keeper, costs, budgets, inbox keys, what a step may
//! change) as facts; every rule over them is here. A note comes back as its id, the name of its voice, its slots and
//! where it leads; the app holds the words.

use std::collections::HashMap;

use serde::{Deserialize, Serialize};

use crate::{read, unknown, write};

pub(crate) mod counting;
mod suggestions;
mod update;

pub(crate) use suggestions::suggestion_id;

pub(crate) fn call(op: &str, json: &str) -> Result<String, String> {
    match op {
        "fingerprint" => write(&counting::fingerprint(&read(json)?)),
        "observe" => write(&counting::observe(&read(json)?)),
        "stalled" => write(&counting::stalled_minutes(&read(json)?)),
        "failedAttempts" => write(&counting::failed_each(&read::<Vec<_>>(json)?)),
        "signals" => write(&counting::signals_of(&read(json)?)),
        "stepAllowance" => write(&counting::step_allowance_notes(&read(json)?)),
        "watch" => write(&counting::watch_of(&read(json)?)),
        "hiveEcho" => write(&counting::hive_echo(&read(json)?)),
        "candidates" => write(&suggestions::candidates(&read(json)?)),
        "shapes" => write(&suggestions::shapes_of(&read(json)?)),
        "newProposal" => write(&suggestions::new_proposal(&read(json)?)),
        "openRows" => write(&suggestions::open_rows(&read(json)?)),
        "moot" => write(&suggestions::moot(&read(json)?)),
        "settled" => write(&suggestions::settled(&read(json)?)),
        "acceptRefused" => write(&suggestions::accept_refused(&read(json)?)),
        "kept" => write(&suggestions::kept(&read(json)?)),
        "mutatesWithoutApproval" => write(&suggestions::mutates_of(&read(json)?)),
        "appliesHere" => write(&suggestions::applies_here(&read::<String>(json)?)),
        "keepsForNextTime" => write(&suggestions::keeps_for_next_time(&read::<String>(json)?)),
        "confirms" => write(&suggestions::confirms_of(&read(json)?)),
        "suggestionNotes" => write(&suggestions::notes(&read(json)?)),
        "messages" => write(&suggestions::messages(&read::<Vec<_>>(json)?)),
        "waitsDigest" => write(&update::waits_digest_of(&read(json)?)),
        "update" => write(&update::update(&read(json)?)),
        _ => Err(unknown(op)),
    }
}

/// One step of the swarm. A rule reads only the facts it needs; the rest stay at their defaults.
#[derive(Deserialize, Default)]
#[serde(rename_all = "camelCase", default)]
pub(crate) struct Step {
    id: String,
    name: String,
    role_id: Option<String>,
    depends_on: Vec<String>,
    /// Whether what it is given to work from holds content from outside the keeper's own.
    outside: bool,
    /// Whether it can change something outside its own output.
    can_mutate: bool,
    /// Whether it is itself behind a human approval.
    gated: bool,
    /// The most tokens it may use, when it has a limit of its own.
    allowance: Option<i64>,
    /// The Messages key of its wait on the keeper, when it is waiting.
    inbox_key: Option<String>,
    /// What kind of wait that is.
    inbox_kind: Option<String>,
}

/// One step's run.
#[derive(Deserialize, Default)]
#[serde(rename_all = "camelCase", default)]
pub(crate) struct TaskRun {
    task_id: String,
    status: String,
    attempt: i64,
    /// How many Sources it has moved on from.
    failed_providers: i64,
    held_attempts: i64,
    assigned_role_id: Option<String>,
    blocking_code: Option<String>,
    /// Whether it waits on the keeper.
    needs_you: bool,
    held_for_budget: bool,
    stopped_at_allowance: bool,
    tokens_used: i64,
    timed_out_attempts: i64,
    /// The minutes it was allowed, when it has passed them and is still working.
    slow_minutes: Option<i64>,
}

/// A run, its steps' runs in the app's order.
#[derive(Deserialize, Default)]
#[serde(rename_all = "camelCase", default)]
pub(crate) struct Run {
    id: String,
    status: String,
    task_runs: Vec<TaskRun>,
    global_pause: bool,
    spend_pause: bool,
    keeper_pause: bool,
    /// Whether the run's objective came from outside the keeper's own typing.
    objective_outside: bool,
    known_cost_usd: f64,
    /// The known cost as the app writes money.
    cost_text: String,
    /// Whether some usage was billed but could not be priced.
    unpriced: bool,
}

/// A role a step names.
#[derive(Deserialize)]
pub(crate) struct Role {
    id: String,
    name: String,
    /// The name as the keeper reads it.
    label: String,
    /// Its token budget, when it has one.
    budget: Option<i64>,
}

/// A swarm, one run of it, the roles its steps name and what each has spent.
#[derive(Deserialize, Default)]
#[serde(default)]
pub(crate) struct Swarm {
    steps: Vec<Step>,
    run: Run,
    roles: Vec<Role>,
    spent: HashMap<String, i64>,
    limits: Limits,
}

/// The warning thresholds an agent queen has set; each one unset stands at what the counting rules use.
#[derive(Deserialize, Default)]
#[serde(rename_all = "camelCase", default)]
pub(crate) struct Limits {
    budget_percent: Option<i64>,
    cost_pace_percent: Option<i64>,
    steps_left_percent: Option<i64>,
    failed_attempts: Option<i64>,
    blocked_steps: Option<i64>,
}

impl Run {
    fn task(&self, id: &str) -> Option<&TaskRun> {
        self.task_runs.iter().find(|task| task.task_id == id)
    }

    fn status_of(&self, id: &str) -> Option<&str> {
        self.task(id).map(|task| task.status.as_str())
    }

    fn completed(&self, id: &str) -> bool {
        self.status_of(id) == Some("Completed")
    }

    /// How many steps' runs are completed.
    fn done(&self) -> usize {
        self.task_runs
            .iter()
            .filter(|task| task.status == "Completed")
            .count()
    }

    fn under_way(&self) -> bool {
        matches!(self.status.as_str(), "Running" | "AwaitingHuman")
    }

    /// Under way (a creature waiting on the keeper does not stop it), and neither frozen by the Nanny nor stopped by an
    /// allowance.
    fn live(&self) -> bool {
        self.under_way() && !self.global_pause && !self.spend_pause
    }

    fn finished(&self) -> bool {
        matches!(self.status.as_str(), "Completed" | "Failed" | "Cancelled")
    }
}

impl Swarm {
    fn step(&self, id: &str) -> Option<&Step> {
        self.steps.iter().find(|step| step.id == id)
    }

    /// The step's place in the plan, from one; zero when the plan has no such step.
    fn number(&self, id: &str) -> usize {
        self.steps
            .iter()
            .position(|step| step.id == id)
            .map_or(0, |at| at + 1)
    }

    fn name(&self, id: &str) -> &str {
        self.step(id).map_or("", |step| step.name.as_str())
    }

    /// The role of `id`; of two of one id, the later.
    fn role(&self, id: &str) -> Option<&Role> {
        self.roles.iter().rfind(|role| role.id == id)
    }

    fn spent_by(&self, role: &str) -> i64 {
        self.spent.get(role).copied().unwrap_or(0)
    }
}

/// Where a note leads: a creature's tab, the spend caps, the Story, another Messages row or a role's library entry.
#[derive(Serialize, Debug, PartialEq, Eq)]
pub(crate) struct Link {
    kind: &'static str,
    id: Option<String>,
    tab: Option<&'static str>,
}

impl Link {
    fn creature(task_id: &str, tab: &'static str) -> Option<Self> {
        Some(Self {
            kind: "Creature",
            id: Some(task_id.to_owned()),
            tab: Some(tab),
        })
    }

    fn of(kind: &'static str, id: Option<&str>) -> Option<Self> {
        Some(Self {
            kind,
            id: id.map(str::to_owned),
            tab: None,
        })
    }
}

/// One thing she says: the app turns the voice's name into its words.
#[derive(Serialize, Debug, Default, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Note {
    id: String,
    voice: &'static str,
    args: Vec<String>,
    link: Option<Link>,
    attached_to: Option<String>,
    /// A second sentence on the same note.
    extra: Option<&'static str>,
}

#[cfg(test)]
pub(crate) mod fixtures {
    use super::*;

    pub(crate) fn step(id: &str) -> Step {
        Step {
            id: id.to_owned(),
            name: format!("Task {id}"),
            role_id: Some("engineer".to_owned()),
            can_mutate: true,
            ..Step::default()
        }
    }

    pub(crate) fn task_run(id: &str, status: &str) -> TaskRun {
        TaskRun {
            task_id: id.to_owned(),
            status: status.to_owned(),
            attempt: 1,
            assigned_role_id: Some("engineer".to_owned()),
            ..TaskRun::default()
        }
    }

    pub(crate) fn attempts(id: &str, status: &str, attempt: i64) -> TaskRun {
        TaskRun {
            attempt,
            ..task_run(id, status)
        }
    }

    pub(crate) fn run(task_runs: Vec<TaskRun>) -> Run {
        Run {
            id: "r1".to_owned(),
            status: "Running".to_owned(),
            task_runs,
            ..Run::default()
        }
    }

    pub(crate) fn engineer(budget: Option<i64>) -> Role {
        Role {
            id: "engineer".to_owned(),
            name: "Engineer".to_owned(),
            label: "Engineer".to_owned(),
            budget,
        }
    }

    pub(crate) fn swarm(ids: &[&str], task_runs: Vec<TaskRun>) -> Swarm {
        Swarm {
            steps: ids.iter().map(|id| step(id)).collect(),
            run: run(task_runs),
            roles: vec![engineer(None)],
            spent: HashMap::new(),
            limits: Limits::default(),
        }
    }
}

#[cfg(test)]
mod tests {
    #[test]
    fn a_call_crosses_as_json() {
        let ask = r#"{"steps":[{"id":"a","name":"A","roleId":null,"dependsOn":[]}],
            "run":{"id":"r","status":"Running","taskRuns":[]},"roles":[],"spent":{}}"#;
        assert_eq!(
            crate::call("signals.fingerprint", ask),
            Ok(format!("\"{}\"", crate::text::note_id(&["r", "-"])))
        );
        assert_eq!(
            crate::call("signals.appliesHere", "\"Rest\""),
            Ok("true".to_owned())
        );
        assert!(crate::call("signals.nothing", "null").is_err());
    }
}
