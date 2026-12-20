//! Condensation: the clusters of similar memories that fold into one (`condensationClusters`), and the bridge fold, in
//! which a later memory that says both sides of a contrasting pair folds the pair with it (`bridgeFolds`).
//!
//! Both are pure: the keyed reads a pass needs go in, the clusters come out, in the order the Kotlin pass offers them.
//! Which side of a contrast is right is never read; a bridge's own wording is what the fold carries.

use std::collections::{BTreeMap, HashMap, HashSet, VecDeque};

use super::claim::{claim_signature, ClaimSignature};
use super::contrast::{self, BridgeTerms, ContrastLexicon};
use super::kt::{cmp_f32, cmp_f64, cmp_utf16, memory_join, stable_hash, sum_f32};
use super::model::{Bank, Edge, Episode, Node, NodeKind, Policy, Relation};

/// `CondensationInputs`: what the cluster search reads, however it was fetched (whole bank or by key).
#[derive(Debug, Clone, Default)]
pub struct CondensationInputs {
    /// Every `SimilarTo` link at or above the policy's weight, oldest first.
    pub similar_links: Vec<Edge>,
    /// At least the memories those links join; others are ignored.
    pub nodes: Vec<Node>,
    /// At least those of the linked memories that a `Supersedes` link replaces.
    pub superseded: HashSet<String>,
    /// At least those of the linked memories already folded into a generalized one (`CondensedFrom` ends).
    pub folded: HashSet<String>,
    /// For each linked memory, every memory a `Diverges` link joins it to.
    pub divergent: HashMap<String, HashSet<String>>,
    /// At least the episodes the linked memories came from.
    pub episodes_by_id: HashMap<String, Episode>,
}

fn divergence_map(links: &[&Edge]) -> HashMap<String, HashSet<String>> {
    let mut map: HashMap<String, HashSet<String>> = HashMap::new();
    for edge in links {
        map.entry(edge.from.clone())
            .or_default()
            .insert(edge.to.clone());
        map.entry(edge.to.clone())
            .or_default()
            .insert(edge.from.clone());
    }
    map
}

impl CondensationInputs {
    /// `condensationClustersWhole`'s reading of a whole bank.
    pub fn from_bank(bank: &Bank, policy: &Policy) -> Self {
        let of = |relation: Relation| bank.edges.iter().filter(move |e| e.relation == relation);
        CondensationInputs {
            similar_links: of(Relation::SimilarTo)
                .filter(|e| e.weight >= policy.minimum_similarity_weight)
                .cloned()
                .collect(),
            nodes: bank.nodes.clone(),
            superseded: of(Relation::Supersedes).map(|e| e.to.clone()).collect(),
            folded: of(Relation::CondensedFrom).map(|e| e.to.clone()).collect(),
            divergent: divergence_map(&of(Relation::Diverges).collect::<Vec<_>>()),
            episodes_by_id: bank
                .episodes
                .iter()
                .map(|e| (e.id.clone(), e.clone()))
                .collect(),
        }
    }
}

fn latest_episode_time(node: &Node, episodes: &HashMap<String, Episode>) -> Option<i64> {
    node.source_episode_ids
        .iter()
        .filter_map(|id| episodes.get(id))
        .map(|e| e.created_at)
        .max()
}

