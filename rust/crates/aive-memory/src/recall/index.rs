//! What GRIP reads over a lineage (`MemoryRecallIndex`): the physical banks' own indexes
//! ([`BankRecall`], built once per bank and shared), composed at query time. Nothing here is a copy of a bank.
//! A memory is found in the first bank that holds it (a lineage's own bank first); a memory is superseded
//! when a link in ANY bank says so; BM25's document counts, averages and word frequencies are the banks' sums
//! less the memories masked (superseded, or shadowed by an earlier bank's copy), so a score equals the one a
//! single index over the merged lineage gives; a memory's links are the links of every bank that touches it,
//! in lineage order.

use super::assoc::{accumulate_association_evidence, accumulate_association_strength, fan_damping};
use super::bank_recall::{group_key_of, BankRecall, EDGE_GROUP};
use super::bm25::{self, Bm25Scoring, Fields};
use crate::bank::codec::cmp_utf16;
use crate::bank::model::*;
use crate::bank::terms::{memory_terms, query_tokens, TAG_KEYWORDS};
use crate::consolidate::language::{Pos, WordNetLexicon};
use indexmap::{IndexMap, IndexSet};
use std::collections::{HashMap, HashSet};
use std::sync::{Arc, Mutex, OnceLock};

/// `MemoryValidTime`: the metadata key naming when a superseded memory stopped being valid.
pub const MEMORY_VALID_UNTIL: &str = "validUntil";
const MAX_OUTLINE_DEPTH: usize = 64;
/// Members of a hub reached either side of a memory.
pub const HUB_WINDOW: usize = 32;
/// The keyword relevance a weight-1 keyword earns.
const KEYWORD_RELEVANCE: f64 = 0.9;

/// A group of nodes sharing one feature (a session, a time bucket, a tag), joined through a hub.
#[derive(Debug)]
pub struct Hub {
    pub members: Vec<MemoryNodeId>,
    pub weight: f32,
    pub family: Option<&'static str>,
    pub positions: HashMap<MemoryNodeId, usize>,
}

/// A traversal neighbour and the strength of the way to it.
#[derive(Clone, Debug)]
pub struct Neighbor {
    pub id: MemoryNodeId,
    pub weight: f32,
}

/// A memory's traversal neighbours (links joined pairwise) and the hubs it belongs to.
#[derive(Debug, Default)]
pub struct Adjacent {
    pub direct: Vec<Neighbor>,
    pub hubs: Vec<Arc<Hub>>,
}

#[derive(Debug)]
struct Bm25Totals {
    active_count: usize,
    text_total: i64,
    alias_total: i64,
    meta_total: i64,
    masked: Vec<Arc<Fields>>,
}

/// The lineage view.
#[derive(Debug)]
pub struct RecallIndex {
    pub parts: Vec<Arc<BankRecall>>,
    valid_at: Option<i64>,
    shadowed_nodes: Vec<HashSet<MemoryNodeId>>,
    shadowed_edges: Vec<HashSet<MemoryEdgeId>>,
    as_of_nodes: Option<Vec<Arc<MemoryNode>>>,
    as_of_ids: Option<HashSet<MemoryNodeId>>,
    totals: OnceLock<Bm25Totals>,
    keywords_empty: OnceLock<bool>,
    group_rank: OnceLock<HashMap<String, usize>>,
    hubs: Mutex<HashMap<String, Option<Arc<Hub>>>>,
}

fn hub_family(edge: &MemoryEdge) -> Option<&'static str> {
    let basis = edge.metadata.get("basis").map_or("", String::as_str);
    if basis.starts_with("scope:") {
        Some("scope")
    } else if basis.starts_with("temporal:") {
        Some("temporal-co-bucket")
    } else {
        None
    }
}

