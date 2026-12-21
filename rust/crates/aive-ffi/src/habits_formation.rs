//! Habit formation and the offer across the boundary, slice 6 of `docs/RUST-MEMORY-SWITCHOVER.md` (second step): the habits a
//! workflow's receipts add up to, the sequences they repeat in, and the `Habits` block an offer puts in front of a model.
//!
//! Every call is **pure**: the receipts go in as the JSON bodies a procedure bank stores (`NativeProcedureStore::read`'s
//! `traces`), and the answer comes out as flat records (or text). Nothing is read from a file and nothing is recorded, so Kotlin
//! stays the owner of when to form and what to do with the result.
//!
//! The rule the owner set for a decline is the one `aive_memory::habits::formation` implements and the parity test pins: a decline
//! (a reviewer turning a use back, or the keeper declining the habit's approval task) **restarts the count** of verified uses and
//! uses since the decline; it never disqualifies a habit for good, and what was approved before it stays as
//! `verified_uses_before_decline`, history shown and not counted.
//!
//! Oracles: Kotlin `HabitFormation.form`, `HabitSequences.form`, `HabitOffers.offerText` and `HabitOffers.describe`;
//! `NativeCoreParityTest` keeps them equal.

use crate::FfiError;
use aive_memory::habits::formation::{
    executions, form, FormedHabit, HabitContrast, HabitEnvironment, HabitFlags, HabitOverride,
    HabitSettings, HabitSlot, HabitSlotValue,
};
use aive_memory::habits::offers;
use aive_memory::habits::sequences::{self, FormedSequence};
use aive_memory::habits::trace::{ProcedureParameterType, ProcedureTrace};

pub(crate) fn invalid(reason: impl std::fmt::Display) -> FfiError {
    FfiError::ProcedureInvalid {
        reason: reason.to_string(),
    }
}

fn count(n: usize) -> i32 {
    i32::try_from(n).unwrap_or(i32::MAX)
}

fn traces_of(bodies: &[String]) -> Result<Vec<ProcedureTrace>, FfiError> {
    bodies
        .iter()
        .map(|b| serde_json::from_str::<ProcedureTrace>(b).map_err(invalid))
        .collect()
}

/// Kotlin's `HabitSettings` init: both thresholds are at least 1 (`IllegalArgumentException` there, `ProcedureInvalid` here).
fn settings_of(offer_at_uses: i32, controlled_passes: i32) -> Result<HabitSettings, FfiError> {
    let at = usize::try_from(offer_at_uses).unwrap_or(0);
    let passes = usize::try_from(controlled_passes).unwrap_or(0);
    HabitSettings::new(at, passes).map_err(invalid)
}

fn kind_name(kind: ProcedureParameterType) -> String {
    match kind {
        ProcedureParameterType::Text => "Text",
        ProcedureParameterType::Integer => "Integer",
        ProcedureParameterType::Boolean => "Boolean",
        ProcedureParameterType::Path => "Path",
        ProcedureParameterType::Identifier => "Identifier",
    }
    .into()
}

/// One value a slot has taken (Kotlin `HabitSlotValue`).
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct HabitSlotValueRecord {
    pub value: String,
    pub count: i32,
    pub first_seen_at_epoch_millis: i64,
    pub last_seen_at_epoch_millis: i64,
}

/// A slot of a habit (Kotlin `HabitSlot`); `kind` is the `ProcedureParameterType` name.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct HabitSlotRecord {
    pub name: String,
    pub kind: String,
    pub values: Vec<HabitSlotValueRecord>,
}

/// The flags written about a habit (Kotlin `HabitFlags`); `newest` are the `ProcedureTraceFlag` JSON bodies.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct HabitFlagsRecord {
    pub used: i32,
    pub handled: i32,
    pub keeper: i32,
    pub newest: Vec<String>,
}

/// A repository a habit has been used in (Kotlin `HabitEnvironment`).
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct HabitEnvironmentRecord {
    pub name: String,
    pub uses: i32,
}

/// A contrast within one habit (Kotlin `HabitContrast`).
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct HabitContrastRecord {
    pub signature: String,
    pub completed: i32,
    pub turned_back: i32,
}