/// Candidate clusters, largest first. Each is trimmed to its largest group of members asserting the same values
/// (`claim_signature`), strongest similarity first: members that differ stay apart, and the rest can still condense.
///
/// With `newest_settles`, only clusters whose newest member settles its older members' differences are offered
/// (`contrast::settles`), newest first, as `[newest, settled…, agreeing…]` cut to the batch size; a component with nothing
/// settled yields an empty cluster, as the Kotlin sequence does.
pub fn condensation_clusters<'a>(
    inputs: &'a CondensationInputs,
    policy: &'a Policy,
    protected_episode_ids: &'a HashSet<String>,
    project_id: Option<&'a str>,
    newest_settles: bool,
    lexicon: Option<&'a dyn ContrastLexicon>,
) -> impl Iterator<Item = Vec<Node>> + 'a {
    // `associateBy`: a later node with the same id replaces the earlier one in place.
    let mut order: Vec<&Node> = Vec::new();
    let mut slot: HashMap<&str, usize> = HashMap::new();
    for node in &inputs.nodes {
        let active = node.kind.is_clerk_memory()
            && !inputs.superseded.contains(&node.id)
            && !inputs.folded.contains(&node.id)
            && !node
                .source_episode_ids
                .iter()
                .any(|e| protected_episode_ids.contains(e))
            && !node.source_episode_ids.is_empty()
            && node.source_episode_ids.iter().all(|e| {
                inputs
                    .episodes_by_id
                    .get(e)
                    .is_some_and(|ep| ep.project_id.as_deref() == project_id)
            });
        if !active {
            continue;
        }
        match slot.get(node.id.as_str()) {
            Some(&at) => order[at] = node,
            None => {
                slot.insert(&node.id, order.len());
                order.push(node);
            }
        }
    }
    let active: HashMap<&str, &Node> = order.iter().map(|n| (n.id.as_str(), *n)).collect();

    let similar_edges: Vec<&Edge> = inputs
        .similar_links
        .iter()
        .filter(|e| {
            e.relation == Relation::SimilarTo
                && e.weight >= policy.minimum_similarity_weight
                && matches!((active.get(e.from.as_str()), active.get(e.to.as_str())), (Some(a), Some(b)) if a.kind == b.kind)
        })
        .collect();

    // Insertion-ordered adjacency: the order components are found in is the order their first member was linked.
    let mut keys: Vec<&str> = Vec::new();
    let mut adjacency: HashMap<&str, (Vec<&str>, HashSet<&str>)> = HashMap::new();
    let mut link = |from: &'a str, to: &'a str, keys: &mut Vec<&'a str>| {
        let entry = adjacency.entry(from).or_insert_with(|| {
            keys.push(from);
            (Vec::new(), HashSet::new())
        });
        if entry.1.insert(to) {
            entry.0.push(to);
        }
    };
    for edge in &similar_edges {
        link(&edge.from, &edge.to, &mut keys);
        link(&edge.to, &edge.from, &mut keys);
    }

    let mut visited: HashSet<&str> = HashSet::new();
    let mut qualifying: Vec<Vec<&Node>> = Vec::new();
    for &start in &keys {
        if !visited.insert(start) {
            continue;
        }
        let mut component: Vec<&str> = Vec::new();
        let mut frontier: VecDeque<&str> = VecDeque::from([start]);
        while let Some(id) = frontier.pop_front() {
            component.push(id);
            for &next in adjacency
                .get(id)
                .map(|(list, _)| list.as_slice())
                .unwrap_or(&[])
            {
                if visited.insert(next) {
                    frontier.push_back(next);
                }
            }
        }
        let nodes: Vec<&Node> = component
            .iter()
            .filter_map(|id| active.get(id).copied())
            .collect();
        let Some(first) = nodes.first() else { continue };
        if nodes.len() > policy.threshold(first.kind) {
            qualifying.push(nodes);
        }
    }

    let mut sums: HashMap<&str, Vec<f32>> = HashMap::new();
    for edge in &similar_edges {
        sums.entry(&edge.from).or_default().push(edge.weight);
        sums.entry(&edge.to).or_default().push(edge.weight);
    }
    let weights: HashMap<&str, f32> = sums
        .into_iter()
        .map(|(id, values)| (id, sum_f32(values)))
        .collect();
    qualifying.sort_by_key(|c| std::cmp::Reverse(c.len()));

    qualifying.into_iter().map(move |component| {
        let weight = |n: &Node| weights.get(n.id.as_str()).copied().unwrap_or(0.0);
        let by_weight_desc = |a: &&Node, b: &&Node| cmp_f32(weight(b), weight(a));
        if newest_settles {
            let latest =
                |n: &Node| latest_episode_time(n, &inputs.episodes_by_id).unwrap_or(i64::MIN);
            let mut newest = component[0];
            for &candidate in &component[1..] {
                let order = latest(newest)
                    .cmp(&latest(candidate))
                    .then(newest.created_at.cmp(&candidate.created_at))
                    .then(cmp_utf16(&newest.id, &candidate.id));
                if order.is_lt() {
                    newest = candidate;
                }
            }
            let newest_claims = claim_signature(&newest.text);
            let mut settled: Vec<&Node> = component
                .iter()
                .copied()
                .filter(|n| {
                    n.id != newest.id
                        && claim_signature(&n.text) != newest_claims
                        && contrast::settles(&n.text, &newest.text, lexicon)
                })
                .collect();
            settled.sort_by(by_weight_desc);
            let mut agreeing: Vec<&Node> = component
                .iter()
                .copied()
                .filter(|n| {
                    n.id != newest.id
                        && claim_signature(&n.text) == newest_claims
                        && !contrast::contrasts(&n.text, &newest.text, lexicon)
                })
                .collect();
            agreeing.sort_by(by_weight_desc);
            if settled.is_empty() {
                Vec::new()
            } else {
                std::iter::once(newest)
                    .chain(settled)
                    .chain(agreeing)
                    .take(policy.condensation_batch_size)
                    .cloned()
                    .collect()
            }
        } else {
            // Group by claim signature, in order of first appearance; the largest group (then the strongest) wins, the first of equals.
            let mut groups: Vec<(ClaimSignature, Vec<&Node>)> = Vec::new();
            for node in component {
                let signature = claim_signature(&node.text);
                match groups.iter_mut().find(|(s, _)| *s == signature) {
                    Some((_, members)) => members.push(node),
                    None => groups.push((signature, vec![node])),
                }
            }
            let strength = |group: &Vec<&Node>| group.iter().map(|n| weight(n) as f64).sum::<f64>();
            let mut best = 0;
            for candidate in 1..groups.len() {
                let (a, b) = (&groups[best].1, &groups[candidate].1);
                if a.len()
                    .cmp(&b.len())
                    .then(cmp_f64(strength(a), strength(b)))
                    .is_lt()
                {
                    best = candidate;
                }
            }
            let mut members = groups.swap_remove(best).1;
            members.sort_by(by_weight_desc);
            // Greedy: keep a member only if it neither carries a divergence marker to nor contrasts with any member already kept.
            let mut kept: Vec<&Node> = Vec::new();
            for node in members {
                if kept.len() < policy.condensation_batch_size
                    && !kept.iter().any(|other| {
                        inputs
                            .divergent
                            .get(&node.id)
                            .is_some_and(|partners| partners.contains(&other.id))
                            || contrast::contrasts(&node.text, &other.text, lexicon)
                    })
                {
                    kept.push(node);
                }
            }
            kept.into_iter().cloned().collect()
        }
    })
}

