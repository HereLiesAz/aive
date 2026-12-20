//! The programmatic clerks of `ProgrammaticMemoryClerks.kt` that read text alone (part b): the Sectioner and the Salience filter. Each only
//! reorganizes what its packet supplies; text is copied or extracted, never generated.

use std::collections::{BTreeMap, HashSet};
use std::sync::LazyLock;

use fancy_regex::Regex;
use unicode_general_category::{get_general_category, GeneralCategory};

use super::clerks::{MutationBatch, Role, Section, WorkItem, WorkPacket, MAX_MUTATIONS};
use super::kt::{is_not_blank, len16, lowercase, trim};
use super::language::{Pos, WordNet};
use super::lexicon;
use super::model::{Node, NodeKind};
use super::salience::{
    collapse_repeated_lines, idf, is_tool_noise, jaccard, looks_strongly_technical, score,
    shingles, terms, Score,
};
use super::section::structural_blocks;
use super::sentences::{WB, WS};
use super::synthesis::memory_semantic_key;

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

fn is_letter_or_digit(unit: u16) -> bool {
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
