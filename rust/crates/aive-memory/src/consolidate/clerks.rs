//! The programmatic clerks and the work packet they read (`ProgrammaticMemoryClerks.kt`, part a): the summary synthesizer, the
//! category classifier and the condensation rewriter, with the packet and batch types every clerk shares.
//!
//! Each clerk only reorganizes what its packet supplies. Text is copied or extracted, never generated, so nothing can be invented;
//! condensation declines any cluster whose members differ in values (numbers, quoted strings, negation) or contrast.
//!
//! WordNet is pinned to "not loaded" (see [`super::synthesis`]); the clerk clock is a parameter, as `nowEpochMillis` is in Kotlin.
//! A Kotlin node or edge that breaks its `init` checks throws `IllegalArgumentException`; here that is a [`ClerkError`].

use std::collections::{BTreeMap, HashSet};

use super::kt::{self, is_blank, len16, trim};
use super::language::WordNetLexicon;
use super::model::{Edge, Node, NodeKind, Relation};
use super::synthesis::{
    category_order, condensation_would_adjudicate, condense, memory_semantic_key, summarize,
    text_similarity, CategoryLexicon, CondenseItem, CATEGORY_MIN_SCORE, SUMMARY_MAX_CHARS,
};
use super::{minhash, salience, similarity};

/// `ProgrammaticMemoryClerks.MODEL_PREFIX`.
pub const MODEL_PREFIX: &str = "programmatic/";
/// The programmatic clerks' `maxMutations` (the `MemoryMicroAgentModelSpec` default).
pub const MAX_MUTATIONS: usize = 96;

/// `MemoryMicroAgentRole`.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Role {
    Sectioner,
    SalienceFilter,
    NounTagger,
    VerbTagger,
    PhraseSynthesizer,
    SummarySynthesizer,
    CategoryClassifier,
    AssociationLinker,
    CondensationRewriter,
}

impl Role {
    /// The Kotlin enum constant name.
    pub fn name(self) -> &'static str {
        match self {
            Role::Sectioner => "Sectioner",
            Role::SalienceFilter => "SalienceFilter",
            Role::NounTagger => "NounTagger",
            Role::VerbTagger => "VerbTagger",
            Role::PhraseSynthesizer => "PhraseSynthesizer",
            Role::SummarySynthesizer => "SummarySynthesizer",
            Role::CategoryClassifier => "CategoryClassifier",
            Role::AssociationLinker => "AssociationLinker",
            Role::CondensationRewriter => "CondensationRewriter",
        }
    }

    /// `ProgrammaticMemoryClerks.modelSpec(role).modelId`.
    pub fn model_id(self) -> String {
        format!("{MODEL_PREFIX}{}", self.name())
    }
}

/// `MemoryConsolidationStage`.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Stage {
    Sectioning,
    Salience,
    Tags,
    Phrases,
    Summaries,
    Categories,
    Associations,
    Condensation,
    Complete,
}

impl Stage {
    /// The Kotlin enum constant name.
    pub fn name(self) -> &'static str {
        match self {
            Stage::Sectioning => "Sectioning",
            Stage::Salience => "Salience",
            Stage::Tags => "Tags",
            Stage::Phrases => "Phrases",
            Stage::Summaries => "Summaries",
            Stage::Categories => "Categories",
            Stage::Associations => "Associations",
            Stage::Condensation => "Condensation",
            Stage::Complete => "Complete",
        }
    }
}

/// `MemoryWorkItem`: what a packet shows a clerk of one section or node.
#[derive(Debug, Clone, PartialEq)]
pub struct WorkItem {
    pub id: String,
    pub kind: String,
    pub text: String,
    pub metadata: BTreeMap<String, String>,
}

impl WorkItem {
    pub fn new(id: &str, kind: &str, text: &str) -> Self {
        WorkItem {
            id: id.to_string(),
            kind: kind.to_string(),
            text: text.to_string(),
            metadata: BTreeMap::new(),
        }
    }

    fn list(&self, key: &str) -> Vec<String> {
        self.metadata
            .get(key)
            .map(String::as_str)
            .unwrap_or("")
            .split(',')
            .map(trim)
            .filter(|s| !s.is_empty())
            .collect()
    }

