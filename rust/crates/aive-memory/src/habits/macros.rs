//! The macro maker: how an agent's own tool calls become habits an event can recall and replay
//! (`MemoryLayerController.habitRefsFor` and its helpers, `HabitStepReplay.plan`, `HabitLaunching`,
//! `HabitLiveFiring`, `WorkflowCompositionService.addProposedTasks`'s gating decision). Pure over what a
//! [`MacroSource`] reads, so the same code answers for any bank in reach; nothing here runs a call.
//!
//! Rulings the code keeps: strength decides what is offered and policy decides what runs; a habit replays
//! with no approval unless it handled something that looks like a credential, and then its step is added
//! behind its own human-approval task until the keeper approves its continued use (a step the graph rules
//! require an approval for keeps its task either way); an
//! event names a macro only when every cue word of its first call is said; a slotted fold is filled only
//! when each slot has exactly one candidate; nothing is deleted. Reading a cue answers each reference
//! once, and a receipt already stored is not stored again.

use super::action::{
    action_habits, frame_of, sensitive_text, ActionBody, ActionRecord, SlottedActionBody,
};
use super::cues::{self, safe_id_part};
use super::formation::FormedHabit;
use super::group_by;
use super::invocation::{propose, propose_sequence, Proposal, ProposedTask, SequenceProposal};
use super::offers;
use super::redactor::TaskExecutor;
use super::replay::{self, catalogue, eligible, ReplayLedgerState};
use super::sequences::{self, FormedSequence, SlottedSequence};
use super::store::{ProcedureArtifact, ProcedureMutation, SqlProcedureStore, StoreError};
use crate::text::{is_blank, take_chars, trim};
use std::collections::{BTreeMap, HashSet};

/// What the macro maker reads of the banks in reach of one workflow.
pub trait MacroSource {
    /// The workflow whose sidecar a filled call is written to.
    fn workflow_id(&self) -> String;
    /// The habits formed, as `MemoryLayerController.formedHabits` answers.
    fn habits(&self) -> Vec<FormedHabit>;
    /// The sequences formed, as `MemoryLayerController.formedSequences` answers.
    fn sequences(&self) -> Vec<FormedSequence>;
    /// The slotted sequences formed ([`sequences::form_slotted`] over the finished uses, a call's frame
    /// being the frame of its body in the sidecar).
    fn slotted_sequences(&self) -> Vec<SlottedSequence>;
    /// The body at `address` from the sidecar of the banks in reach, checked against its address, or none.
    fn body(&self, address: &str) -> Option<ActionBody>;
    /// Keeps `artifact`, a call an event filled, where [`body`](Self::body) finds it. It is only a recall so far: the
    /// host writes it to the workflow's sidecar when a task made from it is proposed, not before.
    fn hold_body(&mut self, artifact: &ProcedureArtifact);
}

fn action_habits_of(habits: Vec<FormedHabit>) -> Vec<FormedHabit> {
    habits
        .into_iter()
        .filter(|h| action_habits::is_action(&h.operation))
        .collect()
}

fn body_of(src: &dyn MacroSource, operation: &str) -> Option<ActionBody> {
    src.body(action_habits::address_of(operation)?)
}

