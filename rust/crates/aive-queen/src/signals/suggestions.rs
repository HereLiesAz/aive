//! What the queen can suggest while a swarm runs, how often, what accepting it needs and the notes of the rows still
//! waiting on the keeper.
//!
//! The menu is closed. Never on it: removing or loosening an approval, moving work to a Source that can write to the
//! repository, skipping a step, touching the Nanny. A change to the swarm's shape is never applied to a running swarm.

use serde::{Deserialize, Serialize};

use super::counting::{self, slot, Cap, Signal};
use super::{Link, Run, Step, Swarm};
use crate::nanny::{self, blank};
use crate::planning::{keeper_situation, needs_keeper};
use crate::text::{line, note_id};

const SUMMARY_CHARS: i64 = 200;
const WORDING_CHARS: i64 = 280;
const EVIDENCE_CHARS: i64 = 300;

/// At most this many for one run, whatever their fate.
const MAX_PER_RUN: usize = 5;

/// The id of a suggestion: the same run, action and subject give the same id, so the same signal never repeats.
pub(crate) fn suggestion_id(run_id: &str, action: &str, subject: &str) -> String {
    note_id(&["suggest", run_id, action, subject])
}

/// Whether she applies it herself on the keeper's tap; the others only lead somewhere.
pub(crate) fn applies_here(action: &str) -> bool {
    matches!(
        action,
        "RewordStep" | "RedoFromStep" | "Rest" | "TemplateChange"
    )
}

/// Whether the keeper's tap only keeps it for next time (a shape change, never applied live).
pub(crate) fn keeps_for_next_time(action: &str) -> bool {
    matches!(
        action,
        "AddCheck" | "SplitStep" | "ReorderSteps" | "AddApproval"
    )
}

/// The action a row names, when it is one of hers.
fn known(action: Option<&str>) -> Option<&str> {
    action.filter(|name| keeper_situation(name).is_ok())
}

/// A step whose job has not started yet.
fn not_started(status: Option<&str>) -> bool {
    matches!(status, Some("Created" | "Blocked" | "Ready" | "Retrying"))
}

/// One thing she could suggest right now, before the pacing rules decide whether she says it.
#[derive(Serialize, Deserialize, Debug, Clone, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Candidate {
    action: String,
    /// The step it is about, or the run's own subject.
    subject: String,
    voice: String,
    args: Vec<String>,
    outside: bool,
    #[serde(default)]
    new_text: String,
}

impl Candidate {
    fn new(action: &str, subject: &str, voice: &str, args: Vec<String>, outside: bool) -> Self {
        Self {
            action: action.to_owned(),
            subject: subject.to_owned(),
            voice: voice.to_owned(),
            args,
            outside,
            new_text: String::new(),
        }
    }

    fn same(&self, other: &Self) -> bool {
        self.action == other.action && self.subject == other.subject
    }
}

/// Whether what a suggestion about `id` rests on holds content from outside the keeper's own.
fn outside_for(swarm: &Swarm, id: &str) -> bool {
    swarm
        .step(id)
        .map_or(swarm.run.objective_outside, |step| step.outside)
}

/// Whether a step `step` builds on has finished.
fn builds_on_finished(swarm: &Swarm, step: &Step) -> bool {
    swarm
        .steps
        .iter()
        .any(|dep| step.depends_on.contains(&dep.id) && swarm.run.completed(&dep.id))
}

/// What her candidates are asked with: the run's signals, and what the other rules already made.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Offering {
    swarm: Swarm,
    signals: Vec<Signal>,
    /// The subject a run-wide suggestion is filed under.
    run_subject: String,
    run_cap: Option<Cap>,
    scene: nanny::Scene,
    /// Offers to train a specialist.
    training: Vec<Candidate>,
    /// From the Nanny's findings about the run.
    nanny: Vec<Candidate>,
    /// From the Nanny's findings about templates.
    templates: Vec<Candidate>,
}

