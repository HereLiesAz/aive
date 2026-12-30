//! Ported from `ProcedureStoreTest`, `SqlProcedureStoreTest` and `HabitKeyedReadEqualityTest`.

use super::*;
use crate::habits::formation::{self, HabitSettings};
use crate::habits::testkit::*;
use crate::habits::trace::*;

fn definition(workflow: &str, version: u32, kind: ProcedureKind) -> ProcedureDefinition {
    let first = ProcedureStep {
        id: "build".into(),
        executor_kind: "TestRunner".into(),
        operation_id: "gradle-test".into(),
        side_effect: ProcedureSideEffect::ReadOnly,
        parameter_bindings: [("module".to_string(), "module".to_string())].into(),
        depends_on: vec![],
    };
    let steps = if kind == ProcedureKind::Reflex {
        vec![first]
    } else {
        vec![
            first,
            ProcedureStep {
                id: "check".into(),
                executor_kind: "TestRunner".into(),
                operation_id: "inspect-test-result".into(),
                side_effect: ProcedureSideEffect::ReadOnly,
                parameter_bindings: BTreeMap::new(),
                depends_on: vec!["build".into()],
            },
        ]
    };
    ProcedureDefinition {
        reference: ProcedureReference {
            workflow_id: workflow.into(),
            name: "android.verify-build".into(),
            version,
        },
        kind,
        summary: "Verify an Android build".into(),
        content_digest: format!("sha256:{}", "a".repeat(64)),
        source_episode_ids: vec![EpisodeId {
            value: "episode-1".into(),
        }],
        parameters: vec![ProcedureParameter {
            name: "module".into(),
            kind: ProcedureParameterType::Identifier,
            required: true,
            max_length: 256,
        }],
        steps,
        preconditions: vec![],
        verification_checks: vec!["test-exit-zero".into()],
        created_at_epoch_millis: 42,
    }
}

fn evidence(reference: &ProcedureReference, id: &str) -> ProcedureEvidence {
    ProcedureEvidence {
        id: id.into(),
        procedure: reference.clone(),
        source_episode_id: EpisodeId {
            value: "episode-1".into(),
        },
        task_run_id: "run-1".into(),
        receipt_id: id.into(),
        outcome: ProcedureEvidenceOutcome::Verified,
        recorded_at_epoch_millis: 43,
    }
}

fn defs(d: ProcedureDefinition) -> ProcedureMutation {
    ProcedureMutation {
        definitions_to_add: vec![d],
        ..Default::default()
    }
}

fn evs(e: ProcedureEvidence) -> ProcedureMutation {
    ProcedureMutation {
        evidence_to_add: vec![e],
        ..Default::default()
    }
}

fn trs(t: Vec<ProcedureTrace>) -> ProcedureMutation {
    ProcedureMutation {
        traces_to_add: t,
        ..Default::default()
    }
}

fn mem(workflow: &str) -> InMemoryProcedureStore {
    InMemoryProcedureStore::new(workflow, ProcedureSnapshot::default()).unwrap()
}

#[test]
fn candidate_definitions_stay_data_even_with_claimed_verification() {
    let mut store = mem("root");
    let def = definition("root", 1, ProcedureKind::Reflex);
    assert!(store.commit(0, &defs(def.clone())).unwrap());
    assert!(store
        .commit(1, &evs(evidence(&def.reference, "receipt-1")))
        .unwrap());
    assert_eq!(
        store.read().evidence[0].outcome,
        ProcedureEvidenceOutcome::Verified
    );
    assert_eq!(store.read().revision, 2);
}

#[test]
fn stale_revision_and_duplicates_never_overwrite_history() {
    let mut store = mem("root");
    let first = definition("root", 1, ProcedureKind::Reflex);
    assert!(store.commit(0, &defs(first.clone())).unwrap());
    assert!(!store
        .commit(0, &defs(definition("root", 2, ProcedureKind::Reflex)))
        .unwrap());
    assert_eq!(store.commit(1, &defs(first.clone())), Err(VERSION_HELD));
    assert_eq!(store.read().revision, 1);
    assert!(store
        .commit(1, &defs(definition("root", 2, ProcedureKind::Reflex)))
        .unwrap());
    assert_eq!(
        store
            .read()
            .definitions
            .iter()
            .map(|d| d.reference.version)
            .collect::<Vec<_>>(),
        [1, 2]
    );
}