/// The references of the action habits an event's cue recalls: the action habits of the workflow whose cue
/// words `text` says all of (an event's cue text, or a keeper's message), then the multi-step macros whose
/// first call it says, then the slotted folds, filled from `fill_text`. Only a habit that could be proposed
/// now is answered; what is added, and whether it asks for approval, is decided where it is added. `state`
/// is the replay ledger; none (replay off) answers nothing.
pub fn habit_refs_for(
    src: &mut dyn MacroSource,
    state: Option<&ReplayLedgerState>,
    text: &str,
    fill_text: &str,
) -> Vec<String> {
    let Some(state) = state else {
        return Vec::new();
    };
    if text.trim().is_empty() {
        return Vec::new();
    }
    let habits = action_habits_of(src.habits());
    let exact: Vec<(String, String)> = habits
        .iter()
        .filter(|h| eligible(h, state))
        .filter(|h| {
            body_of(src, &h.operation)
                .is_some_and(|b| cues::matches(text, &cues::cue_words_of_args(&b.args)))
        })
        .map(|h| (h.operation.clone(), h.reference()))
        .collect();
    // A multi-step macro the event recalls runs as its chain, so its steps are not also added one by one.
    let mut chains = sequence_habit_refs(src, &habits, text, state);
    chains.extend(slotted_sequence_refs(
        src, &habits, fill_text, state, &chains,
    ));
    let in_chains: HashSet<&String> = chains.iter().flat_map(|c| c.0.iter()).collect();
    let mut refs: Vec<String> = exact
        .iter()
        .filter(|e| !in_chains.contains(&e.0))
        .map(|e| e.1.clone())
        .collect();
    refs.extend(chains.iter().map(|c| c.1.clone()));
    // The calls a slotted chain filled run as that chain, so they are not also added one by one.
    let chained: HashSet<String> = chains
        .iter()
        .flat_map(|c| c.0.iter().map(|o| format!("proc:{o}@1")))
        .collect();
    refs.extend(
        slotted_habit_refs(src, &habits, fill_text, state)
            .into_iter()
            .filter(|r| !chained.contains(r)),
    );
    let mut seen = HashSet::new();
    refs.retain(|r| seen.insert(r.clone()));
    refs
}

/// The sequences of action habits (several calls an agent made one after another, in the same order, in
/// several runs: the observed order, never a claim that one caused the next) the event recalls: every step
/// is eligible as a single habit is, and the event says every value of the first call. Each is the
/// operations of its steps and its reference (`seq:`).
fn sequence_habit_refs(
    src: &dyn MacroSource,
    habits: &[FormedHabit],
    text: &str,
    state: &ReplayLedgerState,
) -> Vec<(Vec<String>, String)> {
    let usable: HashSet<&str> = habits
        .iter()
        .filter(|h| eligible(h, state))
        .map(|h| h.operation.as_str())
        .collect();
    src.sequences()
        .into_iter()
        .filter(|s| s.operations.iter().all(|o| usable.contains(o.as_str())))
        .filter(|s| {
            body_of(src, &s.operations[0])
                .is_some_and(|b| cues::matches(text, &cues::cue_words_of_args(&b.args)))
        })
        .map(|s| {
            let reference = sequences::ref_of(&s.operations);
            (s.operations, reference)
        })
        .collect()
}

/// One step of a slotted sequence: the fold of the calls of its frame, and the habits that hold them.
struct SlottedStep {
    fold: SlottedActionBody,
    members: Vec<FormedHabit>,
}

/// The steps of `sequence`, or none when a frame has no call in the sidecar, a step cannot be filled from
/// an event (see [`SlottedActionBody`]), or the steps together have two slots of one kind: the event could
/// not say which value goes where, so a chain has at most one slot of each kind (a default, overrulable).
fn slotted_steps(
    src: &dyn MacroSource,
    habits: &[FormedHabit],
    sequence: &SlottedSequence,
) -> Option<Vec<SlottedStep>> {
    let bodies = bodies_of(src, habits);
    let mut kinds = HashSet::new();
    let mut steps = Vec::new();
    for frame in &sequence.frames {
        let group: Vec<&(FormedHabit, ActionBody)> = bodies
            .iter()
            .filter(|(_, b)| super::action::frame_of(b) == *frame)
            .collect();
        let first = group.first()?;
        let all: Vec<ActionBody> = group.iter().map(|g| g.1.clone()).collect();
        let fold = if group.iter().all(|g| g.1.args == first.1.args) {
            SlottedActionBody::constant(&first.1)
        } else {
            SlottedActionBody::derive(&all)?
        };
        if fold.slots.iter().any(|s| !kinds.insert(s.kind)) {
            return None;
        }
        steps.push(SlottedStep {
            fold,
            members: group.iter().map(|g| g.0.clone()).collect(),
        });
    }
    Some(steps)
}

