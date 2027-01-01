//! Evolution (docs/Procedural-Ecosystem.md, sections 3, 4, 6E and 6F): how much a child mutates, how many genes its
//! parents share, who descends from whom, which dormant creatures come back, and how much there was to go on when a
//! result was believed.
//!
//! Nothing here holds, refuses or discounts anything. Mutation happens to genes, never to work.

use std::collections::{BTreeMap, BTreeSet};

use serde::{Deserialize, Serialize};

use crate::{dish, read, unknown, write};

/// Echo past this, in hundredths, adds no more mutation.
pub(crate) const ECHO_THAT_ADDS: i32 = 6_000;
/// Echo's ceiling, in hundredths.
const ECHO_MAX: i32 = 10_000;

#[derive(Deserialize)]
struct MutationAsk {
    /// The child's Echo at birth, in hundredths.
    echo: i32,
    /// The generator's amount as the queen set it, and the Echo past which it adds no more; unset, the values here.
    #[serde(default)]
    chance: Option<i32>,
    #[serde(default, rename = "echoThatAdds")]
    echo_that_adds: Option<i32>,
    #[serde(default, rename = "echoPercent")]
    echo_percent: Option<i32>,
}

/// What the child's Echo adds to its chance of a mutation, as a percent of that Echo in the same hundredths.
pub(crate) const ECHO_PERCENT: i32 = 10;

/// The chance of a mutation, in hundredths of a percent: the generator's amount, which every hive gets, and what the
/// child's own Echo adds, 1% for each 10 points up to 6% at Echo 60.
fn mutation_chance(ask: &MutationAsk) -> i32 {
    let adds = ask.echo_that_adds.unwrap_or(ECHO_THAT_ADDS).max(0);
    let percent = ask.echo_percent.unwrap_or(ECHO_PERCENT).max(0);
    ask.chance.unwrap_or(dish::MUTATION) + ask.echo.clamp(0, adds).saturating_mul(percent) / 100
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

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
struct Shared {
    a: String,
    b: String,
    /// Genes both carry, as a percentage of the genes either does.
    share: i32,
    /// The genes both carry.
    #[serde(default)]
    genes: Vec<String>,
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
            let genes: Vec<String> = mine.intersection(&theirs).cloned().collect();
            let both = genes.len();
            // Never empty: a known genome has at least its Source.
            let either = mine.union(&theirs).count();
            shared.push(Shared {
                a: a.id.to_owned(),
                b: b.id.to_owned(),
                share: i32::try_from(both * 100 / either).unwrap_or(100),
                genes,
            });
        }
    }
    shared
}

/// A birth as the ledger kept it, once (`Descent.kt`).
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Born {
    child: String,
    parents: Vec<String>,
    /// What its parents had in common then; only those whose genes were both known.
    #[serde(default)]
    pairs: Vec<Shared>,
    born_at_epoch_millis: i64,
}

/// A creature as it is set up now, with what two relatives can be told apart by.
#[derive(Default, Deserialize)]
#[serde(default, rename_all = "camelCase")]
struct Kept {
    id: String,
    parents: Vec<String>,
    instructions: String,
    keeper_instructions: String,
    authorities: BTreeSet<String>,
    tools: BTreeSet<String>,
    source: Option<String>,
    capabilities: BTreeSet<String>,
    surfaces: Vec<String>,
}

#[derive(Deserialize)]
struct FamilyAsk {
    /// The ledger, oldest first.
    births: Vec<Born>,
    /// Every creature there is now.
    creatures: Vec<Kept>,
}

/// The genes two parents both carried, by kind.
#[derive(Debug, Default, PartialEq, Eq, Serialize)]
struct Common {
    sources: Vec<String>,
    models: Vec<String>,
    authorities: Vec<String>,
    tools: Vec<String>,
    /// Neither had a limit on its tools.
    unrestricted: bool,
    /// Whose banks both were born remembering.
    memories: Vec<String>,
}

fn by_kind(genes: &[String]) -> Common {
    let mut common = Common::default();
    for gene in genes {
        let (kind, value) = gene.split_once(':').unwrap_or((gene.as_str(), ""));
        let list = match kind {
            "source" => &mut common.sources,
            "model" => &mut common.models,
            "authority" => &mut common.authorities,
            "tool" => &mut common.tools,
            "memory" => &mut common.memories,
            _ => {
                common.unrestricted |= kind == "unrestricted";
                continue;
            }
        };
        list.push(value.to_owned());
    }
    common
}