#[test]
fn cross_bank_and_orphan_evidence_are_rejected_before_commit() {
    let (mut root, mut child) = (mem("root"), mem("child"));
    let def = definition("root", 1, ProcedureKind::Reflex);
    assert!(matches!(
        child.commit(0, &defs(def.clone())),
        Err(Invalid::Foreign(_))
    ));
    assert_eq!(
        root.commit(0, &evs(evidence(&def.reference, "receipt-1"))),
        Err(DANGLING)
    );
    assert_eq!((root.read().revision, child.read().revision), (0, 0));
    assert!(root.commit(0, &defs(def)).unwrap());
    let foreign = ProcedureReference {
        workflow_id: "child".into(),
        name: "other".into(),
        version: 1,
    };
    assert!(matches!(
        root.commit(1, &evs(evidence(&foreign, "receipt-9"))),
        Err(Invalid::Foreign(_))
    ));
    assert_eq!(root.read().revision, 1);
}

#[test]
fn a_duplicate_receipt_is_rejected_even_with_another_evidence_id() {
    let mut store = mem("root");
    let def = definition("root", 1, ProcedureKind::Reflex);
    assert!(store.commit(0, &defs(def.clone())).unwrap());
    assert!(store
        .commit(1, &evs(evidence(&def.reference, "receipt-1")))
        .unwrap());
    let mut again = evidence(&def.reference, "receipt-1");
    again.id = "another-report".into();
    assert_eq!(store.commit(2, &evs(again)), Err(USE_HELD));
    assert_eq!(store.read().evidence.len(), 1);
}

#[test]
fn rejects_invalid_digest_cycles_and_reflex_with_multiple_steps() {
    let valid = definition("root", 1, ProcedureKind::Reflex);
    assert!(ProcedureDefinition {
        content_digest: "sha256:untrusted".into(),
        ..valid.clone()
    }
    .validate()
    .is_err());
    let mut two = valid.clone();
    two.steps.push(ProcedureStep {
        id: "second".into(),
        ..valid.steps[0].clone()
    });
    assert!(two.validate().is_err());
    let habit = definition("root", 1, ProcedureKind::Habit);
    assert_eq!(habit.steps.len(), 2);
    let mut reversed = habit.clone();
    reversed.steps.reverse();
    assert!(reversed.validate().is_err());
    let mut cyclic = habit.clone();
    cyclic
        .steps
        .iter_mut()
        .for_each(|s| s.depends_on = vec!["check".into()]);
    assert!(cyclic.validate().is_err());
    assert!(habit.validate().is_ok());
}

fn trace_of(workflow: &str, run: &str, at: i64) -> ProcedureTrace {
    with(
        ProcedureTrace::new(
            workflow,
            "project",
            run,
            "definition",
            ProcedureTracePhase::Reconcile,
            "TestRunner",
            ProcedureTraceOutcome::Completed,
            at,
        ),
        |t| t.artifact_count = 1,
    )
}

#[test]
fn redacted_receipts_use_stable_keys_and_reject_cross_workflow_and_duplicates() {
    let mut store = mem("root");
    let t = trace_of("root", "task", 10);
    assert!(store.commit(0, &trs(vec![t.clone()])).unwrap());
    assert!(store
        .commit(
            1,
            &trs(vec![with(t.clone(), |x| x.recorded_at_epoch_millis = 20)])
        )
        .is_err());
    assert!(store
        .commit(1, &trs(vec![with(t, |x| x.workflow_id = "foreign".into())]))
        .is_err());
    assert_eq!((store.read().traces.len(), store.read().revision), (1, 1));
    assert_eq!(
        InMemoryProcedureStore::new("root", store.read())
            .unwrap()
            .read(),
        store.read()
    );
}

fn sql(workflow: &str, path: &std::path::Path) -> SqlProcedureStore {
    SqlProcedureStore::open(workflow, Connection::open(path).unwrap()).unwrap()
}