/// An override on a habit (Kotlin `HabitOverride`).
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct HabitOverrideRecord {
    pub author: String,
    pub text: String,
    pub alternative: String,
    pub alternative_operation: Option<String>,
    pub at_epoch_millis: i64,
    pub uses_since: i32,
    pub alternative_uses: Option<i32>,
    pub retired: bool,
}

/// A formed habit (Kotlin `FormedHabit`). `strength` is `Forming` or `Low`; `last_deliberation` is the
/// `ProcedureTraceDeliberation` JSON body.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct FormedHabitRecord {
    pub executor_kind: String,
    pub operation: String,
    pub uses: i32,
    pub completed_uses: i32,
    pub failed_uses: i32,
    pub verified_uses: i32,
    pub rejected_uses: i32,
    pub slots: Vec<HabitSlotRecord>,
    pub first_used_at_epoch_millis: i64,
    pub last_used_at_epoch_millis: i64,
    pub strength: String,
    pub recent_uses: i32,
    pub recent_failed_uses: i32,
    pub flags: HabitFlagsRecord,
    pub version: i32,
    pub earlier_uses: i32,
    pub open_contrasts: Vec<HabitContrastRecord>,
    pub contrasts_before_decline: Vec<HabitContrastRecord>,
    pub last_deliberation: Option<String>,
    pub habit_override: Option<HabitOverrideRecord>,
    pub environments: Vec<HabitEnvironmentRecord>,
    pub verified_uses_before_decline: i32,
    pub last_decline_at_epoch_millis: Option<i64>,
    pub keeper_declines: i32,
    pub uses_since_decline: i32,
}

/// A sequence of habits done in the same order across runs (Kotlin `FormedSequence`).
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct FormedSequenceRecord {
    pub operations: Vec<String>,
    pub runs: i32,
    pub clean_runs: i32,
    pub last_seen_at_epoch_millis: i64,
    pub offered: bool,
}

fn contrast(c: &HabitContrast) -> HabitContrastRecord {
    HabitContrastRecord {
        signature: c.signature.clone(),
        completed: count(c.completed),
        turned_back: count(c.turned_back),
    }
}

fn slot(s: &HabitSlot) -> HabitSlotRecord {
    HabitSlotRecord {
        name: s.name.clone(),
        kind: kind_name(s.kind),
        values: s.values.iter().map(slot_value).collect(),
    }
}

fn slot_value(v: &HabitSlotValue) -> HabitSlotValueRecord {
    HabitSlotValueRecord {
        value: v.value.clone(),
        count: count(v.count),
        first_seen_at_epoch_millis: v.first_seen_at_epoch_millis,
        last_seen_at_epoch_millis: v.last_seen_at_epoch_millis,
    }
}

fn flags(f: &HabitFlags) -> Result<HabitFlagsRecord, FfiError> {
    Ok(HabitFlagsRecord {
        used: count(f.used),
        handled: count(f.handled),
        keeper: count(f.keeper),
        newest: f
            .newest
            .iter()
            .map(|n| serde_json::to_string(n).map_err(invalid))
            .collect::<Result<_, _>>()?,
    })
}

fn habit_override(o: &HabitOverride) -> HabitOverrideRecord {
    HabitOverrideRecord {
        author: o.author.clone(),
        text: o.text.clone(),
        alternative: o.alternative.clone(),
        alternative_operation: o.alternative_operation.clone(),
        at_epoch_millis: o.at_epoch_millis,
        uses_since: count(o.uses_since),
        alternative_uses: o.alternative_uses.map(count),
        retired: o.retired,
    }
}

fn environment(e: &HabitEnvironment) -> HabitEnvironmentRecord {
    HabitEnvironmentRecord {
        name: e.name.clone(),
        uses: count(e.uses),
    }
}

