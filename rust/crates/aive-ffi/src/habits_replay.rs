//! Replay across the boundary, slice 6 of `docs/archive/RUST-MEMORY-SWITCHOVER.md` (third step): the text habit's template, the replay
//! ledger's edits, the planner's decision, and which executor habits the ledger lets a task propose.
//!
//! **The ledger is [`NativeReplayLedger`]**: SQLite rows in the file Kotlin chose, one handle that the keeper's edits and the workflow
//! observers share, so neither can overwrite the other. A ledger that cannot be read does not open, and with no ledger nothing replays.
//! Records (runs, templates, habits, inputs, bounds) cross as JSON bodies, and what a decision reads (its state) as one JSON text; the
//! calls that read it are pure, and a state they cannot read is an error.
//!
//! Owner rulings the logic carries: a text habit replays with no approval; an effect habit needs the keeper's continued-use approval
//! (`ApproveContinuedUse`) through the existing gates; a decline restarts the count and never disqualifies for good; nothing is
//! deleted (a revoke keeps the habit, a rollback is a new version).
//!
//! Not exported (stays Kotlin): `HabitStepReplay.plan` and `planFor`, which build workflow `TaskDefinition`s through `HabitInvocation`.
//!

use crate::habits_formation::{settings_of, traces_of};
use crate::habits_values::ledger_state;
use crate::FfiError;
use aive_memory::habits::formation::{form, FormedHabit};
use aive_memory::habits::ledger::{HabitReplayLedger, LedgerError};
use aive_memory::habits::replay::{
    catalogue, decide, eligible, generalizer, invoke_command, HabitFormationSettings,
    ReplayDecision, ReplayGeneralization, ReplayInputs, ReplayQuery, ReplaySourceRun,
};
use rusqlite::Connection;
use std::collections::HashSet;
use std::path::Path;
use std::sync::{Arc, Mutex, MutexGuard};
use std::time::Duration;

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

/// One edit of the replay ledger. Bodies are JSON: a `ReplaySourceRun`, or a
/// `ReplayPermissions`.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum ReplayLedgerOp {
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

/// The replay ledger, open (`aive_memory::habits::ledger`).
#[derive(Debug, uniffi::Object)]
pub struct NativeReplayLedger {
    ledger: Mutex<HabitReplayLedger>,
}

fn broken(e: impl std::fmt::Display) -> FfiError {
    FfiError::Memory {
        reason: e.to_string(),
    }
}

impl NativeReplayLedger {
    pub(crate) fn lock(&self) -> Result<MutexGuard<'_, HabitReplayLedger>, FfiError> {
        self.ledger.lock().map_err(broken)
    }
}

#[uniffi::export]
impl NativeReplayLedger {
    /// Opens (creating it if need be) the ledger in the SQLite file at `path`, or one in memory that nothing persists when there is no
    /// path. A file that cannot be read is an error and is left as it is.
    #[uniffi::constructor]
    pub fn open(path: Option<String>) -> Result<Arc<Self>, FfiError> {
        let conn = match path {
            Some(path) => Connection::open(Path::new(&path)),
            None => Connection::open_in_memory(),
        }
        .map_err(broken)?;
        conn.busy_timeout(Duration::from_secs(5)).map_err(broken)?;
        let ledger = HabitReplayLedger::open(conn, HabitFormationSettings::default());
        Ok(Arc::new(Self {
            ledger: Mutex::new(ledger.map_err(broken)?),
        }))
    }

    /// Applies one edit. False when it changed nothing: bounds that would widen, a rollback to a version there is not, a habit or a run
    /// the ledger does not hold or holds already. An edit that cannot be written is an error and changes nothing.
    pub fn apply(
        &self,
        op: ReplayLedgerOp,
        formation: ReplayFormationRecord,
    ) -> Result<bool, FfiError> {
        let mut l = self.lock()?;
        l.set_formation(formation_of(formation)?);
        let always = |done: Result<(), LedgerError>| done.map(|()| true);
        match op {
            ReplayLedgerOp::RecordSource { run } => l.record_source(from_json(&run)?),
            ReplayLedgerOp::Revoke { id } => l.revoke(&id),
            ReplayLedgerOp::Reinstate { id } => l.reinstate(&id),
            ReplayLedgerOp::Rollback {
                id,
                to_version,
                at_epoch_millis,
            } => l.rollback(&id, u32::try_from(to_version).unwrap_or(0), at_epoch_millis),
            ReplayLedgerOp::Decline {
                id,
                reason,
                at_epoch_millis,
            } => l.decline(&id, &reason, at_epoch_millis),
            ReplayLedgerOp::Bound { id, bounds } => l.bound(&id, from_json(&bounds)?),
            ReplayLedgerOp::RecordReplay { id, tokens_avoided } => {
                l.record_replay(&id, tokens_avoided)
            }
            ReplayLedgerOp::RecordMiss { reference } => always(l.record_miss(&reference)),
            ReplayLedgerOp::ApproveContinuedUse { operation } => {
                always(l.approve_continued_use(&operation))
            }
            ReplayLedgerOp::RevokeContinuedUse { operation } => {
                always(l.revoke_continued_use(&operation))
            }
            ReplayLedgerOp::BoundOperation { operation, bounds } => {
                l.bound_operation(&operation, from_json(&bounds)?)
            }
        }
        .map_err(broken)
    }

