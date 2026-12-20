//! Replay across the boundary, slice 6 of `docs/RUST-MEMORY-SWITCHOVER.md` (third step): the text habit's template, the replay
//! ledger's edits, the planner's decision, and which executor habits the ledger lets a task propose.
//!
//! **The ledger stays Kotlin's to persist**: its stored text goes in and, when a call changes it, the new text comes out; a ledger
//! that cannot be read is handed back as `unreadable` (kept by the host, never overwritten unseen), exactly as `HabitReplayLedger`
//! does. Records (runs, templates, habits, inputs, bounds) cross as the JSON bodies the ledger stores. Every call is pure.
//!
//! Owner rulings the logic carries: a text habit replays with no approval; an effect habit needs the keeper's continued-use approval
//! (`ApproveContinuedUse`) through the existing gates; a decline restarts the count and never disqualifies for good; nothing is
//! deleted (a revoke keeps the habit, a rollback is a new version).
//!
//! Not exported (stays Kotlin): `HabitStepReplay.plan` and `planFor`, which build workflow `TaskDefinition`s through `HabitInvocation`.
//!
//! Oracles: Kotlin `ReplayGeneralizer.generalize`, `HabitReplayLedger`, `HabitReplayPlanner.decide`, `HabitStepReplay.eligible`,
//! `HabitCatalogue.render` and `HabitInvokeCommand.refsIn`; `NativeCoreParityTest` keeps them equal.

use crate::FfiError;
use aive_memory::habits::formation::{form, HabitSettings};
use aive_memory::habits::replay::{
    catalogue, decide, eligible, generalizer, invoke_command, HabitFormationSettings,
    HabitReplayLedger, ReplayDecision, ReplayGeneralization, ReplayInputs, ReplayLedgerState,
    ReplayPermissions, ReplayQuery, ReplaySourceRun,
};
use aive_memory::habits::trace::ProcedureTrace;
use std::cell::RefCell;
use std::collections::HashSet;
use std::rc::Rc;

fn invalid(reason: impl std::fmt::Display) -> FfiError {
    FfiError::ProcedureInvalid {
        reason: reason.to_string(),
    }
}

fn from_json<T: serde::de::DeserializeOwned>(body: &str) -> Result<T, FfiError> {
    serde_json::from_str(body).map_err(invalid)
}

fn to_json<T: serde::Serialize>(value: &T) -> Result<String, FfiError> {
    serde_json::to_string(value).map_err(invalid)
}

fn size(n: i32) -> usize {
    usize::try_from(n).unwrap_or(0)
}

/// What the keeper can change about how a text habit forms (Kotlin `HabitFormationSettings`).
#[derive(Clone, Copy, Debug, PartialEq, uniffi::Record)]
pub struct ReplayFormationRecord {
    pub min_runs: i32,
    pub min_skeleton_share: f64,
    pub runs_per_class: i32,
}

fn formation_of(f: ReplayFormationRecord) -> Result<HabitFormationSettings, FfiError> {
    HabitFormationSettings::new(
        size(f.min_runs),
        f.min_skeleton_share,
        size(f.runs_per_class),
    )
    .map_err(invalid)
}

/// What generalizing a class's runs made (Kotlin `ReplayGeneralization`): a template as its JSON body, or the rejection.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct ReplayGeneralizationRecord {
    pub template: Option<String>,
    /// The `ReplayRejectionReason` name when rejected.
    pub reason: Option<String>,
    pub detail: String,
}

/// The template the runs (the `ReplaySourceRun` JSON bodies, one class) make, or why not: Kotlin `ReplayGeneralizer.generalize`.
#[uniffi::export]
pub fn replay_generalize(
    runs: Vec<String>,
    min_runs: i32,
    min_skeleton_share: f64,
) -> Result<ReplayGeneralizationRecord, FfiError> {
    let runs: Vec<ReplaySourceRun> = runs
        .iter()
        .map(|r| from_json(r))
        .collect::<Result<_, _>>()?;
    Ok(
        match generalizer::generalize(&runs, size(min_runs), min_skeleton_share) {
            ReplayGeneralization::Made(template) => ReplayGeneralizationRecord {
                template: Some(to_json(&template)?),
                reason: None,
                detail: String::new(),
            },
            ReplayGeneralization::Rejected(reason, detail) => ReplayGeneralizationRecord {
                template: None,
                reason: Some(format!("{reason:?}")),
                detail,
            },
        },
    )
}

