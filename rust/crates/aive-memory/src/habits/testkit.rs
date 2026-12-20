//! Receipt builders the tests share.

use super::trace::*;

pub(super) const CI: &str = "github-action:ci.yml";

/// A finished execution receipt of `operation` in workflow `run` at `at`.
pub(super) fn receipt(run: &str, at: i64, operation: &str) -> ProcedureTrace {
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
    t.operation = Some(operation.into());
    t
}

pub(super) fn with(mut t: ProcedureTrace, f: impl FnOnce(&mut ProcedureTrace)) -> ProcedureTrace {
    f(&mut t);
    t
}

pub(super) fn failed(t: ProcedureTrace) -> ProcedureTrace {
    with(t, |t| t.outcome = ProcedureTraceOutcome::Failed)
}

/// A verification receipt beside the execution of `run`.
pub(super) fn verification(
    run: &str,
    at: i64,
    operation: &str,
    v: ProcedureTraceVerification,
) -> ProcedureTrace {
    with(receipt(run, at, operation), |t| {
        t.phase = ProcedureTracePhase::Verification;
        t.verification = v;
    })
}

pub(super) fn slot(name: &str, value: &str) -> ProcedureTraceSlot {
    ProcedureTraceSlot::new(name, ProcedureParameterType::Identifier, value).unwrap()
}

/// A written decision about `operation`.
pub(super) fn decision(
    at: i64,
    operation: &str,
    outcome: ProcedureDeliberationOutcome,
    alternative: Option<&str>,
    alternative_operation: Option<&str>,
) -> ProcedureTrace {
    with(
        ProcedureTrace::new(
            "w-d",
            "project",
            "deliberation",
            "habit-deliberation",
            ProcedureTracePhase::Deliberation,
            "Deliberation",
            ProcedureTraceOutcome::Running,
            at,
        ),
        |t| {
            t.attempt = 0;
            t.operation = Some(operation.into());
            t.deliberation = Some(
                ProcedureTraceDeliberation::new(
                    outcome,
                    "keeper",
                    "It deploys to the wrong stage.",
                    alternative,
                    alternative_operation,
                )
                .unwrap(),
            );
        },
    )
}
