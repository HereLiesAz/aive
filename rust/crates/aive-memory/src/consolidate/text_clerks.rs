//! The clerks that read text: the Sectioner, the Salience clerk, the noun and verb taggers and the Phrase clerk. Each only adds, and
//! everything it adds is the chat's own words: every section becomes a memory, every name and verb a tag, every pair a phrase. None of them
//! leaves anything out, ranks one thing over another or adds a word of its own.

use std::collections::{BTreeMap, HashMap};

use indexmap::IndexMap;
use unicode_general_category::{get_general_category, GeneralCategory};

use super::analyzer::{Analyzer, Concept, ConceptKind, VerbObject};
use super::clerks::{ClerkError, MutationBatch, Role, Section, WorkItem, WorkPacket};
use super::kt::{is_blank, is_not_blank, trim, units};
use super::model::{Edge, Node, NodeKind, Relation};
use super::salience::{idf, score, terms, Score};
use super::section::sections;
use super::similarity::{TAG_KEY, TAG_LIST_SEPARATOR};
use super::synthesis::memory_semantic_key;

const MAX_SECTION_CHARS: usize = 1_200;
const SECTION_ORDINAL_STRIDE: i32 = 1_000;
/// On a verb's tag: the keys of the entities it is said of, one per pair.
pub const TAG_OBJECTS: &str = "objectKeys";
/// On a verb's tag: the words of each pair, in the order of [`TAG_OBJECTS`].
pub const TAG_PHRASES: &str = "objectPhrases";
/// On a verb's tag: which of its source sections each pair is from, in the order of [`TAG_OBJECTS`].
pub const TAG_PLACES: &str = "objectSections";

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

/// A tag being gathered: the concept, the items it occurs in, and for a verb each thing it is said of with the item that says so.
struct Gathered<'a> {
    concept: Concept,
    items: Vec<&'a WorkItem>,
    pairs: Vec<(VerbObject, usize)>,
}

/// The noun clerk (`role` is `NounTagger`) or the verb clerk (`VerbTagger`): one tag for each entity or action the packet's texts name, in
/// their words, indexing every text that names it.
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
    let mut tags: IndexMap<String, Gathered<'_>> = IndexMap::new();
    for item in &packet.items {
        let analysis = analyzer.analyze(&item.text);
        for concept in analysis.concepts {
            if concept.kind != concept_kind {
                continue;
            }
            tags.entry(concept.key.clone())
                .or_insert_with(|| Gathered {
                    concept,
                    items: Vec::new(),
                    pairs: Vec::new(),
                })
                .items
                .push(item);
        }
        for pair in analysis.verb_objects {
            if let Some(tag) = tags.get_mut(&pair.action_key) {
                tag.pairs.push((pair, tag.items.len() - 1));
            }
        }
    }
    let ns = namespace(packet, role);
    let mut nodes: Vec<Node> = Vec::new();
    let mut edges: Vec<Edge> = Vec::new();
    for (index, (key, tag)) in tags.into_iter().enumerate() {
        let node_id = format!("{ns}:node:{index}:{}", id_part(&key));
        let mut episodes = vec![packet.episode_id.clone()];
        let mut sections: Vec<String> = Vec::new();
        for item in &tag.items {
            extend_set(&mut episodes, item.source_episode_ids());
            extend_set(&mut sections, item.source_section_ids());
        }
        let salience = tag.items.iter().map(|i| i.salience()).fold(0.0, f32::max);
        let mut extra = vec![(TAG_KEY, key)];
        if !tag.pairs.is_empty() {
            let join = |f: &dyn Fn(&(VerbObject, usize)) -> String| {
                tag.pairs
                    .iter()
                    .map(|p| f(p).replace(TAG_LIST_SEPARATOR, " "))
                    .collect::<Vec<_>>()
                    .join(TAG_LIST_SEPARATOR)
            };
            // A pair's place is among the tag's own sections, so that no id is written twice.
            let place = |at: usize| {
                let section = tag.items[at].source_section_ids().into_iter().next();
                section
                    .and_then(|s| sections.iter().position(|x| *x == s))
                    .map_or(String::new(), |p| p.to_string())
            };
            extra.push((TAG_OBJECTS, join(&|(p, _)| p.entity_key.clone())));
            extra.push((TAG_PHRASES, join(&|(p, _)| p.text.clone())));
            extra.push((TAG_PLACES, join(&|(_, at)| place(*at))));
        }
        let mut node = checked_node(
            node_id.clone(),
            node_kind,
            tag.concept.text,
            salience,
            1.0,
            now,
        )?;
        node.source_episode_ids = episodes;
        node.source_section_ids = sections;
        node.metadata = metadata(role.name(), &extra);
        nodes.push(node);
        for (part, item) in tag.items.iter().enumerate() {
            let mut e = checked_edge(
                format!("{ns}:edge:{index}:{part}"),
                &node_id,
                &item.id,
                Relation::Indexes,
                1.0,
                now,
            )?;
            e.metadata = metadata(role.name(), &[]);
            edges.push(e);
        }
    }
    Ok(MutationBatch {
        nodes_to_add: nodes,
        edges_to_add: edges,
        ..MutationBatch::default()
    })
}

