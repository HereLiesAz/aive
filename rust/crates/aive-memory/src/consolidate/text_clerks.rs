//! The programmatic clerks of `ProgrammaticMemoryClerks.kt` that read text alone (part b): the Sectioner and the Salience filter. Each only
//! reorganizes what its packet supplies; text is copied or extracted, never generated.

use std::collections::{BTreeMap, HashMap, HashSet};
use std::sync::LazyLock;

use fancy_regex::Regex;
use indexmap::{IndexMap, IndexSet};
use unicode_general_category::{get_general_category, GeneralCategory};

use super::analyzer::{Analyzer, Concept, ConceptKind, VerbObject};
use super::clerks::{
    kt_to_float_or_null, ClerkError, MutationBatch, Role, Section, WorkItem, WorkPacket,
    MAX_MUTATIONS, PHRASE_SENTENCE,
};
use super::kt::{is_blank, is_not_blank, len16, lowercase, trim, units};
use super::language::{Pos, WordNet};
use super::lexicon;
use super::model::{Edge, Relation};
use super::model::{Node, NodeKind};
use super::salience::{
    collapse_repeated_lines, idf, is_tool_noise, jaccard, looks_strongly_technical, score,
    shingles, terms, Score,
};
use super::section::structural_blocks;
use super::sentences::{WB, WS};
use super::similarity::{TAG_KEY, TAG_LIST_SEPARATOR};
use super::synthesis::memory_semantic_key;
use super::tagging::{
    keyphrase_importance, noun_tags, verb_tags, PHRASE_SPAN, TAG_ALIASES, TAG_IMPLIED_BY,
    TAG_NEGATED, TAG_OBJECTS, TAG_PHRASES, TAG_SENSE, TAG_SENTENCES, TAG_SPANS,
};

const MAX_SECTION_CHARS: usize = 1_200;
const MIN_SECTION_CHARS: usize = 160;
const SECTION_ORDINAL_STRIDE: i32 = 1_000;
const NEAR_DUPLICATE: f64 = 0.8;
const MIN_WORDS_FOR_DICTIONARY_CHECK: usize = 6;
const MIN_KNOWN_WORD_SHARE: f64 = 0.3;

const COMMON_WORDS: &[&str] = &[
    "the", "a", "an", "and", "or", "but", "if", "of", "to", "in", "on", "at", "by", "for", "with",
    "from", "as", "is", "are", "was", "were", "be", "been", "it", "its", "this", "that", "these",
    "those", "we", "you", "they", "he", "she", "i", "not", "no",
];

static DICTIONARY_WORD: LazyLock<Regex> =
    LazyLock::new(|| Regex::new("[A-Za-z]{2,}").expect("compiles"));
/// `^` with `MULTILINE`: the start, or after a line terminator that is not the last character (not between `\r` and `\n`).
static LOG_OR_TRACE: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(&format!(
        r"(?:\A|(?<=[\n\u{{85}}\u{{2028}}\u{{2029}}])(?!\z)|(?<=\r)(?![\n]|\z))[{WS}]*(?:at |Caused by:|\[?(?:INFO|WARN|ERROR|DEBUG|TRACE){WB}|[0-9]{{4}}-[0-9][0-9]-[0-9][0-9])"
    ))
    .expect("compiles")
});
static ACKNOWLEDGEMENT: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(
        r"\A(?:ok(?:ay)?|done|thanks?(?: you)?|sure|got it|yes|no|on it|working on it|let me (?:check|look|see)[^.]*|sounds good)[.!]*\z",
    )
    .expect("compiles")
});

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