impl RecallIndex {
    /// A view over `parts` (own bank first); as of `valid_at` when given (lexical only, superseded memories included while they held).
    pub fn new(parts: Vec<Arc<BankRecall>>, valid_at: Option<i64>) -> Self {
        let shadowed_nodes: Vec<HashSet<MemoryNodeId>> = parts
            .iter()
            .enumerate()
            .map(|(j, part)| {
                if j == 0 {
                    HashSet::new()
                } else {
                    part.node_ids()
                        .filter(|id| parts[..j].iter().any(|p| p.has_node(id)))
                        .cloned()
                        .collect()
                }
            })
            .collect();
        let shadowed_edges: Vec<HashSet<MemoryEdgeId>> = parts
            .iter()
            .enumerate()
            .map(|(j, part)| {
                if j == 0 {
                    HashSet::new()
                } else {
                    part.edge_ids
                        .iter()
                        .filter(|id| parts[..j].iter().any(|p| p.edge_ids.contains(*id)))
                        .cloned()
                        .collect()
                }
            })
            .collect();
        let mut index = Self {
            parts,
            valid_at,
            shadowed_nodes,
            shadowed_edges,
            as_of_nodes: None,
            as_of_ids: None,
            totals: OnceLock::new(),
            keywords_empty: OnceLock::new(),
            group_rank: OnceLock::new(),
            hubs: Mutex::new(HashMap::new()),
        };
        if let Some(at) = valid_at {
            let nodes: Vec<Arc<MemoryNode>> = index
                .valid_at_in(at)
                .into_iter()
                .filter(|n| n.kind.is_clerk_memory())
                .collect();
            index.as_of_ids = Some(nodes.iter().map(|n| n.id.clone()).collect());
            index.as_of_nodes = Some(nodes);
        }
        index
    }

    /// A lineage of one bank.
    pub fn of_snapshot(snapshot: Arc<MemorySnapshot>) -> Self {
        Self::new(
            vec![Arc::new(BankRecall::build(snapshot, "snapshot"))],
            None,
        )
    }

    /// Whether this view reads exactly these banks at exactly these revisions.
    pub fn is_for(&self, identities: &[(String, i64)]) -> bool {
        self.valid_at.is_none()
            && self.parts.len() == identities.len()
            && self
                .parts
                .iter()
                .zip(identities)
                .all(|(p, (id, rev))| &p.identity == id && p.revision() == *rev)
    }

    // ---- lookups: the first bank that holds a record answers --------------------------------------------------

    pub fn node(&self, id: &MemoryNodeId) -> Option<Arc<MemoryNode>> {
        self.parts.iter().find_map(|p| p.node(id)).cloned()
    }

    pub fn episode(&self, id: &MemoryEpisodeId) -> Option<Arc<MemoryEpisode>> {
        self.parts.iter().find_map(|p| p.episode(id)).cloned()
    }

    // ---- which memories are recallable --------------------------------------------------------------------

    fn is_superseded(&self, id: &MemoryNodeId) -> bool {
        self.parts.iter().any(|p| p.superseded_to.contains(id))
    }

    /// [`MemoryValidTime.validAt`] over the lineage these banks make, without merging them.
    fn valid_at_in(&self, at: i64) -> Vec<Arc<MemoryNode>> {
        let mut until: HashMap<MemoryNodeId, i64> = HashMap::new();
        let mut seen_edges: HashSet<MemoryEdgeId> = HashSet::new();
        for part in &self.parts {
            for edge in &part.snapshot.edges {
                if !seen_edges.insert(edge.id.clone())
                    || edge.relation != MemoryRelationKind::Supersedes
                {
                    continue;
                }
                let Some(target) = self.node(&edge.to) else {
                    continue;
                };
                let end = edge
                    .metadata
                    .get(MEMORY_VALID_UNTIL)
                    .and_then(|v| v.parse::<i64>().ok())
                    .or_else(|| self.node(&edge.from).map(|n| n.valid_from_epoch_millis))
                    .unwrap_or(edge.created_at_epoch_millis);
                let clamped = end.max(target.valid_from_epoch_millis);
                let e = until.entry(edge.to.clone()).or_insert(clamped);
                *e = (*e).min(clamped);
            }
        }
        let mut seen = HashSet::new();
        let mut out = Vec::new();
        for part in &self.parts {
            for node in &part.snapshot.nodes {
                if seen.insert(node.id.clone()) {
                    let u = until.get(&node.id).copied();
                    if node.valid_from_epoch_millis <= at && u.is_none_or(|u| at < u) {
                        out.push(node.clone());
                    }
                }
            }
        }
        out
    }