fn dir() -> (std::path::PathBuf, std::path::PathBuf) {
    let mut p = std::env::temp_dir();
    p.push(
        format!(
            "aive-memory-store-{}-{:?}",
            std::process::id(),
            std::thread::current().id()
        )
        .replace(['(', ')', ' '], "_"),
    );
    std::fs::create_dir_all(&p).unwrap();
    let file = p.join(format!("bank-{}.db", rand_suffix()));
    (p, file)
}

fn rand_suffix() -> u128 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .unwrap()
        .as_nanos()
}

#[test]
fn candidate_evidence_and_structured_trace_survive_a_real_database_reopen() {
    let (_, file) = dir();
    let mut first = sql("root", &file);
    let def = definition("root", 1, ProcedureKind::Reflex);
    assert!(first.commit(0, &defs(def.clone())).unwrap());
    let both = ProcedureMutation {
        evidence_to_add: vec![evidence(&def.reference, "receipt-1")],
        traces_to_add: vec![trace_of("root", "task-1", 12)],
        ..Default::default()
    };
    assert!(first.commit(1, &both).unwrap());
    let reopened = sql("root", &file);
    assert_eq!(first.read().unwrap(), reopened.read().unwrap());
    assert_eq!(
        (
            reopened.read().unwrap().revision,
            reopened.read().unwrap().traces.len()
        ),
        (2, 1)
    );
}

#[test]
fn a_stale_writer_and_duplicate_receipts_are_rejected_without_partial_writes() {
    let (_, file) = dir();
    let (mut first, mut second) = (sql("root", &file), sql("root", &file));
    assert!(first
        .commit(0, &defs(definition("root", 1, ProcedureKind::Reflex)))
        .unwrap());
    let t = trace_of("root", "task-1", 12);
    assert!(!second.commit(0, &trs(vec![t.clone()])).unwrap());
    assert!(second.commit(1, &trs(vec![t.clone()])).unwrap());
    let both = ProcedureMutation {
        definitions_to_add: vec![definition("root", 2, ProcedureKind::Reflex)],
        traces_to_add: vec![t],
        ..Default::default()
    };
    assert!(first.commit(2, &both).is_err());
    assert_eq!(sql("root", &file).read().unwrap().revision, 2);
    let now = first.read().unwrap();
    assert_eq!((now.definitions.len(), now.traces.len()), (1, 1));
}

#[test]
fn a_malformed_persisted_candidate_fails_closed_on_reopen() {
    let (_, file) = dir();
    let mut store = sql("root", &file);
    assert!(store
        .commit(0, &defs(definition("root", 1, ProcedureKind::Reflex)))
        .unwrap());
    Connection::open(&file)
        .unwrap()
        .execute("UPDATE procedure_definition SET body = '{'", [])
        .unwrap();
    assert!(sql("root", &file).read().is_err());
}

#[test]
fn keyed_trace_reads_refuse_a_foreign_workflow_receipt_and_a_mismatched_operation() {
    for (corruption, operation) in [
        ("UPDATE procedure_trace SET body = replace(body, '\"workflowId\":\"root\"', '\"workflowId\":\"other\"')", "shell:x"),
        ("UPDATE procedure_trace SET operation = 'shell:other'", "shell:other"),
    ] {
        let (_, file) = dir();
        let mut store = sql("root", &file);
        let t = with(trace_of("root", "task-1", 12), |t| t.operation = Some("shell:x".into()));
        assert!(store.commit(0, &trs(vec![t])).unwrap());
        assert_eq!(store.trace_operations().unwrap(), [("shell:x".to_string(), 1)].into());
        assert_eq!(store.traces_for("shell:x").unwrap().len(), 1);
        Connection::open(&file).unwrap().execute(corruption, []).unwrap();
        assert!(sql("root", &file).traces_for(operation).is_err(), "{corruption}");
    }
}