/// `ProgrammaticSectioner.process`: typed blocks whole, prose split by topic and sentence, neighbours of one chunk packed.
pub fn sectioner(packet: &WorkPacket) -> MutationBatch {
    let mut pieces: Vec<(&WorkItem, String)> = Vec::new();
    for item in &packet.items {
        for block in structural_blocks(&item.text, MAX_SECTION_CHARS) {
            pieces.push((item, block));
        }
    }
    if pieces.is_empty() {
        return MutationBatch::default();
    }
    let total_chars: usize = pieces.iter().map(|(_, b)| len16(b)).sum();
    let target = MAX_SECTION_CHARS.max(total_chars.div_ceil(MAX_MUTATIONS));

    // Pack consecutive blocks of the same chunk up to the target size.
    let mut packed: Vec<(&WorkItem, String)> = Vec::new();
    for (item, block) in pieces {
        let joins = packed.last().is_some_and(|(last_item, text)| {
            last_item.id == item.id
                && (len16(text) < MIN_SECTION_CHARS || len16(text) + len16(&block) + 2 <= target)
        });
        if joins {
            let (_, text) = packed.last_mut().expect("checked above");
            text.push_str("\n\n");
            text.push_str(&block);
        } else {
            packed.push((item, block));
        }
    }
    let ns = namespace(packet, Role::Sectioner);
    let sections = packed
        .into_iter()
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
            extra.push((
                "sourceKind",
                item.kind
                    .strip_prefix("source:")
                    .unwrap_or(&item.kind)
                    .to_string(),
            ));
            Section {
                id: format!("{ns}:section:{index}"),
                episode_id: packet.episode_id.clone(),
                source_chunk_ids: vec![item.id.clone()],
                ordinal: chunk_ordinal
                    .wrapping_mul(SECTION_ORDINAL_STRIDE)
                    .wrapping_add(index as i32),
                text: trim(&text),
                metadata: metadata("Sectioner", &extra),
            }
        })
        .filter(|s| is_not_blank(&s.text))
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

/// `String.isNoise`: too short, a bare acknowledgement, or mostly punctuation.
fn is_noise(text: &str) -> bool {
    let text = trim(text);
    let length = len16(&text);
    if length < 12 {
        return true;
    }
    if ACKNOWLEDGEMENT.is_match(&lowercase(&text)).unwrap_or(false) {
        return true;
    }
    let meaningful = text
        .encode_utf16()
        .filter(|&u| is_letter_or_digit(u))
        .count();
    (meaningful as f64) < length as f64 * 0.3
}

/// `String.isFewWords`: prose-shaped text in which under 30% of the words are English or known technical words (WordNet, the overlay,
/// common function words): encoded blobs, keyboard mash, hashes run together. Code, paths, logs and stack traces are exempt, as is anything
/// under six words. Without WordNet the check is skipped.
fn is_few_words(text: &str, word_net: Option<&dyn WordNet>) -> bool {
    let Some(word_net) = word_net else {
        return false;
    };
    if looks_strongly_technical(text) || LOG_OR_TRACE.is_match(text).unwrap_or(false) {
        return false;
    }
    let words: Vec<String> = DICTIONARY_WORD
        .find_iter(text)
        .flatten()
        .map(|m| lowercase(m.as_str()))
        .collect();
    if words.len() < MIN_WORDS_FOR_DICTIONARY_CHECK {
        return false;
    }
    let known = words
        .iter()
        .filter(|word| {
            COMMON_WORDS.contains(&word.as_str())
                || !word_net.parts_of_speech(word).is_empty()
                || lexicon::lookup(word, Pos::Noun).is_some()
                || lexicon::knows_verb(word)
        })
        .count();
    (known as f64) < words.len() as f64 * MIN_KNOWN_WORD_SHARE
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

struct Kept<'a> {
    index: usize,
    section: &'a WorkItem,
    text: String,
    collapsed: usize,
    shingles: HashSet<String>,
    duplicates: usize,
}

fn is_prompt(kind: Option<&String>) -> bool {
    matches!(kind.map(String::as_str), Some("UserPrompt" | "Objective"))
}

