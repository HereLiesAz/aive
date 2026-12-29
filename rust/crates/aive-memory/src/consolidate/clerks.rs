//! The work packet the clerks read, the batch they write, and the clerks that read memories rather than text: summaries, categories and
//! links. Each only adds. A summary is made of the text it summarizes, a category is a word the summaries share, and a link says how alike
//! two memories are; nothing is ranked out, replaced or judged.
//!
//! The clerk clock is a parameter. A node or edge that breaks the bank's own checks is a [`ClerkError`].

use std::collections::{BTreeMap, HashMap, HashSet};

use super::analyzer::{Analyzer, ConceptKind};
use super::blend::MIN_SHARE;
use super::kt::{self, is_blank, len16, trim};
use super::model::{Edge, Node, NodeKind, Relation};
use super::sentences::memory_sentences;
use super::synthesis::{content_words, summarize, text_similarity, SUMMARY_MAX_CHARS};
use super::{minhash, salience, similarity};

/// `ProgrammaticMemoryClerks.MODEL_PREFIX`.
pub const MODEL_PREFIX: &str = "programmatic/";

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
    Consolidation,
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
            Stage::Consolidation => "Consolidation",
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

/// How much text one summary stands for: about four times what it may hold.
const SUMMARY_SPAN: usize = SUMMARY_MAX_CHARS * 4;