    /// `sourceEpisodeIds()`: the comma-separated `sourceEpisodeIds` metadata.
    pub fn source_episode_ids(&self) -> Vec<String> {
        self.list("sourceEpisodeIds")
    }

    /// `sourceSectionIds()`: the comma-separated `sourceSectionIds` metadata.
    pub fn source_section_ids(&self) -> Vec<String> {
        self.list("sourceSectionIds")
    }

    /// `salience()`: the `salience` metadata clamped to `0..=1`, else `0.5`.
    pub fn salience(&self) -> f32 {
        self.metadata
            .get("salience")
            .and_then(|v| kt_to_float_or_null(v))
            .map_or(0.5, |v| v.clamp(0.0, 1.0))
    }
}

/// `MemoryWorkPacket`.
#[derive(Debug, Clone, PartialEq)]
pub struct WorkPacket {
    pub queue_id: String,
    pub episode_id: String,
    pub stage: Stage,
    /// Stable within a specific bounded batch; prevents generated IDs colliding across packets.
    pub packet_key: String,
    pub items: Vec<WorkItem>,
    pub neighborhood: Vec<WorkItem>,
    pub instruction: String,
}

impl WorkPacket {
    /// `MemoryWorkPacket.namespace()` for a clerk of `role`.
    fn namespace(&self, role: Role) -> String {
        format!(
            "{}:{}:{}:{}:programmatic",
            self.queue_id,
            self.stage.name(),
            self.packet_key,
            role.name()
        )
    }
}

/// `MemorySection`: a clerk's piece of an episode's text (the sectioner writes these).
#[derive(Debug, Clone, PartialEq)]
pub struct Section {
    pub id: String,
    pub episode_id: String,
    pub source_chunk_ids: Vec<String>,
    pub ordinal: i32,
    pub text: String,
    pub metadata: BTreeMap<String, String>,
}

/// `MemoryMutationBatch`: add-only writes.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct MutationBatch {
    pub sections_to_add: Vec<Section>,
    pub nodes_to_add: Vec<Node>,
    pub edges_to_add: Vec<Edge>,
}

impl MutationBatch {
    /// `MemoryMutationBatch.size`.
    pub fn size(&self) -> usize {
        self.sections_to_add.len() + self.nodes_to_add.len() + self.edges_to_add.len()
    }
}

/// A node or edge a clerk built that Kotlin's `init` would have refused (`IllegalArgumentException`).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ClerkError(pub String);

impl std::fmt::Display for ClerkError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str(&self.0)
    }
}

impl std::error::Error for ClerkError {}

/// `String.toFloatOrNull` for decimal text: optional sign, digits with an optional fraction and exponent, an optional `f`/`F`/`d`/`D`
/// suffix, `Infinity`; surrounding control characters and spaces are ignored. Hexadecimal floats and `NaN` read as `None` here
/// (Kotlin reads them; a `NaN` salience then fails the node's own check).
pub fn kt_to_float_or_null(text: &str) -> Option<f32> {
    let t = text.trim_matches(|c: char| c <= ' ');
    let (sign, body) = match t.strip_prefix('-') {
        Some(rest) => (-1.0f32, rest),
        None => (1.0, t.strip_prefix('+').unwrap_or(t)),
    };
    if body == "Infinity" {
        return Some(sign * f32::INFINITY);
    }
    let digits = body
        .strip_suffix(['f', 'F', 'd', 'D'])
        .filter(|rest| !rest.is_empty())
        .unwrap_or(body);
    let bytes = digits.as_bytes();
    let mut i = 0;
    let int_start = i;
    while i < bytes.len() && bytes[i].is_ascii_digit() {
        i += 1;
    }
    let mut count = i - int_start;
    if i < bytes.len() && bytes[i] == b'.' {
        i += 1;
        let frac_start = i;
        while i < bytes.len() && bytes[i].is_ascii_digit() {
            i += 1;
        }
        count += i - frac_start;
    }
    if count == 0 {
        return None;
    }
    if i < bytes.len() && matches!(bytes[i], b'e' | b'E') {
        i += 1;
        if i < bytes.len() && matches!(bytes[i], b'+' | b'-') {
            i += 1;
        }
        let exp_start = i;
        while i < bytes.len() && bytes[i].is_ascii_digit() {
            i += 1;
        }
        if i == exp_start {
            return None;
        }
    }
    if i != bytes.len() {
        return None;
    }
    digits.parse::<f32>().ok().map(|v| sign * v)
}

