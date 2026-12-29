//! The clerks that read text: the Sectioner, the Salience clerk, the noun and verb taggers and the Phrase clerk. Each only adds, and
//! everything it adds is the chat's own words: every section becomes a memory, every name and verb a tag, every pair a phrase. None of them
//! leaves anything out, ranks one thing over another or adds a word of its own.

use std::collections::{BTreeMap, HashMap};

use indexmap::IndexMap;
use unicode_general_category::{get_general_category, GeneralCategory};

use super::analyzer::{Analyzer, ConceptKind, VerbObject};
use super::clerks::{ClerkError, MutationBatch, Role, Section, WorkItem, WorkPacket};
use super::kt::{is_blank, is_not_blank, trim, units};
use super::model::{Edge, Node, NodeKind, Relation};
use super::salience::{idf, score, terms, Score};
use super::section::sections;
use super::synthesis::memory_semantic_key;
use crate::bank::tags::tag_id;

const MAX_SECTION_CHARS: usize = 1_200;
const SECTION_ORDINAL_STRIDE: i32 = 1_000;

fn metadata(role: &str, extra: &[(&str, String)]) -> BTreeMap<String, String> {
    let mut m = BTreeMap::new();
    m.insert("microAgentRole".to_string(), role.to_string());
    m.insert("semanticSource".to_string(), "programmatic".to_string());
    for (k, v) in extra {
        m.insert((*k).to_string(), v.clone());
    }
    m
}

fn namespace(packet: &WorkPacket, role: Role) -> String {
    format!(
        "{}:{}:{}:{}:programmatic",
        packet.queue_id,
        packet.stage.name(),
        packet.packet_key,
        role.name()
    )
}

/// Cuts each chunk into sections ([`sections`]): typed blocks whole, prose at topics and sentences, neighbours packed.
pub fn sectioner(packet: &WorkPacket) -> MutationBatch {
    let ns = namespace(packet, Role::Sectioner);
    let pieces = packet.items.iter().flat_map(|item| {
        sections(&item.text, MAX_SECTION_CHARS)
            .into_iter()
            .map(move |text| (item, text))
    });
    let sections = pieces
        .enumerate()
        .map(|(index, (item, text))| {
            let chunk_ordinal = item
                .metadata
                .get("ordinal")
                .and_then(|o| o.parse::<i32>().ok())
                .unwrap_or(0);
            let mut extra: Vec<(&str, String)> = Vec::new();
            if let Some(label) = item.metadata.get("label") {
                extra.push(("label", label.clone()));
            }
            let kind = item.kind.strip_prefix("source:").unwrap_or(&item.kind);
            extra.push(("sourceKind", kind.to_string()));
            Section {
                id: format!("{ns}:section:{index}"),
                episode_id: packet.episode_id.clone(),
                source_chunk_ids: vec![item.id.clone()],
                ordinal: chunk_ordinal
                    .wrapping_mul(SECTION_ORDINAL_STRIDE)
                    .wrapping_add(index as i32),
                text: text.to_string(),
                metadata: metadata("Sectioner", &extra),
            }
        })
        .collect();
    MutationBatch {
        sections_to_add: sections,
        ..MutationBatch::default()
    }
}

pub fn is_letter_or_digit(unit: u16) -> bool {
    char::from_u32(unit as u32).is_some_and(|c| {
        matches!(
            get_general_category(c),
            GeneralCategory::UppercaseLetter
                | GeneralCategory::LowercaseLetter
                | GeneralCategory::TitlecaseLetter
                | GeneralCategory::ModifierLetter
                | GeneralCategory::OtherLetter
                | GeneralCategory::DecimalNumber
        )
    })
}

/// Kotlin `Float.toString` for the short values a salience part takes.
fn kt_float(value: f32) -> String {
    let s = format!("{value}");
    if s.contains('.') || s.contains('e') {
        s
    } else {
        format!("{s}.0")
    }
}

/// `Score.explain`: every part of the score, term by term.
pub fn explain(score: &Score) -> String {
    score
        .parts
        .iter()
        .map(|(name, value)| {
            let rounded = ((value * 100.0 + 0.5).floor() as i32) as f32 / 100.0;
            format!("{name}={}", kt_float(rounded))
        })
        .collect::<Vec<_>>()
        .join(" ")
}

fn is_prompt(kind: Option<&String>) -> bool {
    matches!(kind.map(String::as_str), Some("UserPrompt" | "Objective"))
}