#[derive(Debug, PartialEq, Eq, Serialize)]
struct Pair {
    a: String,
    b: String,
    share: i32,
    common: Common,
}

/// One thing two creatures can be set up differently in.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
enum Difference {
    Instructions,
    YourInstructions,
    Authority,
    Tools,
    Source,
    Abilities,
    Surfaces,
}

fn differences(a: &Kept, b: &Kept) -> Vec<Difference> {
    [
        (Difference::Instructions, a.instructions != b.instructions),
        (
            Difference::YourInstructions,
            a.keeper_instructions != b.keeper_instructions,
        ),
        (Difference::Authority, a.authorities != b.authorities),
        (Difference::Tools, a.tools != b.tools),
        (Difference::Source, a.source != b.source),
        (Difference::Abilities, a.capabilities != b.capabilities),
        (Difference::Surfaces, a.surfaces != b.surfaces),
    ]
    .into_iter()
    .filter_map(|(difference, differs)| differs.then_some(difference))
    .collect()
}

/// How a child of one parent now stands against a creature it comes from; no difference means set up the same.
#[derive(Debug, PartialEq, Eq, Serialize)]
struct Drift {
    from: String,
    differs: Vec<Difference>,
}

/// A creature that was born.
#[derive(Debug, PartialEq, Eq, Serialize)]
struct Member {
    id: String,
    parents: Vec<String>,
    /// Its parents' likeness at its birth.
    pairs: Vec<Pair>,
    /// Who it comes from, by generations back, its parents first; each is listed once, at the nearest.
    line: Vec<Vec<String>>,
    /// Only for a child of one parent: against that parent, and against the first of its line of single parents.
    drift: Vec<Drift>,
}

type Parents<'a> = BTreeMap<&'a str, &'a [String]>;

fn line(of: &str, parents: &Parents) -> Vec<Vec<String>> {
    let mut seen = BTreeSet::from([of]);
    let mut back: Vec<&str> = vec![of];
    let mut line = Vec::new();
    loop {
        back = back
            .iter()
            .filter_map(|id| parents.get(id))
            .flat_map(|found| found.iter().map(String::as_str))
            .filter(|id| seen.insert(id))
            .collect();
        if back.is_empty() {
            return line;
        }
        line.push(back.iter().map(|id| (*id).to_owned()).collect());
    }
}

/// The one parent of `of`, where it has exactly one.
fn only_parent<'a>(of: &str, parents: &Parents<'a>) -> Option<&'a str> {
    match parents.get(of).copied() {
        Some([one]) => Some(one.as_str()),
        _ => None,
    }
}

fn drift(of: &str, parents: &Parents, kept: &BTreeMap<&str, &Kept>) -> Vec<Drift> {
    let (Some(child), Some(parent)) = (kept.get(of), only_parent(of, parents)) else {
        return Vec::new();
    };
    let mut seen = BTreeSet::from([of, parent]);
    let mut first = parent;
    while let Some(earlier) = only_parent(first, parents).filter(|id| seen.insert(id)) {
        first = earlier;
    }
    let mut against = vec![parent];
    if first != parent {
        against.push(first);
    }
    against
        .into_iter()
        .filter_map(|id| {
            kept.get(id).map(|from| Drift {
                from: id.to_owned(),
                differs: differences(child, from),
            })
        })
        .collect()
}

/// Everyone who was born, the newest first: those the ledger has, then any that names parents and is not in it.
fn family(ask: &FamilyAsk) -> Vec<Member> {
    let kept: BTreeMap<&str, &Kept> = ask.creatures.iter().map(|c| (c.id.as_str(), c)).collect();
    let mut recorded: BTreeMap<&str, &Born> = BTreeMap::new();
    for born in &ask.births {
        recorded.entry(born.child.as_str()).or_insert(born);
    }
    let mut parents: Parents = kept
        .iter()
        .filter(|(_, c)| !c.parents.is_empty())
        .map(|(id, c)| (*id, c.parents.as_slice()))
        .collect();
    // What was kept at birth stands over what the creature says now.
    parents.extend(
        recorded
            .iter()
            .map(|(id, born)| (*id, born.parents.as_slice())),
    );
    let mut order: Vec<&str> = parents.keys().copied().collect();
    order.sort_by_key(|id| {
        let born = recorded.get(id).map(|b| b.born_at_epoch_millis);
        (born.is_none(), born.map(std::cmp::Reverse), *id)
    });
    order
        .into_iter()
        .map(|id| Member {
            id: id.to_owned(),
            parents: parents[id].to_vec(),
            pairs: recorded.get(id).map_or_else(Vec::new, |born| {
                born.pairs
                    .iter()
                    .map(|p| Pair {
                        a: p.a.clone(),
                        b: p.b.clone(),
                        share: p.share,
                        common: by_kind(&p.genes),
                    })
                    .collect()
            }),
            line: line(id, &parents),
            drift: drift(id, &parents, &kept),
        })
        .collect()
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
    /// Resonance as the record stands now.
    balances: BTreeMap<String, i32>,
}

