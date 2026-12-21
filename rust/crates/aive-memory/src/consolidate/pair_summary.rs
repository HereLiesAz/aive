//! `MemoryPairSummaries` (`MemorySummaryTree.kt`): the one-line summary a link between two memories carries, so a recall shows the pair
//! as one unit. Written by consolidation, and at recall for a link whose summary does not exist yet (the safety net, counted as a
//! violation). Each side is summarized by the [`SummarizerChain`] in half the room; a divergence is the shared frame and each side's
//! filler when that fits. The size budget is the one-memory rewrite rule applied to the pair's joint text.
//!
//! The chain is whatever the host built (see [`super::summary_chain`]): with no model clerk and no embedder it is Kotlin's `MemorySummarizerChain()`.

use std::collections::{HashMap, HashSet};

use fancy_regex::Regex;

use super::contrast::{self, ContrastLexicon};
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
pub const ENGINE_CONTRAST: &str = "contrast";
pub const ENGINE_VERBATIM_PAIR: &str = "verbatim-pair";
pub const SIDE_A: &str = "A: ";
pub const SIDE_B: &str = "B: ";
pub const DIVERGENCE_HEADER: &str = "Same question, different answers:";
const UNLABELLED_SEPARATOR: &str = " / ";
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
            | Relation::CondensedFrom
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

/// Kotlin `String.lines()`: split on `\r\n`, `\n` or `\r`.
fn kt_lines(text: &str) -> Vec<&str> {
    let mut out = Vec::new();
    let b = text.as_bytes();
    let (mut start, mut i) = (0, 0);
    while i < b.len() {
        if b[i] == b'\n' {
            out.push(&text[start..i]);
            start = i + 1;
        } else if b[i] == b'\r' {
            out.push(&text[start..i]);
            if i + 1 < b.len() && b[i + 1] == b'\n' {
                i += 1;
            }
            start = i + 1;
        }
        i += 1;
    }
    out.push(&text[start..]);
    out
}

/// `validatePair`: within its limit and a non-blank part for each side (labelled or separated).
pub fn validate_pair(text: &str, limit: i32) -> bool {
    if len16(text) as i64 > limit as i64 {
        return false;
    }
    let lines = kt_lines(text);
    let a = lines
        .iter()
        .find(|l| l.starts_with(SIDE_A))
        .map(|l| &l[SIDE_A.len()..]);
    let b = lines
        .iter()
        .find(|l| l.starts_with(SIDE_B))
        .map(|l| &l[SIDE_B.len()..]);
    let not_blank = |s: Option<&str>| s.is_some_and(super::kt::is_not_blank);
    if a.is_some() || b.is_some() {
        return not_blank(a) && not_blank(b);
    }
    let last = lines[lines.len() - 1];
    last.contains(UNLABELLED_SEPARATOR)
        && last
            .splitn(2, UNLABELLED_SEPARATOR)
            .all(super::kt::is_not_blank)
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
    lexicon: Option<&dyn ContrastLexicon>,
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
    let limit = memory_rewrite_limit(&[joint]).max(1);
    let (original, pass) = memory_rewrite_state(&[joint]);
    let divergence = edge.relation == Relation::Diverges;
    let mut engines: Vec<String> = Vec::new();
    let mut millis = 0u64;
    let contrast = if divergence {
        contrast::between(&a.text, &b.text, lexicon)
    } else {
        None
    };
    let contrast_text = contrast.and_then(|c| {
        let sides = format!(
            "{}\n{SIDE_A}{}\n{SIDE_B}{}",
            c.frame_text, c.left_filler_text, c.right_filler_text
        );
        [format!("{DIVERGENCE_HEADER} {sides}"), sides]
            .into_iter()
            .find(|t| validate_pair(t, limit))
    });
    let tiny = len16(&a.text) + len16(&b.text) <= 2 * MIN_SIDE as usize;
    let text = if tiny {
        engines.push(ENGINE_VERBATIM_PAIR.to_string());
        format!(
            "{}{UNLABELLED_SEPARATOR}{}",
            one_line(&a.text),
            one_line(&b.text)
        )
    } else if let Some(t) = contrast_text {
        engines.push(ENGINE_CONTRAST.to_string());
        t
    } else {
        let header = if divergence
            && limit - len16(DIVERGENCE_HEADER) as i32 - 1
                >= 2 * MIN_SIDE + SIDE_A.len() as i32 + SIDE_B.len() as i32 + 1
        {
            Some(DIVERGENCE_HEADER)
        } else {
            None
        };
        let header_cost = header.map_or(0, |h| len16(h) as i32 + 1);
        let labelled =
            (limit - header_cost - SIDE_A.len() as i32 - SIDE_B.len() as i32 - 1) / 2 >= MIN_SIDE;
        let join_cost = if labelled {
            SIDE_A.len() as i32 + SIDE_B.len() as i32 + 1
        } else {
            UNLABELLED_SEPARATOR.len() as i32
        };
        let side = ((limit - header_cost - join_cost) / 2).max(1);
        let mut sides = Vec::new();
        for node in [a, b] {
            let ps = paragraphs(node);
            let salience = ps.iter().map(|_| node.salience as f64).collect();
            let summary = chain.summarize(
                &SummaryRequest::new(ps, side as usize, salience, " ").for_pair_side(divergence),
            );
            engines.push(summary.engine.clone());
            millis += summary.millis;
            sides.push(trim(&summary.text.replace('\n', " ")));
        }
        let body = if labelled {
            format!("{SIDE_A}{}\n{SIDE_B}{}", sides[0], sides[1])
        } else {
            sides.join(UNLABELLED_SEPARATOR)
        };
        match header {
            Some(h) => format!("{h}\n{body}"),
            None => body,
        }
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
    lexicon: Option<&dyn ContrastLexicon>,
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
                summary_for(&bank, edge, now, chain, lexicon)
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
    lexicon: Option<&dyn ContrastLexicon>,
    limit: usize,
) -> crate::bank::model::Result<usize> {
    write(store, now, chain, lexicon, &mut HashMap::new(), &|bank| {
        pending(bank).into_iter().take(limit).collect()
    })
}

/// `MemoryPairSummaries.ensure`: writes the summaries `edge_ids` lack, now (the recall-time safety net).
pub fn ensure(
    store: &crate::bank::store::SqlMemoryStore,
    edge_ids: &HashSet<String>,
    now: i64,
    chain: &SummarizerChain,
    lexicon: Option<&dyn ContrastLexicon>,
) -> crate::bank::model::Result<HashMap<String, Node>> {
    let mut written = HashMap::new();
    write(store, now, chain, lexicon, &mut written, &|bank| {
        pending(bank)
            .into_iter()
            .filter(|e| edge_ids.contains(&e.id))
            .collect()
    })?;
    Ok(written)
}
