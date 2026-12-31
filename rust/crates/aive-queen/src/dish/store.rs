//! What the kept results say about the seeds. A culture earns its place by telling colonies apart: one that every
//! colony survives, or none does, is retired and its seed kept (section 3, *proposed* there and taken as the default).
//! Nothing is added up or flagged: it is worked out from the record each time, by making the culture again from its seed
//! and checking the answers that were handed on.

use std::collections::{BTreeMap, BTreeSet};

use serde::de::IgnoredAny;
use serde::{Deserialize, Serialize};

use super::{culture, GENERATOR};
use crate::eval::Arrangement;

/// What is read of one kept result: one colony's (one arrangement's) answer to one culture.
#[derive(Deserialize)]
pub(super) struct Record {
    generator: u32,
    pub(super) seed: i64,
    pub(super) arrangement: String,
    answer: String,
    tokens: f64,
    /// Requests that failed of themselves, which is no part of any condition.
    failed: u32,
    /// Set on a variant of a fossil, which is not the culture its seed makes.
    #[serde(default)]
    fossil: Option<IgnoredAny>,
    climate: String,
    /// Passed what is checked at once and what only use brings to light.
    held: bool,
    /// Kept to test with, never to select by.
    #[serde(rename = "heldBack")]
    held_back: bool,
    /// The colony's genes, as it ran.
    genome: Arrangement,
}

/// A colony kept for one kind of climate, and what it is kept for.
#[derive(Debug, Serialize)]
pub(super) struct Kept {
    pub(super) climate: String,
    pub(super) genome: Arrangement,
    held: usize,
    of: usize,
    tokens: f64,
}

/// For each climate, the arrangement whose results went on holding most for the energy spent, and every one that
/// matches it: there is no single champion. Arrangements are compared only on the cultures all of them met under that
/// climate. Held-back cultures, other generators' results, those with failed requests and those where nothing was
/// asked choose nothing.
pub(super) fn best(records: &[Record]) -> Vec<Kept> {
    type Culture = (i64, bool);
    let mut climates: BTreeMap<&str, BTreeMap<&str, Vec<&Record>>> = BTreeMap::new();
    for record in records
        .iter()
        .filter(|r| r.generator == GENERATOR && !r.held_back && r.failed == 0 && r.tokens > 0.0)
    {
        climates
            .entry(&record.climate)
            .or_default()
            .entry(&record.arrangement)
            .or_default()
            .push(record);
    }
    let met = |results: &[&Record]| -> BTreeSet<Culture> {
        results
            .iter()
            .map(|r| (r.seed, r.fossil.is_some()))
            .collect()
    };
    let mut kept = Vec::new();
    for (climate, colonies) in climates {
        let shared = colonies
            .values()
            .map(|results| met(results))
            .reduce(|one, other| one.intersection(&other).copied().collect())
            .unwrap_or_default();
        let ran: Vec<Kept> = colonies
            .values()
            .filter_map(|results| {
                let same: Vec<&&Record> = results
                    .iter()
                    .filter(|r| shared.contains(&(r.seed, r.fossil.is_some())))
                    .collect();
                let held = same.iter().filter(|r| r.held).count();
                Some(Kept {
                    climate: climate.to_owned(),
                    genome: same.last()?.genome.clone(),
                    held,
                    of: same.len(),
                    tokens: same.iter().map(|r| r.tokens).sum(),
                })
            })
            .filter(|k| k.held > 0)
            .collect();
        // Held results per token, compared without dividing.
        let more =
            |a: &Kept, b: &Kept| (a.held as f64 * b.tokens).total_cmp(&(b.held as f64 * a.tokens));
        let Some(top) = ran.iter().max_by(|a, b| more(a, b)) else {
            continue;
        };
        let (held, tokens) = (top.held as f64, top.tokens);
        kept.extend(ran.into_iter().filter(|k| {
            (k.held as f64 * tokens)
                .total_cmp(&(held * k.tokens))
                .is_eq()
        }));
    }
    kept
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
    use crate::eval::Answering;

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
                climate: "Calm".to_owned(),
                held: false,
                held_back: false,
                genome: Arrangement::of(1, 1, false, Answering::Nobody),
            })
            .collect()
    }

    #[test]
    fn the_colony_that_held_most_for_the_energy_is_kept_for_each_climate() {
        let mut records = results(2, |_| String::new());
        records[0].held = true;
        records[1].held = true;
        records[1].tokens = 50.0;
        records[2].climate = "Season".to_owned();
        records[2].held = true;
        let kept: Vec<(String, String)> = best(&records)
            .into_iter()
            .map(|k| (k.climate, k.genome.name))
            .collect();
        // The genome each record carries here is the lone agent's.
        assert_eq!(
            kept,
            [
                ("Calm".to_owned(), "alone".to_owned()),
                ("Season".to_owned(), "alone".to_owned())
            ]
        );
        // Seen only on a culture the others under its climate did not meet, a colony chooses nothing.
        let mut alone = results(2, |_| String::new());
        alone[0].held = true;
        alone[0].seed = 7;
        assert!(best(&alone).is_empty());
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