pub(crate) fn habit(h: &FormedHabit) -> Result<FormedHabitRecord, FfiError> {
    Ok(FormedHabitRecord {
        executor_kind: h.executor_kind.clone(),
        operation: h.operation.clone(),
        uses: count(h.uses),
        completed_uses: count(h.completed_uses),
        failed_uses: count(h.failed_uses),
        verified_uses: count(h.verified_uses),
        rejected_uses: count(h.rejected_uses),
        slots: h.slots.iter().map(slot).collect(),
        first_used_at_epoch_millis: h.first_used_at_epoch_millis,
        last_used_at_epoch_millis: h.last_used_at_epoch_millis,
        strength: h.strength.name().into(),
        recent_uses: count(h.recent_uses),
        recent_failed_uses: count(h.recent_failed_uses),
        flags: flags(&h.flags)?,
        version: count(h.version),
        earlier_uses: count(h.earlier_uses),
        open_contrasts: h.open_contrasts.iter().map(contrast).collect(),
        contrasts_before_decline: h.contrasts_before_decline.iter().map(contrast).collect(),
        last_deliberation: h
            .last_deliberation
            .as_ref()
            .map(|d| serde_json::to_string(d).map_err(invalid))
            .transpose()?,
        habit_override: h.habit_override.as_ref().map(habit_override),
        environments: h.environments.iter().map(environment).collect(),
        verified_uses_before_decline: count(h.verified_uses_before_decline),
        last_decline_at_epoch_millis: h.last_decline_at_epoch_millis,
        keeper_declines: count(h.keeper_declines),
        uses_since_decline: count(h.uses_since_decline),
    })
}

pub(crate) fn sequence(s: &FormedSequence) -> FormedSequenceRecord {
    FormedSequenceRecord {
        operations: s.operations.clone(),
        runs: count(s.runs),
        clean_runs: count(s.clean_runs),
        last_seen_at_epoch_millis: s.last_seen_at_epoch_millis,
        offered: s.offered,
    }
}

/// The habits `traces` (the receipts' JSON bodies) add up to, most used first then by name: Kotlin `HabitFormation.form`.
/// A decline restarts the count; see the module doc. A body that is not a receipt, or a threshold under 1, is
/// `FfiError::ProcedureInvalid`.
#[uniffi::export]
pub fn habits_form(
    traces: Vec<String>,
    offer_at_uses: i32,
    controlled_passes_to_consolidate: i32,
) -> Result<Vec<FormedHabitRecord>, FfiError> {
    let settings = settings_of(offer_at_uses, controlled_passes_to_consolidate)?;
    form(&traces_of(&traces)?, settings)
        .iter()
        .map(habit)
        .collect()
}

/// The sequences `traces` repeat in, Kotlin `HabitSequences.form`.
#[uniffi::export]
pub fn habit_sequences_form(
    traces: Vec<String>,
    offer_at_uses: i32,
    controlled_passes_to_consolidate: i32,
) -> Result<Vec<FormedSequenceRecord>, FfiError> {
    let settings = settings_of(offer_at_uses, controlled_passes_to_consolidate)?;
    Ok(sequences::form(&traces_of(&traces)?, settings)
        .iter()
        .map(sequence)
        .collect())
}

/// What a call is a call of: the frame of the body its operation names (Kotlin `SlottedActionBody.frameOf`: the tool and the argument names). Kotlin
/// reads the body from the sidecar; an operation with no entry is a call whose body is not known.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct OperationFrame {
    pub operation: String,
    pub frame: String,
}

/// A multi-step macro whose steps are frames, not exact calls: the same frames in the same order in several runs, whatever the arguments
/// were, at least one step taking more than one exact call (`aive_memory::habits::sequences::SlottedSequence`). A chain of exactly repeated
/// calls is a [`FormedSequenceRecord`]. The observed order only; nothing says one step caused the next.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct SlottedSequenceRecord {
    pub frames: Vec<String>,
    pub runs: i32,
    pub clean_runs: i32,
    pub last_seen_at: i64,
}

/// The slotted sequences `traces` repeat in, given the frame of each action operation (`habit_sequences_form`'s receipts, the same thresholds).
/// No Kotlin counterpart exists: this is new capability, tested in Rust and by `NativeCoreParityTest` against the plain sequence rule.
#[uniffi::export]
pub fn habit_slotted_sequences_form(
    traces: Vec<String>,
    frames: Vec<OperationFrame>,
    offer_at_uses: i32,
    controlled_passes_to_consolidate: i32,
) -> Result<Vec<SlottedSequenceRecord>, FfiError> {
    let settings = settings_of(offer_at_uses, controlled_passes_to_consolidate)?;
    let by_operation: std::collections::HashMap<String, String> =
        frames.into_iter().map(|f| (f.operation, f.frame)).collect();
    let list = executions(&traces_of(&traces)?);
    Ok(
        sequences::form_slotted(&list, &|op| by_operation.get(op).cloned(), settings)
            .into_iter()
            .map(|s| SlottedSequenceRecord {
                frames: s.frames,
                runs: count(s.runs),
                clean_runs: count(s.clean_runs),
                last_seen_at: s.last_seen_at_epoch_millis,
            })
            .collect(),
    )
}