#[allow(clippy::too_many_arguments)]
fn namespace_node(
    id: String,
    kind: NodeKind,
    text: String,
    episodes: Vec<String>,
    sections: Vec<String>,
    salience: f32,
    confidence: f32,
    now: i64,
    metadata: BTreeMap<String, String>,
) -> Result<Node, ClerkError> {
    if is_blank(&text) {
        return Err(ClerkError("Memory node text must not be blank".into()));
    }
    if !(0.0..=1.0).contains(&salience) {
        return Err(ClerkError("Memory node salience must be normalized".into()));
    }
    if !(0.0..=1.0).contains(&confidence) {
        return Err(ClerkError(
            "Memory node confidence must be normalized".into(),
        ));
    }
    let mut node = Node::new(&id, kind, &text, now);
    node.source_episode_ids = episodes;
    node.source_section_ids = sections;
    node.salience = salience;
    node.confidence = confidence;
    node.metadata = metadata;
    Ok(node)
}

fn edge(
    id: String,
    from: &str,
    to: &str,
    relation: Relation,
    weight: f32,
    now: i64,
    metadata: BTreeMap<String, String>,
) -> Result<Edge, ClerkError> {
    if from == to {
        return Err(ClerkError(
            "Memory edges must connect distinct nodes".into(),
        ));
    }
    if !(0.0..=1.0).contains(&weight) {
        return Err(ClerkError("Memory edge weight must be normalized".into()));
    }
    let mut e = Edge::new(&id, from, to, relation, weight, now);
    e.metadata = metadata;
    Ok(e)
}

/// `metadata(extra)`: the role and the semantic source, then `extra`.
fn metadata(role: Role, extra: &[(&str, String)]) -> BTreeMap<String, String> {
    let mut m = BTreeMap::new();
    m.insert("microAgentRole".to_string(), role.name().to_string());
    m.insert("semanticSource".to_string(), "programmatic".to_string());
    for (k, v) in extra {
        m.insert((*k).to_string(), v.clone());
    }
    m
}

