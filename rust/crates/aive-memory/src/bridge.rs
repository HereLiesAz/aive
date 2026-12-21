//! Bridge gaps: where two dense clusters of the Memory Web have nothing between them yet, or two specialists keep handing the same work
//! back and forth without it moving. Pure and read-only: the hive asks once per change of the web (with the graph it already holds), never per
//! node, and draws a temporary card across each gap it is told of (`BridgeCards.kt`, docs/Memory-Web.md).
//!
//! Clusters are found by label propagation over the links at or above [`BridgeParams::link_floor`], visited in id order so the same graph gives
//! the same clusters. A cluster is dense when it has at least [`BridgeParams::min_cluster`] notes and at least one link per note inside it. A
//! pair of dense clusters is a gap when no link between them reaches [`BridgeParams::bridge_threshold`]. At most [`BridgeParams::max_cards`] gaps
//! are returned, the pair that already shares most key terms first. A stalled handoff (at least [`BridgeParams::stall_round_trips`] round trips
//! with no progress) is a gap between the notes each side touched. Nothing here deletes or merges anything: synthesising a bridge only adds a
//! link of [`BridgeGap::link_weight`], which is above the threshold, so the gap closes and its card dissolves.

use std::collections::{BTreeMap, BTreeSet, HashMap};

use crate::web::{WebEdge, WebGraph, WebNode};

/// What the card says about a gap.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum BridgeKind {
    /// Two dense clusters with no link between them above the threshold.
    ClusterGap,
    /// Two specialists passed the work back and forth without it moving.
    StalledHandoff,
}

/// Every threshold, in one place.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct BridgeParams {
    /// Links below this do not make a cluster.
    pub link_floor: f32,
    /// A link between two clusters at or above this closes their gap.
    pub bridge_threshold: f32,
    /// What a synthesised bridge's link weighs; above `bridge_threshold`.
    pub link_weight: f32,
    pub min_cluster: usize,
    /// The largest clusters considered, by size.
    pub max_clusters: usize,
    pub max_cards: usize,
    pub stall_round_trips: u32,
    /// Key terms kept per cluster.
    pub terms_kept: usize,
    /// Differing terms shown per side.
    pub terms_shown: usize,
}

impl Default for BridgeParams {
    fn default() -> Self {
        BridgeParams {
            link_floor: 0.2,
            bridge_threshold: 0.3,
            link_weight: 0.5,
            min_cluster: 4,
            max_clusters: 12,
            max_cards: 3,
            stall_round_trips: 3,
            terms_kept: 12,
            terms_shown: 5,
        }
    }
}

/// Two specialists' handoff, as the run has it. The notes each side touched are what the card spans.
#[derive(Debug, Clone, PartialEq)]
pub struct HandoffSignal {
    pub first: String,
    pub second: String,
    pub round_trips: u32,
    pub progressed: bool,
    pub first_notes: Vec<String>,
    pub second_notes: Vec<String>,
}

/// One side of a gap.
#[derive(Debug, Clone, PartialEq)]
pub struct BridgeSide {
    /// Sorted.
    pub node_ids: Vec<String>,
    /// The heaviest note (ties by id): the bridge's end.
    pub hub: String,
    /// Its key terms, commonest first.
    pub terms: Vec<String>,
}

/// One gap, and the controls' content for its card.
#[derive(Debug, Clone, PartialEq)]
pub struct BridgeGap {
    /// Stable while the two hubs are: `bridge:<hub>|<hub>`, hubs in id order.
    pub id: String,
    pub kind: BridgeKind,
    pub a: BridgeSide,
    pub b: BridgeSide,
    /// Key terms only side A has, then only side B has.
    pub only_a: Vec<String>,
    pub only_b: Vec<String>,
    pub shared: Vec<String>,
    /// The specialists who may own the handoff: a stalled handoff's two, else empty (the host offers the run's own).
    pub owners: Vec<String>,
    pub link_weight: f32,
}