/// The slotted sequences `text` recalls and fills: each step's call is filled from the event (the event
/// says every constant word of the first call, as for an exact chain), every filled call is held as an
/// ordinary body, and the reference is the exact chain of those calls (`seq:`), which
/// [`habit_sequence_tasks`] resolves to the fold. A step is eligible as any habit is, the fold's uses
/// added up; a chain whose calls were already made exactly is left to the exact chain.
fn slotted_sequence_refs(
    src: &mut dyn MacroSource,
    habits: &[FormedHabit],
    text: &str,
    state: &ReplayLedgerState,
    taken: &[(Vec<String>, String)],
) -> Vec<(Vec<String>, String)> {
    if text.trim().is_empty() {
        return Vec::new();
    }
    let exact = src.sequences();
    let mut out = Vec::new();
    let mut to_hold = Vec::new();
    for sequence in src.slotted_sequences() {
        let Some(steps) = slotted_steps(src, habits, &sequence) else {
            continue;
        };
        let mut artifacts = Vec::new();
        let mut operations = Vec::new();
        let mut usable = true;
        for (index, step) in steps.iter().enumerate() {
            let Some(filled) = step.fold.fill_with(text, index == 0) else {
                usable = false;
                break;
            };
            let Ok(artifact) = ProcedureArtifact::from_source(&src.workflow_id(), &filled.source())
            else {
                usable = false;
                break;
            };
            let operation = action_habits::operation_of(&artifact.digest);
            let habit = habits
                .iter()
                .find(|h| h.operation == operation)
                .cloned()
                .unwrap_or_else(|| action_habits::aggregate(&step.members, &operation));
            if !eligible(&habit, state) {
                usable = false;
                break;
            }
            artifacts.push(artifact);
            operations.push(operation);
        }
        if !usable || exact.iter().any(|s| s.operations == operations) {
            continue;
        }
        let reference = sequences::ref_of(&operations);
        if taken.iter().any(|t| t.1 == reference)
            || out.iter().any(|o: &(_, String)| o.1 == reference)
        {
            continue;
        }
        to_hold.extend(artifacts);
        out.push((operations, reference));
    }
    for a in &to_hold {
        src.hold_body(a);
    }
    out
}

/// The sequence, and the habits behind its steps, that a `seq:` reference of calls a slotted sequence
/// filled stands for, or none when no slotted sequence has those calls' frames in that order.
fn slotted_chain(
    src: &dyn MacroSource,
    operations: &[String],
    habits: &[FormedHabit],
) -> Option<(FormedSequence, Vec<FormedHabit>)> {
    let frames: Vec<String> = operations
        .iter()
        .map(|o| {
            let body = src.body(action_habits::address_of(o)?)?;
            Some(super::action::frame_of(&body))
        })
        .collect::<Option<_>>()?;
    let formed = src
        .slotted_sequences()
        .into_iter()
        .find(|s| s.frames == frames)?;
    let mut stands = habits.to_vec();
    for operation in operations {
        if !stands.iter().any(|h| h.operation == *operation) {
            let stand = slotted_stand_in(
                src,
                action_habits::address_of(operation)?,
                operation,
                habits,
            )?;
            stands.push(stand);
        }
    }
    Some((
        FormedSequence {
            operations: operations.to_vec(),
            runs: formed.runs,
            clean_runs: formed.clean_runs,
            last_seen_at_epoch_millis: formed.last_seen_at_epoch_millis,
            offered: true,
        },
        stands,
    ))
}

/// The exact bodies of `habits` from the sidecar, each with the habit that holds it. A body that is not
/// there reads as none.
fn bodies_of(src: &dyn MacroSource, habits: &[FormedHabit]) -> Vec<(FormedHabit, ActionBody)> {
    habits
        .iter()
        .filter_map(|h| body_of(src, &h.operation).map(|b| (h.clone(), b)))
        .collect()
}

