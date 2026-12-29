//! Ported from `HabitLogTest`.

use super::*;
use crate::habits::testkit::*;

const OP: &str = CI;

fn at(
    run: &str,
    at: i64,
    phase: ProcedureTracePhase,
    outcome: ProcedureTraceOutcome,
) -> ProcedureTrace {
    with(receipt(run, at, OP), |t| {
        t.task_run_id = format!("tr-{run}-{at}");
        t.project_id = "p".into();
        t.phase = phase;
        t.outcome = outcome;
    })
}

#[test]
fn every_kind_of_receipt_reads_as_one_line_newest_first() {
    use ProcedureTraceOutcome::*;
    use ProcedureTracePhase::*;
    let traces = vec![
        with(at("r1", 1_000, Dispatch, Running), |t| {
            t.environment = Some("acme/web".into())
        }),
        with(at("r1", 2_000, Reconcile, Completed), |t| {
            t.environment = Some("acme/web".into())
        }),
        with(at("r1", 3_000, Verification, Completed), |t| {
            t.verification = ProcedureTraceVerification::Rejected
        }),
        with(at("r1", 4_000, Flag, Running), |t| {
            t.flag = Some(
                ProcedureTraceFlag::new(
                    ProcedureFlagSource::Handled,
                    "qa",
                    "It assumed a clean tree.",
                    true,
                )
                .unwrap(),
            )
        }),
        with(at("r1", 5_000, Deliberation, Running), |t| {
            t.deliberation = Some(
                ProcedureTraceDeliberation::new(
                    ProcedureDeliberationOutcome::Overrides,
                    "keeper",
                    "Wrong stage.",
                    Some("Use v2."),
                    Some("github-action:ci-v2.yml"),
                )
                .unwrap(),
            )
        }),
    ];
    let log = entries(&traces, None, DEFAULT_LIMIT);
    assert_eq!(
        log.iter().map(|e| e.kind).collect::<Vec<_>>(),
        [
            LogKind::Decision,
            LogKind::Flag,
            LogKind::Reviewed,
            LogKind::Finished,
            LogKind::Started
        ]
    );
    let text = render(&log);
    for needle in [
        format!("1970-01-01 00:00 UTC  decision {OP}  overrides by keeper: \"Wrong stage.\" Instead: \"Use v2.\" (github-action:ci-v2.yml)"),
        "handled flag by qa: \"It assumed a clean tree.\" (written with untrusted content in view)".to_string(),
        "a reviewer turned it back".to_string(),
        "completed in acme/web, run r1".to_string(),
        "started in acme/web, run r1".to_string(),
    ] {
        assert!(text.contains(&needle), "{needle} in {text}");
    }
}

#[test]
fn a_filter_a_limit_duplicates_and_unnamed_receipts_are_handled() {
    use ProcedureTraceOutcome::Completed;
    use ProcedureTracePhase::Reconcile;
    let other = "deployment:production";
    let one = at("r1", 1_000, Reconcile, Completed);
    let mk = |run: &str, t: i64, op: Option<&str>| {
        with(at(run, t, Reconcile, Completed), |x| {
            x.operation = op.map(Into::into)
        })
    };
    let traces = vec![
        one.clone(),
        one,
        mk("r2", 2_000, Some(OP)),
        mk("r3", 3_000, Some(other)),
        mk("r4", 4_000, None),
    ];
    assert_eq!(
        entries(&traces, Some(OP), DEFAULT_LIMIT)
            .iter()
            .map(|e| e.at_epoch_millis)
            .collect::<Vec<_>>(),
        [2_000, 1_000]
    );
    let all: std::collections::HashSet<String> = entries(&traces, None, DEFAULT_LIMIT)
        .into_iter()
        .map(|e| e.operation)
        .collect();
    assert_eq!(
        all,
        [OP.to_string(), other.to_string()].into_iter().collect()
    );
    assert_eq!(entries(&traces, None, 1).len(), 1);
    assert_eq!(render(&[]), "");
}

#[test]
fn folded_runs_read_as_one_line_with_their_count() {
    let mut t = at(
        "r1",
        120_000,
        ProcedureTracePhase::Reconcile,
        ProcedureTraceOutcome::Completed,
    );
    t.verification = ProcedureTraceVerification::Verified;
    t.folded = Some(ProcedureTraceFold {
        uses: 7,
        first_at_epoch_millis: 60_000,
        newest_at_epoch_millis: vec![120_000],
        followed_by: vec![],
    });
    let line = &entries(&[t], None, 10)[0];
    assert_eq!(
        line.text,
        "completed 7 times, approved by a reviewer, first at 1970-01-01 00:01 UTC, run r1"
    );
}