#[test]
fn a_source_artifact_persists_across_reopen_and_is_never_removed() {
    let (_, file) = dir();
    let mut store = sql("root", &file);
    let source = ProcedureArtifact::from_source("root", "console.log('tested')").unwrap();
    let def = ProcedureDefinition {
        content_digest: source.digest.clone(),
        ..definition("root", 1, ProcedureKind::Reflex)
    };
    let m = ProcedureMutation {
        definitions_to_add: vec![def.clone()],
        artifacts_to_add: vec![source.clone()],
        traces_to_add: vec![trace_of("root", "task-1", 12)],
        ..Default::default()
    };
    assert!(store.commit(0, &m).unwrap());
    let reopened = sql("root", &file).read().unwrap();
    assert_eq!(
        (
            reopened.artifacts,
            reopened.definitions,
            reopened.traces.len(),
            reopened.revision
        ),
        (vec![source.clone()], vec![def], 1, 1)
    );
    assert_eq!(
        sql("root", &file).artifact(&source.digest).unwrap(),
        Some(source.clone())
    );
    // A tampered artifact is refused by the same checks that guard every write.
    let tampered = ProcedureArtifact {
        source: "tampered".into(),
        ..source
    };
    let bad = ProcedureMutation {
        artifacts_to_add: vec![ProcedureArtifact {
            digest: format!("sha256:{}", "b".repeat(64)),
            ..tampered
        }],
        ..Default::default()
    };
    assert!(store.commit(1, &bad).is_err());
}

#[test]
fn an_invalid_trace_is_not_recorded_and_does_not_bump_the_revision() {
    let (_, file) = dir();
    let mut store = sql("root", &file);
    assert!(store
        .commit(0, &trs(vec![trace_of("foreign", "task-1", 12)]))
        .is_err());
    assert_eq!(sql("root", &file).read().unwrap().revision, 0);
    assert!(store.read().unwrap().traces.is_empty());
}

#[test]
fn receipts_that_name_no_operation_are_kept_whole_past_any_former_cap() {
    let (_, file) = dir();
    let mut store = sql("root", &file);
    let receipt_n = |n: i64| trace_of("root", &format!("run-{n}"), n);
    assert!(store
        .commit(0, &trs((1..=5_000).map(receipt_n).collect()))
        .unwrap());
    assert!(store
        .commit(1, &trs((5_001..=5_003).map(receipt_n).collect()))
        .unwrap());
    let all = sql("root", &file).read().unwrap().traces;
    assert_eq!(all.len(), 5_003);
    assert_eq!(
        (all[0].task_run_id.as_str(), all[5_002].task_run_id.as_str()),
        ("run-1", "run-5003")
    );
}

/// The bank's folded records, and how many whole receipts it holds beside them.
fn folded(store: &SqlProcedureStore) -> (Vec<ProcedureTrace>, usize) {
    let (folds, whole): (Vec<_>, Vec<_>) = store
        .read()
        .unwrap()
        .traces
        .into_iter()
        .partition(|t| t.folded.is_some());
    (folds, whole.len())
}

fn uses(t: &ProcedureTrace) -> u32 {
    t.folded.as_ref().unwrap().uses
}

#[test]
fn the_runs_of_one_action_become_one_record_however_many_there_are() {
    let mut bank = SqlProcedureStore::open_in_memory("root").unwrap();
    for i in 1..=500 {
        assert!(bank.add_missing(&trs(vec![receipt_in_root(i)])).unwrap());
    }
    let (folds, whole) = folded(&bank);
    assert_eq!((folds.len(), whole), (1, fold::WHOLE));
    assert_eq!(uses(&folds[0]) as usize, 500 - fold::WHOLE);
    // It is the newest folded run's own receipt.
    assert_eq!(folds[0].task_run_id, format!("tr-{}", 500 - fold::WHOLE));
    let habit = &HabitReach { banks: vec![&bank] }
        .formed_habits(HabitSettings::default())
        .unwrap()[0];
    assert_eq!((habit.uses, habit.completed_uses), (500, 500));
    assert_eq!(habit.first_used_at_epoch_millis, 1);
}

#[test]
fn different_values_and_endings_are_never_added_together() {
    let mut bank = SqlProcedureStore::open_in_memory("root").unwrap();
    for i in 0..60 {
        let t = with(receipt_in_root(i + 1), |t| {
            t.slots = vec![slot("stage", if i % 2 == 0 { "dev" } else { "prod" })];
            if i % 3 == 0 {
                t.outcome = ProcedureTraceOutcome::Failed;
            }
        });
        assert!(bank.add_missing(&trs(vec![t])).unwrap());
    }
    let (folds, whole) = folded(&bank);
    assert_eq!((folds.len(), whole), (4, fold::WHOLE));
    assert_eq!(folds.iter().map(uses).sum::<u32>() as usize + whole, 60);
}