/// The slotted folds of `habits` that `text` recalls and fills: the calls of one frame, taken together as
/// one habit (their uses added, their failures, contrasts and overrides standing), eligible as any habit
/// is. The call the event fills is held as an ordinary body, and the reference is that
/// call's habit (`proc:<operation>@1`), which [`habit_ref_task`] resolves to the fold. A call already made
/// exactly is left to the exact habit.
fn slotted_habit_refs(
    src: &mut dyn MacroSource,
    habits: &[FormedHabit],
    text: &str,
    state: &ReplayLedgerState,
) -> Vec<String> {
    // A fold needs at least two different calls of a frame, so fewer than two habits have none.
    if text.trim().is_empty() || habits.len() < 2 {
        return Vec::new();
    }
    let known: HashSet<&str> = habits.iter().map(|h| h.operation.as_str()).collect();
    let groups = group_by(bodies_of(src, habits), |(_, b)| super::action::frame_of(b));
    let mut refs = Vec::new();
    let mut to_hold = Vec::new();
    for (_, group) in groups {
        let bodies: Vec<ActionBody> = group.iter().map(|g| g.1.clone()).collect();
        let Some(fold) = SlottedActionBody::derive(&bodies) else {
            continue;
        };
        let Some(filled) = fold.fill(text) else {
            continue;
        };
        let Ok(artifact) = ProcedureArtifact::from_source(&src.workflow_id(), &filled.source())
        else {
            continue;
        };
        let operation = action_habits::operation_of(&artifact.digest);
        if known.contains(operation.as_str()) {
            continue;
        }
        let members: Vec<FormedHabit> = group.iter().map(|g| g.0.clone()).collect();
        if !eligible(&action_habits::aggregate(&members, &operation), state) {
            continue;
        }
        to_hold.push(artifact);
        refs.push(format!("proc:{operation}@1"));
    }
    for a in &to_hold {
        src.hold_body(a);
    }
    refs
}

/// The habit that stands for the call at `address` as one of a slotted fold, or none when no fold of its
/// frame has the weight.
fn slotted_stand_in(
    src: &dyn MacroSource,
    address: &str,
    operation: &str,
    habits: &[FormedHabit],
) -> Option<FormedHabit> {
    let body = src.body(address)?;
    let frame = super::action::frame_of(&body);
    let members: Vec<(FormedHabit, ActionBody)> =
        bodies_of(src, &action_habits_of(habits.to_vec()))
            .into_iter()
            .filter(|(_, other)| super::action::frame_of(other) == frame)
            .collect();
    let mut distinct: Vec<&super::json::Jv> = Vec::new();
    for (_, b) in &members {
        if !distinct.contains(&&b.args) {
            distinct.push(&b.args);
        }
    }
    if distinct.len() < 2 {
        return None;
    }
    let hs: Vec<FormedHabit> = members.into_iter().map(|m| m.0).collect();
    Some(action_habits::aggregate(&hs, operation))
}

/// The one task the approved executor habit `reference` proposes, or why not (`HabitStepReplay.planFor`):
/// the same eligibility as [`plan`]. An approval of an agent's own call shows the call, not
/// the name of its address.
pub fn habit_ref_task(
    src: &dyn MacroSource,
    state: Option<&ReplayLedgerState>,
    reference: &str,
    id_prefix: &str,
) -> Proposal {
    let Some(state) = state else {
        return Proposal::Refused("Habit replay is off.".into());
    };
    let mut habits = src.habits();
    let operation = reference
        .strip_prefix("proc:")
        .unwrap_or(reference)
        .rsplit_once('@')
        .map_or_else(|| reference.to_string(), |(o, _)| o.to_string());
    let address = action_habits::address_of(&operation).map(String::from);
    // A call a slotted fold made (no habit of its own yet) stands for the fold: the habits of its frame, added up.
    if let Some(a) = &address {
        if !habits.iter().any(|h| h.operation == operation) {
            if let Some(stand) = slotted_stand_in(src, a, &operation, &habits) {
                habits.push(stand);
            }
        }
    }
    let result = plan_for(&habits, reference, state, id_prefix);
    match (result, address.and_then(|a| src.body(&a))) {
        (Proposal::Proposed(mut task), Some(body)) => {
            task.objective = format!("{}. {}", body.describe(), task.objective);
            Proposal::Proposed(task)
        }
        (other, _) => other,
    }
}