/// Appends `more` to `into`, skipping what is already there (a `LinkedHashSet`).
fn extend_set(into: &mut Vec<String>, more: impl IntoIterator<Item = String>) {
    for m in more {
        if !into.contains(&m) {
            into.push(m);
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Summaries.
// ---------------------------------------------------------------------------------------------

/// The metadata key a phrase carries its source sentence in (`PHRASE_SENTENCE`).
pub const PHRASE_SENTENCE: &str = "sourceSentence";

/// `ProgrammaticSummarySynthesizer.process`: whole source sentences picked by SumBasic, trimmed by deletion only. Phrases without a
/// source sentence (from a model-backed tagger) are listed instead.
pub fn summarize_packet(packet: &WorkPacket, now: i64) -> Result<MutationBatch, ClerkError> {
    let role = Role::SummarySynthesizer;
    // `groupBy { minBy section id }`, in first-seen order.
    let mut groups: Vec<(String, Vec<&WorkItem>)> = Vec::new();
    for item in &packet.items {
        let key = item
            .source_section_ids()
            .into_iter()
            .reduce(|a, b| if kt::cmp_utf16(&b, &a).is_lt() { b } else { a })
            .unwrap_or_default();
        match groups.iter_mut().find(|(k, _)| *k == key) {
            Some((_, members)) => members.push(item),
            None => groups.push((key, vec![item])),
        }
    }
    let mut budget = MAX_MUTATIONS as i64;
    let namespace = packet.namespace(role);
    let mut nodes: Vec<Node> = Vec::new();
    let mut edges: Vec<Edge> = Vec::new();
    for (_, phrases) in groups {
        let mut seen: Vec<String> = Vec::new();
        let mut distinct: Vec<&WorkItem> = Vec::new();
        for p in phrases {
            let key = memory_semantic_key(&p.text);
            if !seen.contains(&key) {
                seen.push(key);
                distinct.push(p);
            }
        }
        let Some((text, used, method)) = extractive(&distinct).or_else(|| listed(&distinct)) else {
            continue;
        };
        if used.is_empty() || budget < 1 + used.len() as i64 {
            continue;
        }
        budget -= 1 + used.len() as i64;
        let index = nodes.len();
        let id = format!("{namespace}:node:{index}");
        let mut episodes = vec![packet.episode_id.clone()];
        let mut sections: Vec<String> = Vec::new();
        for u in &used {
            extend_set(&mut episodes, u.source_episode_ids());
            extend_set(&mut sections, u.source_section_ids());
        }
        let salience = used
            .iter()
            .map(|u| u.salience())
            .reduce(f32::max)
            .unwrap_or(0.5);
        nodes.push(namespace_node(
            id.clone(),
            NodeKind::Summary,
            text,
            episodes,
            sections,
            salience,
            0.7,
            now,
            metadata(role, &[("summaryMethod", method.to_string())]),
        )?);
        for (part, phrase) in used.iter().enumerate() {
            edges.push(edge(
                format!("{namespace}:edge:{index}:{part}"),
                &id,
                &phrase.id,
                Relation::Summarizes,
                1.0,
                now,
                metadata(role, &[]),
            )?);
        }
    }
    Ok(MutationBatch {
        sections_to_add: Vec::new(),
        nodes_to_add: nodes,
        edges_to_add: edges,
    })
}

/// Source sentences behind the phrases, chosen extractively; the phrases they cover are used.
fn extractive<'a>(phrases: &[&'a WorkItem]) -> Option<(String, Vec<&'a WorkItem>, &'static str)> {
    let by_sentence: Vec<(&String, &'a WorkItem)> = phrases
        .iter()
        .filter_map(|p| {
            p.metadata
                .get(PHRASE_SENTENCE)
                .filter(|s| !is_blank(s))
                .map(|s| (s, *p))
        })
        .collect();
    if by_sentence.is_empty() {
        return None;
    }
    let mut support: std::collections::HashMap<String, usize> = std::collections::HashMap::new();
    for (s, _) in &by_sentence {
        *support.entry((*s).clone()).or_insert(0) += 1;
    }
    let mut sentences: Vec<String> = Vec::new();
    for (s, _) in &by_sentence {
        if !sentences.contains(s) {
            sentences.push((*s).clone());
        }
    }
    let extract = summarize(&sentences, &support, SUMMARY_MAX_CHARS)?;
    let mut used: Vec<&'a WorkItem> = Vec::new();
    for (sentence, phrase) in &by_sentence {
        if extract.sentences.contains(*sentence) && !used.iter().any(|u| u.id == phrase.id) {
            used.push(*phrase);
        }
    }
    Some((extract.text, used, "extractive"))
}

/// The phrases of one section, listed: the fallback when no source sentence is known.
fn listed<'a>(phrases: &[&'a WorkItem]) -> Option<(String, Vec<&'a WorkItem>, &'static str)> {
    let mut text = String::new();
    let mut used: Vec<&'a WorkItem> = Vec::new();
    for phrase in phrases {
        let next = if text.is_empty() {
            trim(&phrase.text)
        } else {
            format!("{text}; {}", trim(&phrase.text))
        };
        if len16(&next) <= SUMMARY_MAX_CHARS || used.is_empty() {
            text = next;
            used.push(phrase);
        }
    }
    if used.is_empty() {
        return None;
    }
    Some((format!("{}.", uppercase_first(&text)), used, "phrases"))
}