/// Summaries of the episode's memories, each made of the text it summarizes ([`super::blend`]: something of every sentence). Neighbouring
/// memories are summarized together until there is enough text for a summary to be worth its room, and a summary is never more than half as
/// long as what it stands for.
pub fn summarize_packet(packet: &WorkPacket, now: i64) -> Result<MutationBatch, ClerkError> {
    let role = Role::SummarySynthesizer;
    let mut groups: Vec<(usize, Vec<&WorkItem>)> = Vec::new();
    for item in packet.items.iter().filter(|i| !is_blank(&i.text)) {
        let length = len16(&item.text);
        match groups.last_mut() {
            Some((held, members)) if *held + length <= SUMMARY_SPAN => {
                *held += length;
                members.push(item);
            }
            _ => groups.push((length, vec![item])),
        }
    }
    let namespace = packet.namespace(role);
    let mut nodes: Vec<Node> = Vec::new();
    let mut edges: Vec<Edge> = Vec::new();
    for (length, members) in groups {
        let sentences: Vec<String> = members
            .iter()
            .flat_map(|m| memory_sentences(&m.text))
            .collect();
        let room = SUMMARY_MAX_CHARS
            .max(sentences.len() * (MIN_SHARE + 1))
            .min((length / 2).max(MIN_SHARE));
        let Some(text) = summarize(&sentences, room) else {
            continue;
        };
        let index = nodes.len();
        let id = format!("{namespace}:node:{index}");
        let mut episodes = vec![packet.episode_id.clone()];
        let mut sections: Vec<String> = Vec::new();
        for m in &members {
            extend_set(&mut episodes, m.source_episode_ids());
            extend_set(&mut sections, m.source_section_ids());
        }
        let salience = members.iter().map(|m| m.salience()).fold(0.0, f32::max);
        nodes.push(namespace_node(
            id.clone(),
            NodeKind::Summary,
            text,
            episodes,
            sections,
            salience,
            1.0,
            now,
            metadata(role, &[]),
        )?);
        for (part, member) in members.iter().enumerate() {
            edges.push(edge(
                format!("{namespace}:edge:{index}:{part}"),
                &id,
                &member.id,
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

// ---------------------------------------------------------------------------------------------
// Categories.
// ---------------------------------------------------------------------------------------------

/// Groups the summaries by the words they share: each belongs to the category of the name it has in common with the most others (its
/// own most repeated one when it shares none), and the category is called by that name as the chat writes it. There is no list of
/// categories to fit into.
pub fn classify_packet(
    packet: &WorkPacket,
    now: i64,
    analyzer: &Analyzer<'_>,
) -> Result<MutationBatch, ClerkError> {
    let role = Role::CategoryClassifier;
    // Each summary's names in the order it says them: a key, the word as written, how often it is said.
    let names: Vec<Vec<(String, String, usize)>> = packet
        .items
        .iter()
        .map(|item| {
            let lower = item.text.to_lowercase();
            let entities = analyzer.analyze(&item.text).concepts;
            let mut found: Vec<(String, String)> = entities
                .into_iter()
                .filter(|c| c.kind == ConceptKind::Entity)
                .map(|c| (c.text.to_lowercase(), c.text))
                .collect();
            if found.is_empty() {
                found = content_words(&item.text)
                    .into_iter()
                    .map(|w| (w.clone(), w))
                    .collect();
            }
            found
                .into_iter()
                .map(|(key, text)| {
                    let said = lower.matches(key.as_str()).count();
                    (key, text, said)
                })
                .collect()
        })
        .collect();
    let mut shared: HashMap<&str, usize> = HashMap::new();
    for (key, _, _) in names.iter().flatten() {
        *shared.entry(key).or_insert(0) += 1;
    }
    let mut categories: Vec<(&str, &str, Vec<&WorkItem>)> = Vec::new();
    for (item, own) in packet.items.iter().zip(&names) {
        // The first of equals: `max_by_key` over the reversed list.
        let Some((key, text, _)) = own
            .iter()
            .rev()
            .max_by_key(|(key, _, said)| (shared[key.as_str()], *said))
        else {
            continue;
        };
        match categories.iter_mut().find(|(k, _, _)| k == key) {
            Some((_, _, members)) => members.push(item),
            None => categories.push((key, text, vec![item])),
        }
    }
    let namespace = packet.namespace(role);
    let mut nodes: Vec<Node> = Vec::new();
    let mut edges: Vec<Edge> = Vec::new();
    for (index, (_, text, members)) in categories.into_iter().enumerate() {
        let id = format!("{namespace}:node:{index}");
        let mut episodes = vec![packet.episode_id.clone()];
        let mut sections: Vec<String> = Vec::new();
        for summary in &members {
            extend_set(&mut episodes, summary.source_episode_ids());
            extend_set(&mut sections, summary.source_section_ids());
        }
        let salience = members.iter().map(|s| s.salience()).fold(0.0, f32::max);
        nodes.push(namespace_node(
            id.clone(),
            NodeKind::Category,
            text.to_string(),
            episodes,
            sections,
            salience,
            1.0,
            now,
            metadata(role, &[]),
        )?);
        for (part, summary) in members.iter().enumerate() {
            edges.push(edge(
                format!("{namespace}:edge:{index}:{part}"),
                &id,
                &summary.id,
                Relation::Categorizes,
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

// ---------------------------------------------------------------------------------------------
// Links.
// ---------------------------------------------------------------------------------------------

/// The kinds a tag clerk writes, compared by their words or spelling.
const TAG_KINDS: [&str; 2] = ["node:NounTag", "node:VerbTag"];
const TAG_THRESHOLD: f32 = 0.75;
const TAG_LINKS: usize = 4;
const TEXT_THRESHOLD: f32 = 0.8;
const TEXT_LINKS: usize = 6;

/// `SimilarTo` links between members of one kind, each memory to the ones most like it. Tags link when their words are the same or differ
/// only in spelling ([`similarity::tags`]); longer text by tf-idf and character trigrams ([`text_similarity`]), with MinHash choosing the pairs of
/// a large neighbourhood. Each pair is written once, from the smaller id to the larger.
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
            if !emitted.insert((from.to_string(), to.to_string())) {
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
                        if tag { "tag-spelling" } else { "tfidf-trigram" }.to_string(),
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
    use super::super::analyzer::tests::analyzer;
    use super::*;

    fn packet(stage: Stage, kind: &str, texts: &[&str]) -> WorkPacket {
        WorkPacket {
            queue_id: "q".into(),
            episode_id: "e".into(),
            stage,
            packet_key: "p".into(),
            items: texts
                .iter()
                .enumerate()
                .map(|(i, t)| WorkItem::new(&format!("m{i}"), kind, t))
                .collect(),
            neighborhood: Vec::new(),
            instruction: String::new(),
        }
    }

    #[test]
    fn a_summary_is_made_of_all_the_text_it_summarizes_and_is_shorter() {
        let texts = [
            "The nightly build failed because the runner ran out of disk space while it packed the installers.",
            "The deploy was then moved to the staging server by hand until the disk could be replaced.",
        ];
        let batch = summarize_packet(&packet(Stage::Summaries, "node:Context", &texts), 1).unwrap();
        assert_eq!(batch.nodes_to_add.len(), 1);
        assert_eq!(batch.edges_to_add.len(), 2);
        let said = &batch.nodes_to_add[0].text;
        assert!(len16(said) <= texts.iter().map(|t| len16(t)).sum::<usize>() / 2);
        assert!(said.contains("build") && said.contains("deploy"), "{said}");
        let words: HashSet<&str> = texts.iter().flat_map(|t| t.split(' ')).collect();
        assert!(said.split(' ').all(|w| words.contains(w)), "{said}");
    }

    #[test]
    fn a_long_session_is_summarized_to_its_end() {
        let texts: Vec<String> = (0..400)
            .map(|i| format!("Step{i} moved the report of the day to the archive folder on the shared drive."))
            .collect();
        let texts: Vec<&str> = texts.iter().map(String::as_str).collect();
        let batch = summarize_packet(&packet(Stage::Summaries, "node:Context", &texts), 1).unwrap();
        assert_eq!(batch.edges_to_add.len(), 400);
        let all: String = batch
            .nodes_to_add
            .iter()
            .map(|n| format!("{} ", n.text))
            .collect();
        assert!((0..400).all(|i| all.contains(&format!("Step{i} "))));
    }

    #[test]
    fn a_category_is_a_word_the_summaries_share() {
        let texts = [
            "The mural needs blue paint.",
            "Paint the mural on Friday.",
            "The mural is finished.",
        ];
        let batch = classify_packet(
            &packet(Stage::Categories, "node:Summary", &texts),
            1,
            &analyzer(),
        )
        .unwrap();
        assert_eq!(batch.nodes_to_add.len(), 1, "{:?}", batch.nodes_to_add);
        assert_eq!(batch.nodes_to_add[0].text, "mural");
        assert_eq!(batch.edges_to_add.len(), 3);
    }

    #[test]
    fn names_that_differ_in_a_number_are_not_one_name() {
        let texts = ["release-v1", "release-v2", "Release-v1"];
        let batch = link_packet(&packet(Stage::Associations, "node:NounTag", &texts), 1).unwrap();
        assert_eq!(batch.edges_to_add.len(), 1);
        assert_eq!(
            (
                batch.edges_to_add[0].from.as_str(),
                batch.edges_to_add[0].to.as_str()
            ),
            ("m0", "m2")
        );
    }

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
}