/// `ProgrammaticSalienceFilter.process`: keep everything except bookkeeping noise and duplicates; score what is kept.
pub fn salience_filter(
    packet: &WorkPacket,
    created_at: i64,
    word_net: Option<&dyn WordNet>,
) -> MutationBatch {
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

    let mut seen: HashSet<String> = HashSet::new();
    let mut kept: Vec<Kept> = Vec::new();
    for (index, section) in packet.items.iter().enumerate() {
        let source_kind = section.metadata.get("sourceKind");
        let prompt = is_prompt(source_kind);
        // An action is structured (an operation, its arguments, a raw result), so it is not prose to judge by its words, and two calls of one
        // frame that differ in an argument are two memories the fold weighs, never near-duplicates.
        let action = source_kind.map(String::as_str) == Some("Action");
        let (text, collapsed) = collapse_repeated_lines(&trim(&section.text));
        // User prompts are never dropped; everything else loses noise and repeats.
        if !prompt
            && !action
            && (is_noise(&text) || is_tool_noise(&text) || is_few_words(&text, word_net))
        {
            continue;
        }
        if !is_not_blank(&text) {
            continue;
        }
        let shingles = shingles(&text);
        let key = memory_semantic_key(&text);
        if !seen.insert(key.clone()) {
            if let Some(first) = kept
                .iter_mut()
                .find(|k| memory_semantic_key(&k.text) == key)
            {
                first.duplicates += 1;
            }
            continue;
        }
        if !prompt && !action {
            if let Some(original) = kept
                .iter_mut()
                .find(|k| jaccard(&k.shingles, &shingles) >= NEAR_DUPLICATE)
            {
                original.duplicates += 1;
                continue;
            }
        }
        kept.push(Kept {
            index,
            section,
            text,
            collapsed,
            shingles,
            duplicates: 0,
        });
    }
    let nodes = kept
        .iter()
        .map(|item| {
            let kind = item.section.metadata.get("sourceKind");
            let none: Vec<String> = Vec::new();
            let features = score(
                &item.text,
                kind.map(String::as_str),
                if is_prompt(kind) {
                    &none
                } else {
                    &prompt_terms
                },
                &idf,
                item.duplicates,
                if packet.items.len() > 1 {
                    item.index as f32 / (packet.items.len() - 1) as f32
                } else {
                    0.0
                },
            );
            let mut extra = vec![("salienceFeatures", explain(&features))];
            if item.collapsed > 0 {
                extra.push(("collapsedRepeatedLines", item.collapsed.to_string()));
            }
            if item.duplicates > 0 {
                extra.push(("nearDuplicatesDropped", item.duplicates.to_string()));
            }
            let mut node = Node::new(
                &format!("{ns}:node:{}", item.index),
                NodeKind::Context,
                &item.text,
                created_at,
            );
            node.source_episode_ids = vec![packet.episode_id.clone()];
            node.source_section_ids = vec![item.section.id.clone()];
            node.salience = features.score;
            node.confidence = 1.0;
            node.metadata = metadata("SalienceFilter", &extra);
            node
        })
        .take(MAX_MUTATIONS)
        .collect();
    MutationBatch {
        nodes_to_add: nodes,
        ..MutationBatch::default()
    }
}

// ---------------------------------------------------------------------------------------------
// Tags: code entities/actions, keyphrases (RAKE-style), and a bounded action vocabulary.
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

