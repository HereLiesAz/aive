//! Consolidation: similar memories become one text made from all of them.
//!
//! Memories are grouped by the graph and the vectors alone: a `SimilarTo` link at the policy's weight joins two memories of one kind, and
//! a connected group larger than the kind's limit is consolidated. Every member's text goes into the new memory ([`super::blend`]), which
//! is no longer than its longest member. Nothing is chosen between, marked or removed: the members stay as they are, linked from the new
//! memory (`ConsolidatedFrom`), and the new memory takes over their links to the rest of the bank, so it can be consolidated again later.

use std::collections::{BTreeMap, HashMap, HashSet};

use super::blend::{blend, shorten_text, MIN_SHARE};
use super::kt::{cmp_f32, cmp_utf16, len16, stable_hash};
use super::model::{Bank, Batch, Edge, Node, Policy, Relation};
use super::rewrite::{normalize, weigher};
use super::sentences::memory_sentences;
use super::time::{occurrences, time_range_metadata, version_valid_from, MEMORY_OCCURRENCES};

/// Between the texts of two members.
const SEPARATOR: &str = "\n";

/// The groups of similar memories to consolidate, each small enough that every member gets room in the new text. Memories already
/// consolidated, of an episode in `protected_episode_ids` (still being worked on) or of another project are not grouped.
pub fn groups<'a>(
    bank: &'a Bank,
    policy: &Policy,
    protected_episode_ids: &HashSet<String>,
    project_id: Option<&str>,
) -> Vec<Vec<&'a Node>> {
    let consolidated: HashSet<&str> = bank
        .edges
        .iter()
        .filter(|e| e.relation == Relation::ConsolidatedFrom)
        .map(|e| e.to.as_str())
        .collect();
    let projects: HashMap<&str, Option<&str>> = bank
        .episodes
        .iter()
        .map(|e| (e.id.as_str(), e.project_id.as_deref()))
        .collect();
    let open: HashMap<&str, &Node> = bank
        .nodes
        .iter()
        .filter(|n| {
            n.kind.is_clerk_memory()
                && !consolidated.contains(n.id.as_str())
                && !n.source_episode_ids.is_empty()
                && n.source_episode_ids.iter().all(|e| {
                    !protected_episode_ids.contains(e)
                        && projects.get(e.as_str()) == Some(&project_id)
                })
        })
        .map(|n| (n.id.as_str(), n))
        .collect();

    let mut similar: HashMap<&str, Vec<(&str, f32)>> = HashMap::new();
    for edge in &bank.edges {
        if edge.relation != Relation::SimilarTo || edge.weight < policy.minimum_similarity_weight {
            continue;
        }
        let (from, to) = (edge.from.as_str(), edge.to.as_str());
        if matches!((open.get(from), open.get(to)), (Some(a), Some(b)) if a.kind == b.kind) {
            similar.entry(from).or_default().push((to, edge.weight));
            similar.entry(to).or_default().push((from, edge.weight));
        }
    }
    for links in similar.values_mut() {
        links.sort_by(|a, b| cmp_f32(b.1, a.1).then(cmp_utf16(a.0, b.0)));
    }

    let mut starts: Vec<&Node> = similar.keys().map(|id| open[id]).collect();
    starts.sort_by(|a, b| arrival(a, b));
    let mut visited: HashSet<&str> = HashSet::new();
    let mut out: Vec<Vec<&Node>> = Vec::new();
    for start in starts {
        if !visited.insert(&start.id) {
            continue;
        }
        // Nearest first from each memory reached, so neighbours stand together when a large group is cut.
        let mut members: Vec<&Node> = vec![start];
        let mut at = 0;
        while at < members.len() {
            for (next, _) in &similar[members[at].id.as_str()] {
                if visited.insert(next) {
                    members.push(open[next]);
                }
            }
            at += 1;
        }
        if members.len() > policy.threshold(start.kind) {
            out.extend(with_room(members));
        }
    }
    out
}

fn arrival(a: &Node, b: &Node) -> std::cmp::Ordering {
    a.created_at
        .cmp(&b.created_at)
        .then(cmp_utf16(&a.id, &b.id))
}

/// `members` cut into runs in which every member has room for a few words in a text as long as the longest. A member left alone is not
/// a group: it waits for the next consolidation.
fn with_room(members: Vec<&Node>) -> Vec<Vec<&Node>> {
    let mut out: Vec<Vec<&Node>> = Vec::new();
    let mut run: Vec<&Node> = Vec::new();
    let (mut longest, mut needed) = (0usize, 0usize);
    for node in members {
        let length = len16(&node.text);
        let own = length.min(MIN_SHARE) + len16(SEPARATOR);
        if run.len() > 1 && needed + own > longest.max(length) + len16(SEPARATOR) {
            out.push(std::mem::take(&mut run));
            (longest, needed) = (0, 0);
        }
        longest = longest.max(length);
        needed += own;
        run.push(node);
    }
    if run.len() > 1 {
        out.push(run);
    }
    out
}