/// One edit of the replay ledger (the `HabitReplayLedger` methods of Kotlin). Bodies are JSON: a `ReplaySourceRun`, or a
/// `ReplayPermissions`.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum ReplayLedgerOp {
    MarkSeen {
        key: String,
    },
    RecordSource {
        run: String,
    },
    Revoke {
        id: String,
    },
    Reinstate {
        id: String,
    },
    Rollback {
        id: String,
        to_version: i32,
        at_epoch_millis: i64,
    },
    Decline {
        id: String,
        reason: String,
        at_epoch_millis: i64,
    },
    Bound {
        id: String,
        bounds: String,
    },
    RecordReplay {
        id: String,
        tokens_avoided: i64,
    },
    RecordMiss {
        reference: String,
    },
    ApproveContinuedUse {
        operation: String,
    },
    RevokeContinuedUse {
        operation: String,
    },
    BoundOperation {
        operation: String,
        bounds: String,
    },
}

/// What an edit did to the ledger.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct ReplayLedgerUpdate {
    /// The ledger's new text, when the edit changed it.
    pub ledger: Option<String>,
    /// The text of a ledger that could not be read: kept by the host, never overwritten unseen.
    pub unreadable: Option<String>,
    /// False only for a rollback to a version not in history, or bounds that would widen: nothing changed then.
    pub accepted: bool,
}

type Cell = Rc<RefCell<Option<String>>>;

fn open(
    ledger: Option<&str>,
    formation: HabitFormationSettings,
) -> (HabitReplayLedger, Cell, Cell) {
    let saved: Cell = Rc::new(RefCell::new(None));
    let unreadable: Cell = Rc::new(RefCell::new(None));
    let sink = Rc::clone(&saved);
    let kept = Rc::clone(&unreadable);
    let l = HabitReplayLedger::open(
        ledger,
        move |raw| *kept.borrow_mut() = Some(raw.to_string()),
        move |text| {
            *sink.borrow_mut() = Some(text.to_string());
            Ok(())
        },
        move || formation,
    );
    (l, saved, unreadable)
}

/// The ledger state a stored text holds; a ledger that cannot be read is empty here (the host keeps its text).
fn state_of(ledger: Option<&str>) -> ReplayLedgerState {
    ledger
        .and_then(|t| serde_json::from_str(t).ok())
        .unwrap_or_default()
}

/// Applies one edit to the ledger text and returns the new text. The text is Kotlin's to persist.
#[uniffi::export]
pub fn replay_ledger_apply(
    ledger: Option<String>,
    op: ReplayLedgerOp,
    formation: ReplayFormationRecord,
) -> Result<ReplayLedgerUpdate, FfiError> {
    let (mut l, saved, unreadable) = open(ledger.as_deref(), formation_of(formation)?);
    let mut accepted = true;
    match op {
        ReplayLedgerOp::MarkSeen { key } => l.mark_seen(&key),
        ReplayLedgerOp::RecordSource { run } => l.record_source(from_json(&run)?),
        ReplayLedgerOp::Revoke { id } => l.revoke(&id),
        ReplayLedgerOp::Reinstate { id } => l.reinstate(&id),
        ReplayLedgerOp::Rollback {
            id,
            to_version,
            at_epoch_millis,
        } => accepted = l.rollback(&id, u32::try_from(to_version).unwrap_or(0), at_epoch_millis),
        ReplayLedgerOp::Decline {
            id,
            reason,
            at_epoch_millis,
        } => l.decline(&id, &reason, at_epoch_millis),
        ReplayLedgerOp::Bound { id, bounds } => {
            accepted = l.bound(&id, from_json::<ReplayPermissions>(&bounds)?)
        }
        ReplayLedgerOp::RecordReplay { id, tokens_avoided } => l.record_replay(&id, tokens_avoided),
        ReplayLedgerOp::RecordMiss { reference } => l.record_miss(&reference),
        ReplayLedgerOp::ApproveContinuedUse { operation } => l.approve_continued_use(&operation),
        ReplayLedgerOp::RevokeContinuedUse { operation } => l.revoke_continued_use(&operation),
        ReplayLedgerOp::BoundOperation { operation, bounds } => {
            accepted = l.bound_operation(&operation, from_json::<ReplayPermissions>(&bounds)?)
        }
    }
    let (ledger, unreadable) = (saved.borrow().clone(), unreadable.borrow().clone());
    Ok(ReplayLedgerUpdate {
        ledger,
        unreadable,
        accepted,
    })
}