/// `HabitStepReplay.planFor`.
pub fn plan_for(
    habits: &[FormedHabit],
    reference: &str,
    state: &ReplayLedgerState,
    id_prefix: &str,
) -> Proposal {
    if replay::parse_ref(reference).is_none() {
        return Proposal::Refused("That is not a habit reference.".into());
    }
    let Some(habit) = habits.iter().find(|h| h.reference() == reference) else {
        return Proposal::Refused("No habit by that name has formed.".into());
    };
    if !eligible(habit, state) {
        return Proposal::Refused(
            "That habit has not been approved enough times since its last decline.".into(),
        );
    }
    propose(habit, &format!("{id_prefix}-1"), None, &BTreeMap::new())
}

/// `HabitStepReplay.plan`: the tasks for the task text `objective`, or none. A sequence whose every step is
/// usable and whose first step the task names comes first; else the best matching habit.
pub fn plan(
    habits: &[FormedHabit],
    seqs: &[FormedSequence],
    objective: &str,
    state: &ReplayLedgerState,
    id_prefix: &str,
) -> Vec<ProposedTask> {
    let usable: Vec<FormedHabit> = habits
        .iter()
        .filter(|h| eligible(h, state))
        .cloned()
        .collect();
    if usable.is_empty() {
        return Vec::new();
    }
    if let Some(sequence) = offers::select_sequences(seqs, objective)
        .into_iter()
        .find(|s| {
            s.operations
                .iter()
                .all(|op| usable.iter().any(|h| h.operation == *op))
        })
    {
        if let SequenceProposal::Proposed(tasks) = propose_sequence(sequence, &usable, id_prefix) {
            return tasks;
        }
    }
    let selected = offers::select(&usable, objective);
    let Some(top) = selected.first() else {
        return Vec::new();
    };
    match propose(top.habit, &format!("{id_prefix}-1"), None, &BTreeMap::new()) {
        Proposal::Proposed(t) => vec![t],
        Proposal::Refused(_) => Vec::new(),
    }
}

/// `MemoryLayerController.habitStepTasks`.
pub fn habit_step_tasks(
    src: &dyn MacroSource,
    state: Option<&ReplayLedgerState>,
    objective: &str,
) -> Vec<ProposedTask> {
    let Some(state) = state else {
        return Vec::new();
    };
    plan(&src.habits(), &src.sequences(), objective, state, "habit")
}

/// The chained tasks a sequence reference proposes (`habitSequenceTasks`): the formed sequence of exactly
/// those operations, each step an eligible action habit, each approval showing its exact call.
pub fn habit_sequence_tasks(
    src: &dyn MacroSource,
    state: Option<&ReplayLedgerState>,
    reference: &str,
    id_prefix: &str,
) -> SequenceProposal {
    let refused = |why: &str| SequenceProposal::Refused(why.into());
    let Some(state) = state else {
        return refused("Habit replay is off.");
    };
    let Some(operations) = sequences::operations_of(reference) else {
        return refused("That is not a sequence reference.");
    };
    if operations.iter().any(|o| !action_habits::is_action(o)) {
        return refused("Only a sequence of an agent's own calls is replayed this way.");
    }
    let all_habits = src.habits();
    let (sequence, habits) = match src
        .sequences()
        .into_iter()
        .find(|s| s.operations == operations)
    {
        Some(sequence) => (sequence, all_habits),
        None => match slotted_chain(src, &operations, &all_habits) {
            Some(chain) => chain,
            None => return refused("No sequence of those steps has formed."),
        },
    };
    let usable: Vec<FormedHabit> = habits.into_iter().filter(|h| eligible(h, state)).collect();
    match propose_sequence(&sequence, &usable, id_prefix) {
        SequenceProposal::Proposed(tasks) => SequenceProposal::Proposed(
            tasks
                .into_iter()
                .enumerate()
                .map(|(i, mut task)| {
                    if let Some(body) = body_of(src, &operations[i]) {
                        task.objective = format!("{}. {}", body.describe(), task.objective);
                    }
                    task
                })
                .collect(),
        ),
        refused => refused,
    }
}

