//! `MemoryPairSummaries` (`MemorySummaryTree.kt`): the one-line summary a link between two memories carries, so a recall shows the pair
//! as one unit. Written by consolidation, and at recall for a link whose summary does not exist yet (the safety net, counted as a
//! violation). Each side is summarized by the [`SummarizerChain`] in half the room, from that side's own text, and the two stand on a line each
//! with nothing added: no label, no header, no wording of the engine's. The size budget is the one-memory rewrite rule applied to the pair's joint text.
//!
//! The chain is whatever the host built (see [`super::summary_chain`]): with no embedder it is Kotlin's `MemorySummarizerChain()`.

use std::collections::{HashMap, HashSet};

use regex::Regex;

use super::kt::{cmp_utf16, len16, memory_join, trim};
use super::model::{Bank, Edge, Node, NodeKind, Relation};
use super::rewrite::{
    contributor_states, kt_double_to_string, memory_rewrite_limit, memory_rewrite_state, SizeState,
    MEMORY_ORIGINAL_SIZE, MEMORY_REWRITE_PASS,
};
use super::section::typed_blocks;
use super::summary_chain::{SummarizerChain, SummaryRequest};

pub const PAIR_OF: &str = "pairOf";
pub const PAIR_RELATION: &str = "pairRelation";
pub const PAIR_FROM: &str = "pairFrom";
pub const PAIR_TO: &str = "pairTo";
pub const PAIR_KIND: &str = "pairKind";
pub const SUMMARIZER: &str = "summarizer";
pub const SUMMARY_MILLIS: &str = "summaryMillis";
pub const ENGINE_VERBATIM_PAIR: &str = "verbatim-pair";
/// Between the two sides: a line break, so the text holds nothing but the two memories' own words.
pub const SIDE_SEPARATOR: &str = "\n";
const MIN_SIDE: i32 = 16;
/// Pair summaries written per consolidation pass; the remainder carries over to the next pass.
pub const PAIR_SUMMARIES_PER_PASS: usize = 32;

/// `MemoryPairSummaries.idFor`.
pub fn id_for(edge_id: &str) -> String {
    format!("pair:{edge_id}")
}

fn relation_name(relation: Relation) -> &'static str {
    super::adapter::bank_relation(relation).name()
}

/// `MemoryPairSummaries.covers`: a link between two memories (neither an outline nor a pair summary) of a relation that carries one.
pub fn covers(edge: &Edge, nodes: &HashMap<&str, &Node>) -> bool {
    if !matches!(
        edge.relation,
        Relation::SimilarTo
            | Relation::AssociatedWith
            | Relation::Diverges
            | Relation::ConsolidatedFrom
    ) {
        return false;
    }
    let (Some(from), Some(to)) = (nodes.get(edge.from.as_str()), nodes.get(edge.to.as_str()))
    else {
        return false;
    };
    let view = |k: NodeKind| matches!(k, NodeKind::Outline | NodeKind::PairSummary);
    !view(from.kind) && !view(to.kind)
}

/// `MemoryPairSummaries.pending`: covered links without a summary, oldest first.
pub fn pending(bank: &Bank) -> Vec<Edge> {
    let nodes: HashMap<&str, &Node> = bank.nodes.iter().map(|n| (n.id.as_str(), n)).collect();
    let mut out: Vec<Edge> = bank
        .edges
        .iter()
        .filter(|e| covers(e, &nodes) && !nodes.contains_key(id_for(&e.id).as_str()))
        .cloned()
        .collect();
    out.sort_by(|a, b| {
        a.created_at
            .cmp(&b.created_at)
            .then(cmp_utf16(&a.id, &b.id))
    });
    out
}

fn one_line(text: &str) -> String {
    use std::sync::LazyLock;
    static BREAK: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r"[ \t\n\x0B\x0C\r]*\n[ \t\n\x0B\x0C\r]*").unwrap());
    BREAK.replace_all(&trim(text), " ").into_owned()
}

/// The two sides of a pair summary (the link's `from`, then its `to`), or `None` when either is missing.
pub fn sides(text: &str) -> Option<(&str, &str)> {
    text.split_once(SIDE_SEPARATOR)
        .filter(|(a, b)| super::kt::is_not_blank(a) && super::kt::is_not_blank(b))
}

/// `validatePair`: within its limit and a non-blank part for each side.
pub fn validate_pair(text: &str, limit: i32) -> bool {
    len16(text) as i64 <= limit as i64 && sides(text).is_some()
}

fn paragraphs(node: &Node) -> Vec<String> {
    let blocks: Vec<String> = typed_blocks(&node.text)
        .iter()
        .map(|b| trim(&b.text))
        .filter(|t| super::kt::is_not_blank(t))
        .collect();
    if blocks.is_empty() {
        vec![trim(&node.text)]
    } else {
        blocks
    }
}

