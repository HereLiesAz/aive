//! The habit logic that reads formed values rather than receipts, across the boundary:
//! whether a habit is eligible to be proposed as a step, the stand-in habit of a slotted fold, which habits and sequences an
//! objective names, the counts the Habits panel shows, the `seq:` reference format, a body's frame, and an action body read back as its
//! fields. Every call is pure: values in (the flat records `habits_formation` hands out), answers out.
//!
//! Oracles that were Kotlin: `HabitStepReplay.eligible`, `ActionHabits.aggregate`, `HabitOffers.select`, `selectSequences`, `cuesOf` and
//! `stats`, `HabitSequences.refOf` and `operationsOf`, `SlottedActionBody.frameOf` and `ActionBody.parse`.

use crate::habits_formation::{
    habit, invalid, FormedHabitRecord, FormedSequenceRecord, HabitContrastRecord,
    HabitEnvironmentRecord, HabitOverrideRecord, HabitSlotRecord, HabitSlotValueRecord,
};
use crate::FfiError;
use aive_memory::habits::action::{action_habits, frame_of, ActionBody};
use aive_memory::habits::caution;
use aive_memory::habits::formation::{
    FormedHabit, HabitContrast, HabitEnvironment, HabitFlags, HabitOverride, HabitSlot,
    HabitSlotValue, HabitStrength,
};
use aive_memory::habits::offers;
use aive_memory::habits::replay::{eligible, ReplayLedgerState};
use aive_memory::habits::sequences::{self, FormedSequence};
use aive_memory::habits::trace::ProcedureParameterType;

fn size(n: i32) -> usize {
    usize::try_from(n).unwrap_or(0)
}

fn kind_of(name: &str) -> Result<ProcedureParameterType, FfiError> {
    Ok(match name {
        "Text" => ProcedureParameterType::Text,
        "Integer" => ProcedureParameterType::Integer,
        "Boolean" => ProcedureParameterType::Boolean,
        "Path" => ProcedureParameterType::Path,
        "Identifier" => ProcedureParameterType::Identifier,
        other => return Err(invalid(format!("unknown slot type {other}"))),
    })
}

fn contrast_of(c: &HabitContrastRecord) -> HabitContrast {
    HabitContrast {
        signature: c.signature.clone(),
        completed: size(c.completed),
        turned_back: size(c.turned_back),
    }
}

fn slot_value_of(v: &HabitSlotValueRecord) -> HabitSlotValue {
    HabitSlotValue {
        value: v.value.clone(),
        count: size(v.count),
        first_seen_at_epoch_millis: v.first_seen_at_epoch_millis,
        last_seen_at_epoch_millis: v.last_seen_at_epoch_millis,
    }
}

fn slot_of(s: &HabitSlotRecord) -> Result<HabitSlot, FfiError> {
    Ok(HabitSlot {
        name: s.name.clone(),
        kind: kind_of(&s.kind)?,
        values: s.values.iter().map(slot_value_of).collect(),
    })
}

fn override_of(o: &HabitOverrideRecord) -> HabitOverride {
    HabitOverride {
        author: o.author.clone(),
        text: o.text.clone(),
        alternative: o.alternative.clone(),
        alternative_operation: o.alternative_operation.clone(),
        at_epoch_millis: o.at_epoch_millis,
        uses_since: size(o.uses_since),
        alternative_uses: o.alternative_uses.map(size),
        alternative_completed_uses: o.alternative_completed_uses.map(size),
    }
}

fn environment_of(e: &HabitEnvironmentRecord) -> HabitEnvironment {
    HabitEnvironment {
        name: e.name.clone(),
        uses: size(e.uses),
    }
}