/// Every section becomes a memory of its own words. The score says how it stands out; it leaves nothing out.
pub fn salience_filter(packet: &WorkPacket, created_at: i64) -> MutationBatch {
    let ns = namespace(packet, Role::SalienceFilter);
    let texts: Vec<String> = packet.items.iter().map(|i| i.text.clone()).collect();
    let idf = idf(&texts);
    let mut prompt_terms: Vec<String> = Vec::new();
    for item in packet
        .items
        .iter()
        .filter(|i| is_prompt(i.metadata.get("sourceKind")))
    {
        for t in terms(&item.text) {
            if !prompt_terms.contains(&t) {
                prompt_terms.push(t);
            }
        }
    }
    let mut said: HashMap<String, usize> = HashMap::new();
    for text in &texts {
        *said.entry(memory_semantic_key(text)).or_insert(0) += 1;
    }
    let last = packet.items.len().saturating_sub(1).max(1) as f32;
    let nodes = packet
        .items
        .iter()
        .enumerate()
        .filter(|(_, section)| is_not_blank(&section.text))
        .map(|(index, section)| {
            let kind = section.metadata.get("sourceKind");
            let relevant: &[String] = if is_prompt(kind) { &[] } else { &prompt_terms };
            let features = score(
                &section.text,
                kind.map(String::as_str),
                relevant,
                &idf,
                said[&memory_semantic_key(&section.text)] - 1,
                index as f32 / last,
            );
            let mut node = Node::new(
                &format!("{ns}:node:{index}"),
                NodeKind::Context,
                &section.text,
                created_at,
            );
            node.source_episode_ids = vec![packet.episode_id.clone()];
            node.source_section_ids = vec![section.id.clone()];
            node.salience = features.score;
            node.confidence = 1.0;
            node.metadata = metadata(
                "SalienceFilter",
                &[("salienceFeatures", explain(&features))],
            );
            node
        })
        .collect();
    MutationBatch {
        nodes_to_add: nodes,
        ..MutationBatch::default()
    }
}

// ---------------------------------------------------------------------------------------------
// Tags: the names and noun phrases, and the verbs, of the chat.
// ---------------------------------------------------------------------------------------------

/// `String.idPart`: letters and digits lowercased, `-` and `_` kept, anything else a `-`; trimmed of `-`, at most 48 units, `tag` if empty.
fn id_part(text: &str) -> String {
    let mapped: Vec<u16> = units(text)
        .into_iter()
        .map(|u| match char::from_u32(u as u32) {
            Some(c) if is_letter_or_digit(u) => {
                c.to_lowercase().next().map_or(u, |l| l as u32 as u16)
            }
            _ if u == b'-' as u16 || u == b'_' as u16 => u,
            _ => b'-' as u16,
        })
        .collect();
    let start = mapped
        .iter()
        .position(|&u| u != b'-' as u16)
        .unwrap_or(mapped.len());
    let end = mapped
        .iter()
        .rposition(|&u| u != b'-' as u16)
        .map_or(start, |e| e + 1);
    let trimmed = &mapped[start..end.max(start)];
    let taken = String::from_utf16_lossy(&trimmed[..trimmed.len().min(48)]);
    if is_blank(&taken) {
        "tag".to_string()
    } else {
        taken
    }
}

fn checked_node(
    id: String,
    kind: NodeKind,
    text: String,
    salience: f32,
    confidence: f32,
    now: i64,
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
    node.salience = salience;
    node.confidence = confidence;
    Ok(node)
}

fn checked_edge(
    id: String,
    from: &str,
    to: &str,
    relation: Relation,
    weight: f32,
    now: i64,
) -> Result<Edge, ClerkError> {
    if from == to {
        return Err(ClerkError(
            "Memory edges must connect distinct nodes".into(),
        ));
    }
    if !(0.0..=1.0).contains(&weight) {
        return Err(ClerkError("Memory edge weight must be normalized".into()));
    }
    Ok(Edge::new(&id, from, to, relation, weight, now))
}

fn extend_set(into: &mut Vec<String>, more: impl IntoIterator<Item = String>) {
    for m in more {
        if !into.contains(&m) {
            into.push(m);
        }
    }
}