const STOP: &[&str] = &[
    "that", "this", "with", "from", "have", "were", "will", "your", "their", "there", "which",
    "about", "would", "could", "should", "into", "than", "then", "them", "they", "been", "also",
    "when", "what", "where", "while", "does", "more", "some", "such", "only", "each",
];

fn terms_of(text: &str, counts: &mut HashMap<String, u32>) {
    let mut seen: BTreeSet<String> = BTreeSet::new();
    for word in text.split(|c: char| !c.is_alphanumeric()) {
        if word.chars().count() >= 4 {
            let w = word.to_lowercase();
            if !STOP.contains(&w.as_str()) {
                seen.insert(w);
            }
        }
    }
    for w in seen {
        *counts.entry(w).or_insert(0) += 1;
    }
}

fn term_counts(nodes: &[&WebNode]) -> HashMap<String, u32> {
    let mut counts = HashMap::new();
    for n in nodes {
        terms_of(&format!("{} {}", n.title, n.text), &mut counts);
    }
    counts
}

fn ranked(counts: &HashMap<String, u32>) -> Vec<String> {
    let mut v: Vec<(&String, &u32)> = counts.iter().collect();
    v.sort_by(|x, y| y.1.cmp(x.1).then_with(|| x.0.cmp(y.0)));
    v.into_iter().map(|(t, _)| t.clone()).collect()
}

fn heaviest<'a>(members: &[&'a WebNode]) -> &'a WebNode {
    members
        .iter()
        .copied()
        .max_by(|x, y| {
            x.size
                .partial_cmp(&y.size)
                .unwrap_or(std::cmp::Ordering::Equal)
                .then_with(|| y.id.cmp(&x.id))
        })
        .expect("a side has at least one note")
}

/// Label propagation in id order: each note takes the label its strong links weigh most for (ties: the smaller label). Ends after a fixed
/// number of passes or when nothing changes.
fn clusters(graph: &WebGraph, floor: f32) -> Vec<Vec<usize>> {
    let mut order: Vec<usize> = (0..graph.nodes.len()).collect();
    order.sort_by(|&x, &y| graph.nodes[x].id.cmp(&graph.nodes[y].id));
    let index: HashMap<&str, usize> = graph
        .nodes
        .iter()
        .enumerate()
        .map(|(i, n)| (n.id.as_str(), i))
        .collect();
    let mut adjacent: Vec<Vec<(usize, f32)>> = vec![Vec::new(); graph.nodes.len()];
    for e in &graph.edges {
        if e.weight.is_nan() || e.weight < floor {
            continue;
        }
        if let (Some(&f), Some(&t)) = (index.get(e.from.as_str()), index.get(e.to.as_str())) {
            if f != t {
                adjacent[f].push((t, e.weight));
                adjacent[t].push((f, e.weight));
            }
        }
    }
    let mut label: Vec<usize> = (0..graph.nodes.len()).collect();
    for _ in 0..12 {
        let mut changed = false;
        for &i in &order {
            let mut weigh: BTreeMap<usize, f32> = BTreeMap::new();
            for &(j, w) in &adjacent[i] {
                *weigh.entry(label[j]).or_insert(0.0) += w;
            }
            let mut best: Option<(usize, f32)> = None;
            for (l, w) in weigh {
                if best.is_none_or(|(_, bw)| w > bw) {
                    best = Some((l, w));
                }
            }
            if let Some((l, _)) = best {
                if l != label[i] {
                    label[i] = l;
                    changed = true;
                }
            }
        }
        if !changed {
            break;
        }
    }
    let mut groups: BTreeMap<usize, Vec<usize>> = BTreeMap::new();
    for (i, l) in label.into_iter().enumerate() {
        groups.entry(l).or_default().push(i);
    }
    groups.into_values().collect()
}

fn internal_links(
    members: &BTreeSet<usize>,
    graph: &WebGraph,
    index: &HashMap<&str, usize>,
    floor: f32,
) -> usize {
    graph
        .edges
        .iter()
        .filter(|e| e.weight >= floor)
        .filter(
            |e| match (index.get(e.from.as_str()), index.get(e.to.as_str())) {
                (Some(f), Some(t)) => members.contains(f) && members.contains(t),
                _ => false,
            },
        )
        .count()
}