    /// What a decision reads of the ledger (Kotlin `ReplayLedgerState`), as one JSON text.
    pub fn state(&self) -> Result<String, FfiError> {
        to_json(self.lock()?.state())
    }

    /// The earlier versions of the habit `id`, oldest first (Kotlin `ReplayVersionRecord` bodies).
    pub fn versions(&self, id: String) -> Result<Vec<String>, FfiError> {
        self.lock()?
            .versions(&id)
            .map_err(broken)?
            .iter()
            .map(to_json)
            .collect()
    }

    /// Whether a task may be answered by replay: Kotlin `HabitReplayPlanner.decide`. Asks for no approval.
    pub fn decide(
        &self,
        formation: ReplayFormationRecord,
        allowed: bool,
        query: ReplayQueryRecord,
    ) -> Result<ReplayDecisionRecord, FfiError> {
        let mut l = self.lock()?;
        l.set_formation(formation_of(formation)?);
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
}

/// The executor habits `traces` form that the ledger lets a task propose, as `proc:<operation>@<version>` references, in the
/// order the habits form: Kotlin `HabitStepReplay.eligible` over `HabitFormation.form`. A decline restarts the count it reads.
#[uniffi::export]
pub fn replay_eligible_habits(
    traces: Vec<String>,
    offer_at_uses: i32,
    ledger: Option<String>,
) -> Result<Vec<String>, FfiError> {
    let settings = settings_of(offer_at_uses)?;
    let state = ledger_state(ledger.as_deref())?;
    Ok(form(&traces_of(&traces)?, settings)
        .iter()
        .filter(|h| eligible(h, &state))
        .map(FormedHabit::reference)
        .collect())
}

/// The compact catalogue of approved habits an agent is shown, or none: Kotlin `HabitCatalogue.render` over the ledger and the
/// executor habits `traces` form.
#[uniffi::export]
pub fn replay_catalogue(
    traces: Vec<String>,
    offer_at_uses: i32,
    ledger: Option<String>,
) -> Result<Option<String>, FfiError> {
    let settings = settings_of(offer_at_uses)?;
    let state = ledger_state(ledger.as_deref())?;
    Ok(catalogue(&state, &form(&traces_of(&traces)?, settings)))
}

/// The distinct `/habit proc:<ref>` commands on a line of their own: Kotlin `HabitInvokeCommand.refsIn`.
#[uniffi::export]
pub fn replay_invoke_refs(text: String) -> Vec<String> {
    invoke_command::refs_in(&text)
}

#[cfg(test)]
mod tests {
    use super::*;
    use aive_memory::habits::replay::{ReplayContextItem, ReplayLedgerState, ReplayStatus};
    use aive_memory::habits::trace::{
        ProcedureTrace, ProcedureTraceOutcome, ProcedureTracePhase, ProcedureTraceVerification,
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

    fn apply(l: &NativeReplayLedger, op: ReplayLedgerOp) -> bool {
        l.apply(op, F).unwrap()
    }

    fn state(l: &NativeReplayLedger) -> ReplayLedgerState {
        serde_json::from_str(&l.state().unwrap()).unwrap()
    }

    fn with_three_runs() -> Arc<NativeReplayLedger> {
        let l = NativeReplayLedger::open(None).unwrap();
        for (n, issue) in [(1, "AB-1"), (2, "CD-22"), (3, "EF-333")] {
            let run = to_json(&run(n, issue)).unwrap();
            assert!(apply(&l, ReplayLedgerOp::RecordSource { run }));
        }
        l
    }

    fn query() -> ReplayQueryRecord {
        ReplayQueryRecord {
            role_id: "writer".into(),
            inputs: to_json(&run(9, "GH-4444").inputs).unwrap(),
            required_artifact_kinds: vec!["text".into()],
            constrained: false,
        }
    }

    #[test]
    fn three_accepted_runs_make_a_habit_and_the_planner_replays_it() {
        let l = with_three_runs();
        assert_eq!(state(&l).habits.len(), 1);
        let d = l.decide(F, true, query()).unwrap();
        assert!(d.replay, "{d:?}");
        assert!(d.text.unwrap().contains("GH-4444"));
        let off = l.decide(F, false, query()).unwrap();
        assert_eq!(off.reason.as_deref(), Some("habit learning is off"));
        let named = ReplayQueryRecord {
            constrained: true,
            ..query()
        };
        assert!(!l.decide(F, true, named).unwrap().replay);
    }

    #[test]
    fn a_decline_restarts_the_count_for_a_text_habit() {
        let l = with_three_runs();
        let id = state(&l).habits[0].id().to_string();
        assert!(apply(
            &l,
            ReplayLedgerOp::Decline {
                id,
                reason: "turned back".into(),
                at_epoch_millis: 5000,
            },
        ));
        let d = l.decide(F, true, query()).unwrap();
        assert!(!d.replay);
        assert!(d.reason.unwrap().contains("0 of 3 accepted runs"));
        // Three accepted runs after the decline: it replays again, and the decline stays counted.
        for n in 10..13 {
            let run = to_json(&ReplaySourceRun {
                at_epoch_millis: 6000 + i64::from(n),
                ..run(n, &format!("ZZ-{n}"))
            })
            .unwrap();
            apply(&l, ReplayLedgerOp::RecordSource { run });
        }
        assert!(l.decide(F, true, query()).unwrap().replay);
        assert_eq!(state(&l).habits[0].declines, 1);
    }

    #[test]
    fn revoke_keeps_the_habit_and_reinstate_turns_it_on() {
        let l = with_three_runs();
        let id = state(&l).habits[0].id().to_string();
        assert!(apply(&l, ReplayLedgerOp::Revoke { id: id.clone() }));
        assert_eq!(state(&l).habits[0].status, ReplayStatus::Revoked);
        assert!(apply(&l, ReplayLedgerOp::Reinstate { id }));
        assert_eq!(state(&l).habits[0].status, ReplayStatus::Active);
        assert!(!apply(&l, ReplayLedgerOp::Revoke { id: "none".into() }));
    }

    #[test]
    fn rollback_and_bounds_report_whether_they_were_accepted() {
        let l = with_three_runs();
        let id = state(&l).habits[0].id().to_string();
        assert!(l.versions(id.clone()).unwrap().is_empty());
        assert!(!apply(
            &l,
            ReplayLedgerOp::Rollback {
                id,
                to_version: 7,
                at_epoch_millis: 1,
            },
        ));
        let bound = |bounds: &str| {
            apply(
                &l,
                ReplayLedgerOp::BoundOperation {
                    operation: "github-action:ci.yml".into(),
                    bounds: bounds.into(),
                },
            )
        };
        assert!(bound(
            r#"{"maxSideEffect":"ReadOnly","allowedExecutorKinds":null}"#
        ));
        assert!(!bound(
            r#"{"maxSideEffect":"Privileged","allowedExecutorKinds":null}"#
        ));
        // No executor at all is the narrowest bound, not the widest.
        assert!(bound(
            r#"{"maxSideEffect":"ReadOnly","allowedExecutorKinds":[]}"#
        ));
        assert!(!bound(
            r#"{"maxSideEffect":"ReadOnly","allowedExecutorKinds":["GitHubAction"]}"#
        ));
    }

    #[test]
    fn continued_use_replay_counts_and_misses_are_recorded() {
        let l = with_three_runs();
        let habit = state(&l).habits[0].clone();
        let operation = "op".to_string();
        apply(
            &l,
            ReplayLedgerOp::ApproveContinuedUse {
                operation: operation.clone(),
            },
        );
        apply(
            &l,
            ReplayLedgerOp::RecordReplay {
                id: habit.id().into(),
                tokens_avoided: 50,
            },
        );
        for reference in [habit.reference(), "proc:none@1".into()] {
            apply(&l, ReplayLedgerOp::RecordMiss { reference });
        }
        let s = state(&l);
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
        apply(&l, ReplayLedgerOp::RevokeContinuedUse { operation });
        assert!(state(&l).continued_use_operations.is_empty());
    }

    #[test]
    fn a_ledger_file_that_cannot_be_read_does_not_open_and_is_left_alone() {
        let dir = tempfile::tempdir().unwrap();
        let path = dir.path().join("replay.db");
        std::fs::write(&path, "not a database, and long enough to have a header").unwrap();
        let name = path.to_string_lossy().into_owned();
        assert!(matches!(
            NativeReplayLedger::open(Some(name)),
            Err(FfiError::Memory { .. })
        ));
        assert_eq!(
            std::fs::read_to_string(&path).unwrap(),
            "not a database, and long enough to have a header"
        );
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
        let refs = replay_eligible_habits(bodies(&t), 3, None).unwrap();
        assert_eq!(refs, vec!["proc:github-action:ci.yml@1"]);
        let cat = replay_catalogue(bodies(&t), 3, None).unwrap().unwrap();
        assert!(cat.contains("proc:github-action:ci.yml@1"));
        t.push(reviewed("c", 50, ProcedureTraceVerification::Rejected));
        assert!(
            replay_eligible_habits(bodies(&t), 3, None)
                .unwrap()
                .is_empty(),
            "a decline restarts the count"
        );
        assert!(replay_catalogue(bodies(&t), 3, None).unwrap().is_none());
        // The keeper's bound that forbids this executor kind keeps a habit off, and so does a ledger that cannot be read.
        t.pop();
        let bound = r#"{"operationBounds":{"github-action:ci.yml":{"allowedExecutorKinds":[]}}}"#;
        assert!(replay_eligible_habits(bodies(&t), 3, Some(bound.into()))
            .unwrap()
            .is_empty());
        assert!(replay_eligible_habits(bodies(&t), 3, Some("{".into())).is_err());
        assert!(replay_catalogue(bodies(&t), 3, Some("{".into())).is_err());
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
            with_three_runs().decide(bad, true, query()),
            Err(FfiError::ProcedureInvalid { .. })
        ));
    }
}