    /// Recallable: clerk-made and not superseded, or, as of a time, clerk-made and valid then.
    pub fn is_active(&self, id: &MemoryNodeId) -> bool {
        if let Some(ids) = &self.as_of_ids {
            return ids.contains(id);
        }
        self.node(id)
            .is_some_and(|n| n.kind.is_clerk_memory() && !self.is_superseded(id))
    }

    fn is_active_in(&self, part: usize, id: &MemoryNodeId) -> bool {
        !self.shadowed_nodes[part].contains(id) && self.is_active(id)
    }

    /// Every recallable memory, own bank first, each bank in rowid order.
    pub fn active_list(&self) -> Vec<Arc<MemoryNode>> {
        if let Some(n) = &self.as_of_nodes {
            return n.clone();
        }
        let mut out = Vec::new();
        for (j, part) in self.parts.iter().enumerate() {
            for node in &part.snapshot.nodes {
                if node.kind.is_clerk_memory()
                    && !self.shadowed_nodes[j].contains(&node.id)
                    && !self.is_superseded(&node.id)
                {
                    out.push(node.clone());
                }
            }
        }
        out
    }

    // ---- BM25 over the lineage's recallable memories, from the banks' own postings ---------------------------

    fn totals(&self) -> &Bm25Totals {
        self.totals.get_or_init(|| {
            let (mut documents, mut text, mut aliases, mut meta) = (0i64, 0i64, 0i64, 0i64);
            let mut masked = Vec::new();
            for (j, part) in self.parts.iter().enumerate() {
                let index = &part.bm25;
                documents += index.document_count() as i64;
                text += index.text_total;
                aliases += index.alias_total;
                meta += index.meta_total;
                for node in &part.snapshot.nodes {
                    if !node.kind.is_clerk_memory() || self.is_active_in(j, &node.id) {
                        continue;
                    }
                    if let Some(f) = index.fields(&node.id) {
                        masked.push(f.clone());
                        documents -= 1;
                        text -= f.text_tokens;
                        aliases -= f.alias_tokens;
                        meta -= f.meta_tokens;
                    }
                }
            }
            Bm25Totals {
                active_count: documents.max(0) as usize,
                text_total: text,
                alias_total: aliases,
                meta_total: meta,
                masked,
            }
        })
    }

    fn document_frequency(&self, term: &str) -> usize {
        let df: usize = self.parts.iter().map(|p| p.bm25.posting_count(term)).sum();
        df - self
            .totals()
            .masked
            .iter()
            .filter(|f| f.contains(term))
            .count()
    }