/// What the planner needs to know about one task about to start (Kotlin `ReplayQuery`); `inputs` is the `ReplayInputs` JSON body.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct ReplayQueryRecord {
    pub role_id: String,
    pub inputs: String,
    pub required_artifact_kinds: Vec<String>,
    pub constrained: bool,
}

/// The planner's answer (Kotlin `ReplayDecision`): a replay with the habit (its `ReplayHabit` JSON body) and the text, or why not.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct ReplayDecisionRecord {
    pub replay: bool,
    pub habit: Option<String>,
    pub text: Option<String>,
    pub reason: Option<String>,
}

/// Whether a task may be answered by replay: Kotlin `HabitReplayPlanner.decide` over the ledger text. Asks for no approval.
#[uniffi::export]
pub fn replay_decide(
    ledger: Option<String>,
    formation: ReplayFormationRecord,
    allowed: bool,
    query: ReplayQueryRecord,
) -> Result<ReplayDecisionRecord, FfiError> {
    let (l, _, _) = open(ledger.as_deref(), formation_of(formation)?);
    let query = ReplayQuery {
        role_id: query.role_id,
        inputs: from_json::<ReplayInputs>(&query.inputs)?,
        required_artifact_kinds: query
            .required_artifact_kinds
            .into_iter()
            .collect::<HashSet<_>>(),
        constrained: query.constrained,
    };
    Ok(match decide(&l, allowed, &query) {
        ReplayDecision::Replay { habit, text } => ReplayDecisionRecord {
            replay: true,
            habit: Some(to_json(&*habit)?),
            text: Some(text),
            reason: None,
        },
        ReplayDecision::NotApplicable(reason) => ReplayDecisionRecord {
            replay: false,
            habit: None,
            text: None,
            reason: Some(reason),
        },
    })
}

fn settings_of(offer_at_uses: i32, controlled_passes: i32) -> Result<HabitSettings, FfiError> {
    HabitSettings::new(size(offer_at_uses), size(controlled_passes)).map_err(invalid)
}

fn traces_of(bodies: &[String]) -> Result<Vec<ProcedureTrace>, FfiError> {
    bodies.iter().map(|b| from_json(b)).collect()
}

/// The executor habits `traces` form that the ledger lets a task propose, as `proc:<operation>@<version>` references, in the
/// order the habits form: Kotlin `HabitStepReplay.eligible` over `HabitFormation.form`. A decline restarts the count it reads.
#[uniffi::export]
pub fn replay_eligible_habits(
    traces: Vec<String>,
    offer_at_uses: i32,
    controlled_passes_to_consolidate: i32,
    ledger: Option<String>,
) -> Result<Vec<String>, FfiError> {
    let settings = settings_of(offer_at_uses, controlled_passes_to_consolidate)?;
    let state = state_of(ledger.as_deref());
    Ok(form(&traces_of(&traces)?, settings)
        .iter()
        .filter(|h| eligible(h, &state))
        .map(|h| format!("proc:{}@{}", h.operation, h.version))
        .collect())
}

/// The compact catalogue of approved habits an agent is shown, or none: Kotlin `HabitCatalogue.render` over the ledger and the
/// executor habits `traces` form.
#[uniffi::export]
pub fn replay_catalogue(
    traces: Vec<String>,
    offer_at_uses: i32,
    controlled_passes_to_consolidate: i32,
    ledger: Option<String>,
) -> Result<Option<String>, FfiError> {
    let settings = settings_of(offer_at_uses, controlled_passes_to_consolidate)?;
    let state = state_of(ledger.as_deref());
    Ok(catalogue(&state, &form(&traces_of(&traces)?, settings)))
}