/// The `Habits` block for a task whose objective is `objective`: the offered habits that match it, then the offered sequences,
/// or `None` when there is nothing to offer. Kotlin `HabitOffers.offerText` over `HabitFormation.form` and `HabitSequences.form`
/// of the same receipts. The text states facts and never tells the reader what to do.
#[uniffi::export]
pub fn habit_offer_text(
    traces: Vec<String>,
    offer_at_uses: i32,
    controlled_passes_to_consolidate: i32,
    objective: String,
    now_epoch_millis: i64,
) -> Result<Option<String>, FfiError> {
    let settings = settings_of(offer_at_uses, controlled_passes_to_consolidate)?;
    let traces = traces_of(&traces)?;
    let habits = form(&traces, settings);
    let sequences = sequences::form(&traces, settings);
    Ok(offers::offer_text(
        &habits,
        &sequences,
        &objective,
        now_epoch_millis,
    ))
}

/// Each formed habit as the facts its offer states, in `habits_form`'s order: Kotlin `HabitOffers.describe`.
#[uniffi::export]
pub fn habit_descriptions(
    traces: Vec<String>,
    offer_at_uses: i32,
    controlled_passes_to_consolidate: i32,
    now_epoch_millis: i64,
) -> Result<Vec<String>, FfiError> {
    let settings = settings_of(offer_at_uses, controlled_passes_to_consolidate)?;
    Ok(form(&traces_of(&traces)?, settings)
        .iter()
        .map(|h| offers::describe(h, now_epoch_millis))
        .collect())
}

#[cfg(test)]
mod tests {
    use super::*;
    use aive_memory::habits::trace::{
        ProcedureTraceOutcome, ProcedureTracePhase, ProcedureTraceVerification,
    };

    const CI: &str = "github-action:ci.yml";

    fn receipt(run: &str, at: i64) -> ProcedureTrace {
        let mut t = ProcedureTrace::new(
            run,
            "project",
            &format!("tr-{run}"),
            "build",
            ProcedureTracePhase::Reconcile,
            "GitHubAction",
            ProcedureTraceOutcome::Completed,
            at,
        );
        t.operation = Some(CI.into());
        t
    }

    fn verified(run: &str, at: i64, v: ProcedureTraceVerification) -> ProcedureTrace {
        let mut t = receipt(run, at);
        t.phase = ProcedureTracePhase::Verification;
        t.verification = v;
        t
    }

    fn bodies(traces: &[ProcedureTrace]) -> Vec<String> {
        traces
            .iter()
            .map(|t| serde_json::to_string(t).unwrap())
            .collect()
    }

    fn three_uses() -> Vec<ProcedureTrace> {
        vec![receipt("a", 10), receipt("b", 20), receipt("c", 30)]
    }

    #[test]
    fn three_finished_uses_form_an_offered_habit() {
        let habits = habits_form(bodies(&three_uses()), 3, 3).unwrap();
        assert_eq!(habits.len(), 1);
        let h = &habits[0];
        assert_eq!(h.operation, CI);
        assert_eq!((h.uses, h.completed_uses, h.failed_uses), (3, 3, 0));
        assert_eq!(h.strength, "Low");
        assert_eq!(h.first_used_at_epoch_millis, 10);
        assert_eq!(h.last_used_at_epoch_millis, 30);
        let two = habits_form(bodies(&three_uses()[..2]), 3, 3).unwrap();
        assert_eq!(two[0].strength, "Forming");
    }

    #[test]
    fn records_match_the_core_habit_field_for_field() {
        let mut traces = three_uses();
        traces.push(verified("a", 40, ProcedureTraceVerification::Verified));
        let core = form(&traces, HabitSettings::default());
        let records = habits_form(bodies(&traces), 3, 3).unwrap();
        assert_eq!(records.len(), core.len());
        assert_eq!(records[0].verified_uses, count(core[0].verified_uses));
        assert_eq!(records[0], habit(&core[0]).unwrap());
    }