/// `replaceFirstChar(Char::uppercaseChar)`: `Character.toUpperCase` on the first UTF-16 unit, which keeps a character whose
/// uppercase is more than one (`ß`).
fn uppercase_first(text: &str) -> String {
    let mut chars = text.chars();
    match chars.next() {
        Some(first) => {
            let mut up = first.to_uppercase();
            let mapped = match (up.next(), up.next()) {
                (Some(one), None) => one,
                _ => first,
            };
            format!("{mapped}{}", chars.as_str())
        }
        None => String::new(),
    }
}

// ---------------------------------------------------------------------------------------------
// Categories.
// ---------------------------------------------------------------------------------------------

/// A summary, the score of a category for it and the terms that earned it.
type Hit<'a> = (&'a WorkItem, f64, Vec<String>);

/// `ProgrammaticCategoryClassifier.process`: a fixed, inspectable taxonomy scored by a weighted lexicon; every label records the terms
/// that earned it.
pub fn classify_packet(
    packet: &WorkPacket,
    now: i64,
    word_net: Option<&dyn WordNetLexicon>,
) -> Result<MutationBatch, ClerkError> {
    let role = Role::CategoryClassifier;
    let lexicon = CategoryLexicon::new(word_net);
    let mut members: Vec<(&'static str, Vec<Hit<'_>>)> = Vec::new();
    for summary in &packet.items {
        for hit in lexicon.classify(&summary.text) {
            let entry = (summary, hit.score, hit.evidence);
            match members.iter_mut().find(|(c, _)| *c == hit.category) {
                Some((_, list)) => list.push(entry),
                None => members.push((hit.category, vec![entry])),
            }
        }
    }
    let order = category_order();
    members.sort_by_key(|(c, _)| order.iter().position(|o| o == c));
    let mut budget = MAX_MUTATIONS as i64;
    let namespace = packet.namespace(role);
    let mut nodes: Vec<Node> = Vec::new();
    let mut edges: Vec<Edge> = Vec::new();
    for (category, hits) in members {
        if budget < 1 + hits.len() as i64 {
            continue;
        }
        budget -= 1 + hits.len() as i64;
        let id = format!("{namespace}:node:{category}");
        let mut episodes = vec![packet.episode_id.clone()];
        let mut sections: Vec<String> = Vec::new();
        for (summary, _, _) in &hits {
            extend_set(&mut episodes, summary.source_episode_ids());
            extend_set(&mut sections, summary.source_section_ids());
        }
        let salience = hits
            .iter()
            .map(|(s, _, _)| s.salience())
            .reduce(f32::max)
            .unwrap_or(0.5);
        nodes.push(namespace_node(
            id.clone(),
            NodeKind::Category,
            category.to_string(),
            episodes,
            sections,
            salience,
            0.8,
            now,
            metadata(role, &[("taxonomy", "builtin".to_string())]),
        )?);
        for (part, (summary, score, evidence)) in hits.iter().enumerate() {
            let weight = (1.0f64).min(score / (CATEGORY_MIN_SCORE * 3.0)) as f32;
            edges.push(edge(
                format!("{namespace}:edge:{category}:{part}"),
                &id,
                &summary.id,
                Relation::Categorizes,
                weight,
                now,
                metadata(
                    role,
                    &[
                        ("score", super::rewrite::kt_double_to_string(*score)),
                        ("evidence", evidence.join(", ")),
                    ],
                ),
            )?);
        }
    }
    Ok(MutationBatch {
        sections_to_add: Vec::new(),
        nodes_to_add: nodes,
        edges_to_add: edges,
    })
}

// ---------------------------------------------------------------------------------------------
// Condensation.
// ---------------------------------------------------------------------------------------------

fn node_kind_named(name: &str) -> Option<NodeKind> {
    [
        NodeKind::Context,
        NodeKind::NounTag,
        NodeKind::VerbTag,
        NodeKind::Phrase,
        NodeKind::Summary,
        NodeKind::Category,
        NodeKind::Frame,
        NodeKind::Variant,
        NodeKind::Deliberation,
        NodeKind::Outline,
        NodeKind::PairSummary,
    ]
    .into_iter()
    .find(|k| k.name() == name)
}