/// One text from all of `members`, no longer than the longest of them. A sentence several members say is said once.
pub fn text_of(members: &[&Node], weight: &dyn Fn(&str) -> f64) -> String {
    let mut said: HashSet<String> = HashSet::new();
    let mut parts: Vec<String> = Vec::new();
    let mut weights: Vec<f64> = Vec::new();
    for node in members {
        if said.contains(&normalize(&node.text)) {
            continue;
        }
        let sentences = memory_sentences(&node.text);
        let new: Vec<&str> = sentences
            .iter()
            .map(|s| s.as_str())
            .filter(|s| !said.contains(&normalize(s)))
            .collect();
        // A text none of whose sentences was said yet goes in as written, line breaks and all.
        let part = if new.len() == sentences.len() {
            node.text.clone()
        } else {
            new.join(" ")
        };
        said.extend(sentences.iter().map(|s| normalize(s)));
        said.insert(normalize(&node.text));
        if !part.trim().is_empty() {
            parts.push(part);
            weights.push(node.salience as f64);
        }
    }
    let limit = members.iter().map(|n| len16(&n.text)).max().unwrap_or(0);
    blend(&parts, &weights, limit, SEPARATOR, &|part, room| {
        shorten_text(part, room, weight).0
    })
    .0
}

/// Consolidates every group of the bank: a new memory for each, linked to its members and in their place in the graph.
pub fn consolidate(
    bank: &Bank,
    policy: &Policy,
    protected_episode_ids: &HashSet<String>,
    project_id: Option<&str>,
    now: i64,
) -> Batch {
    let groups = groups(bank, policy, protected_episode_ids, project_id);
    let mut batch = Batch::default();
    let mut into: HashMap<&str, String> = HashMap::new();
    for mut members in groups {
        members.sort_by(|a, b| arrival(a, b));
        let ids: Vec<String> = members.iter().map(|n| n.id.clone()).collect();
        let node = memory_of(bank, &members, &ids, now);
        for member in &members {
            into.insert(&member.id, node.id.clone());
            batch.edges.push(Edge::new(
                &format!("{}:from:{}", node.id, member.id),
                &node.id,
                &member.id,
                Relation::ConsolidatedFrom,
                1.0,
                now,
            ));
        }
        batch.nodes.push(node);
    }
    if !into.is_empty() {
        batch.edges.extend(carried_links(bank, &into, now));
    }
    batch
}

fn memory_of(bank: &Bank, members: &[&Node], ids: &[String], now: i64) -> Node {
    let mut sorted: Vec<&str> = ids.iter().map(String::as_str).collect();
    sorted.sort_by(|a, b| cmp_utf16(a, b));
    let distinct = |of: &dyn Fn(&Node) -> Vec<String>| {
        let mut seen = HashSet::new();
        members
            .iter()
            .flat_map(|n| of(n))
            .filter(|id| seen.insert(id.clone()))
            .collect::<Vec<_>>()
    };
    let mut metadata: BTreeMap<String, String> =
        time_range_metadata(bank, ids).into_iter().collect();
    metadata.insert("semanticSource".into(), "consolidation".into());
    metadata.insert(
        MEMORY_OCCURRENCES.into(),
        occurrences(bank, ids).to_string(),
    );
    let weight = weigher(bank, ids);
    Node {
        id: format!("consolidated:{}", stable_hash(&sorted.join("|"))),
        kind: members[0].kind,
        text: text_of(members, &weight),
        source_episode_ids: distinct(&|n| n.source_episode_ids.clone()),
        source_section_ids: distinct(&|n| n.source_section_ids.clone()),
        salience: members.iter().map(|n| n.salience).fold(0.0, f32::max),
        confidence: members.iter().map(|n| n.confidence).fold(1.0, f32::min),
        created_at: now,
        metadata,
        valid_from: version_valid_from(bank, ids).unwrap_or(now),
    }
}

/// The members' links to the rest of the bank, from the memory each went into (`into`); the strongest where several members had one.
fn carried_links(bank: &Bank, into: &HashMap<&str, String>, now: i64) -> Vec<Edge> {
    let mut order: Vec<String> = Vec::new();
    let mut carried: HashMap<String, Edge> = HashMap::new();
    for edge in &bank.edges {
        let undirected = matches!(
            edge.relation,
            Relation::SimilarTo | Relation::AssociatedWith | Relation::Diverges
        );
        // An attestation runs from the memory to the variant it states.
        if !undirected && edge.relation != Relation::Attests {
            continue;
        }
        let (from, to) = (into.get(edge.from.as_str()), into.get(edge.to.as_str()));
        if from.is_none() && to.is_none() {
            continue;
        }
        let (mut from, mut to) = (from.unwrap_or(&edge.from), to.unwrap_or(&edge.to));
        if from == to {
            continue;
        }
        if undirected && cmp_utf16(from, to).is_gt() {
            std::mem::swap(&mut from, &mut to);
        }
        let id = format!("carried:{:?}:{from}|{to}", edge.relation);
        match carried.get_mut(&id) {
            Some(kept) => kept.weight = kept.weight.max(edge.weight),
            None => {
                order.push(id.clone());
                carried.insert(
                    id.clone(),
                    Edge {
                        id,
                        from: from.clone(),
                        to: to.clone(),
                        relation: edge.relation,
                        weight: edge.weight,
                        created_at: now,
                        metadata: edge.metadata.clone(),
                    },
                );
            }
        }
    }
    order
        .into_iter()
        .filter_map(|id| carried.remove(&id))
        .collect()
}