/// `MemoryPairSummaries.summaryFor`: the summary of `edge` (both ends in `bank`), or the `IllegalArgumentException` message.
#[allow(clippy::int_plus_one)] // kept as Kotlin writes the arithmetic
pub fn summary_for(
    bank: &Bank,
    edge: &Edge,
    now: i64,
    chain: &SummarizerChain,
) -> Result<Node, String> {
    let find = |id: &str| {
        bank.nodes
            .iter()
            .find(|n| n.id == id)
            .ok_or_else(|| format!("No node {id}"))
    };
    let a = find(&edge.from)?;
    let b = find(&edge.to)?;
    let states = contributor_states(bank, &[a.id.clone(), b.id.clone()]);
    let weight_total = states.iter().fold(0.0f64, |s, c| s + c.weight);
    let joint_pass = states.iter().fold(0.0f64, |s, c| s + c.weight * c.pass) / weight_total;
    let joint = SizeState {
        size: states.iter().map(|c| c.size).sum(),
        original: states.iter().map(|c| c.original).sum(),
        pass: joint_pass,
        weight: 1.0,
    };
    let limit = memory_rewrite_limit(&[joint]).max(3);
    let (original, pass) = memory_rewrite_state(&[joint]);
    let divergence = edge.relation == Relation::Diverges;
    let mut engines: Vec<String> = Vec::new();
    let mut millis = 0u64;
    let tiny = len16(&a.text) + len16(&b.text) <= 2 * MIN_SIDE as usize;
    let text = if tiny {
        engines.push(ENGINE_VERBATIM_PAIR.to_string());
        format!("{}{SIDE_SEPARATOR}{}", one_line(&a.text), one_line(&b.text))
    } else {
        let side = ((limit - SIDE_SEPARATOR.len() as i32) / 2).max(1);
        let mut sides = Vec::new();
        for node in [a, b] {
            let ps = paragraphs(node);
            let salience = ps.iter().map(|_| node.salience as f64).collect();
            let summary = chain.summarize(&SummaryRequest::new(ps, side as usize, salience, " "));
            engines.push(summary.engine.clone());
            millis += summary.millis;
            sides.push(one_line(&summary.text));
        }
        sides.join(SIDE_SEPARATOR)
    };
    let allowed = if tiny { len16(&text) as i32 } else { limit };
    if !validate_pair(&text, allowed) {
        return Err(format!(
            "Pair summary of {} does not represent both memories within {limit} characters",
            edge.id
        ));
    }
    chain.count_pair_summaries(1);
    let mut seen = HashSet::new();
    let mut episodes = a.source_episode_ids.clone();
    episodes.extend(b.source_episode_ids.iter().cloned());
    episodes.retain(|e| seen.insert(e.clone()));
    let mut seen = HashSet::new();
    let mut sections = a.source_section_ids.clone();
    sections.extend(b.source_section_ids.iter().cloned());
    sections.retain(|e| seen.insert(e.clone()));
    let mut distinct = Vec::new();
    for e in engines {
        if !distinct.contains(&e) {
            distinct.push(e);
        }
    }
    let mut node = Node::new(&id_for(&edge.id), NodeKind::PairSummary, &text, now);
    node.source_episode_ids = episodes;
    node.source_section_ids = sections;
    node.salience = memory_join(a.salience as f64, b.salience as f64) as f32;
    node.confidence = a.confidence.min(b.confidence);
    node.metadata = [
        (PAIR_OF, edge.id.clone()),
        (PAIR_RELATION, relation_name(edge.relation).to_string()),
        (PAIR_FROM, a.id.clone()),
        (PAIR_TO, b.id.clone()),
        (
            PAIR_KIND,
            if divergence { "divergence" } else { "link" }.to_string(),
        ),
        (SUMMARIZER, distinct.join(",")),
        (SUMMARY_MILLIS, millis.to_string()),
        (MEMORY_ORIGINAL_SIZE, original.to_string()),
        (MEMORY_REWRITE_PASS, kt_double_to_string(pass)),
    ]
    .into_iter()
    .map(|(k, v)| (k.to_string(), v))
    .collect();
    Ok(node)
}

const COMMIT_ATTEMPTS: usize = 3;

/// `MemoryPairSummaries.write`: reads the bank, summarizes the links `select` chooses and commits them, retrying on a revision conflict.
fn write(
    store: &crate::bank::store::SqlMemoryStore,
    now: i64,
    chain: &SummarizerChain,
    written: &mut HashMap<String, Node>,
    select: &dyn Fn(&Bank) -> Vec<Edge>,
) -> crate::bank::model::Result<usize> {
    for _ in 0..COMMIT_ATTEMPTS {
        let snapshot = store.read()?;
        let bank = super::adapter::bank_of(&snapshot);
        let edges = select(&bank);
        if edges.is_empty() {
            return Ok(0);
        }
        let mut nodes = Vec::with_capacity(edges.len());
        for edge in &edges {
            nodes.push(
                summary_for(&bank, edge, now, chain)
                    .map_err(crate::bank::model::MemoryError::Invalid)?,
            );
        }
        let mutation = crate::bank::model::MemoryStoreMutation {
            nodes_to_add: nodes
                .iter()
                .map(super::adapter::bank_node)
                .collect::<Result<_, _>>()?,
            ..Default::default()
        };
        if store.commit(snapshot.revision, &mutation)? {
            for (edge, node) in edges.iter().zip(nodes.iter()) {
                written.insert(edge.id.clone(), node.clone());
            }
            return Ok(nodes.len());
        }
    }
    Ok(0)
}

/// `MemoryPairSummaries.step`: writes up to `limit` pending pair summaries; returns how many were written.
pub fn step(
    store: &crate::bank::store::SqlMemoryStore,
    now: i64,
    chain: &SummarizerChain,
    limit: usize,
) -> crate::bank::model::Result<usize> {
    write(store, now, chain, &mut HashMap::new(), &|bank| {
        pending(bank).into_iter().take(limit).collect()
    })
}

/// `MemoryPairSummaries.ensure`: writes the summaries `edge_ids` lack, now (the recall-time safety net).
pub fn ensure(
    store: &crate::bank::store::SqlMemoryStore,
    edge_ids: &HashSet<String>,
    now: i64,
    chain: &SummarizerChain,
) -> crate::bank::model::Result<HashMap<String, Node>> {
    let mut written = HashMap::new();
    write(store, now, chain, &mut written, &|bank| {
        pending(bank)
            .into_iter()
            .filter(|e| edge_ids.contains(&e.id))
            .collect()
    })?;
    Ok(written)
}