/// The habit a [`FormedHabitRecord`] describes (the inverse of what `habits_formation` hands out).
pub(crate) fn habit_of(r: &FormedHabitRecord) -> Result<FormedHabit, FfiError> {
    Ok(FormedHabit {
        executor_kind: r.executor_kind.clone(),
        operation: r.operation.clone(),
        uses: size(r.uses),
        completed_uses: size(r.completed_uses),
        failed_uses: size(r.failed_uses),
        verified_uses: size(r.verified_uses),
        rejected_uses: size(r.rejected_uses),
        slots: r.slots.iter().map(slot_of).collect::<Result<_, _>>()?,
        first_used_at_epoch_millis: r.first_used_at_epoch_millis,
        last_used_at_epoch_millis: r.last_used_at_epoch_millis,
        strength: match r.strength.as_str() {
            "Forming" => HabitStrength::Forming,
            "Low" => HabitStrength::Low,
            other => return Err(invalid(format!("unknown strength {other}"))),
        },
        recent_uses: size(r.recent_uses),
        recent_failed_uses: size(r.recent_failed_uses),
        flags: HabitFlags {
            used: size(r.flags.used),
            handled: size(r.flags.handled),
            keeper: size(r.flags.keeper),
            newest: r
                .flags
                .newest
                .iter()
                .map(|n| serde_json::from_str(n).map_err(invalid))
                .collect::<Result<_, _>>()?,
        },
        open_contrasts: r.open_contrasts.iter().map(contrast_of).collect(),
        contrasts_before_decline: r.contrasts_before_decline.iter().map(contrast_of).collect(),
        last_deliberation: r
            .last_deliberation
            .as_deref()
            .map(|d| serde_json::from_str(d).map_err(invalid))
            .transpose()?,
        habit_override: r.habit_override.as_ref().map(override_of),
        environments: r.environments.iter().map(environment_of).collect(),
        verified_uses_before_decline: size(r.verified_uses_before_decline),
        last_decline_at_epoch_millis: r.last_decline_at_epoch_millis,
        keeper_declines: size(r.keeper_declines),
        uses_since_decline: size(r.uses_since_decline),
    })
}

fn sequence_of(r: &FormedSequenceRecord) -> FormedSequence {
    FormedSequence {
        operations: r.operations.clone(),
        runs: size(r.runs),
        clean_runs: size(r.clean_runs),
        last_seen_at_epoch_millis: r.last_seen_at_epoch_millis,
        offered: r.offered,
    }
}

fn habits_of(records: &[FormedHabitRecord]) -> Result<Vec<FormedHabit>, FfiError> {
    records.iter().map(habit_of).collect()
}

/// The ledger state a caller hands in. What cannot be read is an error, never an empty ledger: the keeper's bounds are in it.
pub(crate) fn ledger_state(state: Option<&str>) -> Result<ReplayLedgerState, FfiError> {
    state.map_or_else(
        || Ok(ReplayLedgerState::default()),
        |t| serde_json::from_str(t).map_err(invalid),
    )
}

/// For each habit, whether the ledger lets a task propose it as a step (Kotlin `HabitStepReplay.eligible`): offered, enough approved uses
/// since the last decline, no recent failure, no open contrast, not placed on another node, and the keeper's bounds
/// permit it. `ledger` is the ledger's state
/// (`NativeReplayLedger::state`; none: nothing bounded or approved). A state that cannot be read is an error, never "no bounds".
#[uniffi::export]
pub fn habit_values_eligible(
    habits: Vec<FormedHabitRecord>,
    ledger: Option<String>,
) -> Result<Vec<bool>, FfiError> {
    let state = ledger_state(ledger.as_deref())?;
    Ok(habits_of(&habits)?
        .iter()
        .map(|h| eligible(h, &state))
        .collect())
}

/// The habit that stands for a slotted fold (Kotlin `ActionHabits.aggregate`): `members` added up under `operation`.
#[uniffi::export]
pub fn habit_values_aggregate(
    members: Vec<FormedHabitRecord>,
    operation: String,
) -> Result<FormedHabitRecord, FfiError> {
    habit(&action_habits::aggregate(&habits_of(&members)?, &operation))
}

/// One habit an objective names: its position in the list given, and the words of its operation the task also uses.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct HabitOfferRecord {
    pub index: i32,
    pub matched_cues: Vec<String>,
}