/// The distinct `/habit proc:<ref>` commands on a line of their own, at most three: Kotlin `HabitInvokeCommand.refsIn`.
#[uniffi::export]
pub fn replay_invoke_refs(text: String) -> Vec<String> {
    invoke_command::refs_in(&text)
}

#[cfg(test)]
mod tests {
    use super::*;
    use aive_memory::habits::replay::{ReplayContextItem, ReplayStatus};
    use aive_memory::habits::trace::{
        ProcedureTraceOutcome, ProcedureTracePhase, ProcedureTraceVerification,
    };

    const F: ReplayFormationRecord = ReplayFormationRecord {
        min_runs: 3,
        min_skeleton_share: 0.4,
        runs_per_class: 8,
    };

    fn run(n: i32, issue: &str) -> ReplaySourceRun {
        ReplaySourceRun {
            workflow_run_id: format!("w{n}"),
            task_run_id: format!("t{n}"),
            attempt: 1,
            role_id: "writer".into(),
            inputs: ReplayInputs {
                objective: format!("Summarize ticket {issue} for the weekly report"),
                criteria: vec![],
                context: vec![ReplayContextItem {
                    label: "ticket".into(),
                    text: format!("id: {issue}"),
                }],
            },
            artifact_kind: "text".into(),
            output: format!(
                "Weekly report entry.\nTicket {issue} was triaged by the on-call engineer, the fix was reviewed, and the customer was told on the same day what had changed and what to watch for next week.\nThanks for reading."
            ),
            prompt_tokens: 100,
            output_tokens: 60,
            at_epoch_millis: 1000 + i64::from(n),
        }
    }

    fn apply(ledger: Option<String>, op: ReplayLedgerOp) -> ReplayLedgerUpdate {
        replay_ledger_apply(ledger, op, F).unwrap()
    }

    fn with_three_runs() -> String {
        let mut ledger = None;
        for (n, issue) in [(1, "AB-1"), (2, "CD-22"), (3, "EF-333")] {
            let r = apply(
                ledger.clone(),
                ReplayLedgerOp::RecordSource {
                    run: to_json(&run(n, issue)).unwrap(),
                },
            );
            ledger = r.ledger.or(ledger);
        }
        ledger.unwrap()
    }

    #[test]
    fn three_accepted_runs_make_a_habit_and_the_planner_replays_it() {
        let ledger = with_three_runs();
        let state: ReplayLedgerState = serde_json::from_str(&ledger).unwrap();
        assert_eq!(state.sources.len(), 3);
        assert_eq!(state.habits.len(), 1, "{state:?}");
        let query = ReplayQueryRecord {
            role_id: "writer".into(),
            inputs: to_json(&run(9, "GH-4444").inputs).unwrap(),
            required_artifact_kinds: vec!["text".into()],
            constrained: false,
        };
        let d = replay_decide(Some(ledger.clone()), F, true, query.clone()).unwrap();
        assert!(d.replay, "{d:?}");
        assert!(d.text.unwrap().contains("GH-4444"));
        let off = replay_decide(Some(ledger.clone()), F, false, query.clone()).unwrap();
        assert_eq!(off.reason.as_deref(), Some("habit learning is off"));
        let named = ReplayQueryRecord {
            constrained: true,
            ..query.clone()
        };
        assert!(!replay_decide(Some(ledger), F, true, named).unwrap().replay);
    }

    #[test]
    fn a_decline_restarts_the_count_for_a_text_habit() {
        let ledger = with_three_runs();
        let id = serde_json::from_str::<ReplayLedgerState>(&ledger)
            .unwrap()
            .habits[0]
            .id()
            .to_string();
        let declined = apply(
            Some(ledger),
            ReplayLedgerOp::Decline {
                id,
                reason: "turned back".into(),
                at_epoch_millis: 5000,
            },
        )
        .ledger
        .unwrap();
        let query = ReplayQueryRecord {
            role_id: "writer".into(),
            inputs: to_json(&run(9, "GH-4444").inputs).unwrap(),
            required_artifact_kinds: vec![],
            constrained: false,
        };
        let d = replay_decide(Some(declined.clone()), F, true, query.clone()).unwrap();
        assert!(!d.replay);
        assert!(d.reason.unwrap().contains("0 of 3 accepted runs"));
        // Three accepted runs after the decline: it replays again, and nothing was erased.
        let mut ledger = declined;
        for n in 10..13 {
            let r = apply(
                Some(ledger.clone()),
                ReplayLedgerOp::RecordSource {
                    run: to_json(&ReplaySourceRun {
                        at_epoch_millis: 6000 + i64::from(n),
                        ..run(n, &format!("ZZ-{n}"))
                    })
                    .unwrap(),
                },
            );
            ledger = r.ledger.unwrap_or(ledger);
        }
        assert!(
            replay_decide(Some(ledger.clone()), F, true, query)
                .unwrap()
                .replay
        );
        let state: ReplayLedgerState = serde_json::from_str(&ledger).unwrap();
        assert_eq!(state.habits[0].declines, 1);
        assert_eq!(state.sources.len(), 6);
    }