/// What she could suggest, most serious first. She judges for herself whether the swarm is working, with or without a
/// Nanny; the Nanny's findings are one more input, and she keeps her own candidate when both name the same step and
/// action.
pub(crate) fn candidates(ask: &Offering) -> Vec<Candidate> {
    let swarm = &ask.swarm;
    // A run that has just finished still offers training (the keeper has the evidence in front of them); nothing else
    // is offered then.
    if !swarm.run.live() {
        return if swarm.run.status == "Completed" {
            ask.training.clone()
        } else {
            Vec::new()
        };
    }
    let mut found = Vec::new();
    // A failing step that builds on a finished one: the finished one is the place to go back to.
    for signal in &ask.signals {
        let Signal::RepeatedFailure {
            task_id,
            failed_attempts,
        } = signal
        else {
            continue;
        };
        let Some(step) = swarm.step(task_id) else {
            continue;
        };
        let Some(upstream) = swarm
            .steps
            .iter()
            .find(|dep| step.depends_on.contains(&dep.id) && swarm.run.completed(&dep.id))
        else {
            continue;
        };
        found.push(Candidate::new(
            "RedoFromStep",
            &upstream.id,
            "SuggestRedoStep",
            vec![
                swarm.number(&upstream.id).to_string(),
                slot(&upstream.name),
                swarm.number(&step.id).to_string(),
                failed_attempts.to_string(),
            ],
            outside_for(swarm, &step.id),
        ));
    }
    for signal in &ask.signals {
        if let Signal::FailedOver { task_id } = signal {
            found.push(Candidate::new(
                "SwapSource",
                task_id,
                "SuggestSwapSource",
                vec![swarm.number(task_id).to_string(), slot(swarm.name(task_id))],
                outside_for(swarm, task_id),
            ));
        }
    }
    for signal in &ask.signals {
        if let Signal::BudgetBurn {
            task_id,
            percent,
            role_label,
            ..
        } = signal
        {
            found.push(Candidate::new(
                "RaiseBudget",
                task_id,
                "SuggestRaiseBudget",
                vec![slot(role_label), percent.to_string()],
                outside_for(swarm, task_id),
            ));
        }
    }
    found.extend(shapes(swarm, &ask.signals));
    found.extend(ask.training.iter().cloned());
    // From the signal when the caller raised it with the allowances; else worked out here, so a caller that did not
    // pass them keeps the offer.
    let pace = ask
        .signals
        .iter()
        .find(|signal| matches!(signal, Signal::CostPace { .. }))
        .cloned()
        .or_else(|| {
            ask.run_cap
                .as_ref()
                .and_then(|cap| counting::cost_pace(swarm, cap))
        });
    if let Some(Signal::CostPace {
        percent, cap_usd, ..
    }) = pace
    {
        found.push(Candidate::new(
            "RaiseAllowance",
            &ask.run_subject,
            "SuggestRaiseAllowance",
            vec![percent.to_string(), cap_usd],
            false,
        ));
    }
    for more in [&ask.nanny, &ask.templates] {
        for candidate in more {
            if !found.iter().any(|held| held.same(candidate)) {
                found.push(candidate.clone());
            }
        }
    }
    let pending = ask
        .signals
        .iter()
        .any(|signal| matches!(signal, Signal::NannyPending { .. }))
        || counting::nanny_pending(swarm, &ask.scene).is_some();
    if nanny::has_nanny(&ask.scene) && pending {
        found.push(Candidate::new(
            "Rest",
            &ask.run_subject,
            "SuggestRestNanny",
            Vec::new(),
            false,
        ));
    }
    found
}

/// Failures that make a shape change worth keeping.
const SHAPE_FAILURES: i64 = 3;

/// A step that can change something outside its own output and does not sit behind a human approval, its own or that
/// of a step it builds on: its job steers a creature directly, so an agent-written wording is never applied to it live.
fn mutates_without_approval(step: &Step, steps: &[Step]) -> bool {
    step.can_mutate
        && !(step.gated
            || steps
                .iter()
                .any(|dep| step.depends_on.contains(&dep.id) && dep.gated))
}