/// The offered habits whose cue appears in `objective`, most matched first then most used (Kotlin `HabitOffers.select`).
#[uniffi::export]
pub fn habit_values_select(
    habits: Vec<FormedHabitRecord>,
    objective: String,
) -> Result<Vec<HabitOfferRecord>, FfiError> {
    let formed = habits_of(&habits)?;
    Ok(offers::select(&formed, &objective)
        .into_iter()
        .map(|o| HabitOfferRecord {
            index: formed
                .iter()
                .position(|h| std::ptr::eq(h, o.habit))
                .map_or(0, |i| i as i32),
            matched_cues: o.matched_cues,
        })
        .collect())
}

/// The positions (in `sequences`) of the sequences whose first step the objective names (Kotlin `HabitOffers.selectSequences`).
#[uniffi::export]
pub fn habit_values_select_sequences(
    sequences: Vec<FormedSequenceRecord>,
    objective: String,
) -> Vec<i32> {
    let formed: Vec<FormedSequence> = sequences.iter().map(sequence_of).collect();
    offers::select_sequences(&formed, &objective)
        .into_iter()
        .filter_map(|s| {
            formed
                .iter()
                .position(|f| std::ptr::eq(f, s))
                .map(|i| i as i32)
        })
        .collect()
}

/// A habit's cue: the plain words of its operation (Kotlin `HabitOffers.cuesOf`).
#[uniffi::export]
pub fn habit_values_cues_of(operation: String) -> Vec<String> {
    offers::cues_of(&operation)
}

/// What the habits add up to, as counts only (Kotlin `HabitOffers.Stats`).
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct HabitStatsRecord {
    pub habits: i32,
    pub offered: i32,
    pub uses: i32,
    pub failed_uses: i32,
    pub flags_used: i32,
    pub flags_handled: i32,
    pub flags_keeper: i32,
    pub open_contrasts_unanswered: i32,
    /// Habits with an override written about them.
    pub overrides: i32,
    pub sequences: i32,
}

/// The counts the Habits panel shows (Kotlin `HabitOffers.stats`).
#[uniffi::export]
pub fn habit_values_stats(
    habits: Vec<FormedHabitRecord>,
    sequences: Vec<FormedSequenceRecord>,
) -> Result<HabitStatsRecord, FfiError> {
    let s = offers::stats(
        &habits_of(&habits)?,
        &sequences.iter().map(sequence_of).collect::<Vec<_>>(),
    );
    let n = |v: usize| i32::try_from(v).unwrap_or(i32::MAX);
    Ok(HabitStatsRecord {
        habits: n(s.habits),
        offered: n(s.offered),
        uses: n(s.uses),
        failed_uses: n(s.failed_uses),
        flags_used: n(s.flags_used),
        flags_handled: n(s.flags_handled),
        flags_keeper: n(s.flags_keeper),
        open_contrasts_unanswered: n(s.open_contrasts_unanswered),
        overrides: n(s.overrides),
        sequences: n(s.sequences),
    })
}

/// The reference of a sequence of action habits an event recalled (`seq:<op>><op>...`; Kotlin `HabitSequences.refOf`).
#[uniffi::export]
pub fn habit_values_sequence_ref(operations: Vec<String>) -> String {
    sequences::ref_of(&operations)
}

/// The operations a sequence reference names, in order, or none when it is not one (Kotlin `HabitSequences.operationsOf`).
#[uniffi::export]
pub fn habit_values_sequence_operations(reference: String) -> Option<Vec<String>> {
    sequences::operations_of(&reference)
}

/// An action body read back as its fields: what the executor and the approval task use.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct ActionBodyFieldsRecord {
    pub operation: String,
    /// The arguments, a JSON object, keys sorted at every level.
    pub args: String,
    /// The `ActionGate` name.
    pub gate: String,
    pub effect_hint: bool,
    /// The body's one canonical text and its sidecar address (none when over one artifact).
    pub source: String,
    pub address: Option<String>,
    pub gated: bool,
    /// Whether the arguments hold something that looks like a credential.
    pub sensitive: bool,
    pub description: String,
    /// What the body is a call of: the tool and the argument names (Kotlin `SlottedActionBody.frameOf`).
    pub frame: String,
}