/// The record of the tag `text` names, said by `items`, and the links that say each of `memories` holds it. The bank keeps one record for a tag
/// however many clerks propose it, and the links as places in the memories' lists ([`crate::bank::tags`]).
#[allow(clippy::too_many_arguments)]
fn tag_of_items(
    packet: &WorkPacket,
    role: Role,
    kind: NodeKind,
    text: &str,
    items: &[&WorkItem],
    memories: &[&str],
    link: &str,
    now: i64,
) -> Result<(Node, Vec<Edge>), ClerkError> {
    let id = tag_id(text);
    let salience = items.iter().map(|i| i.salience()).fold(0.0, f32::max);
    let mut node = checked_node(id.clone(), kind, trim(text), salience, 1.0, now)?;
    node.source_episode_ids = vec![packet.episode_id.clone()];
    for item in items {
        extend_set(&mut node.source_episode_ids, item.source_episode_ids());
        extend_set(&mut node.source_section_ids, item.source_section_ids());
    }
    node.metadata = metadata(role.name(), &[]);
    let links = memories
        .iter()
        .enumerate()
        .map(|(part, memory)| {
            let id_of_link = format!("{}:edge:{link}:{part}", namespace(packet, role));
            checked_edge(id_of_link, &id, memory, Relation::Indexes, 1.0, now)
        })
        .collect::<Result<_, _>>()?;
    Ok((node, links))
}

/// The noun clerk (`role` is `NounTagger`) or the verb clerk (`VerbTagger`): one tag for each entity or action the packet's texts name, in
/// their words, and that every text that names it holds it.
pub fn tag_packet(
    packet: &WorkPacket,
    role: Role,
    now: i64,
    analyzer: &Analyzer<'_>,
) -> Result<MutationBatch, ClerkError> {
    let (node_kind, concept_kind) = if role == Role::NounTagger {
        (NodeKind::NounTag, ConceptKind::Entity)
    } else {
        (NodeKind::VerbTag, ConceptKind::Action)
    };
    let mut tags: IndexMap<String, (String, Vec<&WorkItem>)> = IndexMap::new();
    for item in &packet.items {
        for concept in analyzer.analyze(&item.text).concepts {
            if concept.kind != concept_kind {
                continue;
            }
            let (_, items) = tags
                .entry(tag_id(&concept.text))
                .or_insert_with(|| (concept.text, Vec::new()));
            if items.last().is_none_or(|last| last.id != item.id) {
                items.push(item);
            }
        }
    }
    let mut batch = MutationBatch::default();
    for (index, (text, items)) in tags.into_values().enumerate() {
        let memories: Vec<&str> = items.iter().map(|i| i.id.as_str()).collect();
        let link = index.to_string();
        let (node, links) = tag_of_items(
            packet, role, node_kind, &text, &items, &memories, &link, now,
        )?;
        batch.nodes_to_add.push(node);
        batch.edges_to_add.extend(links);
    }
    Ok(batch)
}

// ---------------------------------------------------------------------------------------------
// Phrases: a verb and what the chat says it of.
// ---------------------------------------------------------------------------------------------

/// One phrase for each thing the packet's memories say a verb of, in their words, which holds the tags of the two. A pair said in several
/// memories is one phrase of them all.
pub fn synthesize_phrases(
    packet: &WorkPacket,
    now: i64,
    analyzer: &Analyzer<'_>,
) -> Result<MutationBatch, ClerkError> {
    struct Said<'a> {
        text: String,
        verb: String,
        object: String,
        items: Vec<&'a WorkItem>,
    }
    let role = Role::PhraseSynthesizer;
    let mut phrases: IndexMap<(String, String, String), Said<'_>> = IndexMap::new();
    for item in &packet.items {
        let analysis = analyzer.analyze(&item.text);
        // The words of a tag, as the text writes them.
        let words = |key: &str| {
            let named = analysis.concepts.iter().find(|c| c.key == key);
            named.map(|c| c.text.clone())
        };
        for VerbObject {
            action_key,
            entity_key,
            text,
        } in &analysis.verb_objects
        {
            let (Some(verb), Some(object)) = (words(action_key), words(entity_key)) else {
                continue;
            };
            if is_blank(text) {
                continue;
            }
            let key = (tag_id(&verb), tag_id(&object), memory_semantic_key(text));
            let said = phrases.entry(key).or_insert_with(|| Said {
                text: trim(text),
                verb,
                object,
                items: Vec::new(),
            });
            if said.items.last().is_none_or(|last| last.id != item.id) {
                said.items.push(item);
            }
        }
    }
    let ns = namespace(packet, role);
    let mut batch = MutationBatch::default();
    let mut tags: IndexMap<String, Node> = IndexMap::new();
    for (index, said) in phrases.into_values().enumerate() {
        let id = format!("{ns}:node:{index}:{}", id_part(&said.text));
        let of = [
            (NodeKind::VerbTag, &said.verb),
            (NodeKind::NounTag, &said.object),
        ];
        for (part, (kind, text)) in of.into_iter().enumerate() {
            let link = format!("{index}:{part}");
            let (node, links) =
                tag_of_items(packet, role, kind, text, &said.items, &[&id], &link, now)?;
            batch.edges_to_add.extend(links);
            let known = tags.entry(node.id.clone()).or_insert_with(|| node.clone());
            extend_set(&mut known.source_episode_ids, node.source_episode_ids);
            extend_set(&mut known.source_section_ids, node.source_section_ids);
        }
        let salience = said.items.iter().map(|i| i.salience()).fold(0.0, f32::max);
        let mut node = checked_node(id, NodeKind::Phrase, said.text, salience, 1.0, now)?;
        node.source_episode_ids = vec![packet.episode_id.clone()];
        for item in &said.items {
            extend_set(&mut node.source_episode_ids, item.source_episode_ids());
            extend_set(&mut node.source_section_ids, item.source_section_ids());
        }
        node.metadata = metadata(role.name(), &[]);
        batch.nodes_to_add.push(node);
    }
    batch.nodes_to_add.extend(tags.into_values());
    Ok(batch)
}