/// Shape changes she can keep for next time, from the signals alone. None of them removes or relaxes an approval.
/// AddCheck: a step failed [`SHAPE_FAILURES`] times after work before it finished. SplitStep: a step timed out twice or
/// failed [`SHAPE_FAILURES`] times. AddApproval: a step that can change something, with no approval, failed twice.
/// ReorderSteps: the same block holds two or more steps.
pub(crate) fn shapes(swarm: &Swarm, signals: &[Signal]) -> Vec<Candidate> {
    let mut found = Vec::new();
    let mut add = |action: &str, voice: &str, id: &str| {
        found.push(Candidate::new(
            action,
            id,
            voice,
            vec![swarm.number(id).to_string(), slot(swarm.name(id))],
            outside_for(swarm, id),
        ));
    };
    for signal in signals {
        let Signal::RepeatedFailure {
            task_id,
            failed_attempts,
        } = signal
        else {
            continue;
        };
        let Some(step) = swarm.step(task_id) else {
            continue;
        };
        if *failed_attempts >= SHAPE_FAILURES && builds_on_finished(swarm, step) {
            add("AddCheck", "SuggestAddCheck", &step.id);
        }
        let timed_out = swarm
            .run
            .task(&step.id)
            .is_some_and(|task| task.timed_out_attempts >= 2);
        if *failed_attempts >= SHAPE_FAILURES || timed_out {
            add("SplitStep", "SuggestSplitStep", &step.id);
        }
        if *failed_attempts >= 2 && mutates_without_approval(step, &swarm.steps) {
            add("AddApproval", "SuggestAddApproval", &step.id);
        }
    }
    let block = signals.iter().find_map(|signal| match signal {
        Signal::RepeatedBlock { task_id, .. } => Some(task_id),
        _ => None,
    });
    if let Some(task_id) = block {
        add("ReorderSteps", "SuggestReorderSteps", task_id);
    }
    found
}

/// What the shape changes are asked with.
#[derive(Deserialize)]
pub(crate) struct Shaping {
    swarm: Swarm,
    signals: Vec<Signal>,
}

pub(crate) fn shapes_of(ask: &Shaping) -> Vec<Candidate> {
    shapes(&ask.swarm, &ask.signals)
}

/// One step, and the steps of its swarm.
#[derive(Deserialize)]
pub(crate) struct Gating {
    step: Step,
    steps: Vec<Step>,
}

pub(crate) fn mutates_of(ask: &Gating) -> bool {
    mutates_without_approval(&ask.step, &ask.steps)
}

/// A row of the improvement ledger, as far as these rules read it.
#[derive(Deserialize, Default)]
#[serde(rename_all = "camelCase", default)]
pub(crate) struct Row {
    id: String,
    source: String,
    cycle_run_id: String,
    status: String,
    created_at: i64,
    decided_at: Option<i64>,
    action: Option<String>,
    target: String,
    source_ref: Option<String>,
    /// The sentence she says, when it names one she has.
    voice: Option<String>,
    args: Vec<String>,
    new_text: String,
    outside: bool,
}

impl Row {
    fn queens(&self) -> bool {
        self.source == "Queen"
    }

    fn open_for(&self, run_id: &str) -> bool {
        self.queens() && self.cycle_run_id == run_id && self.status == "Proposed"
    }
}

/// The ledger's rows and the run asked about.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Rows {
    rows: Vec<Row>,
    run_id: String,
}

/// Which rows are her own for the run and still waiting on the keeper.
pub(crate) fn open_rows(ask: &Rows) -> Vec<usize> {
    (0..ask.rows.len())
        .filter(|&i| ask.rows[i].open_for(&ask.run_id))
        .collect()
}

/// What a new suggestion is asked with.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Pacing {
    run_id: String,
    definition_id: String,
    candidates: Vec<Candidate>,
    rows: Vec<Row>,
    level: String,
    now: i64,
    cooldown_millis: i64,
    dismissed_memory_millis: i64,
}

/// The suggestion she makes now: which candidate, and what its row says.
#[derive(Serialize, Debug, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Proposed {
    index: usize,
    id: String,
    /// Whether the row changes a step of the hive.
    hive_step: bool,
    summary: String,
}