/// `BridgeCluster`: the cluster of a bridge fold, the bridge first, then the pair it bridges, then agreeing members.
#[derive(Debug, Clone)]
pub struct BridgeCluster {
    pub bridge: Node,
    pub members: Vec<Node>,
    pub terms: BridgeTerms,
}

struct ContrastPair<'a> {
    a: &'a Node,
    b: &'a Node,
    terms: BridgeTerms,
}

/// The clusters in which a later memory says both sides of a contrasting pair (`bridgeFolds`). Deterministic and
/// judgment-free: a memory M of the episode being condensed is a **bridge** of the pair (A, B), two current memories of
/// M's kind that carry a divergence marker, when M comes from an episode later than both A's and B's, is about the pair's
/// subject (its `SimilarTo` strength to A or B joined with the share of the frame's words it states), and its text states
/// both fillers in any wording. The cluster is M, A and B, plus current members of the same kind that are similar to one
/// of them and state one side of the pair, up to the batch size.
pub fn bridge_folds(
    bank: &Bank,
    policy: &Policy,
    episode_id: &str,
    protected_episode_ids: &HashSet<String>,
    project_id: Option<&str>,
) -> Vec<BridgeCluster> {
    let episodes: HashMap<&str, &Episode> =
        bank.episodes.iter().map(|e| (e.id.as_str(), e)).collect();
    // Cheap exit: this runs before every ordinary cluster search, and most episodes bring no bridge.
    let bridgeable: Vec<&Node> = bank
        .nodes
        .iter()
        .filter(|n| n.source_episode_ids.iter().any(|e| e == episode_id) && n.kind.is_claim())
        .collect();
    if bridgeable.is_empty() {
        return Vec::new();
    }
    let superseded: HashSet<&str> = bank
        .edges
        .iter()
        .filter(|e| e.relation == Relation::Supersedes)
        .map(|e| e.to.as_str())
        .collect();
    let folded: HashSet<&str> = bank
        .edges
        .iter()
        .filter(|e| e.relation == Relation::CondensedFrom)
        .map(|e| e.to.as_str())
        .collect();
    let current = |node: &Node| {
        node.kind.is_claim()
            && !superseded.contains(node.id.as_str())
            && !folded.contains(node.id.as_str())
            && !node.source_episode_ids.is_empty()
            && !node
                .source_episode_ids
                .iter()
                .any(|e| protected_episode_ids.contains(e))
            && node.source_episode_ids.iter().all(|e| {
                episodes
                    .get(e.as_str())
                    .is_some_and(|ep| ep.project_id.as_deref() == project_id)
            })
    };
    let mut candidates: Vec<&Node> = bridgeable.into_iter().filter(|n| current(n)).collect();
    candidates.sort_by(|a, b| cmp_utf16(&a.id, &b.id));
    if candidates.is_empty() {
        return Vec::new();
    }
    let nodes_by_id: HashMap<&str, &Node> = bank.nodes.iter().map(|n| (n.id.as_str(), n)).collect();
    let latest = |node: &Node| {
        node.source_episode_ids
            .iter()
            .filter_map(|id| episodes.get(id.as_str()))
            .map(|e| e.created_at)
            .max()
    };

    let mut pairs: Vec<ContrastPair> = Vec::new();
    let mut seen: HashSet<(&str, &str)> = HashSet::new();
    for edge in bank
        .edges
        .iter()
        .filter(|e| e.relation == Relation::Diverges)
    {
        let Some(a) = nodes_by_id
            .get(edge.from.as_str())
            .copied()
            .filter(|n| current(n))
        else {
            continue;
        };
        let Some(b) = nodes_by_id
            .get(edge.to.as_str())
            .copied()
            .filter(|n| current(n))
        else {
            continue;
        };
        if a.kind != b.kind {
            continue;
        }
        let meta = |key: &str| edge.metadata.get(key).map(String::as_str).unwrap_or("");
        let Some(terms) =
            contrast::bridge_terms(meta("frameKey"), meta("fromFiller"), meta("toFiller"))
        else {
            continue;
        };
        if seen.insert((a.id.as_str(), b.id.as_str())) {
            pairs.push(ContrastPair { a, b, terms });
        }
    }
    pairs.sort_by(|x, y| cmp_utf16(&x.a.id, &y.a.id).then(cmp_utf16(&x.b.id, &y.b.id)));
    if pairs.is_empty() {
        return Vec::new();
    }

    let similar: Vec<&Edge> = bank
        .edges
        .iter()
        .filter(|e| {
            e.relation == Relation::SimilarTo && e.weight >= policy.minimum_similarity_weight
        })
        .collect();
    let batch = policy.condensation_batch_size.max(3);
    // About the subject: two independent associations of M with the pair, the vector's (SimilarTo to A or B, the strongest)
    // and the words' (the share of the frame's content words M states), joined by the layer's complementary rule.
    let mut similar_to: HashMap<&str, Vec<(&str, f32)>> = HashMap::new();
    for edge in bank
        .edges
        .iter()
        .filter(|e| e.relation == Relation::SimilarTo)
    {
        similar_to
            .entry(&edge.from)
            .or_default()
            .push((&edge.to, edge.weight));
        similar_to
            .entry(&edge.to)
            .or_default()
            .push((&edge.from, edge.weight));
    }
    let about_subject = |m: &Node, p: &ContrastPair| {
        let vector = similar_to
            .get(m.id.as_str())
            .into_iter()
            .flatten()
            .filter(|(id, _)| *id == p.a.id || *id == p.b.id)
            .map(|(_, w)| *w as f64)
            .fold(None, |best: Option<f64>, w| {
                Some(best.map_or(w, |b| if cmp_f64(b, w).is_lt() { w } else { b }))
            })
            .unwrap_or(0.0);
        let words = contrast::frame_share(&p.terms, &m.text);
        memory_join(vector, words) >= policy.minimum_similarity_weight as f64
    };

    let mut clusters = Vec::new();
    for m in candidates {
        let Some(latest_m) = latest(m) else { continue };
        for p in &pairs {
            let applies = p.a.kind == m.kind
                && p.a.id != m.id
                && p.b.id != m.id
                && latest(p.a).unwrap_or(i64::MAX) < latest_m
                && latest(p.b).unwrap_or(i64::MAX) < latest_m
                && contrast::states_fillers(&p.terms, &m.text)
                && about_subject(m, p);
            if !applies {
                continue;
            }
            let core = [m, p.a, p.b];
            let core_ids: HashSet<&str> = core.iter().map(|n| n.id.as_str()).collect();
            let mut extras: Vec<(&Node, f32)> = similar
                .iter()
                .filter_map(|edge| {
                    if core_ids.contains(edge.from.as_str()) && !core_ids.contains(edge.to.as_str())
                    {
                        Some((edge.to.as_str(), edge.weight))
                    } else if core_ids.contains(edge.to.as_str())
                        && !core_ids.contains(edge.from.as_str())
                    {
                        Some((edge.from.as_str(), edge.weight))
                    } else {
                        None
                    }
                })
                .filter_map(|(id, weight)| {
                    nodes_by_id
                        .get(id)
                        .copied()
                        .filter(|n| {
                            n.kind == m.kind
                                && current(n)
                                && contrast::states_side(&p.terms, &n.text)
                        })
                        .map(|n| (n, weight))
                })
                .collect();
            extras.sort_by(|x, y| cmp_f32(y.1, x.1).then(cmp_utf16(&x.0.id, &y.0.id)));
            let mut taken: HashSet<&str> = HashSet::new();
            let extras: Vec<&Node> = extras
                .into_iter()
                .map(|(n, _)| n)
                .filter(|n| taken.insert(n.id.as_str()))
                .take(batch - core.len())
                .collect();
            clusters.push(BridgeCluster {
                bridge: m.clone(),
                members: core.iter().copied().chain(extras).cloned().collect(),
                terms: p.terms.clone(),
            });
        }
    }
    clusters
}