/// `ProgrammaticCondensationRewriter.process`: the most representative member plus the sentences only other members contain, declined
/// when the members differ in values or contrast. `CondensedFrom` edges only: whether a source is covered is the engine's call.
pub fn condense_packet(
    packet: &WorkPacket,
    now: i64,
    lexicon: Option<&dyn super::contrast::ContrastLexicon>,
) -> Result<MutationBatch, ClerkError> {
    let role = Role::CondensationRewriter;
    let items = &packet.items;
    let texts: Vec<&str> = items.iter().map(|i| i.text.as_str()).collect();
    if items.len() < 2 || condensation_would_adjudicate(&texts, lexicon) {
        return Ok(MutationBatch::default());
    }
    let Some(kind) = node_kind_named(
        items[0]
            .kind
            .strip_prefix("node:")
            .unwrap_or(&items[0].kind),
    ) else {
        return Ok(MutationBatch::default());
    };
    let condensed = condense(
        &items
            .iter()
            .map(|i| CondenseItem {
                kind: &i.kind,
                text: &i.text,
            })
            .collect::<Vec<_>>(),
    );
    let namespace = packet.namespace(role);
    let id = format!("{namespace}:node:condensed");
    let mut episodes: Vec<String> = Vec::new();
    let mut sections: Vec<String> = Vec::new();
    for item in items {
        extend_set(&mut episodes, item.source_episode_ids());
        extend_set(&mut sections, item.source_section_ids());
    }
    let confidence = items
        .iter()
        .map(|i| {
            i.metadata
                .get("confidence")
                .and_then(|v| kt_to_float_or_null(v))
                .unwrap_or(1.0)
        })
        .reduce(f32::min)
        .unwrap_or(1.0);
    let salience = items
        .iter()
        .map(WorkItem::salience)
        .reduce(f32::max)
        .unwrap_or(0.5);
    let mut extra = vec![("representative", items[condensed.representative].id.clone())];
    if !condensed.appended_from.is_empty() {
        extra.push((
            "appendedFrom",
            condensed
                .appended_from
                .iter()
                .map(|&i| items[i].id.as_str())
                .collect::<Vec<_>>()
                .join(","),
        ));
    }
    let node = namespace_node(
        id.clone(),
        kind,
        condensed.text,
        episodes,
        sections,
        salience,
        confidence,
        now,
        metadata(role, &extra),
    )?;
    let mut edges = Vec::new();
    for (index, item) in items.iter().enumerate() {
        edges.push(edge(
            format!("{namespace}:edge:{index}:CondensedFrom"),
            &id,
            &item.id,
            Relation::CondensedFrom,
            1.0,
            now,
            metadata(role, &[]),
        )?);
    }
    Ok(MutationBatch {
        sections_to_add: Vec::new(),
        nodes_to_add: vec![node],
        edges_to_add: edges,
    })
}

/// `ProgrammaticAssociationLinker.TAG_KINDS`: the kinds a tag clerk writes, compared by sense, synonym or spelling.
const TAG_KINDS: [&str; 2] = ["node:NounTag", "node:VerbTag"];
const TAG_THRESHOLD: f32 = 0.75;
const TAG_LINKS: usize = 4;
const TEXT_THRESHOLD: f32 = 0.8;
const TEXT_LINKS: usize = 6;