fn side(members: &[&WebNode], params: &BridgeParams) -> (BridgeSide, HashMap<String, u32>) {
    let counts = term_counts(members);
    let mut terms = ranked(&counts);
    terms.truncate(params.terms_kept);
    let mut ids: Vec<String> = members.iter().map(|n| n.id.clone()).collect();
    ids.sort();
    (
        BridgeSide {
            node_ids: ids,
            hub: heaviest(members).id.clone(),
            terms,
        },
        counts,
    )
}

fn gap_of(
    kind: BridgeKind,
    a: &[&WebNode],
    b: &[&WebNode],
    owners: Vec<String>,
    params: &BridgeParams,
) -> BridgeGap {
    let (sa, ca) = side(a, params);
    let (sb, cb) = side(b, params);
    let (sa, sb, ca, cb) = if sa.hub <= sb.hub {
        (sa, sb, ca, cb)
    } else {
        (sb, sa, cb, ca)
    };
    let shown = params.terms_shown;
    let only_a: Vec<String> = sa
        .terms
        .iter()
        .filter(|t| !cb.contains_key(*t))
        .take(shown)
        .cloned()
        .collect();
    let only_b: Vec<String> = sb
        .terms
        .iter()
        .filter(|t| !ca.contains_key(*t))
        .take(shown)
        .cloned()
        .collect();
    let shared: Vec<String> = sa
        .terms
        .iter()
        .filter(|t| sb.terms.contains(t))
        .take(shown)
        .cloned()
        .collect();
    BridgeGap {
        id: format!("bridge:{}|{}", sa.hub, sb.hub),
        kind,
        a: sa,
        b: sb,
        only_a,
        only_b,
        shared,
        owners,
        link_weight: params.link_weight,
    }
}

fn strongest_between(a: &BTreeSet<&str>, b: &BTreeSet<&str>, edges: &[WebEdge]) -> f32 {
    edges
        .iter()
        .filter(|e| {
            (a.contains(e.from.as_str()) && b.contains(e.to.as_str()))
                || (b.contains(e.from.as_str()) && a.contains(e.to.as_str()))
        })
        .map(|e| if e.weight.is_finite() { e.weight } else { 0.0 })
        .fold(0.0, f32::max)
}