/// `conceptMetadata`.
fn concept_metadata(concept: &Concept, pairs: &[&VerbObject]) -> Vec<(&'static str, String)> {
    let mut m: Vec<(&'static str, String)> = vec![(TAG_KEY_NAME, concept.key.clone())];
    if !concept.aliases.is_empty() {
        m.push((TAG_ALIASES, concept.aliases.join(TAG_LIST_SEPARATOR)));
    }
    if let Some(by) = concept.implied_by {
        m.push((TAG_IMPLIED_BY, by.name().to_string()));
    }
    if let Some(sense) = &concept.sense {
        m.push((TAG_SENSE, sense.clone()));
    }
    if concept.negated {
        m.push((TAG_NEGATED, "true".to_string()));
    }
    if !pairs.is_empty() {
        let join = |f: &dyn Fn(&VerbObject) -> String| -> String {
            pairs
                .iter()
                .map(|p| f(p))
                .collect::<Vec<_>>()
                .join(TAG_LIST_SEPARATOR)
        };
        m.push((TAG_OBJECTS, join(&|p| p.entity_key.clone())));
        m.push((TAG_PHRASES, join(&|p| p.text.clone())));
        m.push((
            TAG_SPANS,
            join(&|p| p.span.replace(TAG_LIST_SEPARATOR, " ")),
        ));
        m.push((
            TAG_SENTENCES,
            join(&|p| p.sentence.replace(TAG_LIST_SEPARATOR, " ")),
        ));
    }
    m
}

const TAG_KEY_NAME: &str = TAG_KEY;
/// Implied concepts rank below what the text states outright.
const IMPLIED_SALIENCE: f32 = 0.6;

/// A tag with the items it occurs in and its importance.
type Ranked<'a> = (&'a String, &'a (Concept, Vec<&'a WorkItem>), f64);