/// The suggestion she makes now, if the pacing rules allow one: at most one open at Quiet (two at Helpful), a cooldown
/// between new ones, five a run, none already made for the same step and action, and none the keeper dismissed for the
/// same step and action (any run of the swarm) within its memory.
pub(crate) fn new_proposal(ask: &Pacing) -> Option<Proposed> {
    let mine: Vec<&Row> = ask
        .rows
        .iter()
        .filter(|row| row.queens() && row.cycle_run_id == ask.run_id)
        .collect();
    let open_limit = if ask.level == "Helpful" { 2 } else { 1 };
    if mine.iter().filter(|row| row.status == "Proposed").count() >= open_limit
        || mine.len() >= MAX_PER_RUN
    {
        return None;
    }
    let last = mine.iter().map(|row| row.created_at).max();
    if last.is_some_and(|last| ask.now.wrapping_sub(last) < ask.cooldown_millis) {
        return None;
    }
    let dismissed: Vec<&Row> = ask
        .rows
        .iter()
        .filter(|row| row.queens() && row.status == "Dismissed")
        .collect();
    let (index, id, candidate) = ask
        .candidates
        .iter()
        .enumerate()
        .map(|(index, candidate)| {
            let id = suggestion_id(&ask.run_id, &candidate.action, &candidate.subject);
            (index, id, candidate)
        })
        .find(|(_, id, candidate)| {
            !mine.iter().any(|row| &row.id == id)
                && !dismissed.iter().any(|row| {
                    row.action.as_deref() == Some(candidate.action.as_str())
                        && row.target == candidate.subject
                        && row.source_ref.as_deref() == Some(ask.definition_id.as_str())
                        && ask.now.wrapping_sub(row.decided_at.unwrap_or(0))
                            < ask.dismissed_memory_millis
                })
        })?;
    let summary = format!("Queen: {} {}", candidate.action, candidate.args.join(" "));
    Some(Proposed {
        index,
        id,
        hive_step: candidate.action == "RewordStep",
        summary: line(&summary, SUMMARY_CHARS),
    })
}

/// A suggestion's step and action.
#[derive(Deserialize)]
pub(crate) struct Key {
    action: String,
    subject: String,
}

fn stands(candidates: &[Key], action: &str, subject: &str) -> bool {
    candidates
        .iter()
        .any(|c| c.action == action && c.subject == subject)
}

/// Whether an open suggestion no longer stands: the run is over, or its precondition is gone (the step started, the
/// signal passed, the swarm already rests).
fn is_moot(row: &Row, run: &Run, candidates: &[Key]) -> bool {
    let Some(action) = known(row.action.as_deref()) else {
        return true;
    };
    // A training offer is not moot once the run has finished: that is when it is offered.
    if !run.under_way() {
        return !(action == "TrainSpecialist" && run.status == "Completed");
    }
    match action {
        "RewordStep" => !not_started(run.status_of(&row.target)),
        // While frozen or stopped nothing applies, and the row waits; it is not moot.
        _ => run.live() && !stands(candidates, action, &row.target),
    }
}

/// One row, the run and what she could suggest of it now.
#[derive(Deserialize)]
pub(crate) struct Looking {
    row: Row,
    run: Run,
    candidates: Vec<Key>,
}

pub(crate) fn moot(ask: &Looking) -> bool {
    is_moot(&ask.row, &ask.run, &ask.candidates)
}

/// Her rows, the runs still going and what she could suggest of one of them now.
#[derive(Deserialize)]
pub(crate) struct Settling {
    rows: Vec<Row>,
    going: Vec<String>,
    run: Run,
    candidates: Vec<Key>,
}

/// Which open rows are settled: those left over from a run that is no longer going, and those of this run that no
/// longer stand. They are superseded, not asked of the keeper.
pub(crate) fn settled(ask: &Settling) -> Vec<usize> {
    (0..ask.rows.len())
        .filter(|&i| {
            let row = &ask.rows[i];
            row.status == "Proposed"
                && (!ask.going.contains(&row.cycle_run_id)
                    || row.cycle_run_id == ask.run.id && is_moot(row, &ask.run, &ask.candidates))
        })
        .collect()
}

/// What accepting a row is checked against, at the moment of the tap.
#[derive(Deserialize)]
pub(crate) struct Accepting {
    swarm: Swarm,
    row: Row,
    /// What she could suggest from the run now, when it was worked out again.
    candidates: Option<Vec<Key>>,
}

/// Whether she must not apply it. With candidates, a redo or a rest is also refused once the signal that prompted it
/// is gone, so a stale tap never rewinds or pauses on old grounds.
pub(crate) fn accept_refused(ask: &Accepting) -> bool {
    let Accepting {
        swarm,
        row,
        candidates,
    } = ask;
    if !swarm.run.live() {
        return true;
    }
    let Some(action) = row.action.as_deref() else {
        return true;
    };
    let Ok(situation) = keeper_situation(action) else {
        return true;
    };
    if keeps_for_next_time(action) {
        return false;
    }
    // What is the keeper's to change is never applied by her: she only leads to it.
    if situation.is_some_and(|s| needs_keeper(&s).is_some()) || !applies_here(action) {
        return true;
    }
    let step = swarm.step(&row.target);
    let stale = action != "RewordStep"
        && candidates
            .as_ref()
            .is_some_and(|c| !stands(c, action, &row.target));
    if stale {
        return true;
    }
    match action {
        "RewordStep" => step.is_none_or(|step| {
            blank(&row.new_text)
                || row.outside
                || !not_started(swarm.run.status_of(&step.id))
                || mutates_without_approval(step, &swarm.steps)
        }),
        "RedoFromStep" => step.is_none_or(|step| swarm.run.task(&step.id).is_none()),
        "Rest" => swarm.run.keeper_pause,
        "TemplateChange" => false,
        _ => true,
    }
}