    #[test]
    fn a_decline_restarts_the_count_and_does_not_disqualify() {
        let mut traces = three_uses();
        traces.push(verified("a", 40, ProcedureTraceVerification::Verified));
        traces.push(verified("b", 41, ProcedureTraceVerification::Verified));
        let before = habits_form(bodies(&traces), 3, 3).unwrap();
        assert_eq!(before[0].verified_uses, 2);
        assert_eq!(before[0].last_decline_at_epoch_millis, None);
        // A reviewer turns "c" back.
        traces.push(verified("c", 50, ProcedureTraceVerification::Rejected));
        let after = habits_form(bodies(&traces), 3, 3).unwrap();
        let h = &after[0];
        assert_eq!(h.verified_uses, 0, "the count restarted");
        assert_eq!(
            h.verified_uses_before_decline, 2,
            "what was approved stays as history"
        );
        assert_eq!(h.rejected_uses, 1);
        assert_eq!(h.last_decline_at_epoch_millis, Some(50));
        assert_eq!(h.strength, "Low", "a decline never disqualifies for good");
        // New uses after the decline count again, from zero.
        traces.push(receipt("d", 60));
        traces.push(verified("d", 61, ProcedureTraceVerification::Verified));
        let again = habits_form(bodies(&traces), 3, 3).unwrap();
        assert_eq!(again[0].verified_uses, 1);
        assert_eq!(again[0].uses_since_decline, 1);
    }

    #[test]
    fn an_offer_names_the_habit_whose_cue_the_task_uses_and_nothing_else() {
        let text = habit_offer_text(bodies(&three_uses()), 3, 3, "run the ci checks".into(), 100)
            .unwrap()
            .expect("a matching offered habit is offered");
        assert!(text.contains(CI), "{text}");
        assert!(
            habit_offer_text(bodies(&three_uses()), 3, 3, "paint a fence".into(), 100)
                .unwrap()
                .is_none()
        );
        // Still forming: never offered.
        assert!(
            habit_offer_text(bodies(&three_uses()[..2]), 3, 3, "run the ci".into(), 100)
                .unwrap()
                .is_none()
        );
    }

    #[test]
    fn descriptions_follow_the_order_of_the_habits() {
        let d = habit_descriptions(bodies(&three_uses()), 3, 3, 100).unwrap();
        let core = form(&three_uses(), HabitSettings::default());
        assert_eq!(d, vec![offers::describe(&core[0], 100)]);
    }

    #[test]
    fn sequences_repeat_across_runs() {
        let mut traces = Vec::new();
        for (i, run) in ["r1", "r2", "r3"].into_iter().enumerate() {
            let at = (i as i64) * 100;
            let mut a = receipt(run, at + 1);
            a.task_run_id = format!("{run}-a");
            let mut b = receipt(run, at + 2);
            b.task_run_id = format!("{run}-b");
            b.operation = Some("github-action:deploy.yml".into());
            traces.push(a);
            traces.push(b);
        }
        let seqs = habit_sequences_form(bodies(&traces), 3, 3).unwrap();
        assert_eq!(seqs.len(), 1);
        assert_eq!(seqs[0].operations, vec![CI, "github-action:deploy.yml"]);
        assert_eq!(seqs[0].runs, 3);
    }