/// `ProgrammaticAssociationLinker.process`: `SimilarTo` edges between members of one kind. Tags link by shared sense, synonym or spelling
/// (`MemorySimilarity.tags`); longer text by tf-idf and character trigrams (`MemorySimilarity.text`), with MinHash/LSH choosing the pairs
/// of a large neighbourhood. Each pair is written once, from the smaller id to the larger, up to the clerk's mutation budget.
pub fn link_packet(packet: &WorkPacket, now: i64) -> Result<MutationBatch, ClerkError> {
    let role = Role::AssociationLinker;
    let mut visible: Vec<&WorkItem> = Vec::new();
    for item in packet.items.iter().chain(&packet.neighborhood) {
        if !visible.iter().any(|v| v.id == item.id) {
            visible.push(item);
        }
    }
    if visible.len() < 2 {
        return Ok(MutationBatch::default());
    }
    let idf = salience::idf(&visible.iter().map(|v| v.text.clone()).collect::<Vec<_>>());
    let is_tag = |item: &WorkItem| TAG_KINDS.contains(&item.kind.as_str());
    let text_items: Vec<(String, String)> = visible
        .iter()
        .filter(|v| !is_tag(v))
        .map(|v| (v.id.clone(), v.text.clone()))
        .collect();
    let text_candidates =
        (text_items.len() > minhash::ALL_PAIRS_UP_TO).then(|| minhash::candidates(&text_items));
    let mut emitted: HashSet<(String, String)> = HashSet::new();
    let mut edges: Vec<Edge> = Vec::new();
    for source in &packet.items {
        let tag = is_tag(source);
        let (threshold, limit) = if tag {
            (TAG_THRESHOLD, TAG_LINKS)
        } else {
            (TEXT_THRESHOLD, TEXT_LINKS)
        };
        let mut scored: Vec<(&WorkItem, f32)> = visible
            .iter()
            .filter(|t| t.id != source.id && t.kind == source.kind)
            .filter(|t| {
                tag || text_candidates
                    .as_ref()
                    .is_none_or(|c| c.get(&source.id).is_some_and(|s| s.contains(&t.id)))
            })
            .map(|t| {
                let similarity = if tag {
                    similarity::tags(source, t)
                } else {
                    text_similarity(&source.text, &t.text, &idf)
                };
                (*t, similarity)
            })
            .filter(|(_, similarity)| *similarity >= threshold)
            .collect();
        scored.sort_by(|a, b| kt::cmp_f32(b.1, a.1));
        for (target, similarity) in scored.into_iter().take(limit) {
            let (from, to) = if kt::cmp_utf16(&source.id, &target.id).is_le() {
                (source.id.as_str(), target.id.as_str())
            } else {
                (target.id.as_str(), source.id.as_str())
            };
            if !emitted.insert((from.to_string(), to.to_string())) || edges.len() >= MAX_MUTATIONS {
                continue;
            }
            edges.push(edge(
                format!(
                    "{}:{}:association:programmatic:{from}|{to}",
                    packet.queue_id, packet.packet_key
                ),
                from,
                to,
                Relation::SimilarTo,
                similarity,
                now,
                metadata(
                    role,
                    &[(
                        "similarity",
                        if tag {
                            "tag-sense-synonym-spelling"
                        } else {
                            "tfidf-trigram"
                        }
                        .to_string(),
                    )],
                ),
            )?);
        }
    }
    Ok(MutationBatch {
        sections_to_add: Vec::new(),
        nodes_to_add: Vec::new(),
        edges_to_add: edges,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn floats_read_as_kotlin_reads_them() {
        assert_eq!(kt_to_float_or_null("0.5"), Some(0.5));
        assert_eq!(kt_to_float_or_null(" 0.75 "), Some(0.75));
        assert_eq!(kt_to_float_or_null("1."), Some(1.0));
        assert_eq!(kt_to_float_or_null(".5"), Some(0.5));
        assert_eq!(kt_to_float_or_null("0.5f"), Some(0.5));
        assert_eq!(kt_to_float_or_null("1e-1"), Some(0.1));
        assert_eq!(kt_to_float_or_null("-1"), Some(-1.0));
        assert_eq!(kt_to_float_or_null("Infinity"), Some(f32::INFINITY));
        assert_eq!(kt_to_float_or_null("abc"), None);
        assert_eq!(kt_to_float_or_null(""), None);
        assert_eq!(kt_to_float_or_null("."), None);
        assert_eq!(kt_to_float_or_null("1e"), None);
    }

    #[test]
    fn a_lone_member_is_not_condensed() {
        let packet = WorkPacket {
            queue_id: "q".into(),
            episode_id: "e".into(),
            stage: Stage::Condensation,
            packet_key: "k".into(),
            items: vec![WorkItem::new("a", "node:Context", "The build failed.")],
            neighborhood: Vec::new(),
            instruction: String::new(),
        };
        assert_eq!(condense_packet(&packet, 1, None).unwrap().size(), 0);
    }
}