#[cfg(test)]
mod tests {
    use super::super::model::{Episode, NodeKind};
    use super::*;

    fn bank(texts: &[&str]) -> Bank {
        let mut bank = Bank {
            episodes: vec![Episode {
                id: "e".into(),
                ..Episode::default()
            }],
            ..Bank::default()
        };
        for (i, text) in texts.iter().enumerate() {
            let mut node = Node::new(&format!("n{i}"), NodeKind::Context, text, i as i64);
            node.source_episode_ids = vec!["e".into()];
            bank.nodes.push(node);
            if i > 0 {
                bank.edges.push(Edge::new(
                    &format!("s{i}"),
                    &format!("n{}", i - 1),
                    &format!("n{i}"),
                    Relation::SimilarTo,
                    0.9,
                    0,
                ));
            }
        }
        bank
    }

    fn policy() -> Policy {
        Policy {
            max_similar_per_kind: vec![(NodeKind::Context, 1)],
            ..Policy::default()
        }
    }

    #[test]
    fn a_consolidated_memory_is_made_of_every_member_and_no_longer_than_the_longest() {
        let bank = bank(&[
            "The server listens on port 8080 behind the proxy on the staging machine.",
            "The database moved to Postgres because MySQL kept locking the orders table.",
        ]);
        let batch = consolidate(&bank, &policy(), &HashSet::new(), None, 9);
        let [made] = batch.nodes.as_slice() else {
            panic!("{batch:?}")
        };
        assert!(made.text.contains("server listens"), "{}", made.text);
        assert!(made.text.contains("database moved"), "{}", made.text);
        assert!(len16(&made.text) <= len16(&bank.nodes[1].text));
        let members: Vec<&str> = batch
            .edges
            .iter()
            .filter(|e| e.relation == Relation::ConsolidatedFrom)
            .map(|e| e.to.as_str())
            .collect();
        assert_eq!(members, ["n0", "n1"]);
    }

    #[test]
    fn memories_that_differ_in_a_value_or_diverge_are_consolidated_like_any_others() {
        let mut bank = bank(&["The port is 8080.", "The port is not 9090."]);
        bank.edges
            .push(Edge::new("d", "n0", "n1", Relation::Diverges, 1.0, 0));
        assert_eq!(
            consolidate(&bank, &policy(), &HashSet::new(), None, 9)
                .nodes
                .len(),
            1
        );
    }

    #[test]
    fn a_sentence_said_by_several_members_is_said_once() {
        let bank = bank(&["Tests pass on main.", "Tests pass on main."]);
        let batch = consolidate(&bank, &policy(), &HashSet::new(), None, 9);
        assert_eq!(batch.nodes[0].text, "Tests pass on main.");
    }

    #[test]
    fn a_consolidated_memory_takes_its_members_links_and_members_are_not_consolidated_twice() {
        let mut bank = bank(&["Alpha runs first here.", "Alpha runs first there."]);
        let mut other = Node::new("z", NodeKind::Phrase, "alpha", 0);
        other.source_episode_ids = vec!["e".into()];
        bank.nodes.push(other);
        bank.edges
            .push(Edge::new("a", "z", "n1", Relation::AssociatedWith, 0.6, 0));
        let batch = consolidate(&bank, &policy(), &HashSet::new(), None, 9);
        assert!(batch
            .edges
            .iter()
            .any(|e| e.relation == Relation::AssociatedWith
                && e.from == batch.nodes[0].id
                && e.to == "z"));
        bank.nodes.extend(batch.nodes);
        bank.edges.extend(batch.edges);
        assert_eq!(
            consolidate(&bank, &policy(), &HashSet::new(), None, 10),
            Batch::default()
        );
    }

    #[test]
    fn a_large_group_is_cut_so_that_every_member_has_room() {
        let texts: Vec<String> = (0..40)
            .map(|i| format!("Worker number {i} finished its part of the nightly import run."))
            .collect();
        let bank = bank(&texts.iter().map(String::as_str).collect::<Vec<_>>());
        let batch = consolidate(&bank, &policy(), &HashSet::new(), None, 9);
        assert!(batch.nodes.len() > 1);
        for edge in batch
            .edges
            .iter()
            .filter(|e| e.relation == Relation::ConsolidatedFrom)
        {
            let made = batch.nodes.iter().find(|n| n.id == edge.from).unwrap();
            assert!(
                made.text.contains(&edge.to.replace('n', "number ")),
                "{} not in {}",
                edge.to,
                made.text
            );
        }
    }
}