#[cfg(test)]
mod tests {
    use super::super::analyzer::tests::analyzer;
    use super::super::clerks::Stage;
    use super::*;

    fn packet(stage: Stage, items: Vec<WorkItem>) -> WorkPacket {
        WorkPacket {
            queue_id: "q".into(),
            episode_id: "e".into(),
            stage,
            packet_key: "p".into(),
            items,
            neighborhood: Vec::new(),
            instruction: String::new(),
        }
    }

    fn section(id: &str, text: &str) -> WorkItem {
        let mut item = WorkItem::new(id, "section", text);
        item.metadata.insert("sourceSectionIds".into(), id.into());
        item
    }

    #[test]
    fn every_section_becomes_a_memory_of_its_own_words() {
        let said = [
            "ok",
            "> Task :app:compileKotlin UP-TO-DATE",
            "ok",
            "zxcv qwer asdf uiop hjkl vbnm tyui",
            "Keep the cache.",
        ];
        let items: Vec<WorkItem> = said
            .iter()
            .enumerate()
            .map(|(i, t)| section(&format!("s{i}"), t))
            .collect();
        let batch = salience_filter(&packet(Stage::Salience, items), 1);
        assert_eq!(
            batch
                .nodes_to_add
                .iter()
                .map(|n| n.text.as_str())
                .collect::<Vec<_>>(),
            said
        );
    }

    #[test]
    fn a_long_session_loses_no_tag_and_every_phrase_is_its_own_words() {
        let texts: Vec<String> = (0..300)
            .map(|i| format!("The team deleted the cache{i} folder. We didn't move the backup."))
            .collect();
        let items: Vec<WorkItem> = texts
            .iter()
            .enumerate()
            .map(|(i, t)| section(&format!("s{i}"), t))
            .collect();
        let packet = packet(Stage::Tags, items);
        let nouns = tag_packet(&packet, Role::NounTagger, 1, &analyzer()).unwrap();
        let verbs = tag_packet(&packet, Role::VerbTagger, 1, &analyzer()).unwrap();
        for i in 0..300 {
            let name = format!("cache{i}");
            assert!(
                nouns.nodes_to_add.iter().any(|n| n.text.contains(&name)),
                "{name}"
            );
        }
        let mut phrases = synthesize_phrases(&packet, 1, &analyzer()).unwrap();
        phrases.nodes_to_add.retain(|n| n.kind == NodeKind::Phrase);
        assert!(!verbs.nodes_to_add.is_empty());
        for phrase in &phrases.nodes_to_add {
            let tags = phrases.edges_to_add.iter().filter(|e| e.to == phrase.id);
            assert_eq!(tags.count(), 2, "{}", phrase.text);
        }
        assert!(phrases.nodes_to_add.len() >= 301);
        for phrase in &phrases.nodes_to_add {
            assert!(
                texts.iter().any(|t| t.contains(&phrase.text)),
                "{}",
                phrase.text
            );
        }
        let backup: Vec<&Node> = phrases
            .nodes_to_add
            .iter()
            .filter(|n| n.text.contains("backup"))
            .collect();
        assert_eq!(backup.len(), 1);
        assert!(backup[0].text.starts_with("didn't"));
        assert_eq!(backup[0].source_section_ids.len(), 300);
    }
}
