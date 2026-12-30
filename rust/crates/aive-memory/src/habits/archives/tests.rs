//! Ported from `ProcedureArchivesTest`.

use super::*;
use crate::habits::store::*;
use crate::habits::trace::*;

fn sample(workflow: &str) -> (ProcedureArtifact, ProcedureDefinition) {
    let artifact = ProcedureArtifact::from_source(workflow, "echo procedural source").unwrap();
    let definition = ProcedureDefinition {
        reference: ProcedureReference {
            workflow_id: workflow.into(),
            name: "verify-build".into(),
            version: 1,
        },
        kind: ProcedureKind::Reflex,
        summary: "Verify build with known test runner".into(),
        content_digest: artifact.digest.clone(),
        source_episode_ids: vec![EpisodeId {
            value: "episode".into(),
        }],
        parameters: vec![],
        steps: vec![ProcedureStep {
            id: "test".into(),
            executor_kind: "TestRunner".into(),
            operation_id: "verified-task".into(),
            side_effect: ProcedureSideEffect::ReadOnly,
            parameter_bindings: Default::default(),
            depends_on: vec![],
        }],
        preconditions: vec![],
        verification_checks: vec![],
        created_at_epoch_millis: 42,
    };
    (artifact, definition)
}

fn episodes() -> HashSet<String> {
    ["episode".to_string()].into_iter().collect()
}

#[test]
fn the_digest_matches_a_known_vector_and_tampering_fails() {
    assert_eq!(
        crate::habits::action::fingerprint("abc").unwrap(),
        "sha256:ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    );
    let artifact = ProcedureArtifact::from_source("workflow", "safe").unwrap();
    artifact.verify().unwrap();
    let altered = ProcedureArtifact {
        source: "tampered".into(),
        ..artifact
    };
    assert_eq!(altered.verify(), Err(Invalid::Tampered));
}

#[test]
fn export_import_requires_real_source_evidence_and_the_exact_workflow() {
    let (artifact, definition) = sample("workflow");
    let snapshot = ProcedureSnapshot {
        revision: 8,
        definitions: vec![definition],
        artifacts: vec![artifact.clone()],
        ..Default::default()
    };
    let exported = export("workflow", &snapshot).unwrap();
    assert_eq!(
        decode(&exported, "workflow", &episodes()).unwrap(),
        snapshot
    );
    assert!(matches!(
        decode(&exported, "other", &episodes()),
        Err(Invalid::Foreign(_))
    ));
    assert!(matches!(
        decode(&exported, "workflow", &HashSet::new()),
        Err(Invalid::Missing(_))
    ));
    assert!(matches!(
        decode("{", "workflow", &episodes()),
        Err(Invalid::Unreadable(_))
    ));
    let no_source = ProcedureSnapshot {
        artifacts: vec![],
        ..snapshot.clone()
    };
    assert!(matches!(
        decode(
            &export("workflow", &no_source).unwrap(),
            "workflow",
            &episodes()
        ),
        Err(Invalid::Missing(_))
    ));
    let tampered = ProcedureSnapshot {
        artifacts: vec![ProcedureArtifact {
            source: "altered".into(),
            ..artifact
        }],
        ..snapshot
    };
    assert_eq!(
        decode(
            &export("workflow", &tampered).unwrap(),
            "workflow",
            &episodes()
        ),
        Err(Invalid::Tampered)
    );
    assert!(matches!(
        export("other-owner", &sample("workflow").1.into_snapshot()),
        Err(Invalid::Foreign(_))
    ));
}

trait IntoSnapshot {
    fn into_snapshot(self) -> ProcedureSnapshot;
}

impl IntoSnapshot for ProcedureDefinition {
    fn into_snapshot(self) -> ProcedureSnapshot {
        ProcedureSnapshot {
            definitions: vec![self],
            ..Default::default()
        }
    }
}

#[test]
fn every_imported_record_is_added_under_its_own_prefix_and_nothing_held_is_touched() {
    let (source, first) = sample("workflow");
    let trace = ProcedureTrace::new(
        "workflow",
        "p",
        "run-1",
        "t",
        ProcedureTracePhase::Reconcile,
        "X",
        ProcedureTraceOutcome::Completed,
        1,
    );
    let evidence = ProcedureEvidence {
        id: "ev-1".into(),
        procedure: first.reference.clone(),
        source_episode_id: EpisodeId {
            value: "episode".into(),
        },
        task_run_id: "run-1".into(),
        receipt_id: trace.receipt_key(),
        outcome: ProcedureEvidenceOutcome::Completed,
        recorded_at_epoch_millis: 2,
    };
    let incoming = ProcedureSnapshot {
        definitions: vec![first],
        evidence: vec![evidence],
        traces: vec![trace],
        artifacts: vec![source.clone()],
        ..Default::default()
    };
    let mut store = InMemoryProcedureStore::new("workflow", ProcedureSnapshot::default()).unwrap();
    assert!(store
        .commit(0, &added_with(&incoming, "ia.", &store.read()))
        .unwrap());
    // The very same document again, under another import's prefix: held twice, the first copy untouched.
    assert!(store
        .commit(1, &added_with(&incoming, "ib.", &store.read()))
        .unwrap());
    let held = store.read();
    assert_eq!(held.definitions.len(), 2);
    let names: HashSet<&str> = held
        .definitions
        .iter()
        .map(|d| d.reference.name.as_str())
        .collect();
    assert_eq!(
        names,
        ["ia.verify-build", "ib.verify-build"].into_iter().collect()
    );
    assert_eq!((held.evidence.len(), held.traces.len()), (2, 2));
    // Each copy's evidence points at its own copy's definition and receipt.
    for e in &held.evidence {
        assert!(held.definitions.iter().any(|d| d.reference == e.procedure));
        let receipt = held
            .traces
            .iter()
            .find(|t| t.receipt_key() == e.receipt_id)
            .expect("its receipt");
        assert_eq!(receipt.task_run_id, e.task_run_id);
    }
    // A source is addressed by the digest of its bytes: identical bytes are one source.
    assert_eq!(held.artifacts, vec![source]);
    // An empty file adds nothing.
    assert_eq!(
        added_with(&ProcedureSnapshot::default(), "ic.", &held),
        ProcedureMutation::default()
    );
}

#[test]
fn two_long_ids_that_differ_only_at_the_end_stay_two_when_imported() {
    let of = |end: &str| {
        ProcedureTrace::new(
            "workflow",
            "p",
            &format!("{}{end}", "r".repeat(100)),
            "t",
            ProcedureTracePhase::Reconcile,
            "X",
            ProcedureTraceOutcome::Completed,
            1,
        )
    };
    let incoming = ProcedureSnapshot {
        traces: vec![of("1"), of("2")],
        ..Default::default()
    };
    let added = added_with(&incoming, &"p".repeat(60), &ProcedureSnapshot::default());
    assert_eq!(added.traces_to_add.len(), 2);
    assert_ne!(
        added.traces_to_add[0].task_run_id,
        added.traces_to_add[1].task_run_id
    );
}