    #[test]
    fn calls_of_one_frame_in_one_order_form_a_slotted_sequence() {
        let mut traces = Vec::new();
        let mut frames = Vec::new();
        for (i, run) in ["r1", "r2", "r3"].into_iter().enumerate() {
            let at = (i as i64) * 100;
            let mut a = receipt(run, at + 1);
            a.task_run_id = format!("{run}-a");
            a.operation = Some(format!("mcp:search/find@{i}"));
            let mut b = receipt(run, at + 2);
            b.task_run_id = format!("{run}-b");
            b.operation = Some(format!("mcp:issues/open@{i}"));
            frames.push(OperationFrame {
                operation: format!("mcp:search/find@{i}"),
                frame: "find".into(),
            });
            frames.push(OperationFrame {
                operation: format!("mcp:issues/open@{i}"),
                frame: "open".into(),
            });
            traces.push(a);
            traces.push(b);
        }
        let slotted = habit_slotted_sequences_form(bodies(&traces), frames.clone(), 3, 3).unwrap();
        assert_eq!(slotted.len(), 1, "{slotted:?}");
        assert_eq!(slotted[0].frames, vec!["find", "open"]);
        assert_eq!(slotted[0].runs, 3);
        // No exact call repeated, so the plain rule forms nothing.
        assert!(habit_sequences_form(bodies(&traces), 3, 3)
            .unwrap()
            .is_empty());
        // An operation whose body is not known stands for no frame: no window holding it is formed.
        let unknown = habit_slotted_sequences_form(bodies(&traces), vec![], 3, 3).unwrap();
        assert!(unknown.is_empty());
        assert!(matches!(
            habit_slotted_sequences_form(vec![], frames, 0, 3),
            Err(FfiError::ProcedureInvalid { .. })
        ));
    }

    #[test]
    fn a_threshold_under_one_or_a_bad_body_is_invalid() {
        assert!(matches!(
            habits_form(vec![], 0, 3),
            Err(FfiError::ProcedureInvalid { .. })
        ));
        assert!(matches!(
            habits_form(vec![], 3, -1),
            Err(FfiError::ProcedureInvalid { .. })
        ));
        assert!(matches!(
            habits_form(vec!["{}".into()], 3, 3),
            Err(FfiError::ProcedureInvalid { .. })
        ));
        assert!(habits_form(vec![], 1, 1).unwrap().is_empty());
    }

    /// The history `NativeCoreParityTest` feeds both implementations (same shape): several habits, a decline, a sequence.
    #[test]
    fn the_parity_history_forms_what_the_kotlin_test_assumes() {
        let mut traces = Vec::new();
        for (i, branch) in ["main", "main", "dev", "main", "release"]
            .iter()
            .enumerate()
        {
            let mut t = receipt(&format!("r{i}"), 10 * (i as i64 + 1));
            if i == 2 {
                t.outcome = ProcedureTraceOutcome::Failed;
            }
            t.slots = vec![aive_memory::habits::trace::ProcedureTraceSlot::new(
                "branch",
                ProcedureParameterType::Identifier,
                branch,
            )
            .unwrap()];
            traces.push(t);
        }
        traces.push(verified("r0", 100, ProcedureTraceVerification::Verified));
        traces.push(verified("r1", 101, ProcedureTraceVerification::Verified));
        traces.push(verified("r3", 102, ProcedureTraceVerification::Rejected));
        let mut gate = verified("gate", 103, ProcedureTraceVerification::Rejected);
        gate.executor_kind = "HumanApproval".into();
        traces.push(gate);
        for (i, run) in ["d0", "d1", "d2"].iter().enumerate() {
            let mut t = receipt(run, 140 + i as i64);
            t.operation = Some("github-action:deploy.yml".into());
            traces.push(t);
        }
        for (i, run) in ["s0", "s1", "s2"].iter().enumerate() {
            let mut a = receipt(run, 200 + 10 * i as i64);
            a.task_run_id = format!("{run}-a");
            a.operation = Some("github-action:lint.yml".into());
            let mut b = receipt(run, 201 + 10 * i as i64);
            b.task_run_id = format!("{run}-b");
            b.operation = Some("github-action:package.yml".into());
            traces.push(a);
            traces.push(b);
        }
        let habits = habits_form(bodies(&traces), 3, 3).unwrap();
        assert!(habits.len() >= 3, "{}", habits.len());
        let ci = habits.iter().find(|h| h.operation == CI).unwrap();
        assert_eq!(ci.keeper_declines, 1);
        assert_eq!(ci.verified_uses, 0);
        assert_eq!(ci.verified_uses_before_decline, 2);
        let offered = [
            "run the ci checks",
            "deploy to production",
            "lint and package it",
            "paint a fence",
            "",
        ]
        .iter()
        .filter(|o| {
            habit_offer_text(bodies(&traces), 3, 3, o.to_string(), 10_000)
                .unwrap()
                .is_some()
        })
        .count();
        assert!(offered >= 2, "{offered}");
    }
}