#[test]
fn a_folded_run_reported_again_is_not_counted_again() {
    let (_, file) = dir();
    let mut bank = sql("root", &file);
    let receipts: Vec<ProcedureTrace> = (1..=20)
        .flat_map(|i| {
            let run = receipt_in_root(i);
            let review = with(run.clone(), |t| {
                t.phase = ProcedureTracePhase::Verification;
                t.verification = if i == 3 {
                    ProcedureTraceVerification::Rejected
                } else {
                    ProcedureTraceVerification::Verified
                };
            });
            [run, review]
        })
        .collect();
    for t in &receipts {
        assert!(bank.add_missing(&trs(vec![t.clone()])).unwrap());
    }
    let before = bank.read().unwrap();
    let mut reopened = sql("root", &file);
    for t in &receipts {
        assert!(!reopened.add_missing(&trs(vec![t.clone()])).unwrap());
        assert!(reopened
            .commit(before.revision, &trs(vec![t.clone()]))
            .is_err());
    }
    assert_eq!(reopened.read().unwrap(), before);
}

#[test]
fn a_review_that_comes_after_its_run_was_folded_is_counted_once() {
    let mut bank = SqlProcedureStore::open_in_memory("root").unwrap();
    let mut all: Vec<ProcedureTrace> = (1..=30).map(receipt_in_root).collect();
    assert!(bank.commit(0, &trs(all.clone())).unwrap());
    use ProcedureTraceVerification::{Rejected, Verified};
    // The fourth is approved and then turned back; the last folded one is the record's own receipt.
    for (run, verdict) in [(3, Verified), (4, Verified), (4, Rejected), (24, Verified)] {
        let review = with(receipt_in_root(run), |t| {
            t.phase = ProcedureTracePhase::Verification;
            t.verification = verdict;
            t.recorded_at_epoch_millis = 100 + run;
        });
        assert!(bank.add_missing(&trs(vec![review.clone()])).unwrap());
        assert!(!bank.add_missing(&trs(vec![review.clone()])).unwrap());
        all.push(review);
    }
    let reach = HabitReach { banks: vec![&bank] };
    let kept = &reach.formed_habits(HabitSettings::default()).unwrap()[0];
    let whole = &formation::form(&all, HabitSettings::default())[0];
    let counts = |h: &FormedHabit| {
        (
            h.uses,
            h.verified_uses,
            h.rejected_uses,
            h.uses_since_decline,
            h.last_decline_at_epoch_millis,
        )
    };
    assert_eq!(counts(kept), counts(whole));
    assert_eq!((kept.uses, kept.rejected_uses), (30, 1));
}

#[test]
fn counts_since_a_decline_and_the_order_of_steps_survive_folding() {
    let mut bank = SqlProcedureStore::open_in_memory("root").unwrap();
    let mut all = Vec::new();
    for i in 1..=60i64 {
        let op = [
            "github-action:ci.yml",
            "repository:merge",
            "deployment:production",
        ][(i % 3) as usize];
        let run = with(receipt("root", i * 10, op), |t| {
            t.task_run_id = format!("tr-{i}")
        });
        all.push(run.clone());
        assert!(bank.add_missing(&trs(vec![run.clone()])).unwrap());
        if i == 31 {
            let declined = with(run, |t| {
                t.phase = ProcedureTracePhase::Verification;
                t.verification = ProcedureTraceVerification::Rejected;
                t.recorded_at_epoch_millis += 1;
            });
            all.push(declined.clone());
            assert!(bank.add_missing(&trs(vec![declined])).unwrap());
        }
    }
    let reach = HabitReach { banks: vec![&bank] };
    let settings = HabitSettings::default();
    assert_eq!(
        reach.formed_habits(settings).unwrap(),
        formation::form(&all, settings)
    );
    assert_eq!(
        crate::habits::sequences::form_slotted(
            &reach.executions().unwrap(),
            &|op: &str| op.split(':').next().map(String::from),
            settings
        ),
        crate::habits::sequences::form_slotted(
            &formation::executions(&all),
            &|op: &str| op.split(':').next().map(String::from),
            settings
        )
    );
}