/// The note a kept suggestion becomes: its id and what it says of itself.
#[derive(Serialize, Debug, PartialEq, Eq)]
pub(crate) struct Kept {
    id: String,
    evidence: String,
}

/// A kept suggestion is an ordinary note in the Improvement flow; its id is derived from her row, so keeping it twice
/// makes one note.
pub(crate) fn kept(row: &Row) -> Kept {
    let evidence = format!(
        "Kept for next time: {} on {}",
        row.action.as_deref().unwrap_or(""),
        row.target
    );
    Kept {
        id: format!("kept:{}", row.id),
        evidence: line(&evidence, EVIDENCE_CHARS),
    }
}

/// Whether accepting asks the keeper first: always when it redoes work; a rewording only when it rests on outside
/// content.
fn confirms(action: &str, outside: bool) -> bool {
    action == "RedoFromStep" || (action == "RewordStep" && outside)
}

/// An action and whether it rests on outside content.
#[derive(Deserialize)]
pub(crate) struct Confirming {
    action: String,
    outside: bool,
}

pub(crate) fn confirms_of(ask: &Confirming) -> bool {
    confirms(&ask.action, ask.outside)
}

/// The note of one row.
#[derive(Serialize, Debug, PartialEq, Eq)]
pub(crate) struct RowNote {
    index: usize,
    args: Vec<String>,
    link: Option<Link>,
    /// The new job, quoted on its own line.
    quote: Option<String>,
    confirm: bool,
}

/// The notes for her rows still waiting on the keeper, in the order they were made. A row whose action or sentence she
/// does not have is left out.
pub(crate) fn notes(ask: &Rows) -> Vec<RowNote> {
    let mut open = open_rows(ask);
    open.sort_by_key(|&i| ask.rows[i].created_at);
    open.into_iter()
        .filter_map(|index| {
            let row = &ask.rows[index];
            let action = known(row.action.as_deref())?;
            row.voice.as_ref()?;
            let link = match action {
                "RewordStep" | "RedoFromStep" | "AddCheck" | "SplitStep" | "ReorderSteps"
                | "AddApproval" => Link::creature(&row.target, "Work"),
                "SwapSource" | "RaiseBudget" => Link::creature(&row.target, "Mind"),
                "RaiseAllowance" => Link::of("Limits", None),
                "TrainSpecialist" => Link::of("Library", Some(&row.target)),
                _ => None,
            };
            Some(RowNote {
                index,
                args: row.args.iter().take(4).map(|arg| slot(arg)).collect(),
                link,
                quote: (action == "RewordStep" && !blank(&row.new_text))
                    .then(|| line(&row.new_text, WORDING_CHARS)),
                confirm: confirms(action, row.outside),
            })
        })
        .collect()
}

/// A note, as far as telling a suggestion from the rest.
#[derive(Deserialize)]
pub(crate) struct Said {
    id: String,
    suggestion: bool,
    takeover: bool,
}