/// The dormant creatures whose Resonance is no longer spent: what silenced them was taken back. One the record says
/// nothing of stays as it is.
fn wake(ask: WakeAsk) -> Vec<String> {
    ask.roles
        .into_iter()
        .filter(|r| r.dormant && !r.enabled && ask.balances.get(&r.id).is_some_and(|b| *b > 0))
        .map(|r| r.id)
        .collect()
}

/// A place of a result: the lines that completed in it, each with the model it reported, where it did. A step no
/// other stood beside is a place of one line.
#[derive(Debug, Deserialize)]
pub(crate) struct Place {
    pub(crate) name: String,
    pub(crate) lines: Vec<Option<String>>,
}

impl Place {
    fn models(&self) -> BTreeSet<&str> {
        self.lines.iter().flatten().map(String::as_str).collect()
    }

    /// Reached by different models that did not hear each other, as lines do not.
    fn reached_apart(&self) -> bool {
        self.models().len() > 1
    }

    /// Rested on one voice repeated: several lines, every one of them the same model.
    pub(crate) fn one_voice_repeated(&self) -> bool {
        self.lines.len() > 1 && self.lines.iter().all(Option::is_some) && self.models().len() == 1
    }
}

#[derive(Deserialize)]
struct ConfidenceAsk {
    /// The Echo, in hundredths, of whoever did each step of a result; a step with none known is left out.
    echo: Vec<i32>,
    #[serde(default)]
    places: Vec<Place>,
}

/// How much there was to go on when a result was believed, 0 to 100: what Echo, averaged over its steps, leaves of
/// 100, raised by the share of its places that different models reached apart, of what was still missing. None where no
/// Echo is known. It is not the result's score and not a memory's `confidence`.
fn confidence(ask: &ConfidenceAsk) -> Option<i32> {
    let steps = i64::try_from(ask.echo.len()).ok().filter(|n| *n > 0)?;
    let total: i64 = ask
        .echo
        .iter()
        .map(|e| i64::from((*e).clamp(0, ECHO_MAX)))
        .sum();
    let base = 100 - total / steps / 100;
    let places = i64::try_from(ask.places.len()).ok().filter(|n| *n > 0);
    let raise = places.map_or(0, |of| {
        let apart = ask.places.iter().filter(|p| p.reached_apart()).count() as i64;
        (100 - base) * apart / of
    });
    i32::try_from(base + raise).ok()
}

/// A result something has since been said about: how much there was to go on, and whether it has held.
#[derive(Deserialize)]
struct Judged {
    confidence: i32,
    held: bool,
}

#[derive(Debug, PartialEq, Serialize)]
struct Held {
    held: usize,
    of: usize,
}

/// How the less and the more confident results have held.
#[derive(Debug, PartialEq, Serialize)]
struct Checked {
    lower: Held,
    upper: Held,
}

/// Confidence against what happened: the results below the middle confidence and those from it up, or, where more than
/// half share the lowest, those at it and those above. None where every result had the same, which compares nothing.
fn checked(results: &[Judged]) -> Option<Checked> {
    let mut sorted: Vec<i32> = results.iter().map(|r| r.confidence).collect();
    sorted.sort_unstable();
    let mut middle = *sorted.get(sorted.len() / 2)?;
    if sorted.first() == Some(&middle) {
        middle = *sorted.iter().find(|c| **c > middle)?;
    }
    let of = |upper: bool| {
        let side = results.iter().filter(|r| (r.confidence >= middle) == upper);
        Held {
            held: side.clone().filter(|r| r.held).count(),
            of: side.count(),
        }
    };
    Some(Checked {
        lower: of(false),
        upper: of(true),
    })
}