/// `ProgrammaticTagger.process`: the noun clerk (`role` is `NounTagger`) or the verb clerk (`VerbTagger`). With an `analyzer` the tags come from
/// [`Analyzer::analyze`]; without one (the language resources not loaded) from the keyphrase and verb-list rules.
pub fn tag_packet(
    packet: &WorkPacket,
    role: Role,
    now: i64,
    analyzer: Option<&Analyzer<'_>>,
) -> Result<MutationBatch, ClerkError> {
    let (node_kind, concept_kind) = if role == Role::NounTagger {
        (NodeKind::NounTag, ConceptKind::Entity)
    } else {
        (NodeKind::VerbTag, ConceptKind::Action)
    };
    // key -> (concept, items in which it occurs, in first-seen order)
    let mut occurrences: IndexMap<String, (Concept, Vec<&WorkItem>)> = IndexMap::new();
    let mut item_index: HashMap<&str, i32> = HashMap::new();
    for (i, item) in packet.items.iter().enumerate() {
        item_index.insert(item.id.as_str(), i as i32);
    }
    let mut verb_objects: HashMap<String, IndexSet<VerbObject>> = HashMap::new();
    for item in &packet.items {
        let concepts: Vec<Concept> = match analyzer {
            Some(analyzer) => {
                let analysis = analyzer.analyze(&item.text);
                for pair in analysis.verb_objects {
                    verb_objects
                        .entry(pair.action_key.clone())
                        .or_default()
                        .insert(pair);
                }
                analysis
                    .concepts
                    .into_iter()
                    .filter(|c| c.kind == concept_kind)
                    .collect()
            }
            None => {
                // Language resources unavailable: the earlier keyphrase and verb-list rules.
                let tags = if node_kind == NodeKind::NounTag {
                    noun_tags(&item.text, 6)
                } else {
                    verb_tags(&item.text)
                };
                tags.into_iter()
                    .map(|t| {
                        let mut c = Concept {
                            key: format!("legacy:{}", memory_semantic_key(&t)),
                            text: t,
                            kind: concept_kind,
                            aliases: Vec::new(),
                            implied_by: None,
                            negated: false,
                            confidence: 0.8,
                            sense: None,
                        };
                        c.confidence = 0.8;
                        c
                    })
                    .collect()
            }
        };
        for concept in concepts {
            let key = concept.key.clone();
            let entry = occurrences
                .entry(key)
                .or_insert_with(|| (concept.clone(), Vec::new()));
            if !entry.1.contains(&item) {
                entry.1.push(item);
            }
            if entry.0.implied_by.is_some() && concept.implied_by.is_none() {
                entry.0 = concept;
            }
        }
    }
    // The Tags stage runs noun and verb clerks together; each gets half the shared budget.
    let mut budget = (MAX_MUTATIONS / 2) as i64;
    let ns = namespace(packet, role);
    let mut nodes: Vec<Node> = Vec::new();
    let mut edges: Vec<Edge> = Vec::new();
    // Explicit mentions first, ranked YAKE-style; implied concepts fill what budget remains.
    let mut ranked: Vec<Ranked<'_>> = occurrences
        .iter()
        .map(|(key, entry)| {
            let sections: Vec<i32> = entry
                .1
                .iter()
                .filter_map(|i| item_index.get(i.id.as_str()).copied())
                .collect();
            (
                key,
                entry,
                keyphrase_importance(&entry.0.text, &sections, packet.items.len()),
            )
        })
        .collect();
    ranked.sort_by(|a, b| {
        a.1 .0
            .implied_by
            .is_some()
            .cmp(&b.1 .0.implied_by.is_some())
            .then_with(|| b.2.total_cmp(&a.2))
    });
    for (index, (key, (concept, items), _)) in ranked.into_iter().enumerate() {
        let cost = 1 + items.len() as i64;
        if cost > budget {
            continue;
        }
        budget -= cost;
        let node_id = format!("{ns}:node:{index}:{}", id_part(key));
        let mut episodes = vec![packet.episode_id.clone()];
        let mut sections: Vec<String> = Vec::new();
        for item in items {
            extend_set(&mut episodes, item.source_episode_ids());
            extend_set(&mut sections, item.source_section_ids());
        }
        let top = items
            .iter()
            .map(|i| {
                i.metadata
                    .get("salience")
                    .and_then(|v| kt_to_float_or_null(v))
                    .unwrap_or(0.5)
            })
            .fold(f32::NEG_INFINITY, f32::max);
        let salience = top
            * if concept.implied_by.is_some() {
                IMPLIED_SALIENCE
            } else {
                1.0
            };
        let pairs: Vec<&VerbObject> = verb_objects
            .get(key.as_str())
            .map(|s| s.iter().collect())
            .unwrap_or_default();
        let mut node = checked_node(
            node_id.clone(),
            node_kind,
            concept.text.clone(),
            salience,
            concept.confidence,
            now,
        )?;
        node.source_episode_ids = episodes;
        node.source_section_ids = sections;
        node.metadata = metadata(role.name(), &concept_metadata(concept, &pairs));
        nodes.push(node);
        for (item_index, item) in items.iter().enumerate() {
            let weight = if concept.implied_by.is_some() {
                concept.confidence
            } else {
                1.0
            };
            let mut e = checked_edge(
                format!("{ns}:edge:{index}:{item_index}"),
                &node_id,
                &item.id,
                Relation::Indexes,
                weight,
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
// Phrases: an action and an entity found in the same section.
// ---------------------------------------------------------------------------------------------

const MAX_NOUNS_PER_VERB: usize = 2;

/// `ProgrammaticPhraseSynthesizer.sourceOf`: the span and sentence the tagger recorded for this verb-object pair, if it did.
fn source_of(verb: &WorkItem, noun: &WorkItem) -> Vec<(&'static str, String)> {
    let Some(keys) = verb
        .metadata
        .get(TAG_OBJECTS)
        .map(|v| v.split(TAG_LIST_SEPARATOR).collect::<Vec<_>>())
    else {
        return Vec::new();
    };
    let Some(noun_key) = noun.metadata.get(TAG_KEY) else {
        return Vec::new();
    };
    let Some(at) = keys.iter().position(|k| k == noun_key) else {
        return Vec::new();
    };
    let mut out = Vec::new();
    if let Some(span) = verb
        .metadata
        .get(TAG_SPANS)
        .and_then(|v| v.split(TAG_LIST_SEPARATOR).nth(at))
    {
        out.push((PHRASE_SPAN, span.to_string()));
    }
    if let Some(sentence) = verb
        .metadata
        .get(TAG_SENTENCES)
        .and_then(|v| v.split(TAG_LIST_SEPARATOR).nth(at))
    {
        out.push((PHRASE_SENTENCE, sentence.to_string()));
    }
    out
}

/// `ProgrammaticPhraseSynthesizer.process`: a verb tag and a noun tag of one section make a phrase, from the objects the verb's tag recorded
/// (or, for a tag without that record, the section's first two nouns).
pub fn synthesize_phrases(packet: &WorkPacket, now: i64) -> Result<MutationBatch, ClerkError> {
    let role = Role::PhraseSynthesizer;
    let mut by_section: IndexMap<String, Vec<&WorkItem>> = IndexMap::new();
    for item in &packet.items {
        let mut sections = item.source_section_ids();
        if sections.is_empty() {
            sections.push(String::new());
        }
        for section in sections {
            by_section.entry(section).or_default().push(item);
        }
    }
    let mut budget = MAX_MUTATIONS as i64;
    let mut seen: HashSet<String> = HashSet::new();
    let ns = namespace(packet, role);
    let mut nodes: Vec<Node> = Vec::new();
    let mut edges: Vec<Edge> = Vec::new();
    for items in by_section.values() {
        let verbs: Vec<&&WorkItem> = items.iter().filter(|i| i.kind == "node:VerbTag").collect();
        let nouns: Vec<&&WorkItem> = items.iter().filter(|i| i.kind == "node:NounTag").collect();
        let mut nouns_by_key: HashMap<&str, &WorkItem> = HashMap::new();
        for n in &nouns {
            if let Some(k) = n.metadata.get(TAG_KEY) {
                nouns_by_key.insert(k.as_str(), n);
            }
        }
        for verb in verbs {
            // Programmatic tags carry the verb's objects as the text states them; pair only those.
            // Tags without that record (model-made) keep the earlier co-occurrence pairing.
            let partners: Vec<&WorkItem> = match verb.metadata.get(TAG_OBJECTS) {
                Some(keys) => keys
                    .split(TAG_LIST_SEPARATOR)
                    .filter_map(|k| nouns_by_key.get(k).copied())
                    .collect(),
                None => nouns.iter().take(MAX_NOUNS_PER_VERB).map(|n| **n).collect(),
            };
            for noun in partners {
                let text = format!("{} {}", trim(&verb.text), trim(&noun.text));
                if budget < 3 || !seen.insert(memory_semantic_key(&text)) {
                    continue;
                }
                budget -= 3;
                let index = nodes.len();
                let id = format!("{ns}:node:{index}:{}", id_part(&text));
                let mut episodes: Vec<String> = Vec::new();
                extend_set(&mut episodes, verb.source_episode_ids());
                extend_set(&mut episodes, noun.source_episode_ids());
                extend_set(&mut episodes, [packet.episode_id.clone()]);
                let noun_sections = noun.source_section_ids();
                let mut sections: Vec<String> = Vec::new();
                extend_set(
                    &mut sections,
                    verb.source_section_ids()
                        .into_iter()
                        .filter(|s| noun_sections.contains(s)),
                );
                let mut node = checked_node(
                    id.clone(),
                    NodeKind::Phrase,
                    text,
                    (verb.salience() + noun.salience()) / 2.0,
                    0.7,
                    now,
                )?;
                node.source_episode_ids = episodes;
                node.source_section_ids = sections;
                node.metadata = metadata(role.name(), &source_of(verb, noun));
                nodes.push(node);
                for (part, tag) in [verb, &noun].into_iter().enumerate() {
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
        }
    }
    Ok(MutationBatch {
        nodes_to_add: nodes,
        edges_to_add: edges,
        ..MutationBatch::default()
    })
}
