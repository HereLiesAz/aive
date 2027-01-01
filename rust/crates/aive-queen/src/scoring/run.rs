//! What a run has earned, from its journal.

use std::collections::{BTreeMap, HashMap, HashSet};
use std::sync::LazyLock;

use indexmap::IndexMap;
use regex::Regex;
use serde::Deserialize;

use super::choices::{habit_key, procedure_key, worker_key};
use super::lines::{plan_key, word};
use super::values::{self, ScoreValue, Sizes};
use super::{Area, Batch, Choice, Entry, Signal, State};
use crate::{read, write};

/// What the rules read of a step's executor: its kind, and what a distributed one runs elsewhere.
#[derive(Debug, Deserialize)]
struct Executor {
    #[serde(rename = "type")]
    kind: String,
    #[serde(default)]
    delegate: Option<Box<Executor>>,
}

/// A test or CI step: what it reports is not the worker's own word.
fn is_check(executor: &Executor) -> bool {
    match executor.kind.rsplit('.').next() {
        Some("TestRunner" | "GitHubAction") => true,
        Some("Distributed") => executor.delegate.as_deref().is_some_and(is_check),
        _ => false,
    }
}

/// Whether a step waiting for `depends_on` waits, directly or through others, for `earlier`.
fn is_after(waits: &HashMap<&str, &[String]>, depends_on: &[String], earlier: &str) -> bool {
    let mut seen: HashSet<&str> = HashSet::new();
    let mut left: Vec<&str> = depends_on.iter().map(String::as_str).collect();
    let mut next = 0;
    while let Some(&id) = left.get(next) {
        next += 1;
        if id == earlier {
            return true;
        }
        if seen.insert(id) {
            left.extend(
                waits
                    .get(id)
                    .into_iter()
                    .flat_map(|d| d.iter().map(String::as_str)),
            );
        }
    }
    false
}

static HABIT_PLACE: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(r"^Habit step ([0-9]+) of ([0-9]+): [^\n\r\x{85}\x{2028}\x{2029}]*$")
        .expect("the habit step pattern is fixed and valid")
});

