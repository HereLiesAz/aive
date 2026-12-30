//! `EventChain.fold` against Kotlin's `EventChain.foldInKotlin`
//! (`RustFixtureTest` in `shared/src/desktopTest` checks the fixture against that Kotlin and writes it):
//! 400 random journals (empty, JSON-shaped, non-ASCII, surrogate pairs, empty and long payloads). Every case must fold to
//! Kotlin's count and tip.

use aive_core::workflow::chain::{fold, GENESIS};

fn payload(token: &str) -> String {
    if token == "_" {
        return String::new();
    }
    token
        .split('.')
        .map(|cp| char::from_u32(u32::from_str_radix(cp, 16).unwrap()).expect("code point"))
        .collect()
}

#[test]
fn every_journal_folds_to_the_tip_kotlin_computes() {
    let fixture = include_str!("data/jvm_chain_fixture.txt");
    let mut cases = 0;
    let mut longest = 0;
    for line in fixture.lines() {
        let (input, want) = line.split_once(" = ").expect("case");
        let payloads: Vec<String> = if input == "-" {
            Vec::new()
        } else {
            input.split(',').map(payload).collect()
        };
        let (count, tip) = want.split_once(' ').expect("count and tip");
        let got = fold(&payloads);
        assert_eq!(got.count, count.parse::<usize>().unwrap(), "case {cases}");
        assert_eq!(got.tip, tip, "case {cases}: {line}");
        longest = longest.max(payloads.iter().map(|p| p.len()).max().unwrap_or(0));
        cases += 1;
    }
    assert_eq!(cases, 400);
    assert!(
        longest > 128,
        "no payload spanned more than two SHA-256 blocks ({longest} bytes)"
    );
    assert_eq!(fold::<&str>(&[]).tip, GENESIS);
}
