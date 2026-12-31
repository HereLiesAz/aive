//! What the kept results say about the seeds. A culture earns its place by telling colonies apart: one that every
//! colony survives, or none does, is retired and its seed kept (section 3, *proposed* there and taken as the default).
//! Nothing is added up or flagged: it is worked out from the record each time, by making the culture again from its seed
//! and checking the answers that were handed on.

use std::collections::BTreeMap;

use serde::de::IgnoredAny;
use serde::Deserialize;

use super::{culture, GENERATOR};

/// What is read of one kept result: one colony's (one arrangement's) answer to one culture.
#[derive(Deserialize)]
pub(super) struct Record {
    generator: u32,
    seed: i64,
    arrangement: String,
    answer: String,
    tokens: f64,
    /// Requests that failed of themselves, which is no part of any condition.
    failed: u32,
    /// Set on a variant of a fossil, which is not the culture its seed makes.
    #[serde(default)]
    fossil: Option<IgnoredAny>,
}

/// The seeds that every colony has been through and that all of the results held, or none did. A result from another
/// generator, one with failed requests, one where nothing was asked and one on a fossil's variant say nothing.
pub(super) fn retired(records: Vec<Record>) -> Vec<i64> {
    let mut by_seed: BTreeMap<i64, Vec<&Record>> = BTreeMap::new();
    for record in &records {
        if record.generator == GENERATOR
            && record.fossil.is_none()
            && record.failed == 0
            && record.tokens > 0.0
        {
            by_seed.entry(record.seed).or_default().push(record);
        }
    }
    let colonies = crate::eval::colonies();
    by_seed
        .into_iter()
        .filter(|(seed, results)| {
            if !colonies
                .iter()
                .all(|name| results.iter().any(|r| r.arrangement == *name))
            {
                return false;
            }
            let made = culture(*seed);
            let held = results
                .iter()
                .filter(|r| made.last_checks().holds(&r.answer) == Ok(true))
                .count();
            held == 0 || held == results.len()
        })
        .map(|(seed, _)| seed)
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn results(seed: i64, answer: impl Fn(usize) -> String) -> Vec<Record> {
        crate::eval::colonies()
            .into_iter()
            .enumerate()
            .map(|(at, arrangement)| Record {
                generator: GENERATOR,
                seed,
                arrangement,
                answer: answer(at),
                tokens: 100.0,
                failed: 0,
                fossil: None,
            })
            .collect()
    }

    #[test]
    fn a_seed_that_tells_no_colonies_apart_is_retired_once_all_have_been_through_it() {
        // Seed 2 is a trail: one of its rooms, or "unknown", holds.
        let made = culture(2);
        let right = [
            "attic", "cellar", "kitchen", "hall", "study", "garage", "pantry", "loft", "shed",
            "porch", "unknown",
        ]
        .into_iter()
        .find(|a| made.last_checks().holds(a) == Ok(true))
        .expect("an answer that holds");
        assert_eq!(retired(results(2, |_| String::new())), [2]);
        assert_eq!(retired(results(2, |_| right.to_owned())), [2]);
        let apart = results(2, |at| {
            if at == 0 {
                right.to_owned()
            } else {
                String::new()
            }
        });
        assert!(retired(apart).is_empty());
        let mut missing = results(2, |_| String::new());
        missing.pop();
        assert!(retired(missing).is_empty());
        let mut variant = results(2, |_| String::new());
        variant[0].fossil = Some(IgnoredAny);
        assert!(retired(variant).is_empty());
        let mut failed = results(2, |_| String::new());
        failed[0].failed = 1;
        assert!(retired(failed).is_empty());
    }
}
