//! `downstreamOf` against Kotlin's `downstreamOfInKotlin`
//! (`RustFixtureTest` in `shared/src/desktopTest` checks the fixture against that Kotlin and writes it): 1,500 random
//! definitions (repeated ids, missing ids, self edges, cycles). Every case must give Kotlin's tasks in Kotlin's order.

use aive_core::workflow::downstream::{downstream_of, Node};

fn list(token: &str) -> Vec<String> {
    if token == "-" {
        Vec::new()
    } else {
        token.split(',').map(str::to_owned).collect()
    }
}

#[test]
fn every_failure_has_the_downstream_kotlin_finds_in_kotlins_order() {
    let fixture = include_str!("data/jvm_downstream_fixture.txt");
    let mut cases = 0;
    let mut nonempty = 0;
    for line in fixture.lines() {
        let (input, want) = line.split_once(" = ").expect("case");
        let mut parts = input.split(' ');
        let failed = parts.next().unwrap();
        let tasks: Vec<Node> = parts
            .map(|p| {
                let (id, deps) = p.split_once(':').expect("id:deps");
                Node {
                    id: id.to_owned(),
                    depends_on: list(deps),
                }
            })
            .collect();
        let want = list(want);
        assert_eq!(downstream_of(&tasks, failed), want, "case {cases}: {line}");
        nonempty += usize::from(!want.is_empty());
        cases += 1;
    }
    assert_eq!(cases, 1500);
    assert!(
        nonempty >= 300,
        "only {nonempty} cases found anything downstream"
    );
}