/// What a fold writes: add-only nodes and edges.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct Batch {
    pub nodes: Vec<Node>,
    pub edges: Vec<Edge>,
}

/// `BridgeFold.batch`: the version a cluster folds into: `text` (the bridge's own wording), linked (`CondensedFrom`) to every member.
/// Fitting to the size budget, the claim check against the bridge's claims and the `Supersedes` edges are the ordinary
/// condensation steps that follow; this chooses nothing, since the wording is the bridge's.
pub fn bridge_batch(members: &[Node], text: &str, now: i64) -> Batch {
    fold_batch(
        members,
        text,
        now,
        "bridge:",
        vec![
            ("semanticSource".to_string(), "bridge-fold".to_string()),
            ("bridge".to_string(), members[0].id.clone()),
        ],
    )
}

/// `BridgeFold.batch`, shared by the bridge fold and the action fold: the version `text` that members fold into, with the id
/// `prefix` + the hash of the members' sorted ids, `head` as its metadata beside `folded`, and a `CondensedFrom` edge to each member.
pub(super) fn fold_batch(
    members: &[Node],
    text: &str,
    now: i64,
    prefix: &str,
    head: Vec<(String, String)>,
) -> Batch {
    let mut ids: Vec<&str> = members.iter().map(|n| n.id.as_str()).collect();
    ids.sort_by(|a, b| cmp_utf16(a, b));
    let id = format!("{prefix}{}", stable_hash(&ids.join("|")));
    // The packet carried these as comma-joined metadata and the fold split them again; keep that round trip.
    let split = |lists: Vec<String>| -> Vec<String> {
        let mut seen = HashSet::new();
        lists
            .into_iter()
            .flat_map(|joined| {
                joined
                    .split(',')
                    .map(|s| s.trim().to_string())
                    .filter(|s| !s.is_empty())
                    .collect::<Vec<_>>()
            })
            .filter(|s| seen.insert(s.clone()))
            .collect()
    };
    let source_episode_ids = split(
        members
            .iter()
            .map(|n| n.source_episode_ids.join(","))
            .collect(),
    );
    let source_section_ids = split(
        members
            .iter()
            .map(|n| n.source_section_ids.join(","))
            .collect(),
    );
    let first = &members[0];
    let mut metadata: BTreeMap<String, String> = head.into_iter().collect();
    metadata.insert(
        "folded".to_string(),
        members
            .iter()
            .map(|n| n.id.as_str())
            .collect::<Vec<_>>()
            .join(","),
    );
    let node = Node {
        id: id.clone(),
        kind: first.kind,
        text: text.to_string(),
        source_episode_ids,
        source_section_ids,
        salience: members
            .iter()
            .map(|n| n.salience.clamp(0.0, 1.0))
            .fold(f32::MIN, f32::max),
        confidence: members
            .iter()
            .map(|n| n.confidence)
            .fold(f32::MAX, f32::min),
        created_at: now,
        metadata,
        valid_from: now,
    };
    let edges = members
        .iter()
        .map(|m| {
            Edge::new(
                &format!("{id}:condensedfrom:{}", m.id),
                &id,
                &m.id,
                Relation::CondensedFrom,
                1.0,
                now,
            )
        })
        .collect();
    Batch {
        nodes: vec![node],
        edges,
    }
}

/// `PacketPlan.clusterKey`: the members' ids sorted and joined with `|`.
pub fn cluster_key(members: &[Node]) -> String {
    let mut ids: Vec<&str> = members.iter().map(|n| n.id.as_str()).collect();
    ids.sort_by(|a, b| cmp_utf16(a, b));
    ids.join("|")
}

/// The kinds a cluster search may offer (`isClerkMemory`), for callers that pre-filter.
pub fn is_condensable(kind: NodeKind) -> bool {
    kind.is_clerk_memory()
}
