//! Ported from `HabitInvocationTest` and `HabitStepReplayTest`.

use super::*;
use crate::habits::formation::{HabitOverride, HabitStrength};

fn habit(operation: &str, kind: &str) -> FormedHabit {
    FormedHabit {
        executor_kind: kind.into(),
        operation: operation.into(),
        uses: 5,
        completed_uses: 4,
        failed_uses: 1,
        last_used_at_epoch_millis: 1,
        strength: HabitStrength::Low,
        version: 1,
        ..FormedHabit::default()
    }
}

fn proposed(p: Proposal) -> ProposedTask {
    match p {
        Proposal::Proposed(t) => t,
        Proposal::Refused(why) => panic!("refused: {why}"),
    }
}

fn none() -> BTreeMap<String, String> {
    BTreeMap::new()
}

#[test]
fn every_kind_of_named_operation_rebuilds_its_executor() {
    let cases = [
        (
            "github-action:ci.yml",
            TaskExecutor::GitHubAction {
                workflow: "ci.yml".into(),
                git_ref: None,
                context_input: Some("aive_context".into()),
                inputs: none(),
            },
        ),
        (
            "deployment:production",
            TaskExecutor::Deployment {
                environment: "production".into(),
            },
        ),
        (
            "repository:merge",
            TaskExecutor::RepositoryOperation {
                operation: "merge".into(),
            },
        ),
        (
            "service:slack:post",
            TaskExecutor::ExternalService {
                service: "slack".into(),
                operation: Some("post".into()),
            },
        ),
        (
            "service:slack",
            TaskExecutor::ExternalService {
                service: "slack".into(),
                operation: None,
            },
        ),
        (
            "nested-workflow:release",
            TaskExecutor::NestedWorkflow {
                workflow_definition_id: "release".into(),
            },
        ),
    ];
    for (operation, executor) in cases {
        let task = proposed(propose(
            &habit(operation, "GitHubAction"),
            "t",
            None,
            &none(),
        ));
        assert_eq!(task.executor, executor, "{operation}");
        assert_eq!(task.id, "t");
        assert!(task.objective.contains("4 of 5 earlier uses completed"));
    }
}

#[test]
fn a_ref_and_inputs_are_accepted_only_as_the_short_typed_values_a_receipt_keeps() {
    let good: BTreeMap<String, String> = [("build-type", "debug"), ("retries", "3")]
        .iter()
        .map(|(k, v)| (k.to_string(), v.to_string()))
        .collect();
    let task = proposed(propose(
        &habit("github-action:ci.yml", "GitHubAction"),
        "t",
        Some("main"),
        &good,
    ));
    let TaskExecutor::GitHubAction {
        git_ref, inputs, ..
    } = task.executor
    else {
        panic!()
    };
    assert_eq!((git_ref.as_deref(), inputs), (Some("main"), good));
    for bad in [
        ("message", "fix the bug now please"),
        ("api_key", "plain"),
        ("path", "../../etc/passwd"),
    ] {
        let inputs: BTreeMap<String, String> = [(bad.0.to_string(), bad.1.to_string())].into();
        assert!(
            matches!(
                propose(
                    &habit("github-action:ci.yml", "GitHubAction"),
                    "t",
                    None,
                    &inputs
                ),
                Proposal::Refused(_)
            ),
            "{bad:?}"
        );
    }
    assert!(matches!(
        propose(
            &habit("github-action:ci.yml", "GitHubAction"),
            "t",
            Some("two words"),
            &none()
        ),
        Proposal::Refused(_)
    ));
    assert!(matches!(
        propose(
            &habit("deployment:production", "Deployment"),
            "t",
            Some("main"),
            &none()
        ),
        Proposal::Refused(_)
    ));
}

#[test]
fn what_cannot_be_rebuilt_faithfully_is_refused_not_guessed() {
    assert!(matches!(
        propose(
            &habit("github-action:ci.yml", "Distributed"),
            "t",
            None,
            &none()
        ),
        Proposal::Refused(_)
    ));
    assert!(matches!(
        propose(&habit("mystery:thing", "GitHubAction"), "t", None, &none()),
        Proposal::Refused(_)
    ));
    assert!(matches!(
        propose(&habit("github-action:", "GitHubAction"), "t", None, &none()),
        Proposal::Refused(_)
    ));
}

#[test]
fn a_standing_override_is_named_in_the_proposal_not_hidden_from_it() {
    let mut h = habit("github-action:ci.yml", "GitHubAction");
    h.habit_override = Some(HabitOverride {
        author: "keeper".into(),
        text: "Wrong stage.".into(),
        alternative: "Use the v2 job.".into(),
        alternative_operation: None,
        at_epoch_millis: 0,
        uses_since: 0,
        alternative_uses: None,
        retired: false,
    });
    let task = proposed(propose(&h, "t", None, &none()));
    assert!(
        task.objective
            .contains("An override stands (keeper): Wrong stage. Instead: Use the v2 job."),
        "{}",
        task.objective
    );
}