/// The body stored as `source`, as its fields, or none when it is not exactly one (Kotlin `ActionBody.parse`).
#[uniffi::export]
pub fn action_body_fields(source: String) -> Option<ActionBodyFieldsRecord> {
    let body = ActionBody::parse(&source)?;
    Some(ActionBodyFieldsRecord {
        operation: body.operation.clone(),
        args: body.args.canonical().to_string(),
        gate: body.gate.name().into(),
        effect_hint: body.effect_hint,
        source: body.source(),
        address: body.address(),
        gated: body.gated(),
        sensitive: body.sensitive(),
        description: body.describe(),
        frame: frame_of(&body),
    })
}

/// The sentences of `text` that warn about the work the words `cues` name, word for word.
#[uniffi::export]
pub fn caution_recognize(text: String, cues: Vec<String>) -> Vec<String> {
    caution::recognize(&text, &cues)
}

/// The sentences about that work [`caution_recognize`] did not keep: what a clerk may be asked about.
#[uniffi::export]
pub fn caution_candidates(text: String, cues: Vec<String>) -> Vec<String> {
    caution::candidates(&text, &cues)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::habits_formation::{HabitFlagsRecord, HabitSlotRecord};

    fn record(operation: &str, uses: i32, verified: i32) -> FormedHabitRecord {
        FormedHabitRecord {
            executor_kind: "GitHubAction".into(),
            operation: operation.into(),
            uses,
            completed_uses: uses,
            failed_uses: 0,
            verified_uses: verified,
            rejected_uses: 0,
            slots: vec![HabitSlotRecord {
                name: "ref".into(),
                kind: "Identifier".into(),
                values: Vec::new(),
            }],
            first_used_at_epoch_millis: 1,
            last_used_at_epoch_millis: 2,
            strength: if uses >= 3 { "Low" } else { "Forming" }.into(),
            recent_uses: uses.min(3),
            recent_failed_uses: 0,
            flags: HabitFlagsRecord {
                used: 0,
                handled: 0,
                keeper: 0,
                newest: Vec::new(),
            },
            open_contrasts: Vec::new(),
            contrasts_before_decline: Vec::new(),
            last_deliberation: None,
            habit_override: None,
            environments: Vec::new(),
            verified_uses_before_decline: 0,
            last_decline_at_epoch_millis: None,
            keeper_declines: 0,
            uses_since_decline: uses,
        }
    }

    #[test]
    fn a_record_survives_the_round_trip() {
        let r = record("github-action:ci.yml", 4, 3);
        assert_eq!(habit(&habit_of(&r).unwrap()).unwrap(), r);
    }

    #[test]
    fn eligibility_reads_the_counts_and_the_ledger_bounds() {
        let habits = vec![
            record("github-action:ci.yml", 4, 3),
            record("github-action:ci.yml", 4, 2),
            record("github-action:x.yml", 2, 2),
        ];
        assert_eq!(
            habit_values_eligible(habits.clone(), None).unwrap(),
            vec![true, false, false]
        );
        let bounded = |bounds: &str| {
            let state = format!(r#"{{"operationBounds":{{"github-action:ci.yml":{bounds}}}}}"#);
            habit_values_eligible(habits[..1].to_vec(), Some(state))
        };
        // A bound that forbids the step's side effect, or its executor, or every executor, keeps the habit off.
        for forbids in [
            r#"{"maxSideEffect":"Reversible"}"#,
            r#"{"allowedExecutorKinds":["Deployment"]}"#,
            r#"{"allowedExecutorKinds":[]}"#,
        ] {
            assert_eq!(bounded(forbids).unwrap(), vec![false], "{forbids}");
        }
        for permits in [
            r#"{"maxSideEffect":"Privileged"}"#,
            r#"{"allowedExecutorKinds":["GitHubAction"]}"#,
        ] {
            assert_eq!(bounded(permits).unwrap(), vec![true], "{permits}");
        }
        // A ledger that cannot be read does not mean there are no bounds.
        for unreadable in ["{", r#"{"operationBound":{}}"#] {
            assert!(matches!(
                habit_values_eligible(habits[..1].to_vec(), Some(unreadable.into())),
                Err(FfiError::ProcedureInvalid { .. })
            ));
        }
    }

    #[test]
    fn the_stand_in_sums_its_members_and_is_eligible_on_their_sum_only() {
        let member = |uses| {
            let mut r = record("service:mcp-action:sha256:aaaa", uses, 0);
            r.executor_kind = "McpAction".into();
            r.uses_since_decline = uses;
            r
        };
        let op = format!("service:mcp-action:sha256:{}", "b".repeat(64));
        let stand = habit_values_aggregate(vec![member(1), member(2)], op.clone()).unwrap();
        assert_eq!((stand.uses, stand.operation.as_str()), (3, op.as_str()));
        assert_eq!(
            habit_values_eligible(vec![stand], None).unwrap(),
            vec![true]
        );
        let few = habit_values_aggregate(vec![member(1), member(1)], op).unwrap();
        assert_eq!(habit_values_eligible(vec![few], None).unwrap(), vec![false]);
    }

    #[test]
    fn an_objective_names_the_offered_habits_by_their_cues() {
        let habits = vec![
            record("github-action:ci.yml", 5, 3),
            record("github-action:release.yml", 5, 3),
            record("github-action:ci-fast.yml", 2, 0),
        ];
        let picked = habit_values_select(habits, "Run CI on main".into()).unwrap();
        assert_eq!(
            picked,
            vec![HabitOfferRecord {
                index: 0,
                matched_cues: vec!["ci".into()]
            }]
        );
        assert_eq!(
            habit_values_cues_of("github-action:ci-v2.yml".into()),
            vec!["ci".to_string(), "v2".to_string()]
        );
    }

    #[test]
    fn sequences_are_picked_by_their_first_step_and_referenced_by_name() {
        let seq = |ops: &[&str]| FormedSequenceRecord {
            operations: ops.iter().map(|s| s.to_string()).collect(),
            runs: 3,
            clean_runs: 3,
            last_seen_at_epoch_millis: 1,
            offered: true,
        };
        let picked = habit_values_select_sequences(
            vec![
                seq(&["github-action:lint.yml", "github-action:package.yml"]),
                seq(&["github-action:other.yml", "github-action:x.yml"]),
            ],
            "run the lint".into(),
        );
        assert_eq!(picked, vec![0]);
        let r = habit_values_sequence_ref(vec!["a:b".into(), "c:d".into()]);
        assert_eq!(r, "seq:a:b>c:d");
        assert_eq!(
            habit_values_sequence_operations(r),
            Some(vec!["a:b".to_string(), "c:d".to_string()])
        );
        assert_eq!(habit_values_sequence_operations("seq:only".into()), None);
        assert_eq!(habit_values_sequence_operations("proc:x@1".into()), None);
    }

    #[test]
    fn the_stats_are_counts_of_what_the_habits_add_up_to() {
        let s = habit_values_stats(
            vec![
                record("github-action:ci.yml", 4, 3),
                record("github-action:x.yml", 1, 0),
            ],
            Vec::new(),
        )
        .unwrap();
        assert_eq!((s.habits, s.offered, s.uses, s.sequences), (2, 1, 5, 0));
    }

    #[test]
    fn a_body_reads_back_as_its_fields() {
        let source = r#"{"operation":"mcp:srv/search","args":{"query":"x","limit":5},"gate":"McpConsentRun","effectHint":true}"#;
        let f = action_body_fields(source.into()).unwrap();
        assert_eq!(
            (
                f.operation.as_str(),
                f.gate.as_str(),
                f.effect_hint,
                f.gated,
                f.sensitive
            ),
            ("mcp:srv/search", "McpConsentRun", true, true, false)
        );
        assert_eq!(f.args, r#"{"limit":5,"query":"x"}"#);
        assert_eq!(f.frame, "mcp:srv/search\u{1f}limit\u{1e}query");
        assert!(f.address.unwrap().starts_with("sha256:"));
        assert!(action_body_fields("{}".into()).is_none());
    }
}