/// The `Habits` block an agent's prompt carries: the offers and the keeper's approved catalogue, or none.
pub fn habit_offer_text(
    src: &dyn MacroSource,
    state: Option<&ReplayLedgerState>,
    objective: &str,
    now_epoch_millis: i64,
) -> Option<String> {
    let habits = src.habits();
    let offer = offers::offer_text(&habits, &src.sequences(), objective, now_epoch_millis);
    let catalogue = state.and_then(|s| catalogue(s, &habits));
    let joined = [offer, catalogue]
        .into_iter()
        .flatten()
        .collect::<Vec<_>>()
        .join("\n");
    (!joined.trim().is_empty()).then_some(joined)
}

/// Whether the action habit `operation` asks before it replays (`MemoryRuntimeBridge.actionHabitNeedsApproval`): true when
/// any use handled something that looks like a credential. None when it is not an action habit nor has a body. A call a
/// slotted fold made has no habit of its own: it asks when its own arguments look like one, or any use of a call of its
/// frame handled one.
pub fn action_habit_needs_approval(src: &dyn MacroSource, operation: &str) -> Option<bool> {
    let habits = src.habits();
    if let Some(h) = habits.iter().find(|h| h.operation == operation) {
        return Some(action_habits::needs_approval(h));
    }
    let body = body_of(src, operation)?;
    let frame = frame_of(&body);
    Some(
        body.sensitive()
            || habits.iter().any(|h| {
                action_habits::is_action(&h.operation)
                    && action_habits::needs_approval(h)
                    && body_of(src, &h.operation).is_some_and(|b| frame_of(&b) == frame)
            }),
    )
}

/// One call an agent made, kept so it can be replayed (`recordAction`): its exact body goes to the
/// procedure sidecar of `workflow`, content-addressed, and a receipt makes the call one use of the habit
/// named by that address. A call that must not become a body (a CLI agent's own, or too large) is
/// banked as memory and nothing more: `Ok(false)`.
pub fn record_action(
    store: &mut SqlProcedureStore,
    project_id: &str,
    task_run_id: &str,
    action: &ActionRecord,
) -> Result<bool, StoreError> {
    let workflow = store.workflow_id.clone();
    let Some(body) = ActionBody::of(action) else {
        return Ok(false);
    };
    let Ok(artifact) = ProcedureArtifact::from_source(&workflow, &body.source()) else {
        return Ok(false);
    };
    let tail: String = artifact
        .digest
        .chars()
        .rev()
        .take(12)
        .collect::<Vec<_>>()
        .into_iter()
        .rev()
        .collect();
    let trace = action_habits::receipt(
        &workflow,
        project_id,
        &format!("action:{task_run_id}:{}:{tail}", action.started_at),
        &artifact.digest,
        action.is_error,
        action.finished_at,
        body.gated(),
        body.sensitive() || sensitive_text(&action.result_text),
    )?;
    store.add_missing(&ProcedureMutation {
        traces_to_add: vec![trace],
        artifacts_to_add: vec![artifact],
        ..Default::default()
    })?;
    Ok(true)
}

/// The id prefix of the tasks a habit adds after `task_id` in a live run (`HabitLiveFiring`).
pub fn fire_prefix(task_id: &str, reference: &str) -> String {
    format!(
        "{}{}-{}",
        cues::HABIT_TASK_PREFIX,
        safe_id_part(task_id),
        cues::ref_tag(reference)
    )
}

/// The id prefix of the tasks a launched habit's run holds (`HabitLaunching`).
pub fn launch_prefix(reference: &str) -> String {
    format!(
        "{}launch-{}",
        cues::HABIT_TASK_PREFIX,
        cues::ref_tag(reference)
    )
}