/// A bank of version 0 named what was said by a hash over UTF-16 units: opened, it is held under today's key, and saying it again adds nothing.
#[test]
fn a_bank_of_version_0_holds_what_was_said_under_todays_key() {
    let (_, file) = dir();
    let mut said = with(
        decision(5, CI, ProcedureDeliberationOutcome::Stands, None, None),
        |t| t.workflow_id = "root".into(),
    );
    said.deliberation.as_mut().unwrap().text = "Doğru \u{1F600}".into();
    let run = receipt_in_root(1);
    let mut bank = sql("root", &file);
    let cited = definition("root", 1, ProcedureKind::Habit);
    let mut cites = evidence(&cited.reference, "ev-1");
    cites.receipt_id = said.receipt_key();
    cites.task_run_id = said.task_run_id.clone();
    let all = ProcedureMutation {
        definitions_to_add: vec![cited],
        evidence_to_add: vec![cites.clone()],
        ..trs(vec![said.clone(), run.clone()])
    };
    assert!(bank.commit(0, &all).unwrap());
    let held = bank.read().unwrap();
    drop(bank);
    let was = said.receipt_key_with(former::text_hash_hex);
    assert_ne!(was, said.receipt_key());
    cites.receipt_id = was.clone();
    let c = Connection::open(&file).unwrap();
    c.execute(
        "UPDATE procedure_trace SET receipt_key = ? WHERE receipt_key = ?",
        [&was, &said.receipt_key()],
    )
    .unwrap();
    c.execute(
        "UPDATE procedure_evidence SET receipt_id = ?, body = ?",
        [&was, &serde_json::to_string(&cites).unwrap()],
    )
    .unwrap();
    c.execute_batch("PRAGMA user_version = 0").unwrap();
    drop(c);

    let mut bank = sql("root", &file);
    assert_eq!(bank.read().unwrap(), held);
    assert!(!bank.add_missing(&trs(vec![said, run])).unwrap());
    let version: i64 = bank
        .conn
        .query_row("PRAGMA user_version", [], |r| r.get(0))
        .unwrap();
    assert_eq!(version, SCHEMA_VERSION);
}

#[test]
fn what_is_said_about_a_habit_stays_whole() {
    let mut bank = SqlProcedureStore::open_in_memory("root").unwrap();
    let said = with(
        decision(5, CI, ProcedureDeliberationOutcome::Stands, None, None),
        |t| t.workflow_id = "root".into(),
    );
    assert!(bank.add_missing(&trs(vec![said.clone()])).unwrap());
    assert!(bank
        .commit(1, &trs((1..=40).map(receipt_in_root).collect()))
        .unwrap());
    let (folds, whole) = folded(&bank);
    // The runs before the decision and those after it are counted apart.
    assert_eq!((folds.len(), whole), (2, fold::WHOLE + 1));
    assert!(bank.traces_for(CI).unwrap().contains(&said));
}

#[test]
fn a_folded_bank_brought_in_again_adds_its_weight() {
    let mut bank = SqlProcedureStore::open_in_memory("root").unwrap();
    assert!(bank
        .commit(0, &trs((1..=40).map(receipt_in_root).collect()))
        .unwrap());
    let held = bank.read().unwrap();
    let again = crate::habits::archives::added_with(&held, "again", &held);
    assert!(bank.commit(1, &again).unwrap());
    let reach = HabitReach { banks: vec![&bank] };
    assert_eq!(
        reach.formed_habits(HabitSettings::default()).unwrap()[0].uses,
        80
    );
}

/// A small deterministic generator (splitmix64), standing in for `kotlin.random.Random(seed)`.
struct Rng(u64);

