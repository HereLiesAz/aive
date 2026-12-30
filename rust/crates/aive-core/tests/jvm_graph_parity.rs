//! The graph validator against Kotlin's `WorkflowGraphValidator.validateInKotlin`
//! (`RustFixtureTest` in `shared/src/desktopTest` checks the fixture against that Kotlin and writes it): 600 random definitions
//! (repeated ids, missing ids, self and forward edges, cycles, approval ancestors, chat posts, repository mutations). Every
//! case must give Kotlin's errors in Kotlin's order.

use aive_core::workflow::graph::{
    validate, Condition, GraphError, InputBinding, PlacedWork, TaskNode,
};

fn list(token: &str) -> Vec<String> {
    if token == "-" {
        Vec::new()
    } else {
        token.split(',').map(str::to_owned).collect()
    }
}

fn task(line: &str) -> TaskNode {
    let t: Vec<&str> = line.split(' ').collect();
    let target = (t[4] != "-").then(|| t[4].to_owned());
    let condition = match (t[3], target) {
        ("always", _) => Condition::Always,
        ("any", Some(x)) => Condition::OnAnyOutcome(x),
        ("fail", Some(x)) => Condition::OnFailure(x),
        other => panic!("bad condition {other:?}"),
    };
    let inputs = list(t[10])
        .iter()
        .map(|pair| {
            let (port, from) = pair.split_once('=').expect("port=from");
            InputBinding {
                port: port.to_owned(),
                from_task: (from != "_").then(|| from.to_owned()),
            }
        })
        .collect();
    TaskNode {
        id: t[1].to_owned(),
        depends_on: list(t[2]),
        condition,
        has_executor_or_role: t[5] == "1",
        human_approval: t[6] == "1",
        effectful: t[7] == "1",
        plan_gate: t[8] == "1",
        placed: match t[9] {
            "other" => PlacedWork::Other,
            "repo" => PlacedWork::RepositoryMutation,
            "chat" => PlacedWork::ChatPost,
            other => panic!("bad placement {other}"),
        },
        inputs,
    }
}

fn error(line: &str) -> GraphError {
    let t: Vec<&str> = line.split(' ').collect();
    let id = t[2].to_owned();
    let other = t[3].to_owned();
    match t[1] {
        "DuplicateTaskId" => GraphError::DuplicateTaskId(id),
        "MissingDependency" => GraphError::MissingDependency {
            task: id,
            missing: other,
        },
        "MissingConditionTarget" => GraphError::MissingConditionTarget {
            task: id,
            missing: other,
        },
        "MissingExecutor" => GraphError::MissingExecutor(id),
        "MissingRepositoryMutationApproval" => GraphError::MissingRepositoryMutationApproval(id),
        "MissingStepApproval" => GraphError::MissingStepApproval(id),
        "UnboundContractInput" => GraphError::UnboundContractInput {
            task: id,
            port: other,
        },
        "SelfDependency" => GraphError::SelfDependency(id),
        "Cycle" => GraphError::Cycle(list(&id)),
        other => panic!("bad error kind {other}"),
    }
}

#[test]
fn every_definition_gets_kotlins_errors_in_kotlins_order() {
    let fixture = include_str!("data/jvm_graph_fixture.txt");
    let mut cases = 0;
    let mut clean = 0;
    let mut lines = fixture.lines().peekable();
    while let Some(head) = lines.next() {
        let n: usize = head
            .strip_prefix("C ")
            .expect("case header")
            .parse()
            .unwrap();
        let tasks: Vec<TaskNode> = (0..n).map(|_| task(lines.next().unwrap())).collect();
        let mut want = Vec::new();
        while let Some(l) = lines.peek() {
            if !l.starts_with("E ") {
                break;
            }
            want.push(error(lines.next().unwrap()));
        }
        assert_eq!(validate(&tasks), want, "case {cases}: {tasks:#?}");
        clean += usize::from(want.is_empty());
        cases += 1;
    }
    assert_eq!(cases, 600);
    assert!(
        clean >= 10,
        "only {clean} valid definitions: the fixture must also cover the accepting path"
    );
}