#[derive(Deserialize)]
struct Asked {
    id: String,
    /// Its Resonance from being taken up; none where the record says nothing of it.
    resonance: Option<i32>,
}

#[derive(Deserialize)]
struct ResonanceAsk {
    candidates: Vec<Asked>,
    /// The Resonance of one the record says nothing of.
    start: i32,
}

/// Who is asked for being taken up: the one with more Resonance than every other that could be. None where two share the most,
/// and the usual one then stands.
fn most_resonant(ask: &ResonanceAsk) -> Option<&str> {
    let resonance = |c: &Asked| c.resonance.unwrap_or(ask.start);
    let most = ask.candidates.iter().map(resonance).max()?;
    let mut top = ask.candidates.iter().filter(|c| resonance(c) == most);
    let first = top.next()?;
    top.next().is_none().then_some(first.id.as_str())
}

pub(crate) fn call(op: &str, json: &str) -> Result<String, String> {
    match op {
        "mutationChance" => write(&mutation_chance(&read::<MutationAsk>(json)?)),
        "match" => write(&matches(&read(json)?)),
        "family" => write(&family(&read(json)?)),
        "wake" => write(&wake(read(json)?)),
        "confidence" => write(&confidence(&read(json)?)),
        "checked" => write(&checked(&read::<Vec<Judged>>(json)?)),
        "mostResonant" => write(&most_resonant(&read(json)?)),
        _ => Err(unknown(&format!("evolution.{op}"))),
    }
}

#[cfg(test)]
mod tests {
    use serde_json::json;

    use super::*;