    #[test]
    fn revoke_keeps_the_habit_and_reinstate_turns_it_on() {
        let ledger = with_three_runs();
        let id = serde_json::from_str::<ReplayLedgerState>(&ledger)
            .unwrap()
            .habits[0]
            .id()
            .to_string();
        let off = apply(Some(ledger), ReplayLedgerOp::Revoke { id: id.clone() })
            .ledger
            .unwrap();
        let s: ReplayLedgerState = serde_json::from_str(&off).unwrap();
        assert_eq!(s.habits[0].status, ReplayStatus::Revoked);
        let on = apply(Some(off), ReplayLedgerOp::Reinstate { id })
            .ledger
            .unwrap();
        let s: ReplayLedgerState = serde_json::from_str(&on).unwrap();
        assert_eq!(s.habits[0].status, ReplayStatus::Active);
    }

    #[test]
    fn rollback_and_bounds_report_whether_they_were_accepted() {
        let ledger = with_three_runs();
        let id = serde_json::from_str::<ReplayLedgerState>(&ledger)
            .unwrap()
            .habits[0]
            .id()
            .to_string();
        let r = apply(
            Some(ledger.clone()),
            ReplayLedgerOp::Rollback {
                id: id.clone(),
                to_version: 7,
                at_epoch_millis: 1,
            },
        );
        assert!(!r.accepted && r.ledger.is_none());
        let narrow = r#"{"maxSideEffect":"ReadOnly","allowedExecutorKinds":[]}"#;
        let ok = apply(
            Some(ledger.clone()),
            ReplayLedgerOp::BoundOperation {
                operation: "github-action:ci.yml".into(),
                bounds: narrow.into(),
            },
        );
        assert!(ok.accepted);
        let wide = r#"{"maxSideEffect":"Privileged","allowedExecutorKinds":[]}"#;
        let refused = apply(
            ok.ledger,
            ReplayLedgerOp::BoundOperation {
                operation: "github-action:ci.yml".into(),
                bounds: wide.into(),
            },
        );
        assert!(!refused.accepted, "bounds only narrow");
    }

    #[test]
    fn continued_use_replay_counts_and_misses_are_recorded() {
        let ledger = with_three_runs();
        let s: ReplayLedgerState = serde_json::from_str(&ledger).unwrap();
        let (id, reference) = (s.habits[0].id().to_string(), s.habits[0].reference());
        let l = apply(
            Some(ledger),
            ReplayLedgerOp::ApproveContinuedUse {
                operation: "op".into(),
            },
        )
        .ledger
        .unwrap();
        let l = apply(
            Some(l),
            ReplayLedgerOp::RecordReplay {
                id,
                tokens_avoided: 50,
            },
        )
        .ledger
        .unwrap();
        let l = apply(Some(l), ReplayLedgerOp::RecordMiss { reference })
            .ledger
            .unwrap();
        let l = apply(
            Some(l),
            ReplayLedgerOp::RecordMiss {
                reference: "proc:none@1".into(),
            },
        )
        .ledger
        .unwrap();
        let s: ReplayLedgerState = serde_json::from_str(&l).unwrap();
        assert_eq!(s.continued_use_operations, vec!["op"]);
        assert_eq!(
            (
                s.habits[0].replays,
                s.habits[0].tokens_avoided,
                s.habits[0].matcher_misses
            ),
            (1, 50, 1)
        );
        assert_eq!(s.operation_matcher_misses, 1);
        let l = apply(
            Some(l),
            ReplayLedgerOp::RevokeContinuedUse {
                operation: "op".into(),
            },
        )
        .ledger
        .unwrap();
        assert!(serde_json::from_str::<ReplayLedgerState>(&l)
            .unwrap()
            .continued_use_operations
            .is_empty());
    }