/// The operation of a habit step by its task name (`Habit: op` or `Habit step n of m: op`), else none.
pub fn habit_operation_of(name: &str) -> Option<String> {
    if name.starts_with("Habit: ") || name.starts_with("Habit step ") {
        let op = trim(name.split_once(": ").map_or(name, |(_, rest)| rest));
        (!is_blank(op)).then(|| op.to_string())
    } else {
        None
    }
}

/// One task of a proposal as it is added to a workflow: with its own human-approval task in front of it, or
/// without one.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct AddedStep {
    pub task: ProposedTask,
    /// The id of the human-approval task put right before it, or none.
    pub approval_task_id: Option<String>,
    /// The approval task's objective, when there is one.
    pub approval_objective: Option<String>,
}

/// Why [`add_proposed_tasks`] adds nothing. Its text is what the person is told.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum AddRefusal {
    Nothing,
    /// The proposed ids the workflow uses already.
    TakenIds(Vec<String>),
    RepeatedIds,
    /// The tasks to follow that the workflow does not have.
    UndefinedTasks(Vec<String>),
    /// The id of an approval task is in use.
    TakenApprovalId(String),
    InvalidGraph,
}

impl std::fmt::Display for AddRefusal {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Self::Nothing => f.write_str("There is nothing to add."),
            Self::TakenIds(ids) => write!(f, "Task ids already in use: {}", ids.join(", ")),
            Self::RepeatedIds => f.write_str("Proposed task ids repeat."),
            Self::UndefinedTasks(ids) => {
                write!(f, "Cannot follow undefined tasks: {}", ids.join(", "))
            }
            Self::TakenApprovalId(id) => write!(f, "Task id already in use: {id}"),
            Self::InvalidGraph => f.write_str("The workflow graph is not valid."),
        }
    }
}

impl std::error::Error for AddRefusal {}

/// `WorkflowCompositionService.addProposedTasks`'s decision: each proposed step gets its own human-approval
/// task right before it unless `unasked` answers for its habit's operation ([`unasked_operations`]: the habit
/// handled nothing that looks like a credential, or the keeper approved its continued use). A step the graph
/// rules say must sit behind an approval (a repository mutation, a declared effect, a chat post) keeps its
/// approval task either way: `graph_accepts` says whether a layout is valid, and when the skipping layout
/// is not, every step keeps its task. Ids already in use, a repeated id and a task to follow that does not
/// exist are refused.
pub fn add_proposed_tasks(
    taken_ids: &HashSet<String>,
    tasks: &[ProposedTask],
    connect_from: &[String],
    unasked: &dyn Fn(&str) -> bool,
    graph_accepts: &dyn Fn(&[AddedStep]) -> bool,
) -> Result<Vec<AddedStep>, AddRefusal> {
    if tasks.is_empty() {
        return Err(AddRefusal::Nothing);
    }
    let clashes: Vec<String> = tasks
        .iter()
        .map(|t| t.id.clone())
        .filter(|id| taken_ids.contains(id))
        .collect();
    if !clashes.is_empty() {
        return Err(AddRefusal::TakenIds(clashes));
    }
    let own: HashSet<&str> = tasks.iter().map(|t| t.id.as_str()).collect();
    if own.len() != tasks.len() {
        return Err(AddRefusal::RepeatedIds);
    }
    let missing: Vec<String> = connect_from
        .iter()
        .filter(|id| !taken_ids.contains(*id))
        .cloned()
        .collect();
    if !missing.is_empty() {
        return Err(AddRefusal::UndefinedTasks(missing));
    }
    let build = |skip_approved: bool| -> Result<Vec<AddedStep>, AddRefusal> {
        let mut added: Vec<AddedStep> = Vec::new();
        for (index, proposed) in tasks.iter().enumerate() {
            let mut task = proposed.clone();
            if index == 0 {
                for c in connect_from {
                    if !task.depends_on.contains(c) {
                        task.depends_on.push(c.clone());
                    }
                }
            }
            let gate_id = format!("{}-approval", task.id);
            let operation = habit_operation_of(&task.name);
            if skip_approved && operation.as_deref().is_some_and(unasked) {
                added.push(AddedStep {
                    task,
                    approval_task_id: None,
                    approval_objective: None,
                });
                continue;
            }
            if taken_ids.contains(&gate_id)
                || added.iter().any(|a| a.task.id == gate_id)
                || own.contains(gate_id.as_str())
            {
                return Err(AddRefusal::TakenApprovalId(gate_id));
            }
            let objective = format!(
                "A person approves before {} runs.{}",
                task.name,
                if operation.as_deref().is_some_and(unasked) {
                    " This kind of step always waits for you."
                } else if operation.is_some() {
                    " Approving also approves this habit's continued use: later reruns are added without asking again. Turn that off in the Habits panel."
                } else {
                    ""
                }
            );
            let mut gated = task;
            gated.depends_on = vec![gate_id.clone()];
            added.push(AddedStep {
                task: gated,
                approval_task_id: Some(gate_id),
                approval_objective: Some(objective),
            });
        }
        if graph_accepts(&added) {
            Ok(added)
        } else {
            Err(AddRefusal::InvalidGraph)
        }
    };
    let any_approved = tasks
        .iter()
        .any(|t| habit_operation_of(&t.name).as_deref().is_some_and(unasked));
    if !any_approved {
        return build(false);
    }
    build(true).or_else(|_| build(false))
}