    #[test]
    fn echo_adds_to_the_generators_amount() {
        let of = |echo| {
            mutation_chance(&MutationAsk {
                echo,
                chance: None,
                echo_that_adds: None,
                echo_percent: None,
            })
        };
        let chances = [0, 1_500, 3_000, 6_000, 10_000].map(of);
        assert_eq!(chances, [200, 350, 500, 800, 800]);
        assert_eq!(of(-1), dish::MUTATION);
        let changed = MutationAsk {
            echo: 9_000,
            chance: Some(0),
            echo_that_adds: Some(1_000),
            echo_percent: None,
        };
        assert_eq!(mutation_chance(&changed), 100);
        let heavier = MutationAsk {
            echo_percent: Some(20),
            ..changed
        };
        assert_eq!(mutation_chance(&heavier), 200);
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
        let named: serde_json::Value = serde_json::from_str(
            &call(
                "match",
                &serde_json::json!({"creatures": &two, "of": ["a", "b"]}).to_string(),
            )
            .unwrap(),
        )
        .unwrap();
        assert!(named[0]["genes"].as_array().unwrap().len() >= 2);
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

    fn family_of(births: serde_json::Value, creatures: serde_json::Value) -> serde_json::Value {
        let ask = json!({"births": births, "creatures": creatures}).to_string();
        serde_json::from_str(&call("family", &ask).unwrap()).unwrap()
    }

    #[test]
    fn a_line_is_followed_back_and_a_clone_is_seen_to_drift() {
        let births = json!([
            {"child": "b", "parents": ["a"], "bornAtEpochMillis": 1},
            {"child": "c", "parents": ["b"], "runId": "r", "bornAtEpochMillis": 2},
        ]);
        let creatures = json!([
            {"id": "a", "instructions": "work", "tools": ["x", "y"]},
            {"id": "b", "instructions": "work", "tools": ["x", "y"], "parents": ["a"]},
            {"id": "c", "instructions": "work", "tools": ["x"], "keeperInstructions": "be brief", "parents": ["b"]},
        ]);
        let found = family_of(births, creatures);
        // The newest first; the founder was not born.
        assert_eq!(found[0]["id"], "c");
        assert_eq!(found[1]["id"], "b");
        assert_eq!(found.as_array().unwrap().len(), 2);
        assert_eq!(found[0]["line"], json!([["b"], ["a"]]));
        assert_eq!(
            found[0]["drift"],
            json!([
                {"from": "b", "differs": ["YourInstructions", "Tools"]},
                {"from": "a", "differs": ["YourInstructions", "Tools"]},
            ])
        );
        assert_eq!(found[1]["drift"], json!([{"from": "a", "differs": []}]));
    }

    #[test]
    fn a_pair_keeps_what_it_had_in_common_and_the_ledger_stands_over_the_roster() {
        let births = json!([{
            "child": "c", "parents": ["a", "b"], "bornAtEpochMillis": 1,
            "pairs": [{"a": "a", "b": "b", "share": 80,
                "genes": ["authority:Verify", "memory:z", "model:m", "source:p", "unrestricted"]}],
        }]);
        let creatures = json!([
            {"id": "c", "parents": ["a"]},
            {"id": "unrecorded", "parents": ["c"]},
        ]);
        let found = family_of(births, creatures);
        assert_eq!(found[0]["parents"], json!(["a", "b"]));
        assert_eq!(found[0]["drift"], json!([]));
        assert_eq!(
            found[0]["pairs"],
            json!([{"a": "a", "b": "b", "share": 80, "common": {
                "sources": ["p"], "models": ["m"], "authorities": ["Verify"], "tools": [],
                "unrestricted": true, "memories": ["z"],
            }}])
        );
        // Born, but before or beside the ledger: it comes after, with no likeness.
        assert_eq!(found[1]["id"], "unrecorded");
        assert_eq!(found[1]["pairs"], json!([]));
        assert_eq!(found[1]["line"], json!([["c"], ["a", "b"]]));
    }

    #[test]
    fn a_line_that_loops_ends() {
        let creatures = json!([{"id": "a", "parents": ["b"]}, {"id": "b", "parents": ["a"]}]);
        let found = family_of(json!([]), creatures);
        assert_eq!(found[0]["line"], json!([["b"]]));
    }

    #[test]
    fn only_a_dormant_creature_with_a_reserve_wakes() {
        let ask = json!({
            "roles": [
                {"id": "heard", "enabled": false, "dormant": true},
                {"id": "spent", "enabled": false, "dormant": true},
                {"id": "unrecorded", "enabled": false, "dormant": true},
                {"id": "off-by-hand", "enabled": false, "dormant": false},
            ],
            "balances": {"heard": 1, "spent": 0, "off-by-hand": 5000},
        });
        assert_eq!(call("wake", &ask.to_string()).unwrap(), r#"["heard"]"#);
    }

    #[test]
    fn echo_lowers_confidence_and_unknown_echo_gives_none() {
        let of = |echo: &[i32]| {
            confidence(&ConfidenceAsk {
                echo: echo.to_vec(),
                places: Vec::new(),
            })
        };
        assert_eq!(of(&[]), None);
        assert_eq!(of(&[0, 0]), Some(100));
        assert_eq!(of(&[6_000, 0]), Some(70));
        assert_eq!(of(&[20_000]), Some(0));
    }

    #[test]
    fn places_reached_apart_raise_a_confidence_and_one_model_repeated_does_not() {
        let ask = |lines: [&str; 2]| ConfidenceAsk {
            echo: vec![4000],
            places: vec![Place {
                name: "p".to_owned(),
                lines: lines.iter().map(|m| Some((*m).to_owned())).collect(),
            }],
        };
        assert_eq!(confidence(&ask(["a", "a"])), Some(60));
        assert_eq!(confidence(&ask(["a", "b"])), Some(100));
        assert!(ask(["a", "a"]).places[0].one_voice_repeated());
        assert!(!ask(["a", "b"]).places[0].one_voice_repeated());
    }

    #[test]
    fn confidence_is_checked_against_what_held() {
        let judged = |confidence, held| Judged { confidence, held };
        let held = |held, of| Held { held, of };
        assert_eq!(
            checked(&[judged(40, false), judged(40, true), judged(90, true)]),
            Some(Checked {
                lower: held(1, 2),
                upper: held(1, 1),
            })
        );
        assert_eq!(checked(&[judged(50, true), judged(50, false)]), None);
        assert_eq!(checked(&[]), None);
    }

    #[test]
    fn the_one_fed_above_the_rest_is_asked() {
        let ask = |a, b| ResonanceAsk {
            candidates: vec![
                Asked {
                    id: "a".to_owned(),
                    resonance: a,
                },
                Asked {
                    id: "b".to_owned(),
                    resonance: b,
                },
            ],
            start: 5000,
        };
        assert_eq!(most_resonant(&ask(Some(400), None)), Some("b"));
        assert_eq!(most_resonant(&ask(Some(9000), None)), Some("a"));
        assert_eq!(most_resonant(&ask(None, None)), None);
    }
}