/// The gaps to draw a card across, in the order to draw them, at most `params.max_cards`. Stalled handoffs come first.
pub fn bridge_gaps(
    graph: &WebGraph,
    handoffs: &[HandoffSignal],
    params: &BridgeParams,
) -> Vec<BridgeGap> {
    let by_id: HashMap<&str, &WebNode> = graph.nodes.iter().map(|n| (n.id.as_str(), n)).collect();
    let index: HashMap<&str, usize> = graph
        .nodes
        .iter()
        .enumerate()
        .map(|(i, n)| (n.id.as_str(), i))
        .collect();
    let mut found: Vec<BridgeGap> = Vec::new();

    for h in handoffs {
        if h.progressed || h.round_trips < params.stall_round_trips {
            continue;
        }
        let pick = |ids: &[String]| -> Vec<&WebNode> {
            ids.iter()
                .filter_map(|i| by_id.get(i.as_str()).copied())
                .collect()
        };
        let (a, b) = (pick(&h.first_notes), pick(&h.second_notes));
        if a.is_empty() || b.is_empty() {
            continue;
        }
        let ids_a: BTreeSet<&str> = a.iter().map(|n| n.id.as_str()).collect();
        let ids_b: BTreeSet<&str> = b.iter().map(|n| n.id.as_str()).collect();
        if !ids_a.is_disjoint(&ids_b)
            || strongest_between(&ids_a, &ids_b, &graph.edges) >= params.bridge_threshold
        {
            continue;
        }
        found.push(gap_of(
            BridgeKind::StalledHandoff,
            &a,
            &b,
            vec![h.first.clone(), h.second.clone()],
            params,
        ));
    }

    let mut dense: Vec<Vec<usize>> = clusters(graph, params.link_floor)
        .into_iter()
        .filter(|c| c.len() >= params.min_cluster)
        .filter(|c| {
            internal_links(
                &c.iter().copied().collect(),
                graph,
                &index,
                params.link_floor,
            ) >= c.len()
        })
        .collect();
    dense.sort_by(|x, y| {
        y.len().cmp(&x.len()).then_with(|| {
            let (kx, ky) = (
                x.iter().map(|&i| &graph.nodes[i].id).min(),
                y.iter().map(|&i| &graph.nodes[i].id).min(),
            );
            kx.cmp(&ky)
        })
    });
    dense.truncate(params.max_clusters);

    let mut candidates: Vec<(usize, usize, BridgeGap)> = Vec::new();
    for i in 0..dense.len() {
        for j in i + 1..dense.len() {
            let ma: Vec<&WebNode> = dense[i].iter().map(|&k| &graph.nodes[k]).collect();
            let mb: Vec<&WebNode> = dense[j].iter().map(|&k| &graph.nodes[k]).collect();
            let ids_a: BTreeSet<&str> = ma.iter().map(|n| n.id.as_str()).collect();
            let ids_b: BTreeSet<&str> = mb.iter().map(|n| n.id.as_str()).collect();
            if strongest_between(&ids_a, &ids_b, &graph.edges) >= params.bridge_threshold {
                continue;
            }
            let gap = gap_of(BridgeKind::ClusterGap, &ma, &mb, Vec::new(), params);
            candidates.push((gap.shared.len(), dense[i].len() + dense[j].len(), gap));
        }
    }
    candidates.sort_by(|x, y| {
        y.0.cmp(&x.0)
            .then(y.1.cmp(&x.1))
            .then_with(|| x.2.id.cmp(&y.2.id))
    });
    for (_, _, gap) in candidates {
        if found.iter().all(|g| g.id != gap.id) {
            found.push(gap);
        }
    }
    found.truncate(params.max_cards);
    found
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::web::WebGroup;

    fn node(id: &str, text: &str, size: f32) -> WebNode {
        WebNode {
            id: id.into(),
            group: WebGroup::Context,
            kind: "Context".into(),
            title: id.into(),
            text: text.into(),
            size,
            created_at: 0,
            sources: Vec::new(),
        }
    }

    fn link(from: &str, to: &str, weight: f32) -> WebEdge {
        WebEdge {
            from: from.into(),
            to: to.into(),
            relation: "SimilarTo".into(),
            weight,
            summary: None,
        }
    }

    /// A ring of five notes named `<prefix>0..4`, every note on the same `words`, plus a chord, so it is dense.
    fn clique(prefix: &str, words: &str, graph: &mut WebGraph) {
        for i in 0..5 {
            graph
                .nodes
                .push(node(&format!("{prefix}{i}"), words, 0.5 + i as f32 * 0.01));
        }
        for i in 0..5 {
            graph.edges.push(link(
                &format!("{prefix}{i}"),
                &format!("{prefix}{}", (i + 1) % 5),
                0.8,
            ));
        }
        graph
            .edges
            .push(link(&format!("{prefix}0"), &format!("{prefix}2"), 0.8));
    }

    fn two_clusters() -> WebGraph {
        let mut g = WebGraph::default();
        clique("a", "retries backoff queue latency", &mut g);
        clique("b", "retries tokens budget pricing", &mut g);
        g
    }

    #[test]
    fn two_dense_clusters_with_no_link_are_one_gap_with_their_differing_terms() {
        let gaps = bridge_gaps(&two_clusters(), &[], &BridgeParams::default());
        assert_eq!(gaps.len(), 1);
        let g = &gaps[0];
        assert_eq!(g.kind, BridgeKind::ClusterGap);
        assert_eq!(g.id, "bridge:a4|b4");
        assert_eq!(g.a.node_ids.len(), 5);
        assert!(g.owners.is_empty());
        assert_eq!(g.shared, vec!["retries".to_string()]);
        assert!(
            g.only_a.contains(&"backoff".to_string()) && !g.only_a.contains(&"tokens".to_string())
        );
        assert!(
            g.only_b.contains(&"pricing".to_string()) && !g.only_b.contains(&"queue".to_string())
        );
    }

    #[test]
    fn a_link_at_the_threshold_closes_the_gap_and_a_weak_one_does_not() {
        let mut g = two_clusters();
        g.edges.push(link("a0", "b0", 0.29));
        assert_eq!(bridge_gaps(&g, &[], &BridgeParams::default()).len(), 1);
        g.edges
            .push(link("a4", "b4", BridgeParams::default().link_weight));
        assert!(bridge_gaps(&g, &[], &BridgeParams::default()).is_empty());
    }

    #[test]
    fn small_sparse_or_lone_clusters_are_not_gaps() {
        let mut g = WebGraph::default();
        clique("a", "alpha beta gamma", &mut g);
        assert!(bridge_gaps(&g, &[], &BridgeParams::default()).is_empty());
        g.nodes.push(node("x", "stray words here", 0.4));
        g.nodes.push(node("y", "stray words there", 0.4));
        g.edges.push(link("x", "y", 0.9));
        assert!(bridge_gaps(&g, &[], &BridgeParams::default()).is_empty());
    }

    #[test]
    fn detection_is_deterministic_and_ignores_input_order() {
        let g = two_clusters();
        let mut shuffled = g.clone();
        shuffled.nodes.reverse();
        shuffled.edges.reverse();
        assert_eq!(
            bridge_gaps(&g, &[], &BridgeParams::default()),
            bridge_gaps(&shuffled, &[], &BridgeParams::default())
        );
    }

    #[test]
    fn at_most_max_cards_and_the_pair_sharing_most_terms_comes_first() {
        let mut g = WebGraph::default();
        clique("a", "retries backoff queue", &mut g);
        clique("b", "retries backoff pricing", &mut g);
        clique("c", "unrelated vocabulary entirely", &mut g);
        clique("d", "another distinct lexicon", &mut g);
        let gaps = bridge_gaps(&g, &[], &BridgeParams::default());
        assert_eq!(gaps.len(), 3);
        assert_eq!(gaps[0].id, "bridge:a4|b4");
    }

    fn signal(round_trips: u32, progressed: bool) -> HandoffSignal {
        HandoffSignal {
            first: "planner".into(),
            second: "coder".into(),
            round_trips,
            progressed,
            first_notes: vec!["a0".into(), "a1".into()],
            second_notes: vec!["b0".into(), "zz-missing".into()],
        }
    }

    #[test]
    fn a_stalled_handoff_is_a_gap_owned_by_its_two_specialists_and_leads() {
        let gaps = bridge_gaps(
            &two_clusters(),
            &[signal(4, false)],
            &BridgeParams::default(),
        );
        assert_eq!(gaps[0].kind, BridgeKind::StalledHandoff);
        assert_eq!(
            gaps[0].owners,
            vec!["planner".to_string(), "coder".to_string()]
        );
        assert_eq!(gaps[0].a.node_ids, vec!["a0".to_string(), "a1".to_string()]);
        assert_eq!(gaps[0].b.node_ids, vec!["b0".to_string()]);
    }

    #[test]
    fn a_handoff_that_progressed_or_has_few_round_trips_is_not_stalled() {
        let g = two_clusters();
        for s in [signal(4, true), signal(2, false)] {
            assert!(bridge_gaps(&g, &[s], &BridgeParams::default())
                .iter()
                .all(|x| x.kind == BridgeKind::ClusterGap));
        }
    }

    #[test]
    fn nothing_is_changed_and_empty_input_is_empty() {
        let g = two_clusters();
        let before = g.clone();
        let _ = bridge_gaps(&g, &[], &BridgeParams::default());
        assert_eq!(g, before);
        assert!(bridge_gaps(&WebGraph::default(), &[], &BridgeParams::default()).is_empty());
    }
}
