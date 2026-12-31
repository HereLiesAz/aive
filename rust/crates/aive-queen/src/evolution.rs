//! Evolution (docs/Procedural-Ecosystem.md, sections 3, 4, 6E and 6F): how much a child mutates, how many genes its
//! parents share, which dormant creatures come back, and how much there was to go on when a result was believed.
//!
//! Nothing here holds, refuses or discounts anything. Mutation happens to genes, never to work.

use std::collections::{BTreeMap, BTreeSet};

use serde::{Deserialize, Serialize};

use crate::{dish, read, unknown, write};

/// Echo past this, in hundredths, adds no more mutation.
const ECHO_THAT_ADDS: i32 = 6_000;
/// Echo's ceiling, in hundredths.
const ECHO_MAX: i32 = 10_000;

#[derive(Deserialize)]
struct MutationAsk {
    /// The child's Echo at birth, in hundredths.
    echo: i32,
}

/// The chance of a mutation, in hundredths of a percent: the generator's amount, which every hive gets, and what the
/// child's own Echo adds, 1% for each 10 points up to 6% at Echo 60.
fn mutation_chance(echo: i32) -> i32 {
    dish::MUTATION + echo.clamp(0, ECHO_THAT_ADDS) / 10
}

/// One role of the run, with only what is heritable about it.
#[derive(Deserialize)]
struct Creature {
    id: String,
    /// The Source its sessions ran on, where they all reported one.
    source: Option<String>,
    /// The model they reported.
    model: Option<String>,
    #[serde(default)]
    authorities: Vec<String>,
    /// Its tool ceiling; none means unrestricted.
    #[serde(default)]
    tools: Vec<String>,
    #[serde(default)]
    parents: Vec<String>,
}

#[derive(Deserialize)]
struct MatchAsk {
    /// Every role of the run, so a lineage can be followed back.
    creatures: Vec<Creature>,
    /// The possible parents.
    of: Vec<String>,
}

#[derive(Debug, PartialEq, Eq, Serialize)]
struct Shared {
    a: String,
    b: String,
    /// Genes both carry, as a percentage of the genes either does.
    share: i32,
}

/// The creatures whose banks this one was born remembering: its ancestors'.
fn ancestors<'a>(of: &'a Creature, all: &BTreeMap<&str, &'a Creature>) -> BTreeSet<&'a str> {
    let mut seen = BTreeSet::new();
    let mut waiting = vec![of];
    while let Some(creature) = waiting.pop() {
        for parent in &creature.parents {
            if seen.insert(parent.as_str()) {
                waiting.extend(all.get(parent.as_str()).copied());
            }
        }
    }
    seen
}

/// The genome of section 5, but for memory: Source and model, and what it may touch. Instructions are not in it.
/// None where the Source or the model is unknown.
fn configured(of: &Creature) -> Option<BTreeSet<String>> {
    let source = of.source.as_deref().filter(|s| !s.is_empty())?;
    let model = of.model.as_deref().filter(|m| !m.is_empty())?;
    let mut genes = BTreeSet::from([format!("source:{source}"), format!("model:{model}")]);
    genes.extend(of.authorities.iter().map(|a| format!("authority:{a}")));
    if of.tools.is_empty() {
        genes.insert("unrestricted".to_owned());
    }
    genes.extend(of.tools.iter().map(|t| format!("tool:{t}")));
    Some(genes)
}

struct Candidate<'a> {
    id: &'a str,
    configured: BTreeSet<String>,
    ancestors: BTreeSet<&'a str>,
}

/// What one of a pair remembers, as genes: its ancestors' banks, and its own where the other was born remembering it.
/// So a clone carries the same memory genes as its parent, and two creatures born of nothing carry none.
fn genes(of: &Candidate, other: &Candidate) -> BTreeSet<String> {
    let own = other.ancestors.contains(of.id).then_some(of.id);
    let mut genes = of.configured.clone();
    genes.extend(
        of.ancestors
            .iter()
            .copied()
            .chain(own)
            .map(|id| format!("memory:{id}")),
    );
    genes
}

/// Every pair of the possible parents whose genes are both known.
fn matches(ask: &MatchAsk) -> Vec<Shared> {
    let all: BTreeMap<&str, &Creature> = ask.creatures.iter().map(|c| (c.id.as_str(), c)).collect();
    let known: Vec<Candidate> = ask
        .of
        .iter()
        .filter_map(|id| {
            let creature = *all.get(id.as_str())?;
            Some(Candidate {
                id: id.as_str(),
                configured: configured(creature)?,
                ancestors: ancestors(creature, &all),
            })
        })
        .collect();
    let mut shared = Vec::new();
    for (i, a) in known.iter().enumerate() {
        for b in &known[i + 1..] {
            let (mine, theirs) = (genes(a, b), genes(b, a));
            let both = mine.intersection(&theirs).count();
            // Never empty: a known genome has at least its Source.
            let either = mine.union(&theirs).count();
            shared.push(Shared {
                a: a.id.to_owned(),
                b: b.id.to_owned(),
                share: i32::try_from(both * 100 / either).unwrap_or(100),
            });
        }
    }
    shared
}

#[derive(Deserialize)]
struct Sleeper {
    id: String,
    enabled: bool,
    dormant: bool,
}

#[derive(Deserialize)]
struct WakeAsk {
    roles: Vec<Sleeper>,
    /// Reserves as the record stands now.
    balances: BTreeMap<String, i32>,
}