impl Rng {
    fn next(&mut self) -> u64 {
        self.0 = self.0.wrapping_add(0x9E37_79B9_7F4A_7C15);
        let mut z = self.0;
        z = (z ^ (z >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
        z = (z ^ (z >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
        z ^ (z >> 31)
    }

    fn below(&mut self, n: u64) -> u64 {
        self.next() % n
    }
}

/// More operations than one keyed read of a bank could once take (64).
fn ops() -> Vec<String> {
    (0..70)
        .map(|i| format!("github-action:job{i}.yml"))
        .collect()
}

fn random_receipts(rng: &mut Rng, workflow: &str, count: usize, start: i64) -> Vec<ProcedureTrace> {
    let ops = ops();
    let mut out = Vec::new();
    let mut at = start;
    for i in 0..count {
        at += 1 + rng.below(5) as i64;
        let op = &ops[rng.below(ops.len() as u64) as usize];
        let run = format!("tr-{workflow}-{i}");
        let failed_run = rng.below(4) == 0;
        let base = |phase, outcome, when: i64, run: &str| {
            with(
                ProcedureTrace::new(workflow, "p", run, "t", phase, "Exec", outcome, when),
                |t| t.operation = Some(op.clone()),
            )
        };
        let mut exec = base(
            ProcedureTracePhase::Reconcile,
            if failed_run {
                ProcedureTraceOutcome::Failed
            } else {
                ProcedureTraceOutcome::Completed
            },
            at,
            &run,
        );
        if rng.below(2) == 0 {
            exec.slots = vec![ProcedureTraceSlot::new(
                "n",
                ProcedureParameterType::Integer,
                &rng.below(3).to_string(),
            )
            .unwrap()];
        }
        out.push(exec);
        if rng.below(3) == 0 {
            let mut v = base(
                ProcedureTracePhase::Verification,
                ProcedureTraceOutcome::Completed,
                at + 1,
                &run,
            );
            v.verification = if rng.below(2) == 0 {
                ProcedureTraceVerification::Verified
            } else {
                ProcedureTraceVerification::Rejected
            };
            out.push(v);
        }
        if rng.below(25) == 0 {
            let idx = ops.iter().position(|o| o == op).unwrap();
            let mut d = base(
                ProcedureTracePhase::Deliberation,
                ProcedureTraceOutcome::Completed,
                at + 2,
                &format!("d-{run}"),
            );
            d.deliberation = Some(
                ProcedureTraceDeliberation::new(
                    ProcedureDeliberationOutcome::Overrides,
                    "keeper",
                    "because",
                    Some("use another"),
                    Some(&ops[(idx + 1) % ops.len()]),
                )
                .unwrap(),
            );
            out.push(d);
        }
    }
    out
}

#[test]
fn keyed_reads_equal_forming_from_every_receipt() {
    for seed in 0..5u64 {
        let mut rng = Rng(seed);
        let mut root = SqlProcedureStore::open_in_memory("root").unwrap();
        let mut child = SqlProcedureStore::open_in_memory("child").unwrap();
        let root_traces = random_receipts(&mut rng, "root", 1_300, 0);
        let child_traces = random_receipts(&mut rng, "child", 400, 100_000);
        assert!(root.commit(0, &trs(root_traces.clone())).unwrap());
        assert!(child.commit(0, &trs(child_traces.clone())).unwrap());
        let all: Vec<ProcedureTrace> = [root_traces, child_traces].concat();
        let reach = HabitReach {
            banks: vec![&child, &root],
        };
        let named = all.iter().filter(|t| t.operation.is_some()).count();
        assert!(reach.operations().unwrap().values().sum::<usize>() < named);
        // Values used equally often may be listed in another order: folding is not told which was seen first.
        let by_value = |mut habits: Vec<FormedHabit>| {
            for s in habits.iter_mut().flat_map(|h| &mut h.slots) {
                s.values.sort_by(|a, b| a.value.cmp(&b.value));
            }
            habits
        };
        let formed = by_value(reach.formed_habits(HabitSettings::default()).unwrap());
        assert_eq!(formed.len(), 70);
        assert_eq!(
            formed,
            by_value(formation::form(&all, HabitSettings::default()))
        );
        let held: Vec<ProcedureTrace> = [&child, &root]
            .iter()
            .flat_map(|b| b.read().unwrap().traces)
            .collect();
        for operation in [None, Some(ops()[0].as_str())] {
            assert_eq!(
                reach.habit_entries(operation, 40).unwrap(),
                crate::habits::log::entries(&held, operation, 40)
            );
        }
        assert_eq!(
            reach.sequences(HabitSettings::default()).unwrap(),
            crate::habits::sequences::form(&all, HabitSettings::default())
        );
    }
}

#[test]
fn the_attempt_journal_never_lets_one_attempt_begin_twice_and_survives_a_reopen() {
    let mut mem = InMemoryAttemptJournal::default();
    assert!(mem.begin("tr#1"));
    assert!(!mem.begin("tr#1"));
    let (_, file) = dir();
    let mut first = SqlAttemptJournal::open(Connection::open(&file).unwrap()).unwrap();
    assert!(first.begin("tr#1"));
    assert!(first.begin("tr#2"));
    assert!(!first.begin("tr#1"));
    drop(first);
    let mut reopened = SqlAttemptJournal::open(Connection::open(&file).unwrap()).unwrap();
    assert!(!reopened.begin("tr#1"));
    assert!(!reopened.begin("tr#2"));
    assert!(reopened.begin("tr#3"));
}

#[test]
fn the_sidecar_is_found_by_digest_across_the_banks_in_reach_and_only_when_it_matches_its_address() {
    let (mut root, child) = (
        SqlProcedureStore::open_in_memory("root").unwrap(),
        SqlProcedureStore::open_in_memory("child").unwrap(),
    );
    let artifact = ProcedureArtifact::from_source("root", "the body").unwrap();
    let m = ProcedureMutation {
        artifacts_to_add: vec![artifact.clone()],
        ..Default::default()
    };
    assert!(root.commit(0, &m).unwrap());
    let reach = HabitReach {
        banks: vec![&child, &root],
    };
    assert_eq!(reach.artifact(&artifact.digest).unwrap(), Some(artifact));
    let unknown = format!("sha256:{}", "0".repeat(64));
    assert_eq!(reach.artifact(&unknown).unwrap(), None);
    let _ = (CI, receipt("a", 1, CI));
}

#[test]
fn an_unreadable_bank_is_an_error_and_never_no_habits() {
    let (_, file) = dir();
    let mut bank = sql("root", &file);
    let receipts = (1..=3).map(receipt_in_root).collect();
    assert!(bank.commit(0, &trs(receipts)).unwrap());
    let reach = HabitReach { banks: vec![&bank] };
    assert_eq!(
        reach.formed_habits(HabitSettings::default()).unwrap().len(),
        1
    );
    Connection::open(&file)
        .unwrap()
        .execute("UPDATE procedure_trace SET body = '{'", [])
        .unwrap();
    assert!(reach.formed_habits(HabitSettings::default()).is_err());
    assert!(reach.habit_entries(None, 40).is_err());
    assert!(reach.sequences(HabitSettings::default()).is_err());
}

fn receipt_in_root(i: i64) -> ProcedureTrace {
    with(receipt("root", i, CI), |t| {
        t.task_run_id = format!("tr-{i}")
    })
}

#[test]
fn adding_what_is_missing_writes_only_that_and_reads_no_other_row() {
    let (_, file) = dir();
    let mut bank = sql("root", &file);
    let artifact = ProcedureArtifact::from_source("root", "the body").unwrap();
    let with_body = |i: i64| ProcedureMutation {
        traces_to_add: vec![receipt_in_root(i)],
        artifacts_to_add: vec![artifact.clone()],
        ..Default::default()
    };
    assert!(bank.add_missing(&with_body(1)).unwrap());
    // The body is already held; only the receipt is new.
    assert!(bank.add_missing(&with_body(2)).unwrap());
    assert!(!bank.add_missing(&with_body(2)).unwrap());
    let held = bank.read().unwrap();
    assert_eq!(
        (held.traces.len(), held.artifacts.len(), held.revision),
        (2, 1, 2)
    );
    // A bank whose old rows cannot be read still records: a write looks its own keys up and nothing else.
    Connection::open(&file)
        .unwrap()
        .execute("UPDATE procedure_trace SET body = '{'", [])
        .unwrap();
    assert!(bank.add_missing(&with_body(3)).unwrap());
    let foreign = trs(vec![trace_of("other", "task", 1)]);
    assert!(bank.add_missing(&foreign).is_err());
}
