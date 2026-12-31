//! Breeding in the dish (docs/Procedural-Ecosystem.md, section 4): from what is holding, one change to a step, what has
//! been avoided brought back, and the old way run beside it. A colony's genes are its lines, the seats in each, whether
//! each line has its own model, and who answers whom. Nothing here reaches a real swarm.

use std::collections::BTreeSet;

use aive_core::DetRng;
use serde::Deserialize;

use super::store::{best, Record};
use crate::eval::{arrangements, Answering, Arrangement};

/// The kept results, and what draws the change.
#[derive(Deserialize)]
pub(super) struct Breeding {
    records: Vec<Record>,
    draw: i64,
}

/// Every arrangement one change away from `parent`.
fn one_change(parent: &Arrangement) -> Vec<Arrangement> {
    let Arrangement {
        lines,
        seats,
        different_models,
        answering,
        ..
    } = *parent;
    let mut genes = vec![
        (lines + 1, seats, different_models, answering),
        (lines, seats + 1, different_models, answering),
    ];
    if lines > 1 {
        genes.push((lines - 1, seats, different_models, answering));
        genes.push((lines, seats, !different_models, answering));
    }
    if seats > 1 {
        genes.push((lines, seats - 1, different_models, answering));
        for other in [Answering::Nobody, Answering::Chosen, Answering::Drawn] {
            if other != answering {
                genes.push((lines, seats, different_models, other));
            }
        }
    }
    genes
        .into_iter()
        .map(|(lines, seats, different, answering)| {
            Arrangement::of(lines, seats, different, answering)
        })
        .filter(|child| child != parent)
        .collect()
}

/// What to run beside the arrangements that are always run: each colony kept for a climate, where it is not one of
/// those, and one variant of it, among those never tried where there is one.
pub(super) fn bred(ask: Breeding) -> Vec<Arrangement> {
    let tried: BTreeSet<&str> = ask.records.iter().map(|r| r.arrangement.as_str()).collect();
    let mut known: BTreeSet<String> = arrangements().into_iter().map(|a| a.name).collect();
    let mut parents: Vec<Arrangement> = Vec::new();
    for kept in best(&ask.records) {
        if !parents.contains(&kept.genome) {
            parents.push(kept.genome);
        }
    }
    let mut rng = DetRng::new(ask.draw as u64);
    let mut made = Vec::new();
    for parent in parents {
        let changes = one_change(&parent);
        let avoided: Vec<&Arrangement> = changes
            .iter()
            .filter(|c| !tried.contains(c.name.as_str()))
            .collect();
        let pool = if avoided.is_empty() {
            changes.iter().collect()
        } else {
            avoided
        };
        let child = pool[(rng.next_u64() % pool.len() as u64) as usize].clone();
        for one in [parent, child] {
            if known.insert(one.name.clone()) {
                made.push(one);
            }
        }
    }
    made
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_child_differs_from_its_parent_by_one_change() {
        let parent = Arrangement::of(3, 3, false, Answering::Chosen);
        let changes = one_change(&parent);
        assert!(changes.iter().all(|c| *c != parent));
        for child in &changes {
            let changed = usize::from(child.lines != parent.lines)
                + usize::from(child.seats != parent.seats)
                + usize::from(child.different_models != parent.different_models)
                + usize::from(child.answering != parent.answering);
            assert_eq!(changed, 1, "{}", child.name);
        }
        // A colony with one seat has nobody to answer, and one of those always run keeps its name.
        assert_eq!(Arrangement::of(1, 1, true, Answering::Drawn).name, "alone");
    }
}
