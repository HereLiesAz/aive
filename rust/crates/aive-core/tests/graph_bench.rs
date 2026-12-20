//! A bench, not a check: how long the workflow graph validator takes at the sizes a definition reaches, on the worst shape for
//! it (every task a mutating repository operation or a chat post, so each needs its approval-ancestor search, behind one long
//! chain). Run in CI with `cargo test --release -p aive-core --test graph_bench -- --ignored --nocapture`; it prints, it asserts
//! only that a well-formed definition has no errors.

use aive_core::workflow::graph::{validate, Condition, PlacedWork, TaskNode};
use std::time::Instant;

fn chain(n: usize) -> Vec<TaskNode> {
    (0..n)
        .map(|i| TaskNode {
            id: format!("t{i}"),
            depends_on: if i == 0 {
                Vec::new()
            } else {
                vec![format!("t{}", i - 1)]
            },
            condition: Condition::Always,
            has_executor_or_role: true,
            human_approval: i == 0,
            effectful: false,
            plan_gate: false,
            placed: if i == 0 {
                PlacedWork::Other
            } else {
                PlacedWork::RepositoryMutation
            },
            inputs: Vec::new(),
        })
        .collect()
}

#[test]
#[ignore = "a bench: run with --ignored --nocapture"]
fn validator_at_the_sizes_a_definition_reaches() {
    println!("graph validator, tasks | best of 5, microseconds:");
    for n in [100, 1_000, 5_000] {
        let tasks = chain(n);
        let best = (0..5)
            .map(|_| {
                let at = Instant::now();
                let errors = validate(&tasks);
                assert!(errors.is_empty());
                at.elapsed().as_micros()
            })
            .min()
            .unwrap_or_default();
        println!("{n:6} | {best}");
    }
}