// ---------------------------------------------------------------------------------------------
// Phrases: a verb and what the chat says it of.
// ---------------------------------------------------------------------------------------------

/// One phrase for each thing a verb's tag says it is said of, in the chat's words, composed of the two tags. A pair said in several
/// sections is one phrase of them all. A verb tag that records no pair (a model wrote it) makes none: nothing says what it was said of.
pub fn synthesize_phrases(packet: &WorkPacket, now: i64) -> Result<MutationBatch, ClerkError> {
    let role = Role::PhraseSynthesizer;
    let nouns: Vec<(&str, &WorkItem, Vec<String>)> = packet
        .items
        .iter()
        .filter(|i| i.kind == "node:NounTag")
        .filter_map(|i| Some((i.metadata.get(TAG_KEY)?.as_str(), i, i.source_section_ids())))
        .collect();
    let mut phrases: IndexMap<(&str, &str, String), (&WorkItem, &WorkItem, String, Vec<String>)> =
        IndexMap::new();
    for verb in packet.items.iter().filter(|i| i.kind == "node:VerbTag") {
        let list = |key: &str| -> Vec<&str> {
            verb.metadata
                .get(key)
                .map(|v| v.split(TAG_LIST_SEPARATOR).collect())
                .unwrap_or_default()
        };
        let own = verb.source_section_ids();
        let places = list(TAG_PLACES);
        for (at, (object, text)) in list(TAG_OBJECTS)
            .into_iter()
            .zip(list(TAG_PHRASES))
            .enumerate()
        {
            let section = places
                .get(at)
                .and_then(|p| p.parse::<usize>().ok())
                .and_then(|p| own.get(p));
            // The tag of this section, or any with the same words when the pair's object is named in an earlier one.
            let same = || nouns.iter().filter(|(key, _, _)| *key == object);
            let noun = same()
                .find(|(_, _, sections)| section.is_some_and(|s| sections.contains(s)))
                .or_else(|| same().next());
            let Some((_, noun, _)) = noun else {
                continue;
            };
            if is_blank(text) {
                continue;
            }
            let key = (
                verb.id.as_str(),
                noun.id.as_str(),
                memory_semantic_key(text),
            );
            let phrase = phrases
                .entry(key)
                .or_insert_with(|| (verb, noun, trim(text), Vec::new()));
            extend_set(&mut phrase.3, section.cloned());
        }
    }
    let ns = namespace(packet, role);
    let mut nodes: Vec<Node> = Vec::new();
    let mut edges: Vec<Edge> = Vec::new();
    for (index, (verb, noun, text, sections)) in phrases.into_values().enumerate() {
        let id = format!("{ns}:node:{index}:{}", id_part(&text));
        let mut episodes = vec![packet.episode_id.clone()];
        extend_set(&mut episodes, verb.source_episode_ids());
        extend_set(&mut episodes, noun.source_episode_ids());
        let salience = (verb.salience() + noun.salience()) / 2.0;
        let mut node = checked_node(id.clone(), NodeKind::Phrase, text, salience, 1.0, now)?;
        node.source_episode_ids = episodes;
        node.source_section_ids = sections;
        node.metadata = metadata(role.name(), &[]);
        nodes.push(node);
        for (part, tag) in [verb, noun].into_iter().enumerate() {
            let mut e = checked_edge(
                format!("{ns}:edge:{index}:{part}"),
                &id,
                &tag.id,
                Relation::Composes,
                1.0,
                now,
            )?;
            e.metadata = metadata(role.name(), &[]);
            edges.push(e);
        }
    }
    Ok(MutationBatch {
        nodes_to_add: nodes,
        edges_to_add: edges,
        ..MutationBatch::default()
    })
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

    fn shown(node: &Node) -> WorkItem {
        let mut item = WorkItem::new(&node.id, &format!("node:{:?}", node.kind), &node.text);
        item.metadata = node.metadata.clone();
        item.metadata
            .insert("sourceSectionIds".into(), node.source_section_ids.join(","));
        item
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
        let tags = nouns
            .nodes_to_add
            .iter()
            .chain(&verbs.nodes_to_add)
            .map(shown)
            .collect();
        let phrases = synthesize_phrases(
            &WorkPacket {
                items: tags,
                ..packet
            },
            1,
        )
        .unwrap();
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