/// The operations of `tasks` that replay without asking: every habit but an action habit that handled something that looks
/// like a credential, or cannot say (Kotlin `HabitApproval.unasked`). An executor habit's step carries only the values its
/// receipt may keep, none of them a credential.
pub fn unasked_operations(src: &dyn MacroSource, tasks: &[ProposedTask]) -> HashSet<String> {
    tasks
        .iter()
        .filter_map(|t| t.name.split_once(": ").map(|(_, op)| op.to_string()))
        .filter(|op| {
            !action_habits::is_action(op) || action_habit_needs_approval(src, op) == Some(false)
        })
        .collect()
}

/// What a launched macro's run holds (`HabitLaunching.plan`): the steps of the habit or sequence the event
/// recalled, and the name the run is given.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct LaunchPlan {
    pub steps: Vec<ProposedTask>,
    pub operations: String,
    pub objective: String,
    pub run_name: String,
}

/// Plans a launch of `reference` (a single habit's step, or a `seq:` chain): refused with the reason when
/// nothing could be proposed.
pub fn plan_launch(
    src: &dyn MacroSource,
    state: Option<&ReplayLedgerState>,
    reference: &str,
) -> Result<LaunchPlan, String> {
    let prefix = launch_prefix(reference);
    let steps: Vec<ProposedTask> = if sequences::operations_of(reference).is_some() {
        match habit_sequence_tasks(src, state, reference, &prefix) {
            SequenceProposal::Refused(why) => return Err(why),
            SequenceProposal::Proposed(tasks) => tasks,
        }
    } else {
        match habit_ref_task(src, state, reference, &prefix) {
            Proposal::Refused(why) => return Err(why),
            Proposal::Proposed(task) => vec![task],
        }
    };
    let operations: Vec<&str> = steps
        .iter()
        .map(|t| {
            t.name
                .split_once(": ")
                .map_or(t.name.as_str(), |(_, op)| op)
        })
        .collect();
    Ok(LaunchPlan {
        operations: operations.join(" then "),
        objective: steps[0].objective.clone(),
        run_name: take_chars(&steps[0].name, 80).to_string(),
        steps,
    })
}

/// The executor of a replay step: the external service that answers to the body at `address`.
pub fn replay_executor(address: &str) -> TaskExecutor {
    TaskExecutor::ExternalService {
        service: action_habits::SERVICE.into(),
        operation: Some(address.into()),
    }
}

#[cfg(test)]
mod tests;