    /// The statistics a score is measured against: the recallable memories of the whole lineage.
    pub fn bm25_scoring(&self) -> Bm25Scoring<'_> {
        let t = self.totals();
        let documents = t.active_count.max(1);
        Bm25Scoring::new(
            documents,
            (t.text_total as f64 / documents as f64).max(1.0),
            (t.alias_total as f64 / documents as f64).max(1.0),
            (t.meta_total as f64 / documents as f64).max(1.0),
            move |term| self.document_frequency(term),
        )
    }

    /// How many recallable memories hold `term`, out of how many.
    pub fn bm25_frequency(&self, term: &str) -> (usize, usize) {
        (self.document_frequency(term), self.totals().active_count)
    }

    /// The recallable memories that hold any of `terms`.
    pub fn bm25_candidates(&self, terms: &[String]) -> HashSet<MemoryNodeId> {
        let mut out = HashSet::new();
        for (j, part) in self.parts.iter().enumerate() {
            for term in terms {
                for id in part.bm25.posting_ids(term) {
                    if self.is_active_in(j, id) {
                        out.insert(id.clone());
                    }
                }
            }
        }
        out
    }

    pub fn bm25_score(
        &self,
        scoring: &Bm25Scoring<'_>,
        id: &MemoryNodeId,
        weights: &[(String, f64)],
    ) -> f32 {
        for part in &self.parts {
            if let Some(f) = part.bm25.fields(id) {
                return bm25::score(f, weights, scoring);
            }
        }
        0.0
    }

    // ---- links, read from every bank that touches a memory, in lineage order -----------------------------------

    /// Every link at `id` in the lineage: each bank's, own bank first, a link an earlier bank holds once.
    pub fn edges_at(&self, id: &MemoryNodeId) -> Vec<Arc<MemoryEdge>> {
        if self.parts.len() == 1 {
            return self.parts[0].edges_at(id).cloned().collect();
        }
        self.parts
            .iter()
            .enumerate()
            .flat_map(|(j, p)| {
                p.edges_at(id)
                    .filter(move |e| !self.shadowed_edges[j].contains(&e.id))
                    .cloned()
                    .collect::<Vec<_>>()
            })
            .collect()
    }

    fn partners_of(&self, id: &MemoryNodeId) -> Vec<MemoryNodeId> {
        self.edges_at(id)
            .iter()
            .filter(|e| e.relation == MemoryRelationKind::Diverges)
            .map(|e| e.other(id).clone())
            .collect()
    }

    fn deliberations_citing(&self, id: &MemoryNodeId) -> Vec<MemoryNodeId> {
        self.edges_at(id)
            .iter()
            .filter(|e| e.relation == MemoryRelationKind::Deliberates && &e.to == id)
            .map(|e| e.from.clone())
            .collect()
    }

    /// Whether a link is one that carries a pair summary (`MemoryPairSummaries.covers`).
    fn covers(&self, edge: &MemoryEdge) -> bool {
        use MemoryRelationKind::*;
        if !matches!(
            edge.relation,
            SimilarTo | AssociatedWith | Diverges | CondensedFrom
        ) {
            return false;
        }
        let (Some(from), Some(to)) = (self.node(&edge.from), self.node(&edge.to)) else {
            return false;
        };
        let view =
            |k: MemoryNodeKind| matches!(k, MemoryNodeKind::Outline | MemoryNodeKind::PairSummary);
        !view(from.kind) && !view(to.kind)
    }

    /// Links between two memories that carry a pair summary, by endpoint.
    pub fn links_of(&self, id: &MemoryNodeId) -> Vec<Arc<MemoryEdge>> {
        self.edges_at(id)
            .into_iter()
            .filter(|e| self.covers(e))
            .collect()
    }

    pub fn pair_summary_of(&self, edge_id: &MemoryEdgeId) -> Option<Arc<MemoryNode>> {
        for j in (0..self.parts.len()).rev() {
            if let Some(n) = self.parts[j].pair_summary(edge_id) {
                if !self.shadowed_nodes[j].contains(&n.id) {
                    return Some(n.clone());
                }
            }
        }
        None
    }

    fn outline_parent_of(&self, id: &MemoryNodeId) -> Option<MemoryNodeId> {
        self.edges_at(id)
            .iter()
            .rfind(|e| e.relation == MemoryRelationKind::Outlines && &e.to == id)
            .map(|e| e.from.clone())
    }

    fn outline_leaf_of(&self, section: &MemorySectionId) -> Option<Arc<MemoryNode>> {
        (0..self.parts.len())
            .filter_map(|j| {
                self.parts[j]
                    .outline_leaf(section)
                    .filter(|n| !self.shadowed_nodes[j].contains(&n.id))
                    .cloned()
            })
            .min_by(|a, b| cmp_utf16(&a.id.value, &b.id.value))
    }

    /// The summary-tree levels above `memory`, root first: from the leaf paragraph of its first source
    /// section up to the root, the leaf itself excluded; or just its episode's root.
    pub fn outline_for(&self, memory: &MemoryNode) -> Vec<Arc<MemoryNode>> {
        if let Some(leaf) = memory
            .source_section_ids
            .iter()
            .find_map(|s| self.outline_leaf_of(s))
        {
            let mut path = Vec::new();
            let mut at = self.outline_parent_of(&leaf.id);
            while let Some(current) = at {
                if path.len() >= MAX_OUTLINE_DEPTH {
                    break;
                }
                if let Some(n) = self.node(&current) {
                    path.push(n);
                }
                at = self.outline_parent_of(&current);
            }
            path.reverse();
            return path;
        }
        if memory.source_episode_ids.len() == 1 {
            if let Some(root) = self.node(&MemoryNodeId::new(format!(
                "outline:{}:0",
                memory.source_episode_ids[0].value
            ))) {
                return if root
                    .metadata
                    .get(super::bank_recall::OUTLINE_LEAF)
                    .map(String::as_str)
                    == Some("true")
                {
                    Vec::new()
                } else {
                    vec![root]
                };
            }
        }
        Vec::new()
    }

    /// The words of a memory for tag-address matching (`terms`): its text and metadata other than keywords.
    pub fn terms(&self, node: &MemoryNode) -> HashSet<String> {
        let mut out: HashSet<String> = memory_terms(&node.text).into_iter().collect();
        for (k, v) in &node.metadata {
            if k != TAG_KEYWORDS {
                out.extend(memory_terms(v));
            }
        }
        out
    }

    pub fn lower_text(&self, node: &MemoryNode) -> String {
        node.text.trim().to_lowercase()
    }

    // ---- tag keywords ---------------------------------------------------------------------------------------

    fn keywords_empty(&self) -> bool {
        *self.keywords_empty.get_or_init(|| {
            !(0..self.parts.len()).any(|j| {
                self.parts[j]
                    .keyword_tag_ids()
                    .iter()
                    .any(|t| self.is_active_in(j, t))
            })
        })
    }

    fn indexed_from(&self, tag: &MemoryNodeId) -> Vec<MemoryNodeId> {
        self.parts
            .iter()
            .flat_map(|p| p.indexed_by.get(tag).into_iter().flatten())
            .filter(|id| self.is_active(id))
            .cloned()
            .collect()
    }

    /// Best keyword weight per tag and per indexed memory for `terms`.
    fn match_keywords(&self, terms: &[String]) -> HashMap<MemoryNodeId, f32> {
        let mut out: HashMap<MemoryNodeId, f32> = HashMap::new();
        let mut seen = HashSet::new();
        for term in terms.iter().filter(|t| seen.insert((*t).clone())) {
            for (j, part) in self.parts.iter().enumerate() {
                let Some(tags) = part.keyword_tags(term) else {
                    continue;
                };
                for (tag, weight) in tags {
                    if !self.is_active_in(j, tag) {
                        continue;
                    }
                    if *weight > out.get(tag).copied().unwrap_or(0.0) {
                        out.insert(tag.clone(), *weight);
                    }
                    for memory in self.indexed_from(tag) {
                        if *weight > out.get(&memory).copied().unwrap_or(0.0) {
                            out.insert(memory, *weight);
                        }
                    }
                }
            }
        }
        out
    }

    /// Memories (tags and what they index) whose keywords hold `term`.
    pub fn keyword_memory_count(&self, term: &str) -> usize {
        let mut ids: HashSet<MemoryNodeId> = HashSet::new();
        for (j, part) in self.parts.iter().enumerate() {
            for tag in part.keyword_tags(term).into_iter().flat_map(|m| m.keys()) {
                if !self.is_active_in(j, tag) {
                    continue;
                }
                ids.insert(tag.clone());
                ids.extend(self.indexed_from(tag));
            }
        }
        ids.len()
    }

    /// Keyword relevance per active node for `terms` and their adjacent pairs and triples (multi-word
    /// lemmas), restricted to `scoped`. Each single word is also tried in its WordNet base forms (`keywordForms`)
    /// when a lexicon is loaded.
    pub fn keyword_matches(
        &self,
        query_text: &str,
        terms: &[String],
        scoped: &dyn Fn(&MemoryNodeId) -> bool,
        word_net: Option<&dyn WordNetLexicon>,
    ) -> HashMap<MemoryNodeId, f32> {
        if terms.is_empty() || self.keywords_empty() {
            return HashMap::new();
        }
        let tokens = query_tokens(query_text);
        let mut all: Vec<String> = terms.to_vec();
        for n in 2..=3 {
            for w in tokens.windows(n) {
                all.push(w.join(" "));
            }
        }
        let mut tried: Vec<String> = Vec::with_capacity(all.len());
        for term in all {
            let forms = keyword_forms(&term, word_net);
            tried.push(term);
            tried.extend(forms);
        }
        self.match_keywords(&tried)
            .into_iter()
            .filter(|(id, _)| scoped(id))
            .map(|(id, w)| {
                (
                    id,
                    (KEYWORD_RELEVANCE * (w.clamp(0.0, 1.0) as f64).sqrt()) as f32,
                )
            })
            .collect()
    }

    // ---- divergences, deliberations, valid time ---------------------------------------------------------------

    /// Every divergent partner of `id`, including superseded or out-of-scope ones: a marked pair is one unit.
    pub fn conflicts_for(&self, id: &MemoryNodeId) -> Vec<Arc<MemoryNode>> {
        let mut seen = HashSet::new();
        self.partners_of(id)
            .iter()
            .filter_map(|p| self.node(p))
            .filter(|n| seen.insert(n.id.clone()))
            .collect()
    }

    /// Deliberations citing `id` or any of its divergent partners, oldest first.
    pub fn deliberations_for(&self, id: &MemoryNodeId) -> Vec<Arc<MemoryNode>> {
        let mut ids: IndexSet<MemoryNodeId> = IndexSet::new();
        for who in std::iter::once(id.clone()).chain(self.partners_of(id)) {
            ids.extend(self.deliberations_citing(&who));
        }
        let mut nodes: Vec<Arc<MemoryNode>> = ids.iter().filter_map(|i| self.node(i)).collect();
        nodes.sort_by_key(|n| n.created_at_epoch_millis);
        nodes
    }

    /// When `id` stopped being valid: the earliest end among the links that supersede it, or none while it holds.
    pub fn valid_until_of(&self, id: &MemoryNodeId) -> Option<i64> {
        let target = self.node(id)?;
        let mut until: Option<i64> = None;
        for edge in self.edges_at(id) {
            if &edge.to != id || edge.relation != MemoryRelationKind::Supersedes {
                continue;
            }
            let end = edge
                .metadata
                .get(MEMORY_VALID_UNTIL)
                .and_then(|v| v.parse::<i64>().ok())
                .or_else(|| self.node(&edge.from).map(|n| n.valid_from_epoch_millis))
                .unwrap_or(edge.created_at_epoch_millis);
            let clamped = end.max(target.valid_from_epoch_millis);
            until = Some(until.map_or(clamped, |u| u.min(clamped)));
        }
        until
    }

    // ---- traversal graph -----------------------------------------------------------------------------------

    fn is_view(&self, id: &MemoryNodeId) -> bool {
        matches!(
            self.node(id).map(|n| n.kind),
            Some(MemoryNodeKind::Outline | MemoryNodeKind::PairSummary)
        )
    }

    /// Hub keys in the order the merged lineage's links first named them.
    fn group_rank(&self) -> &HashMap<String, usize> {
        self.group_rank.get_or_init(|| {
            let mut rank: HashMap<String, usize> = HashMap::new();
            for (j, part) in self.parts.iter().enumerate() {
                for edge in part.group_edge_list() {
                    if self.shadowed_edges[j].contains(&edge.id)
                        || self.is_view(&edge.from)
                        || self.is_view(&edge.to)
                    {
                        continue;
                    }
                    let next = rank.len();
                    rank.entry(group_key_of(edge)).or_insert(next);
                }
            }
            rank
        })
    }

    fn hub(&self, key: &str) -> Option<Arc<Hub>> {
        if let Some(found) = self.hubs.lock().unwrap_or_else(|p| p.into_inner()).get(key) {
            return found.clone();
        }
        let built = self.build_hub(key).map(Arc::new);
        self.hubs
            .lock()
            .unwrap_or_else(|p| p.into_inner())
            .insert(key.to_string(), built.clone());
        built
    }

    fn build_hub(&self, key: &str) -> Option<Hub> {
        let mut group_edges: Vec<Arc<MemoryEdge>> = Vec::new();
        for (j, part) in self.parts.iter().enumerate() {
            for edge in part.group_edges_of(key) {
                if !self.shadowed_edges[j].contains(&edge.id)
                    && !self.is_view(&edge.from)
                    && !self.is_view(&edge.to)
                {
                    group_edges.push(edge.clone());
                }
            }
        }
        let mut members: IndexSet<MemoryNodeId> = IndexSet::new();
        for e in &group_edges {
            members.insert(e.from.clone());
            members.insert(e.to.clone());
        }
        let mut members: Vec<MemoryNodeId> = members.into_iter().collect();
        members.sort_by(|a, b| {
            let ta = self.node(a).map_or(0, |n| n.created_at_epoch_millis);
            let tb = self.node(b).map_or(0, |n| n.created_at_epoch_millis);
            ta.cmp(&tb).then_with(|| cmp_utf16(&a.value, &b.value))
        });
        if members.len() < 2 {
            return None;
        }
        // The newest edge's weight stands for the group (rebucketing rewrites weights); ties by id, the later wins.
        let newest = group_edges.iter().max_by(|a, b| {
            a.created_at_epoch_millis
                .cmp(&b.created_at_epoch_millis)
                .then_with(|| cmp_utf16(&a.id.value, &b.id.value))
        })?;
        let positions = members
            .iter()
            .enumerate()
            .map(|(i, id)| (id.clone(), i))
            .collect();
        Some(Hub {
            weight: newest.weight.clamp(0.0, 1.0),
            family: hub_family(newest),
            members,
            positions,
        })
    }

    /// Traversal adjacency of `id`. Pairwise links between the same pair are accumulated only when they are
    /// independent evidence; links that record a feature `group` are membership of that group's hub instead.
    pub fn adjacent_of(&self, id: &MemoryNodeId) -> Adjacent {
        let mut evidence: IndexMap<MemoryNodeId, Vec<Arc<MemoryEdge>>> = IndexMap::new();
        let mut keys: IndexSet<String> = IndexSet::new();
        for edge in self.edges_at(id) {
            if !edge.relation.is_recall_traversable()
                || self.is_view(&edge.from)
                || self.is_view(&edge.to)
            {
                continue;
            }
            if edge
                .metadata
                .get(EDGE_GROUP)
                .is_some_and(|g| !g.trim().is_empty())
            {
                keys.insert(group_key_of(&edge));
                continue;
            }
            evidence
                .entry(edge.other(id).clone())
                .or_default()
                .push(edge);
        }
        let direct = evidence
            .into_iter()
            .filter_map(|(target, edges)| {
                let refs: Vec<&MemoryEdge> = edges.iter().map(|e| &**e).collect();
                let strength = accumulate_association_evidence(&refs);
                (strength > 0.0).then_some(Neighbor {
                    id: target,
                    weight: strength,
                })
            })
            .collect();
        let rank = self.group_rank();
        let mut ordered: Vec<&String> = keys.iter().collect();
        ordered.sort_by_key(|k| rank.get(*k).copied().unwrap_or(usize::MAX));
        let hubs = ordered
            .into_iter()
            .filter_map(|k| self.hub(k))
            .filter(|h| h.positions.contains_key(id))
            .collect();
        Adjacent { direct, hubs }
    }

    /// A walker over the lineage's links; it remembers each memory's adjacency for the length of one recall.
    pub fn graph(&self) -> RecallGraph<'_> {
        RecallGraph {
            index: self,
            adjacency: HashMap::new(),
        }
    }

    /// The whole lineage as one snapshot (distinct by id, own bank first).
    pub fn merged_snapshot(&self) -> MemorySnapshot {
        let mut out = MemorySnapshot {
            revision: self.parts[0].revision(),
            queue: self.parts[0].snapshot.queue.clone(),
            ..Default::default()
        };
        let (mut e, mut s, mut n, mut l) = (
            HashSet::new(),
            HashSet::new(),
            HashSet::new(),
            HashSet::new(),
        );
        let mut declined: IndexSet<String> = IndexSet::new();
        for part in &self.parts {
            let snap = &part.snapshot;
            out.episodes.extend(
                snap.episodes
                    .iter()
                    .filter(|x| e.insert(x.id.clone()))
                    .cloned(),
            );
            out.sections.extend(
                snap.sections
                    .iter()
                    .filter(|x| s.insert(x.id.clone()))
                    .cloned(),
            );
            out.nodes.extend(
                snap.nodes
                    .iter()
                    .filter(|x| n.insert(x.id.clone()))
                    .cloned(),
            );
            out.edges.extend(
                snap.edges
                    .iter()
                    .filter(|x| l.insert(x.id.clone()))
                    .cloned(),
            );
            declined.extend(snap.declined_condensations.iter().cloned());
        }
        out.declined_condensations = declined.into_iter().collect();
        out
    }
}