/// The notes that are suggestions, each once: in order, one per stable id. The Antagonist's takeover plea is not one.
pub(crate) fn messages(notes: &[Said]) -> Vec<usize> {
    let mut seen = std::collections::HashSet::new();
    (0..notes.len())
        .filter(|&i| {
            let note = &notes[i];
            note.suggestion && !note.takeover && seen.insert(note.id.as_str())
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::super::fixtures::*;
    use super::super::TaskRun;
    use super::*;
    use crate::nanny::fixtures::scene;

    const COOLDOWN: i64 = 15 * 60_000;
    const DISMISSED_MEMORY: i64 = 14 * 24 * 3_600_000;

    fn no_nanny() -> nanny::Scene {
        serde_json::from_str(
            r#"{"steps":[],"run":{"id":"r1","status":"Running","frozen":false,"taskRuns":[]}}"#,
        )
        .expect("a scene")
    }

    /// Step a sits behind a human approval; b builds on it, c on b.
    fn swarm_of(task_runs: Vec<TaskRun>) -> Swarm {
        let mut swarm = swarm(&["a", "b", "c"], task_runs);
        swarm.steps[0].gated = true;
        swarm.steps[1].depends_on = vec!["a".to_owned()];
        swarm.steps[2].depends_on = vec!["b".to_owned()];
        swarm
    }

    /// Step b builds on the finished step a and has failed twice.
    fn failing() -> Swarm {
        swarm_of(vec![
            task_run("a", "Completed"),
            attempts("b", "Running", 3),
            task_run("c", "Blocked"),
        ])
    }

    fn healthy() -> Swarm {
        swarm_of(vec![
            task_run("a", "Completed"),
            task_run("b", "Running"),
            task_run("c", "Blocked"),
        ])
    }

    fn failure(task_id: &str, failed_attempts: i64) -> Signal {
        Signal::RepeatedFailure {
            task_id: task_id.to_owned(),
            failed_attempts,
        }
    }

    fn offering(swarm: Swarm, signals: Vec<Signal>) -> Offering {
        Offering {
            swarm,
            signals,
            run_subject: "swarm".to_owned(),
            run_cap: None,
            scene: no_nanny(),
            training: Vec::new(),
            nanny: Vec::new(),
            templates: Vec::new(),
        }
    }

    fn redo() -> Candidate {
        candidates(&offering(failing(), vec![failure("b", 2)])).remove(0)
    }

    fn row(action: &str, target: &str) -> Row {
        Row {
            id: "row".to_owned(),
            source: "Queen".to_owned(),
            cycle_run_id: "r1".to_owned(),
            status: "Proposed".to_owned(),
            created_at: 10_000_000,
            action: Some(action.to_owned()),
            target: target.to_owned(),
            source_ref: Some("d".to_owned()),
            voice: Some("SuggestRedoStep".to_owned()),
            ..Row::default()
        }
    }

    fn pace(rows: Vec<Row>, level: &str, now: i64) -> Option<Proposed> {
        new_proposal(&Pacing {
            run_id: "r1".to_owned(),
            definition_id: "d".to_owned(),
            candidates: vec![redo()],
            rows,
            level: level.to_owned(),
            now,
            cooldown_millis: COOLDOWN,
            dismissed_memory_millis: DISMISSED_MEMORY,
        })
    }

    #[test]
    fn two_failures_on_finished_work_offer_a_redo_of_the_finished_step() {
        let found = candidates(&offering(failing(), vec![failure("b", 2)]));
        assert_eq!(
            found,
            [Candidate::new(
                "RedoFromStep",
                "a",
                "SuggestRedoStep",
                ["1", "Task a", "2", "2"].map(str::to_owned).to_vec(),
                false
            )]
        );
        assert!(candidates(&offering(healthy(), Vec::new())).is_empty());
    }

    #[test]
    fn a_finished_run_offers_only_training() {
        let mut asked = offering(failing(), vec![failure("b", 2)]);
        asked.swarm.run.status = "Completed".to_owned();
        assert!(candidates(&asked).is_empty());
        let training = Candidate::new(
            "TrainSpecialist",
            "qa",
            "SuggestTrainSpecialist",
            Vec::new(),
            false,
        );
        asked.training = vec![training.clone()];
        assert_eq!(candidates(&asked), std::slice::from_ref(&training));
        asked.swarm.run.status = "Failed".to_owned();
        assert!(candidates(&asked).is_empty());
    }

    #[test]
    fn a_cost_near_the_allowance_offers_it_and_a_pending_review_offers_a_rest() {
        let mut asked = offering(healthy(), Vec::new());
        asked.swarm.run.known_cost_usd = 0.8;
        asked.run_cap =
            serde_json::from_str(r#"{"usd":1.0,"text":"$1.00"}"#).expect("an allowance");
        asked.scene = scene(None);
        let found = candidates(&asked);
        assert_eq!(found[0].action, "RaiseAllowance");
        assert_eq!(found[0].subject, "swarm");
        assert_eq!(found[0].args, ["80", "$1.00"]);
        assert_eq!(found[1].voice, "SuggestRestNanny");
    }

    #[test]
    fn the_nannys_candidate_gives_way_to_her_own_for_the_same_step_and_action() {
        let mut asked = offering(failing(), vec![failure("b", 2)]);
        let same = Candidate::new("RedoFromStep", "a", "SuggestNannyFinding", Vec::new(), true);
        let other = Candidate::new("SwapSource", "b", "SuggestNannyFinding", Vec::new(), true);
        asked.nanny = vec![same, other.clone()];
        asked.templates = vec![other];
        let found = candidates(&asked);
        assert_eq!(found.len(), 2);
        assert_eq!(found[0].voice, "SuggestRedoStep");
    }

    #[test]
    fn a_late_repeated_failure_offers_a_check_a_split_and_an_approval() {
        let mut swarm = failing();
        swarm.run.task_runs[1].attempt = 4;
        swarm.steps[0].gated = false;
        let found = shapes(&swarm, &[failure("b", 3)]);
        let actions: Vec<&str> = found.iter().map(|c| c.action.as_str()).collect();
        assert_eq!(actions, ["AddCheck", "SplitStep", "AddApproval"]);
        assert!(actions
            .iter()
            .all(|a| keeps_for_next_time(a) && !applies_here(a)));
        assert!(shapes(&healthy(), &[]).is_empty());
    }

    #[test]
    fn a_suggestion_has_one_id_and_is_not_made_twice() {
        let first = pace(Vec::new(), "Quiet", 10_000_000).expect("a suggestion");
        assert_eq!(first.id, suggestion_id("r1", "RedoFromStep", "a"));
        assert_eq!(first.summary, "Queen: RedoFromStep 1 Task a 2 2");
        assert!(!first.hive_step);
        let adopted = Row {
            id: first.id,
            status: "Adopted".to_owned(),
            ..row("RedoFromStep", "a")
        };
        assert_eq!(
            pace(vec![adopted], "Quiet", 10_000_000 + 10 * COOLDOWN),
            None
        );
    }

    #[test]
    fn open_rows_the_cooldown_and_the_limit_of_five_pace_her() {
        let open = vec![row("SwapSource", "b")];
        assert_eq!(pace(open, "Quiet", 90_000_000), None);
        let open = vec![row("SwapSource", "b")];
        assert!(pace(open, "Helpful", 90_000_000).is_some());
        let adopted = || Row {
            status: "Adopted".to_owned(),
            ..row("SwapSource", "b")
        };
        assert_eq!(pace(vec![adopted()], "Quiet", 10_000_001), None);
        assert!(pace(vec![adopted()], "Quiet", 10_000_000 + COOLDOWN).is_some());
        let five = (0..5).map(|_| adopted()).collect();
        assert_eq!(pace(five, "Helpful", 90_000_000), None);
    }

    #[test]
    fn a_dismissal_is_remembered_for_the_step_and_action_in_any_run() {
        let dismissed = |target: &str| {
            vec![Row {
                cycle_run_id: "earlier".to_owned(),
                status: "Dismissed".to_owned(),
                decided_at: Some(5_000_000),
                ..row("RedoFromStep", target)
            }]
        };
        let within = 5_000_000 + DISMISSED_MEMORY - 1;
        assert_eq!(pace(dismissed("a"), "Quiet", within), None);
        assert!(pace(dismissed("a"), "Quiet", within + 2).is_some());
        assert!(pace(dismissed("z"), "Quiet", 6_000_000).is_some());
    }

    #[test]
    fn a_row_is_moot_once_its_step_starts_or_its_signal_passes() {
        let keys = || {
            vec![Key {
                action: "RedoFromStep".to_owned(),
                subject: "a".to_owned(),
            }]
        };
        let reword = row("RewordStep", "c");
        assert!(!is_moot(&reword, &failing().run, &keys()));
        let started = swarm_of(vec![task_run("c", "Running")]);
        assert!(is_moot(&reword, &started.run, &keys()));
        let redo = row("RedoFromStep", "a");
        assert!(!is_moot(&redo, &failing().run, &keys()));
        assert!(is_moot(&redo, &healthy().run, &[]));
        let mut over = failing().run;
        over.status = "Completed".to_owned();
        assert!(is_moot(&redo, &over, &[]));
        assert!(!is_moot(&row("TrainSpecialist", "qa"), &over, &[]));
        assert!(is_moot(&row("Nothing", "a"), &failing().run, &keys()));
    }

    #[test]
    fn rows_of_a_run_that_is_gone_are_settled_with_the_moot_ones() {
        let left = Row {
            cycle_run_id: "gone".to_owned(),
            ..row("RedoFromStep", "a")
        };
        let asked = Settling {
            rows: vec![left, row("Rest", "swarm"), row("SwapSource", "b")],
            going: vec!["r1".to_owned()],
            run: healthy().run,
            candidates: vec![Key {
                action: "SwapSource".to_owned(),
                subject: "b".to_owned(),
            }],
        };
        assert_eq!(settled(&asked), [0, 1]);
    }

    fn refused(swarm: Swarm, row: Row, candidates: Option<Vec<Key>>) -> bool {
        accept_refused(&Accepting {
            swarm,
            row,
            candidates,
        })
    }

    fn reword(target: &str, text: &str, outside: bool) -> Row {
        Row {
            new_text: text.to_owned(),
            outside,
            ..row("RewordStep", target)
        }
    }

    #[test]
    fn a_rewording_applies_only_to_an_unstarted_step_behind_an_approval() {
        let gated = || {
            let mut swarm = failing();
            swarm.steps[2].gated = true;
            swarm
        };
        assert!(!refused(
            gated(),
            reword("c", "A narrower job", false),
            None
        ));
        assert!(refused(gated(), reword("b", "A narrower job", false), None));
        assert!(refused(gated(), reword("c", " ", false), None));
        assert!(refused(gated(), reword("c", "A narrower job", true), None));
        assert!(refused(
            failing(),
            reword("c", "A narrower job", false),
            None
        ));
    }

    #[test]
    fn link_only_actions_are_never_applied_and_a_shape_change_is_only_kept() {
        for action in [
            "SwapSource",
            "RaiseBudget",
            "RaiseAllowance",
            "TrainSpecialist",
        ] {
            assert!(refused(failing(), row(action, "a"), None), "{action}");
        }
        assert!(!refused(failing(), row("AddCheck", "b"), None));
        assert_eq!(
            kept(&row("AddCheck", "b")),
            Kept {
                id: "kept:row".to_owned(),
                evidence: "Kept for next time: AddCheck on b".to_owned()
            }
        );
    }

    #[test]
    fn a_stale_redo_or_rest_is_refused() {
        assert!(!refused(failing(), row("RedoFromStep", "a"), None));
        assert!(refused(
            failing(),
            row("RedoFromStep", "a"),
            Some(Vec::new())
        ));
        assert!(!refused(failing(), row("Rest", "swarm"), None));
        let mut resting = failing();
        resting.run.keeper_pause = true;
        assert!(refused(resting, row("Rest", "swarm"), None));
    }

    #[test]
    fn notes_are_of_open_rows_in_the_order_made_and_quote_a_rewording() {
        let first = Row {
            created_at: 1,
            args: vec!["**1**".to_owned()],
            ..reword("c", "Summarise **the** findings at http://x.example", false)
        };
        let dismissed = Row {
            status: "Dismissed".to_owned(),
            ..row("Rest", "swarm")
        };
        let unsaid = Row {
            voice: None,
            ..row("Rest", "swarm")
        };
        let asked = Rows {
            rows: vec![row("RaiseAllowance", "swarm"), dismissed, unsaid, first],
            run_id: "r1".to_owned(),
        };
        let found = notes(&asked);
        assert_eq!(found.len(), 2);
        assert_eq!(found[0].index, 3);
        assert_eq!(found[0].args, ["1"]);
        assert_eq!(
            found[0].quote.as_deref(),
            Some("Summarise the findings at link")
        );
        assert_eq!(found[0].link, Link::creature("c", "Work"));
        assert_eq!(found[1].link, Link::of("Limits", None));
        assert!(confirms("RedoFromStep", false) && confirms("RewordStep", true));
        assert!(!confirms("RewordStep", false) && !confirms("Rest", false));
    }

    #[test]
    fn each_suggestion_is_one_message() {
        let said = |id: &str, suggestion, takeover| Said {
            id: id.to_owned(),
            suggestion,
            takeover,
        };
        let notes = [
            said("s", false, false),
            said("a", true, false),
            said("b", true, false),
            said("a", true, false),
            said("t", false, true),
        ];
        assert_eq!(messages(&notes), [1, 2]);
    }
}