    #[test]
    fn an_unreadable_ledger_is_handed_back_not_overwritten_unseen() {
        let r = apply(
            Some("not json".into()),
            ReplayLedgerOp::MarkSeen { key: "k".into() },
        );
        assert_eq!(r.unreadable.as_deref(), Some("not json"));
        assert!(r.ledger.unwrap().contains("\"k\""));
    }

    #[test]
    fn generalize_makes_a_template_or_says_why_not() {
        let runs: Vec<String> = [(1, "AB-1"), (2, "CD-22"), (3, "EF-333")]
            .iter()
            .map(|(n, i)| to_json(&run(*n, i)).unwrap())
            .collect();
        let made = replay_generalize(runs.clone(), 3, 0.4).unwrap();
        assert!(made.template.is_some(), "{made:?}");
        let few = replay_generalize(runs[..2].to_vec(), 3, 0.4).unwrap();
        assert_eq!(few.reason.as_deref(), Some("TooFewRuns"));
    }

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
        t.operation = Some("github-action:ci.yml".into());
        t
    }

    fn reviewed(run: &str, at: i64, v: ProcedureTraceVerification) -> ProcedureTrace {
        let mut t = receipt(run, at);
        t.phase = ProcedureTracePhase::Verification;
        t.verification = v;
        t
    }

    fn bodies(t: &[ProcedureTrace]) -> Vec<String> {
        t.iter()
            .map(|t| serde_json::to_string(t).unwrap())
            .collect()
    }

    #[test]
    fn an_executor_habit_is_eligible_after_three_approved_uses_and_a_decline_restarts_it() {
        let mut t = vec![];
        for (i, r) in ["a", "b", "c"].iter().enumerate() {
            t.push(receipt(r, 10 + i as i64));
            t.push(reviewed(
                r,
                20 + i as i64,
                ProcedureTraceVerification::Verified,
            ));
        }
        let refs = replay_eligible_habits(bodies(&t), 3, 3, None).unwrap();
        assert_eq!(refs, vec!["proc:github-action:ci.yml@1"]);
        let cat = replay_catalogue(bodies(&t), 3, 3, None).unwrap().unwrap();
        assert!(cat.contains("proc:github-action:ci.yml@1"));
        t.push(reviewed("c", 50, ProcedureTraceVerification::Rejected));
        assert!(
            replay_eligible_habits(bodies(&t), 3, 3, None)
                .unwrap()
                .is_empty(),
            "a decline restarts the count"
        );
        assert!(replay_catalogue(bodies(&t), 3, 3, None).unwrap().is_none());
        // The keeper's bound that forbids this executor kind keeps a habit off.
        let bound = apply(
            None,
            ReplayLedgerOp::BoundOperation {
                operation: "github-action:ci.yml".into(),
                bounds: r#"{"maxSideEffect":"Reversible","allowedExecutorKinds":[]}"#.into(),
            },
        )
        .ledger;
        t.pop();
        assert!(replay_eligible_habits(bodies(&t), 3, 3, bound)
            .unwrap()
            .is_empty());
    }

    #[test]
    fn invoke_refs_are_commands_on_a_line_of_their_own() {
        let text = "hello\n/habit proc:github-action:ci.yml@2\n  /habit proc:x@1  \nnot /habit proc:y@1\n/habit proc:github-action:ci.yml@2";
        assert_eq!(
            replay_invoke_refs(text.into()),
            vec!["proc:github-action:ci.yml@2", "proc:x@1"]
        );
    }

    #[test]
    fn bad_inputs_are_invalid() {
        assert!(matches!(
            replay_generalize(vec!["{}".into()], 3, 0.4),
            Err(FfiError::ProcedureInvalid { .. })
        ));
        let bad = ReplayFormationRecord { min_runs: 1, ..F };
        assert!(matches!(
            replay_ledger_apply(None, ReplayLedgerOp::MarkSeen { key: "k".into() }, bad),
            Err(FfiError::ProcedureInvalid { .. })
        ));
    }
}