impl std::fmt::Debug for RecallGraph<'_> {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("RecallGraph")
            .field("walked", &self.adjacency.len())
            .finish()
    }
}

pub struct RecallGraph<'a> {
    index: &'a RecallIndex,
    adjacency: HashMap<MemoryNodeId, Arc<Adjacent>>,
}

impl RecallGraph<'_> {
    fn adjacent(&mut self, id: &MemoryNodeId) -> Arc<Adjacent> {
        if let Some(a) = self.adjacency.get(id) {
            return a.clone();
        }
        let a = Arc::new(self.index.adjacent_of(id));
        self.adjacency.insert(id.clone(), a.clone());
        a
    }

    /// Direct links plus hubs, the count the fan damping reads.
    pub fn links(&mut self, id: &MemoryNodeId) -> usize {
        let a = self.adjacent(id);
        a.direct.len() + a.hubs.len()
    }

    /// The memories one step from `id`, with the strength of the way to each.
    pub fn neighbors(&mut self, id: &MemoryNodeId) -> Vec<Neighbor> {
        let adjacent = self.adjacent(id);
        if adjacent.hubs.is_empty() {
            return adjacent.direct.clone();
        }
        let mut independent: IndexMap<MemoryNodeId, Vec<f32>> = IndexMap::new();
        let mut families: IndexMap<MemoryNodeId, IndexMap<&'static str, f32>> = IndexMap::new();
        for n in &adjacent.direct {
            independent.entry(n.id.clone()).or_default().push(n.weight);
        }
        for hub in &adjacent.hubs {
            let at = hub.positions[id];
            let weight = hub.weight * fan_damping(hub.members.len() - 1);
            let lo = at.saturating_sub(HUB_WINDOW);
            let hi = (hub.members.len() - 1).min(at + HUB_WINDOW);
            for member in &hub.members[lo..=hi] {
                if member == id {
                    continue;
                }
                match hub.family {
                    None => independent.entry(member.clone()).or_default().push(weight),
                    Some(family) => {
                        let by = families.entry(member.clone()).or_default();
                        let cur = by.get(family).copied().unwrap_or(0.0);
                        by.insert(family, cur.max(weight));
                    }
                }
            }
        }
        let mut targets: IndexSet<MemoryNodeId> = IndexSet::new();
        targets.extend(independent.keys().cloned());
        targets.extend(families.keys().cloned());
        targets
            .into_iter()
            .map(|target| {
                let weights = independent
                    .get(&target)
                    .into_iter()
                    .flatten()
                    .copied()
                    .chain(
                        families
                            .get(&target)
                            .into_iter()
                            .flat_map(|f| f.values().copied()),
                    );
                Neighbor {
                    weight: accumulate_association_strength(weights),
                    id: target,
                }
            })
            .collect()
    }
}

/// `keywordForms`: the base forms a keyword is also tried in (single words only, and only when WordNet is loaded): the noun forms, then the verb forms.
pub fn keyword_forms(term: &str, word_net: Option<&dyn WordNetLexicon>) -> Vec<String> {
    match word_net {
        Some(wn) if !term.contains(' ') => {
            let mut forms = wn.base_forms(term, Pos::Noun);
            forms.extend(wn.base_forms(term, Pos::Verb));
            forms
        }
        _ => Vec::new(),
    }
}
