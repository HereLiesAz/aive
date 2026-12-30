//! `retryBackoffMillis` against Kotlin's `retryBackoffMillisInKotlin`
//! (`RustFixtureTest` in `shared/src/desktopTest` checks the fixture against that Kotlin and writes it):
//! 2,000 attempts (including 0, negatives and the 32-bit extremes) and seeds (including non-ASCII text and
//! surrogate pairs). Every case must wait exactly as long as Kotlin does.

use aive_core::workflow::backoff::retry_backoff_millis;

#[test]
fn every_attempt_waits_as_long_as_kotlin_says() {
    let fixture = include_str!("data/jvm_backoff_fixture.txt");
    let mut cases = 0;
    let mut distinct = std::collections::HashSet::new();
    for line in fixture.lines() {
        let (input, want) = line.split_once(" = ").expect("case");
        let (attempt, seed) = input.split_once(' ').expect("attempt and seed");
        let seed: String = if seed == "-" {
            String::new()
        } else {
            seed.split(',')
                .map(|cp| char::from_u32(u32::from_str_radix(cp, 16).unwrap()).expect("code point"))
                .collect()
        };
        let attempt: i32 = attempt.parse().unwrap();
        let want: i64 = want.parse().unwrap();
        assert_eq!(
            retry_backoff_millis(attempt, &seed),
            want,
            "case {cases}: {line}"
        );
        distinct.insert(want);
        cases += 1;
    }
    assert_eq!(cases, 2000);
    assert!(
        distinct.len() > 500,
        "only {} distinct waits",
        distinct.len()
    );
}