/// Which step of how many a habit step is by its name ("Habit step 2 of 3: op"), or `None`.
fn habit_place(name: &str) -> Option<(i32, i32)> {
    let found = HABIT_PLACE.captures(name)?;
    let place: i32 = found[1].parse().ok()?;
    let size: i32 = found[2].parse().ok()?;
    ((1..=size).contains(&place) && size <= 100).then_some((place, size))
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct Step {
    id: String,
    name: String,
    role_id: Option<String>,
    depends_on: Vec<String>,
    executor: Option<Executor>,
    /// The operation the step's name says it does again, as the app reads it.
    habit: Option<String>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct TaskRun {
    task_id: String,
    role_id: Option<String>,
    provider_id: Option<String>,
    executor: Option<Executor>,
    cost_usd: Option<f64>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct Takeover {
    host_role_id: String,
    approved_by: String,
    seat: i64,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct Run {
    id: String,
    status: String,
    task_runs: Vec<TaskRun>,
    takeovers: Vec<Takeover>,
    /// The run's known cost in millionths of a dollar.
    cost_micros: i64,
    unpriced: bool,
}

/// The events the rules tell apart; every other one is `Other`, which still holds its place in the journal.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Deserialize)]
enum Kind {
    TaskStarted,
    TaskCompleted,
    RetryScheduled,
    TaskEscalated,
    TaskFailed,
    TaskRerunRequested,
    ProviderUsageRecorded,
    AgentAssigned,
    WorkflowFailed,
    ResponseRecord,
    Other,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct Event {
    kind: Kind,
    #[serde(default)]
    task: String,
    #[serde(default)]
    at: i64,
    #[serde(default)]
    provider_fault: bool,
    #[serde(default)]
    delay_millis: i64,
    /// The role a step was assigned or reassigned to.
    #[serde(default)]
    role_id: Option<String>,
    #[serde(default)]
    provider_id: Option<String>,
    #[serde(default)]
    model: Option<String>,
    #[serde(default)]
    from_run_id: Option<String>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct Ask {
    definition: Vec<Step>,
    run: Run,
    events: Vec<Event>,
    state: State,
    now_epoch_millis: i64,
}

/// A pass still standing: its number for the task, the points given for it so far, and whether the app has a record.
#[derive(Debug)]
struct Pass {
    number: i64,
    points: i64,
    confirmed: bool,
    recorded: bool,
}

/// One reading of a run's journal.
struct Reading<'a> {
    ask: &'a Ask,
    run_id: &'a str,
    version: i64,
    values: Sizes,
    steps: HashMap<&'a str, &'a Step>,
    waits: HashMap<&'a str, &'a [String]>,
    task_runs: HashMap<&'a str, &'a TaskRun>,
    out: Vec<Entry>,
    choices: Vec<Choice>,
    standing: IndexMap<&'a str, Pass>,
    numbers: HashMap<(&'static str, &'a str), i64>,
    retries: HashMap<&'a str, i64>,
    /// Steps waiting on the keeper because a provider failed: a rejected escalation is still the provider's fault.
    provider_stopped: HashSet<&'a str>,
    /// Where in the journal a step's failure was the provider's.
    provider_failures: HashSet<usize>,
}

impl<'a> Reading<'a> {
    fn new(ask: &'a Ask) -> Self {
        let run_id = ask.run.id.as_str();
        // One version of values for all of a run, so a later reading of its journal comes to the same points.
        let version = values::version_for(&ask.state, run_id);
        Self {
            ask,
            run_id,
            version,
            values: values::sizes_of(&ask.state, version),
            steps: ask.definition.iter().map(|s| (s.id.as_str(), s)).collect(),
            waits: ask
                .definition
                .iter()
                .map(|s| (s.id.as_str(), s.depends_on.as_slice()))
                .collect(),
            task_runs: ask
                .run
                .task_runs
                .iter()
                .map(|t| (t.task_id.as_str(), t))
                .collect(),
            out: Vec::new(),
            choices: Vec::new(),
            standing: IndexMap::new(),
            numbers: HashMap::new(),
            retries: HashMap::new(),
            provider_stopped: HashSet::new(),
            provider_failures: HashSet::new(),
        }
    }

    fn checks(&self, id: &str) -> bool {
        self.task_runs
            .get(id)
            .and_then(|t| t.executor.as_ref())
            .or_else(|| self.steps.get(id).and_then(|s| s.executor.as_ref()))
            .is_some_and(is_check)
    }

    fn role(&self, id: &str) -> Option<&'a str> {
        self.task_runs
            .get(id)
            .and_then(|t| t.role_id.as_deref())
            .or_else(|| self.steps.get(id).and_then(|s| s.role_id.as_deref()))
    }

    /// The habit a step does again, by its operation; `None` for any other step. An agent's own step is never one,
    /// whatever it is called.
    fn habit_of(&self, id: &str) -> Option<&'a str> {
        self.steps
            .get(id)
            .filter(|s| s.role_id.is_none())
            .and_then(|s| s.habit.as_deref())
    }

    /// The operations, in order, of the procedure the step is part of, and whether it is the last of them; `None` when
    /// it is part of none.
    fn procedure_of(&self, id: &str) -> Option<(Vec<String>, bool)> {
        let task = *self.steps.get(id).filter(|s| s.role_id.is_none())?;
        let (place, size) = habit_place(&task.name)?;
        let steps: HashMap<i32, &str> = self
            .ask
            .definition
            .iter()
            .filter(|other| {
                other.id == id
                    || (other.role_id.is_none()
                        && habit_place(&other.name).is_some_and(|(_, of)| of == size)
                        && (is_after(&self.waits, &task.depends_on, &other.id)
                            || is_after(&self.waits, &other.depends_on, id)))
            })
            .filter_map(|s| habit_place(&s.name).map(|(at, _)| (at, s.id.as_str())))
            .collect();
        let operations = (1..=size)
            .map(|at| {
                steps
                    .get(&at)
                    .and_then(|step| self.habit_of(step))
                    .map(str::to_owned)
            })
            .collect::<Option<Vec<_>>>()?;
        Some((operations, place == size))
    }

    /// The app's side of a choice: the role, provider and model that did the step before `index` of the journal.
    fn worker(&self, task: &str, index: usize, role: Option<&str>) -> String {
        let usage = self.ask.events[..index]
            .iter()
            .rfind(|e| e.kind == Kind::ProviderUsageRecorded && e.task == task);
        let provider = usage.and_then(|u| u.provider_id.as_deref()).or_else(|| {
            self.task_runs
                .get(task)
                .and_then(|t| t.provider_id.as_deref())
        });
        worker_key(role, provider, usage.and_then(|u| u.model.as_deref()))
    }

    #[allow(clippy::too_many_arguments)]
    fn step(
        &mut self,
        key: String,
        task: &str,
        words: &str,
        points: i64,
        at: i64,
        index: usize,
        corrects: Option<String>,
        role: Option<&str>,
    ) {
        let given = role
            .map(|r| format!(" given to {}", word(r)))
            .unwrap_or_default();
        let signal = if corrects.is_none() {
            Signal::TaskOutcome
        } else {
            Signal::Correction
        };
        let entry = Entry {
            key: Some(key),
            corrects_id: corrects,
            worker_ref: Some(self.worker(task, index, role)),
            values_version: self.version,
            ..Entry::new(
                self.run_id,
                Area::WorkerChoice,
                signal,
                points,
                at,
                task,
                format!("{words} (step {}{given})", word(task)),
            )
        };
        self.out.push(entry);
    }

    fn next(&mut self, what: &'static str, task: &'a str) -> i64 {
        let number = self.numbers.entry((what, task)).or_insert(0);
        *number += 1;
        *number
    }

    fn step_key(&self, what: &str, task: &str, number: i64) -> String {
        format!("{what}:{}:{task}:{number}", self.run_id)
    }

    /// The id the line `key` has in the ledger, or the key itself while it is not yet written (the store then resolves
    /// it).
    fn id_of(&self, key: String) -> String {
        self.ask
            .state
            .scores
            .iter()
            .find(|line| line.key.as_deref() == Some(key.as_str()))
            .map_or(key, |line| line.id.clone())
    }

    fn retried(&self, task: &str) -> i64 {
        self.retries.get(task).copied().unwrap_or(0)
    }

    fn record(&self, key: String, task: &str, succeeded: bool, at: i64) -> Choice {
        Choice {
            choice_key: key,
            run_id: self.run_id.to_owned(),
            task_id: task.to_owned(),
            succeeded,
            retries: 0,
            cost_usd: None,
            at_epoch_millis: at,
            withdraws: false,
            checked: true,
        }
    }

    fn choice(&mut self, task: &str, succeeded: bool, at: i64, index: usize, checked: bool) {
        let key = self.worker(task, index, self.role(task));
        let record = Choice {
            retries: self.retried(task),
            cost_usd: self.task_runs.get(task).and_then(|t| t.cost_usd),
            checked,
            ..self.record(key, task, succeeded, at)
        };
        self.choices.push(record);
    }

    /// A habit's step is done by the engine, not by an agent's word, so its own end is its outcome; a procedure's is
    /// that of its steps.
    fn habit_choice(&mut self, task: &str, succeeded: bool, at: i64) {
        let Some(operation) = self.habit_of(task) else {
            return;
        };
        let procedure = self
            .procedure_of(task)
            .filter(|(_, last)| *last || !succeeded)
            .map(|(operations, _)| procedure_key(&operations));
        for key in [Some(habit_key(operation)), procedure]
            .into_iter()
            .flatten()
        {
            let record = Choice {
                retries: self.retried(task),
                ..self.record(key, task, succeeded, at)
            };
            self.choices.push(record);
        }
    }

    fn revoke(&mut self, task: &'a str, at: i64, index: usize) {
        let Some(pass) = self.standing.shift_remove(task) else {
            return;
        };
        if pass.recorded || self.habit_of(task).is_some() {
            let key = self.worker(task, index, self.role(task));
            let record = Choice {
                withdraws: true,
                ..self.record(key, task, false, at)
            };
            self.choices.push(record);
        }
        let key = self.step_key("wrong", task, pass.number);
        let corrects = self.id_of(self.step_key("pass", task, pass.number));
        self.step(
            key,
            task,
            "earlier pass taken back",
            -pass.points,
            at,
            index,
            Some(corrects),
            self.role(task),
        );
    }

    fn completed(&mut self, id: &'a str, at: i64, index: usize) {
        self.provider_stopped.remove(id);
        // Done again after a rewind: what the discarded attempt was given goes back first.
        self.revoke(id, at, index);
        let number = self.next("pass", id);
        let checked = self.checks(id);
        // A step only the agent says is finished is worth nothing.
        let points = if checked {
            values::step_pass(&self.values, self.retried(id))
        } else {
            0
        };
        let words = if checked {
            "step passed its test or CI"
        } else {
            "step finished, not checked"
        };
        let key = self.step_key("pass", id, number);
        self.step(key, id, words, points, at, index, None, self.role(id));
        // An agent's finish nothing has checked is kept too: it counts once the keeper judges the run.
        let unchecked = !checked && self.habit_of(id).is_none() && self.role(id).is_some();
        self.standing.insert(
            id,
            Pass {
                number,
                points,
                confirmed: checked,
                recorded: checked || unchecked,
            },
        );
        self.habit_choice(id, true, at);
        if unchecked {
            self.choice(id, true, at, index, false);
        }
        if !checked {
            return;
        }
        self.choice(id, true, at, index, true);
        // A passing test or CI step confirms the finished work it was run after.
        let Some(check) = self.steps.get(id).copied() else {
            return;
        };
        let earlier: Vec<&'a str> = self.standing.keys().copied().collect();
        for earlier in earlier {
            if self.standing[earlier].confirmed
                || !is_after(&self.waits, &check.depends_on, earlier)
            {
                continue;
            }
            let confirmed = values::step_pass(&self.values, self.retried(earlier));
            let pass = &mut self.standing[earlier];
            pass.confirmed = true;
            pass.recorded = true;
            pass.points += confirmed;
            let number = pass.number;
            let key = self.step_key("confirmed", earlier, number);
            self.step(
                key,
                earlier,
                "step confirmed by a later test or CI",
                confirmed,
                at,
                index,
                None,
                self.role(earlier),
            );
            self.choice(earlier, true, at, index, true);
        }
    }

    /// A restart of the step, or its handing to another role: a failed attempt unless the fault was the provider's.
    fn failed_attempt(
        &mut self,
        id: &'a str,
        fault: bool,
        words: (&str, &str),
        at: i64,
        index: usize,
        role: Option<&str>,
    ) {
        if !fault {
            *self.retries.entry(id).or_insert(0) += 1;
        }
        // A "retry" key, so a rerun leaves this penalty standing as it does a retry's.
        let number = self.next("retry", id);
        let key = self.step_key("retry", id, number);
        let (words, points) = if fault {
            (words.0, 0)
        } else {
            (
                words.1,
                values::points(&self.values, ScoreValue::StepRetried),
            )
        };
        self.step(key, id, words, points, at, index, None, role);
    }

    /// The keeper ran a step of an earlier run again: what was given for it there is taken back there.
    fn rerun(&mut self, event: &'a Event) {
        let Some(from) = event.from_run_id.as_deref() else {
            return;
        };
        let task = event.task.as_str();
        let procedure = self
            .procedure_of(task)
            .map(|(operations, _)| procedure_key(&operations));
        let taken: Vec<&Choice> = self
            .ask
            .state
            .choices
            .iter()
            .filter(|c| c.run_id == from && c.succeeded)
            .collect();
        let own = taken
            .iter()
            .rfind(|c| c.task_id == task && Some(&c.choice_key) != procedure.as_ref());
        // The procedure it is a step of did not come out right either, whichever step ended it.
        let whole = taken
            .iter()
            .rfind(|c| Some(&c.choice_key) == procedure.as_ref());
        for success in [own, whole].into_iter().flatten() {
            self.choices.push(Choice {
                choice_key: success.choice_key.clone(),
                run_id: from.to_owned(),
                task_id: success.task_id.clone(),
                succeeded: false,
                retries: 0,
                cost_usd: None,
                at_epoch_millis: event.at,
                withdraws: true,
                checked: true,
            });
        }
        let given: Vec<&Entry> = self
            .ask
            .state
            .scores
            .iter()
            .filter(|line| {
                line.run_id == from && line.choice_ref == task && line.area == Area::WorkerChoice
            })
            .collect();
        let keyed =
            |line: &Entry, prefix: &str| line.key.as_deref().is_some_and(|k| k.starts_with(prefix));
        let Some(pass) = given.iter().rfind(|line| keyed(line, "pass:")) else {
            return;
        };
        let points: i64 = given
            .iter()
            .filter(|line| !keyed(line, "retry:") && !keyed(line, "fail:"))
            .map(|line| line.points)
            .sum();
        self.out.push(Entry {
            id: String::new(),
            key: Some(format!("rerun:{from}:{task}:{}", self.run_id)),
            signal: Signal::Correction,
            points: -points,
            at_epoch_millis: event.at,
            corrects_id: Some(pass.id.clone()),
            reason: format!(
                "earlier pass taken back, you ran it again (step {})",
                word(task)
            ),
            ..(*pass).clone()
        });
    }

    fn event(&mut self, index: usize, event: &'a Event) {
        let (id, at) = (event.task.as_str(), event.at);
        match event.kind {
            Kind::TaskStarted => {
                self.provider_stopped.remove(id);
            }
            Kind::TaskCompleted => self.completed(id, at, index),
            Kind::RetryScheduled => {
                self.revoke(id, at, index);
                self.provider_stopped.remove(id);
                let fault = event.provider_fault || event.delay_millis > 0;
                self.failed_attempt(
                    id,
                    fault,
                    ("step restarted, the provider's fault", "step retried"),
                    at,
                    index,
                    self.role(id),
                );
            }
            Kind::TaskEscalated => {
                if event.role_id.is_none() {
                    // Handed to the keeper: nothing is scored until the step is tried again or given up.
                    if event.provider_fault {
                        self.provider_stopped.insert(id);
                    }
                    return;
                }
                // Handed to another role: a failed attempt, counted like a retry, against whoever had the step.
                self.revoke(id, at, index);
                let before = self.ask.events[..index]
                    .iter()
                    .rfind(|e| e.kind == Kind::AgentAssigned && e.task == id)
                    .and_then(|e| e.role_id.as_deref())
                    .or_else(|| self.role(id));
                self.failed_attempt(
                    id,
                    event.provider_fault,
                    (
                        "step reassigned, the provider's fault",
                        "step reassigned after failing",
                    ),
                    at,
                    index,
                    before,
                );
            }
            Kind::TaskFailed => {
                self.revoke(id, at, index);
                let fault = event.provider_fault || self.provider_stopped.contains(id);
                if fault {
                    self.provider_failures.insert(index);
                }
                let number = self.next("fail", id);
                let key = self.step_key("fail", id, number);
                let (words, points) = if fault {
                    ("step failed, the provider's fault", 0)
                } else {
                    (
                        "step failed",
                        values::points(&self.values, ScoreValue::StepFailed),
                    )
                };
                self.step(key, id, words, points, at, index, None, self.role(id));
                if !fault {
                    self.choice(id, false, at, index, true);
                    self.habit_choice(id, false, at);
                }
            }
            Kind::TaskRerunRequested => self.rerun(event),
            Kind::ProviderUsageRecorded
            | Kind::AgentAssigned
            | Kind::WorkflowFailed
            | Kind::ResponseRecord
            | Kind::Other => {}
        }
    }

    /// One line for what the run came to, then only corrections of it.
    fn settle(&mut self, mine: &[&Entry], mut line: Entry, first_key: String) {
        // The keeper's verdict is its own line: it is neither counted against the outcome nor taken back by it. Each
        // takeover is its own line, so one is never a correction of another's.
        let given: Vec<&&Entry> = mine
            .iter()
            .filter(|old| {
                old.area == line.area
                    && old.signal != Signal::KeeperVerdict
                    && (line.area != Area::AntagonistPlea || old.choice_ref == line.choice_ref)
            })
            .collect();
        if given.last().is_some_and(|old| old.reason == line.reason) {
            return;
        }
        if given.is_empty() {
            line.key = Some(first_key);
        } else {
            line.key = Some(format!("{first_key}:{}", given.len()));
            line.signal = Signal::Correction;
        }
        line.points -= given.iter().map(|old| old.points).sum::<i64>();
        line.corrects_id = given.first().map(|old| old.id.clone());
        line.values_version = self.version;
        self.out.push(line);
    }

    /// What an ended run of hers is worth as a whole.
    fn settle_end(&mut self, mine: &[&Entry]) {
        let ask = self.ask;
        let run = &ask.run;
        let now = ask.now_epoch_millis;
        let run_id = self.run_id;
        let status = run.status.as_str();
        let retried: i64 = self.retries.values().sum();
        // A run ended by the step failure journalled just before it: when that was the provider's, the run is not
        // judged.
        let ended = ask
            .events
            .iter()
            .rposition(|e| e.kind == Kind::WorkflowFailed);
        let provider_ended = status == "Failed"
            // A session's answer can be journalled between the two; it is not what ended the run.
            && ended
                .and_then(|ended| {
                    ask.events[..ended]
                        .iter()
                        .rposition(|e| e.kind != Kind::ResponseRecord)
                })
                .is_some_and(|last| self.provider_failures.contains(&last));
        // A run the keeper stopped, for their own reasons, is worth nothing and judges nothing.
        let (words, finished) = match status {
            "Completed" => ("run finished", Some(true)),
            _ if provider_ended => ("run failed, the provider's fault", None),
            "Failed" => ("run failed", Some(false)),
            _ => ("run stopped", None),
        };
        let points = finished.map_or(0, |done| values::run_end(&self.values, done, retried));
        let cost = format!(
            "{}{}",
            dollars(run.cost_micros),
            if run.unpriced {
                " and more unpriced"
            } else {
                ""
            }
        );
        let reason = format!(
            "{words}, {retried} retr{}, cost ${cost}",
            if retried == 1 { "y" } else { "ies" }
        );
        let line = Entry {
            finished,
            retries: Some(retried),
            ..Entry::new(
                run_id,
                Area::RunEnd,
                Signal::RunOutcome,
                points,
                now,
                run_id,
                reason,
            )
        };
        self.settle(mine, line, format!("run:{run_id}"));
        // Her own rulings only: a takeover the keeper allowed was not hers. Each shows its outcome when the run
        // finishes or fails.
        if status == "Cancelled" || provider_ended {
            return;
        }
        let held = status == "Completed";
        // How many each Antagonist held before this one: the takeovers are only ever added to, so a key never moves.
        let mut before: BTreeMap<i64, u32> = BTreeMap::new();
        for takeover in &run.takeovers {
            let nth = *before
                .entry(takeover.seat)
                .and_modify(|n| *n += 1)
                .or_insert(0);
            if takeover.approved_by != "Queen" {
                continue;
            }
            let host = takeover.host_role_id.as_str();
            let value = if held {
                ScoreValue::PleaHeld
            } else {
                ScoreValue::PleaFailed
            };
            let line = Entry::new(
                run_id,
                Area::AntagonistPlea,
                Signal::AntagonistRulingOutcome,
                values::points(&self.values, value),
                now,
                host,
                format!(
                    "takeover you allowed, the run {} (let the Antagonist take over {})",
                    if held { "finished" } else { "failed" },
                    word(host)
                ),
            );
            let mut key = if takeover.seat == 0 {
                format!("plea:{run_id}")
            } else {
                format!("plea:{run_id}:seat{}", takeover.seat)
            };
            if nth > 0 {
                key.push_str(&format!(":{}", nth + 1));
            }
            self.settle(mine, line, key);
        }
    }
}

fn dollars(micros: i64) -> String {
    format!(
        "{}.{:0>6}",
        micros / 1_000_000,
        (micros % 1_000_000).to_string()
    )
}

/// What the run has earned that the ledger does not hold yet, from its journal (oldest first). Safe to ask as often as
/// the run changes: keys come from the journal's own order. Whether the run is the queen's is read from the ledger (her
/// plan line), so that line is written before the run is first scored.
fn run_scores(ask: &Ask) -> Batch {
    let mut reading = Reading::new(ask);
    let run_id = reading.run_id;
    let mine: Vec<&Entry> = ask
        .state
        .scores
        .iter()
        .filter(|line| line.run_id == run_id)
        .collect();
    let plan = plan_key(run_id);
    let hers = mine
        .iter()
        .any(|line| line.key.as_deref() == Some(plan.as_str()));
    for (index, event) in ask.events.iter().enumerate() {
        reading.event(index, event);
    }
    if hers
        && matches!(
            ask.run.status.as_str(),
            "Completed" | "Failed" | "Cancelled"
        )
    {
        reading.settle_end(&mine);
    }
    let mut known: HashSet<String> = ask
        .state
        .scores
        .iter()
        .filter_map(|line| line.key.clone())
        .collect();
    // Her ledger holds nothing for a run she did not plan; a correction of one she did still goes in.
    let scores = reading
        .out
        .into_iter()
        .filter(|line| {
            (hers || line.run_id != run_id)
                && line
                    .key
                    .as_ref()
                    .is_some_and(|key| known.insert(key.clone()))
        })
        .collect();
    Batch {
        scores,
        choices: reading.choices,
        epoch: None,
    }
}

/// What a step waits for.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Waits {
    id: String,
    depends_on: Vec<String>,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct After {
    tasks: Vec<Waits>,
    depends_on: Vec<String>,
    earlier: String,
}

pub(super) fn call(op: &str, json: &str) -> Option<Result<String, String>> {
    Some(match op {
        "isCheck" => read::<Executor>(json).and_then(|executor| write(&is_check(&executor))),
        "isAfter" => read::<After>(json).and_then(|ask| {
            let waits = ask
                .tasks
                .iter()
                .map(|task| (task.id.as_str(), task.depends_on.as_slice()))
                .collect();
            write(&is_after(&waits, &ask.depends_on, &ask.earlier))
        }),
        "runScores" => read::<Ask>(json).and_then(|ask| write(&run_scores(&ask))),
        _ => return None,
    })
}

#[cfg(test)]
mod tests {
    use super::super::choices::tests::standing_of;
    use super::super::lines::{self, PlanDecision};
    use super::super::values::tests::add;
    use super::*;

    fn executor(kind: &str) -> Option<Executor> {
        Some(Executor {
            kind: format!("com.hereliesaz.geministrator.domain.TaskExecutor.{kind}"),
            delegate: None,
        })
    }

    fn a_step(id: &str, name: &str, role: Option<&str>, after: &[&str], kind: &str) -> Step {
        Step {
            id: id.into(),
            name: name.into(),
            role_id: role.map(str::to_owned),
            depends_on: after.iter().map(|&d| d.to_owned()).collect(),
            executor: executor(kind),
            habit: name
                .starts_with("Habit")
                .then(|| name.split_once(": ").map(|(_, op)| op.to_owned()))
                .flatten(),
        }
    }

    /// A writer's step, then a tester's that runs tests.
    fn scored() -> Vec<Step> {
        vec![
            a_step("write", "Write", Some("writer"), &[], "RoleAgent"),
            a_step("test", "Test", Some("tester"), &["write"], "TestRunner"),
        ]
    }

    fn a_run(status: &str, id: &str) -> Run {
        Run {
            id: id.into(),
            status: status.into(),
            task_runs: Vec::new(),
            takeovers: Vec::new(),
            cost_micros: 0,
            unpriced: false,
        }
    }

    fn event(kind: Kind, task: &str, at: i64) -> Event {
        Event {
            kind,
            task: task.into(),
            at,
            provider_fault: false,
            delay_millis: 0,
            role_id: None,
            provider_id: None,
            model: None,
            from_run_id: None,
        }
    }

    fn done(task: &str, at: i64) -> Event {
        event(Kind::TaskCompleted, task, at)
    }

    fn faulted(kind: Kind, task: &str, at: i64) -> Event {
        Event {
            provider_fault: true,
            ..event(kind, task, at)
        }
    }

    fn again(task: &str, from: &str, at: i64) -> Event {
        Event {
            from_run_id: Some(from.into()),
            ..event(Kind::TaskRerunRequested, task, at)
        }
    }

    /// Reads a run into the ledger, as the app does.
    fn read_run(
        state: &mut State,
        definition: Vec<Step>,
        run: Run,
        events: Vec<Event>,
    ) -> Vec<Entry> {
        let batch = run_scores(&Ask {
            definition,
            run,
            events,
            state: state.clone(),
            now_epoch_millis: 100,
        });
        add(state, batch)
    }

    fn score(state: &mut State, status: &str, events: Vec<Event>) -> Vec<Entry> {
        read_run(state, scored(), a_run(status, "run-1"), events)
    }

    fn planned() -> State {
        let mut state = State::default();
        let batch = lines::plan_batch(&state, PlanDecision::StartedAsWritten, 2, "run-1", 1);
        add(&mut state, batch);
        state
    }

    fn total(state: &State) -> i64 {
        state.scores.iter().map(|line| line.points).sum()
    }

    fn points(lines: &[Entry]) -> Vec<i64> {
        lines.iter().map(|line| line.points).collect()
    }

    fn judge(state: &mut State, approved: bool, at: i64) {
        let batch = lines::verdict_batch(state, "run-1", approved, at);
        add(state, batch);
    }

    /// The choice keys that stand, and whether each succeeded, to pick by Source.
    fn counted(state: &State) -> Vec<(String, bool)> {
        standing_of(state, "Source")
    }

    fn line<'a>(state: &'a State, key: &str) -> &'a Entry {
        state
            .scores
            .iter()
            .find(|line| line.key.as_deref() == Some(key))
            .unwrap()
    }

    #[test]
    fn a_finished_step_is_worth_nothing_until_a_test_confirms_it() {
        let mut state = planned();
        let first = score(&mut state, "Running", vec![done("write", 2)]);
        assert_eq!(
            first.iter().map(|l| l.reason.as_str()).collect::<Vec<_>>(),
            vec!["step finished, not checked (step write given to writer)"]
        );
        assert_eq!(first[0].points, 0);
        let events = || vec![done("write", 2), done("test", 3)];
        let second = score(&mut state, "Completed", events());
        assert_eq!(
            second.iter().map(|l| l.key.as_deref()).collect::<Vec<_>>(),
            vec![
                Some("pass:run-1:test:1"),
                Some("confirmed:run-1:write:1"),
                Some("run:run-1")
            ]
        );
        assert_eq!(score(&mut state, "Completed", events()), Vec::new());
        assert_eq!(total(&state), 12);
        assert_eq!(
            counted(&state),
            vec![("role:tester".into(), true), ("role:writer".into(), true)]
        );
    }

    #[test]
    fn a_habit_and_a_procedure_are_scored_by_their_own_steps_and_taken_back() {
        let sequence = || {
            vec![
                a_step(
                    "h1",
                    "Habit step 1 of 2: github-action:ci.yml",
                    None,
                    &[],
                    "GitHubAction",
                ),
                a_step(
                    "h2-approval",
                    "Approve: Habit step 2 of 2: deployment:staging",
                    None,
                    &["h1"],
                    "HumanApproval",
                ),
                a_step(
                    "h2",
                    "Habit step 2 of 2: deployment:staging",
                    None,
                    &["h2-approval"],
                    "GitHubAction",
                ),
            ]
        };
        let mut state = State::default();
        let events = || vec![done("h1", 2), done("h2-approval", 3), done("h2", 4)];
        for _ in 0..2 {
            read_run(
                &mut state,
                sequence(),
                a_run("Completed", "run-1"),
                events(),
            );
        }
        let procedure = "procedure:github-action:ci.yml>deployment:staging";
        let count = |state: &State, key: &str| {
            standing_of(state, "Whole")
                .iter()
                .filter(|(k, _)| k == key)
                .count()
        };
        for key in [
            "habit:github-action:ci.yml",
            "habit:deployment:staging",
            procedure,
        ] {
            assert_eq!(count(&state, key), 1, "{key}");
        }
        assert!(counted(&state).iter().all(|(k, _)| k != procedure));
        read_run(
            &mut state,
            sequence(),
            a_run("Running", "run-2"),
            vec![again("h1", "run-1", 5)],
        );
        assert_eq!(count(&state, "habit:github-action:ci.yml"), 0);
        assert_eq!(count(&state, procedure), 0);
        assert_eq!(count(&state, "habit:deployment:staging"), 1);
    }

    #[test]
    fn a_retry_counts_and_a_providers_fault_does_not() {
        let mut state = planned();
        let added = score(
            &mut state,
            "Failed",
            vec![
                faulted(Kind::RetryScheduled, "write", 2),
                event(Kind::RetryScheduled, "write", 3),
                event(Kind::TaskFailed, "write", 4),
            ],
        );
        assert_eq!(points(&added), vec![0, -1, -2, -6]);
    }

    #[test]
    fn a_run_a_providers_failure_ended_is_not_scored_against_her() {
        let mut state = planned();
        let added = score(
            &mut state,
            "Failed",
            vec![
                faulted(Kind::TaskFailed, "write", 2),
                event(Kind::WorkflowFailed, "", 2),
            ],
        );
        assert_eq!(points(&added), vec![0, 0]);
        assert_eq!(added.last().unwrap().finished, None);
        assert_eq!(state.choices, Vec::new());
    }

    #[test]
    fn a_rejected_escalation_over_a_providers_failure_is_still_the_providers() {
        let mut state = planned();
        let added = score(
            &mut state,
            "Failed",
            vec![
                faulted(Kind::TaskEscalated, "write", 2),
                event(Kind::TaskFailed, "write", 3),
                event(Kind::WorkflowFailed, "", 3),
            ],
        );
        assert_eq!(points(&added), vec![0, 0]);
    }

    #[test]
    fn a_reassigned_step_is_rescued_work_not_clean_work() {
        let mut state = planned();
        let reassigned = Event {
            role_id: Some("other".into()),
            ..event(Kind::TaskEscalated, "test", 2)
        };
        let added = score(&mut state, "Running", vec![reassigned, done("test", 3)]);
        assert_eq!(
            points(&added),
            vec![-1, values::step_pass(&Sizes::new(), 1)]
        );
    }

    #[test]
    fn a_correction_names_a_line_added_in_the_same_reading() {
        let mut state = planned();
        score(
            &mut state,
            "Running",
            vec![done("test", 2), event(Kind::RetryScheduled, "test", 3)],
        );
        assert_eq!(
            line(&state, "wrong:run-1:test:1").corrects_id,
            Some(line(&state, "pass:run-1:test:1").id.clone())
        );
    }

    #[test]
    fn a_rerun_of_a_passed_step_appends_a_correction_and_rewrites_nothing() {
        let mut state = planned();
        score(
            &mut state,
            "Completed",
            vec![done("write", 2), done("test", 3)],
        );
        let before = state.scores.clone();
        read_run(
            &mut state,
            scored(),
            a_run("Running", "run-2"),
            vec![again("write", "run-1", 5)],
        );
        assert_eq!(state.scores[..before.len()], before[..]);
        let after = &state.scores[before.len()..];
        assert_eq!(after.len(), 1);
        assert_eq!(after[0].points, -2);
        assert_eq!(after[0].run_id, "run-1");
        assert_eq!(
            after[0].corrects_id,
            Some(line(&state, "pass:run-1:write:1").id.clone())
        );
        assert_eq!(state.choices.len(), 4);
        assert_eq!(counted(&state), vec![("role:tester".into(), true)]);
    }

    #[test]
    fn a_poor_verdict_turns_the_runs_successes_into_failures_for_the_app() {
        let mut state = planned();
        score(
            &mut state,
            "Completed",
            vec![done("write", 2), done("test", 3)],
        );
        judge(&mut state, false, 200);
        assert!(counted(&state).iter().all(|(_, held)| !held));
        judge(&mut state, true, 201);
        assert!(counted(&state).iter().all(|(_, held)| *held));
        assert_eq!(counted(&state).len(), 2);
        assert_eq!(state.choices.len(), 3);
    }

    #[test]
    fn a_later_reading_keeps_the_verdict() {
        let mut state = planned();
        score(&mut state, "Completed", vec![done("test", 2)]);
        judge(&mut state, true, 200);
        judge(&mut state, false, 202);
        judge(&mut state, true, 203);
        assert_eq!(
            score(&mut state, "Completed", vec![done("test", 2)]),
            Vec::new()
        );
        assert_eq!(total(&state), 14);
    }

    #[test]
    fn a_run_her_plan_did_not_make_is_recorded_for_the_app_only() {
        let mut state = State::default();
        let added = score(&mut state, "Completed", vec![done("test", 2)]);
        assert_eq!(added, Vec::new());
        assert_eq!(state.choices[0].choice_key, "role:tester");
    }

    #[test]
    fn clean_work_outscores_rescued_work() {
        let step = |events| {
            points(&score(&mut planned(), "Running", events))
                .iter()
                .sum::<i64>()
        };
        let retry = |at| event(Kind::RetryScheduled, "test", at);
        assert_eq!(step(vec![done("test", 2)]), 2);
        assert_eq!(step(vec![retry(2), retry(3), done("test", 4)]), 0);
        assert_eq!(step(vec![retry(2), event(Kind::TaskFailed, "test", 3)]), -3);
        assert_eq!(values::run_end(&Sizes::new(), true, 0), 5);
        assert_eq!(values::run_end(&Sizes::new(), true, 2), 3);
    }

    #[test]
    fn each_takeover_she_allowed_is_its_own_score_and_corrects_no_other() {
        let takeover = |role: &str, seat| Takeover {
            host_role_id: role.into(),
            approved_by: "Queen".into(),
            seat,
        };
        let mut state = planned();
        for _ in 0..2 {
            let ended = Run {
                takeovers: vec![takeover("writer", 0), takeover("tester", 1)],
                ..a_run("Completed", "run-1")
            };
            read_run(&mut state, scored(), ended, Vec::new());
        }
        let pleas: Vec<&Entry> = state
            .scores
            .iter()
            .filter(|l| l.area == Area::AntagonistPlea)
            .collect();
        assert_eq!(
            pleas
                .iter()
                .map(|l| l.choice_ref.as_str())
                .collect::<Vec<_>>(),
            vec!["writer", "tester"]
        );
        assert!(pleas.iter().all(|l| l.signal != Signal::Correction));
    }

    #[test]
    fn a_second_takeover_by_one_antagonist_is_its_own_score() {
        let takeover = |role: &str| Takeover {
            host_role_id: role.into(),
            approved_by: "Queen".into(),
            seat: 0,
        };
        let mut state = planned();
        for _ in 0..2 {
            let ended = Run {
                takeovers: vec![takeover("writer"), takeover("tester")],
                ..a_run("Completed", "run-1")
            };
            read_run(&mut state, scored(), ended, Vec::new());
        }
        let pleas: Vec<&Entry> = state
            .scores
            .iter()
            .filter(|l| l.area == Area::AntagonistPlea)
            .collect();
        assert_eq!(
            pleas
                .iter()
                .map(|l| l.choice_ref.as_str())
                .collect::<Vec<_>>(),
            vec!["writer", "tester"]
        );
        assert!(pleas.iter().all(|l| l.signal != Signal::Correction));
    }

    #[test]
    fn habit_steps_checks_and_cost_are_read_exactly() {
        assert_eq!(habit_place("Habit step 2 of 3: op"), Some((2, 3)));
        assert_eq!(habit_place("Habit step 4 of 3: op"), None);
        assert_eq!(habit_place("Habit step 1 of 101: op"), None);
        assert_eq!(habit_place("Habit step 1 of 1: a\nb"), None);
        let distributed = Executor {
            kind: "x.Distributed".into(),
            delegate: executor("GitHubAction").map(Box::new),
        };
        assert!(is_check(&distributed));
        assert!(!is_check(&executor("Script").unwrap()));
        assert_eq!(dollars(1_000_020), "1.000020");
        assert_eq!(dollars(0), "0.000000");
    }

    #[test]
    fn a_reading_crosses_as_json() {
        let ask = r#"{"definition":[{"id":"test","name":"T","roleId":"tester","dependsOn":[],"executor":{"type":"x.TaskExecutor.TestRunner","command":null},"habit":null}],"run":{"id":"r","status":"Completed","taskRuns":[],"takeovers":[],"costMicros":0,"unpriced":false},"events":[{"kind":"TaskCompleted","task":"test","at":2}],"state":{"scores":[],"choices":[],"epochs":[]},"nowEpochMillis":3}"#;
        let answer = super::super::call("runScores", ask).unwrap();
        assert!(answer.contains(r#""choiceKey":"role:tester""#), "{answer}");
    }
}