/// The dormant creatures whose reserve is no longer spent: what silenced them was taken back. One the record says
/// nothing of stays as it is.
fn wake(ask: WakeAsk) -> Vec<String> {
    ask.roles
        .into_iter()
        .filter(|r| r.dormant && !r.enabled && ask.balances.get(&r.id).is_some_and(|b| *b > 0))
        .map(|r| r.id)
        .collect()
}

#[derive(Deserialize)]
struct ConfidenceAsk {
    /// The Echo, in hundredths, of whoever did each step of a result; a step with none known is left out.
    echo: Vec<i32>,
}

/// How much there was to go on when a result was believed, 0 to 100: what Echo, averaged over its steps, leaves of
/// 100. None where no Echo is known. It is not the result's score and not a memory's `confidence`.
fn confidence(echo: &[i32]) -> Option<i32> {
    let steps = i64::try_from(echo.len()).ok().filter(|n| *n > 0)?;
    let total: i64 = echo
        .iter()
        .map(|e| i64::from((*e).clamp(0, ECHO_MAX)))
        .sum();
    i32::try_from(100 - total / steps / 100).ok()
}

pub(crate) fn call(op: &str, json: &str) -> Result<String, String> {
    match op {
        "mutationChance" => write(&mutation_chance(read::<MutationAsk>(json)?.echo)),
        "match" => write(&matches(&read(json)?)),
        "wake" => write(&wake(read(json)?)),
        "confidence" => write(&confidence(&read::<ConfidenceAsk>(json)?.echo)),
        _ => Err(unknown(&format!("evolution.{op}"))),
    }
}

#[cfg(test)]
mod tests {
    use serde_json::json;

    use super::*;

    #[test]
    fn echo_adds_to_the_generators_amount() {
        let chances = [0, 1_500, 3_000, 6_000, 10_000].map(mutation_chance);
        assert_eq!(chances, [200, 350, 500, 800, 800]);
        assert_eq!(mutation_chance(-1), dish::MUTATION);
    }

    fn role(id: &str, model: &str, authorities: &[&str], parents: &[&str]) -> serde_json::Value {
        json!({"id": id, "source": "p", "model": model, "authorities": authorities, "tools": [], "parents": parents})
    }

    fn shares(creatures: &[serde_json::Value], of: &[&str]) -> Vec<i32> {
        let ask = json!({"creatures": creatures, "of": of}).to_string();
        let answer: serde_json::Value =
            serde_json::from_str(&call("match", &ask).unwrap()).unwrap();
        answer
            .as_array()
            .unwrap()
            .iter()
            .map(|pair| i32::try_from(pair["share"].as_i64().unwrap()).unwrap())
            .collect()
    }

    #[test]
    fn a_match_is_the_share_of_genes_in_common() {
        // Configured alike and born of nothing: the same genes.
        let two = [role("a", "m", &[], &[]), role("b", "m", &[], &[])];
        assert_eq!(shares(&two, &["a", "b"]), [100]);
        let other_model = [role("a", "m", &[], &[]), role("b", "n", &[], &[])];
        assert_eq!(shares(&other_model, &["a", "b"]), [50]);
        // A clone is its parent: it was born remembering the parent's bank.
        let descent = [role("a", "m", &[], &[]), role("c", "m", &[], &["a"])];
        assert_eq!(shares(&descent, &["a", "c"]), [100]);
        // Born of different parents, or only one born of any, they remember differently.
        let strangers = [role("a", "m", &[], &["x"]), role("b", "m", &[], &["y"])];
        assert_eq!(shares(&strangers, &["a", "b"]), [60]);
        let one = [role("a", "m", &[], &[]), role("b", "m", &[], &["y"])];
        assert_eq!(shares(&one, &["a", "b"]), [75]);
        // Grandparents count, through a parent that is in the run; a loop in the record ends.
        let line = [
            role("a", "m", &[], &["c"]),
            role("b", "m", &[], &["a"]),
            role("c", "m", &[], &["b"]),
        ];
        assert_eq!(shares(&line, &["a", "c"]), [100]);
    }

    #[test]
    fn an_unknown_source_or_model_leaves_the_match_unknown() {
        let mut unreported = role("b", "m", &[], &[]);
        unreported["model"] = serde_json::Value::Null;
        assert!(shares(&[role("a", "m", &[], &[]), unreported], &["a", "b"]).is_empty());
        assert!(shares(&[role("a", "m", &[], &[])], &["a", "absent"]).is_empty());
    }

    #[test]
    fn only_a_dormant_creature_with_a_reserve_wakes() {
        let ask = json!({
            "roles": [
                {"id": "fed", "enabled": false, "dormant": true},
                {"id": "spent", "enabled": false, "dormant": true},
                {"id": "unrecorded", "enabled": false, "dormant": true},
                {"id": "off-by-hand", "enabled": false, "dormant": false},
            ],
            "balances": {"fed": 1, "spent": 0, "off-by-hand": 5000},
        });
        assert_eq!(call("wake", &ask.to_string()).unwrap(), r#"["fed"]"#);
    }

    #[test]
    fn echo_lowers_confidence_and_unknown_echo_gives_none() {
        assert_eq!(confidence(&[]), None);
        assert_eq!(confidence(&[0, 0]), Some(100));
        assert_eq!(confidence(&[6_000, 0]), Some(70));
        assert_eq!(confidence(&[20_000]), Some(0));
    }
}
