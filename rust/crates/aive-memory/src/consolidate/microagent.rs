//! What a model-backed memory clerk is asked and how its answer is read (`StructuredMemoryMicroAgent.kt`, `MemoryMicroAgentPrompts`):
//! the system prompt, the Qwen chat template, the rendered packet, and the strict decoder of the sections/nodes/links contract. The
//! decoder is every check `StructuredMemoryMicroAgent.process` makes on the text a model returned (a decline, the JSON object, the
//! contract's keys, the drafts' shape, source and link endpoints visible in the packet, only clerk-written kinds and relations), so a
//! clerk run here accepts and refuses exactly what the Kotlin clerk does.
//!
//! A packet's item metadata is rendered in key order here; Kotlin renders it in insertion order, so a packet whose items carry more
//! than one key may differ. The summary chain's packets carry one.

use std::collections::{BTreeMap, HashSet};

use serde::Deserialize;
use serde_json::Value;

use super::clerks::{Role, Stage, WorkItem, WorkPacket};
use super::kt::{is_not_blank, len16, trim};
use super::summary_chain::DEFAULT_SUMMARY_INSTRUCTION;

/// `MemoryEpoch8ModelCatalog.LOCAL_MAX_INPUT_CHARS`.
pub const LOCAL_MAX_INPUT_CHARS: usize = 6_000;
/// `MemoryEpoch8ModelCatalog.LOCAL_MAX_OUTPUT_CHARS`.
pub const LOCAL_MAX_OUTPUT_CHARS: usize = 4_000;

/// The kinds a clerk may write (`MemoryNodeKind.CLERK_MEMORY_KINDS`).
const CLERK_KINDS: [&str; 6] = [
    "Context", "NounTag", "VerbTag", "Phrase", "Summary", "Category",
];
/// `MODEL_WRITABLE_RELATIONS`, in the set's order (the prompt lists them so).
const WRITABLE_RELATIONS: [&str; 7] = [
    "Indexes",
    "Composes",
    "Summarizes",
    "Categorizes",
    "SimilarTo",
    "AssociatedWith",
    "CondensedFrom",
];
/// Every `MemoryRelationKind`, for the "unknown relation" versus "not writable" distinction (both refuse).
const ALL_RELATIONS: [&str; 14] = [
    "Indexes",
    "Composes",
    "Summarizes",
    "Categorizes",
    "SimilarTo",
    "AssociatedWith",
    "Supersedes",
    "CondensedFrom",
    "Diverges",
    "Attests",
    "VariantOf",
    "Deliberates",
    "Recalled",
    "Outlines",
];

/// `MemoryMicroAgentPrompts.system`.
pub fn system(role: Role) -> String {
    format!(
        "You are Aive's {} memory clerk. Do only what the packet's instruction asks, using only the material it supplies. Reply with exactly one JSON object in the sections/nodes/links contract and nothing else.",
        role.name()
    )
}

/// `MemoryMicroAgentPrompts.chatPrompt`: the Qwen chat template a local clerk is trained on and run with.
pub fn chat_prompt(role: Role, prompt: &str) -> String {
    format!(
        "<|im_start|>system\n{}<|im_end|>\n<|im_start|>user\n{prompt}<|im_end|>\n<|im_start|>assistant\n",
        system(role)
    )
}

fn append_item(out: &mut String, item: &WorkItem) {
    out.push_str(&format!("- ID={} KIND={}\n", item.id, item.kind));
    if !item.metadata.is_empty() {
        let meta: Vec<String> = item
            .metadata
            .iter()
            .map(|(k, v)| format!("{k}={v}"))
            .collect();
        out.push_str(&format!("  META={}\n", meta.join(" | ")));
    }
    out.push_str(&item.text);
    out.push('\n');
}

/// `MemoryWorkPacket.renderMicroAgentPrompt(role)`.
pub fn render_prompt(packet: &WorkPacket, role: Role) -> String {
    let mut out = String::new();
    out.push_str("You are a local Aive memory micro-agent.\n");
    out.push_str(&format!("ROLE: {}\n", role.name()));
    out.push_str(&format!("STAGE: {}\n", packet.stage.name()));
    out.push_str(&format!("PACKET: {}\n", packet.packet_key));
    out.push_str(&packet.instruction);
    out.push_str("\n\nINPUT ITEMS\n");
    for item in &packet.items {
        append_item(&mut out, item);
    }
    if !packet.neighborhood.is_empty() {
        out.push_str("\nBOUNDED MEMORY NEIGHBORHOOD\n");
        for item in &packet.neighborhood {
            append_item(&mut out, item);
        }
    }
    out.push_str("\nReturn exactly one JSON object and nothing else.\n");
    out.push_str("{\"sections\":[{\"text\":\"...\",\"sourceIds\":[\"id\"],\"metadata\":{}}],\n");
    out.push_str(" \"nodes\":[{\"key\":\"local-key\",\"kind\":\"Context|NounTag|VerbTag|Phrase|Summary|Category\",\"text\":\"...\",\"sourceIds\":[\"id\"],\"salience\":0.5,\"confidence\":1.0,\"metadata\":{}}],\n");
    out.push_str(&format!(
        " \"links\":[{{\"from\":\"local-key-or-visible-node-id\",\"to\":\"local-key-or-visible-node-id\",\"relation\":\"{}\",\"weight\":1.0,\"metadata\":{{}}}}]}}\n",
        WRITABLE_RELATIONS.join("|")
    ));
    out.push_str("Use only IDs visible in this packet as sourceIds or link endpoints, except local keys created in this same response.\n");
    out.push_str("Never infer contradiction, truth, falsity, or conflict resolution. Memory clerks only organize supplied material.\n");
    out
}

/// Kotlin's `List<String>.hashCode()` (31-based over each string's UTF-16 `hashCode`), as the summary-chain packet key uses it.
fn list_hash(items: &[String]) -> i32 {
    items.iter().fold(1i32, |h, s| {
        let sh = s
            .encode_utf16()
            .fold(0i32, |a, u| a.wrapping_mul(31).wrapping_add(u as i32));
        h.wrapping_mul(31).wrapping_add(sh)
    })
}

/// `memorySummaryChainPacket`: the one-off Summaries packet the summarizer chain sends a SummarySynthesizer clerk.
pub fn summary_chain_packet(paragraphs: &[String], limit: usize, instruction: &str) -> WorkPacket {
    WorkPacket {
        queue_id: "summary-chain".to_string(),
        episode_id: "summary-chain".to_string(),
        stage: Stage::Summaries,
        packet_key: format!("summary-{:x}", list_hash(paragraphs) as u32),
        items: paragraphs
            .iter()
            .enumerate()
            .map(|(i, text)| {
                let mut item = WorkItem::new(&format!("p{i}"), "node:Phrase", text);
                item.metadata =
                    BTreeMap::from([("sourceEpisodeIds".to_string(), "summary-chain".to_string())]);
                item
            })
            .collect(),
        neighborhood: Vec::new(),
        instruction: format!("{instruction} Character limit: {limit}."),
    }
}

/// `String.isCondensationDecline`: `DO_NOT_CONDENSE` alone, or as the whole answer before any JSON, is a decline.
fn is_condensation_decline(text: &str) -> bool {
    match text.find("DO_NOT_CONDENSE") {
        None => false,
        Some(marker) => text.find('{').is_none_or(|brace| brace > marker),
    }
}

/// `String.extractMicroAgentJson`.
fn extract_json(text: &str) -> Result<String, String> {
    let trimmed = trim(text);
    let cleaned = trimmed.strip_prefix("```json").unwrap_or(&trimmed);
    let cleaned = cleaned.strip_prefix("```").unwrap_or(cleaned);
    let cleaned = cleaned.strip_suffix("```").unwrap_or(cleaned);
    let cleaned = trim(cleaned);
    match (cleaned.find('{'), cleaned.rfind('}')) {
        (Some(start), Some(end)) if end > start => Ok(cleaned[start..=end].to_string()),
        _ => Err("Memory micro-agent did not return JSON".to_string()),
    }
}

fn default_salience() -> f32 {
    0.5
}

fn default_confidence() -> f32 {
    1.0
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct SectionDraft {
    text: String,
    source_ids: Vec<String>,
    #[allow(dead_code)]
    #[serde(default)]
    metadata: BTreeMap<String, String>,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct NodeDraft {
    key: String,
    kind: String,
    text: String,
    source_ids: Vec<String>,
    #[serde(default = "default_salience")]
    salience: f32,
    #[serde(default = "default_confidence")]
    confidence: f32,
    #[allow(dead_code)]
    #[serde(default)]
    metadata: BTreeMap<String, String>,
}

#[derive(Deserialize)]
struct LinkDraft {
    from: String,
    to: String,
    relation: String,
    #[serde(default = "default_confidence")]
    weight: f32,
    #[allow(dead_code)]
    #[serde(default)]
    metadata: BTreeMap<String, String>,
}

#[derive(Deserialize)]
struct Proposal {
    #[serde(default)]
    sections: Vec<SectionDraft>,
    #[serde(default)]
    nodes: Vec<NodeDraft>,
    #[serde(default)]
    links: Vec<LinkDraft>,
}

/// A node a clerk proposed, as the decoder accepted it (text trimmed, salience and confidence clamped to 0..1).
#[derive(Debug, Clone, PartialEq)]
pub struct ProposedNode {
    pub key: String,
    pub kind: String,
    pub text: String,
    pub salience: f32,
    pub confidence: f32,
    pub source_ids: Vec<String>,
}

/// What `StructuredMemoryMicroAgent.process` returned for an answer: a decline (an empty batch) or the accepted proposal.
#[derive(Debug, Clone, PartialEq)]
pub enum Decoded {
    /// A condensation clerk's `DO_NOT_CONDENSE`: a legitimate answer, an empty batch.
    Declined,
    Proposal {
        section_texts: Vec<String>,
        nodes: Vec<ProposedNode>,
        links: Vec<(String, String, String)>,
    },
}

/// `StructuredMemoryMicroAgent.process` after the model has answered: the length check, the decline, the JSON, the contract and the
/// batch checks. `Err` is the failure Kotlin throws (the message is not compared).
pub fn decode(role: Role, packet: &WorkPacket, text: &str) -> Result<Decoded, String> {
    if len16(text) > LOCAL_MAX_OUTPUT_CHARS {
        return Err(format!(
            "{} output has {} chars; limit is {LOCAL_MAX_OUTPUT_CHARS}",
            role.name(),
            len16(text)
        ));
    }
    if role == Role::CondensationRewriter && is_condensation_decline(text) {
        return Ok(Decoded::Declined);
    }
    let element: Value =
        serde_json::from_str(&extract_json(text)?).map_err(|e| format!("invalid JSON: {e}"))?;
    let object = element
        .as_object()
        .filter(|o| {
            ["sections", "nodes", "links"]
                .iter()
                .any(|k| o.contains_key(*k))
        })
        .ok_or_else(|| {
            format!(
                "{} output does not follow the sections/nodes/links contract",
                role.name()
            )
        })?;
    let _ = object;
    let proposal: Proposal =
        serde_json::from_value(element).map_err(|e| format!("invalid proposal: {e}"))?;

    if !proposal
        .sections
        .iter()
        .all(|s| is_not_blank(&s.text) && !s.source_ids.is_empty())
    {
        return Err("a section needs text and sources".to_string());
    }
    if !proposal
        .nodes
        .iter()
        .all(|n| is_not_blank(&n.key) && is_not_blank(&n.text) && !n.source_ids.is_empty())
    {
        return Err("a node needs a key, text and sources".to_string());
    }
    let keys: HashSet<&str> = proposal.nodes.iter().map(|n| n.key.as_str()).collect();
    if keys.len() != proposal.nodes.len() {
        return Err("node keys repeat".to_string());
    }

    let items: Vec<&WorkItem> = packet.items.iter().chain(&packet.neighborhood).collect();
    let packet_ids: HashSet<&str> = items.iter().map(|i| i.id.as_str()).collect();
    for section in &proposal.sections {
        if !section
            .source_ids
            .iter()
            .all(|s| packet_ids.contains(s.as_str()))
        {
            return Err("a section cites an ID the packet does not show".to_string());
        }
    }
    let mut nodes = Vec::with_capacity(proposal.nodes.len());
    for draft in &proposal.nodes {
        if !draft
            .source_ids
            .iter()
            .all(|s| packet_ids.contains(s.as_str()))
        {
            return Err("a node cites an ID the packet does not show".to_string());
        }
        if !CLERK_KINDS.contains(&draft.kind.as_str()) {
            return Err(format!("A memory clerk may not write {} nodes", draft.kind));
        }
        let (salience, confidence) = (
            draft.salience.clamp(0.0, 1.0),
            draft.confidence.clamp(0.0, 1.0),
        );
        // `MemoryNode.init`: the clamp leaves a NaN a NaN, which is not in 0..=1.
        if !(0.0..=1.0).contains(&salience) || !(0.0..=1.0).contains(&confidence) {
            return Err("Memory node salience must be normalized".to_string());
        }
        nodes.push(ProposedNode {
            key: draft.key.clone(),
            kind: draft.kind.clone(),
            text: trim(&draft.text),
            salience,
            confidence,
            source_ids: draft.source_ids.clone(),
        });
    }
    let known_nodes: HashSet<&str> = items
        .iter()
        .filter(|i| i.kind.starts_with("node:"))
        .map(|i| i.id.as_str())
        .collect();
    // A key's node id carries the packet's namespace, so it never equals a visible id.
    let endpoint = |name: &str| -> Result<(bool, String), String> {
        if keys.contains(name) {
            Ok((true, name.to_string()))
        } else if known_nodes.contains(name) {
            Ok((false, name.to_string()))
        } else {
            Err("a link endpoint is not a visible node or a local key".to_string())
        }
    };
    let mut links = Vec::with_capacity(proposal.links.len());
    for link in &proposal.links {
        let from = endpoint(&link.from)?;
        let to = endpoint(&link.to)?;
        if !ALL_RELATIONS.contains(&link.relation.as_str()) {
            return Err(format!("Unknown memory relation {}", link.relation));
        }
        if !WRITABLE_RELATIONS.contains(&link.relation.as_str()) {
            return Err(format!("A memory clerk may not write {}", link.relation));
        }
        let weight = link.weight.clamp(0.0, 1.0);
        if !(0.0..=1.0).contains(&weight) {
            return Err("Memory edge weight must be normalized".to_string());
        }
        if from == to {
            return Err("Memory edges must connect distinct nodes".to_string());
        }
        links.push((from.1, to.1, link.relation.clone()));
    }
    Ok(Decoded::Proposal {
        section_texts: proposal.sections.iter().map(|s| trim(&s.text)).collect(),
        nodes,
        links,
    })
}

/// The text of the first `Summary` node an answer proposes (`ClerkAbstractiveSummarizer.summarize`), or why it has none.
pub fn first_summary(role: Role, packet: &WorkPacket, text: &str) -> Result<String, String> {
    match decode(role, packet, text)? {
        Decoded::Proposal { nodes, .. } => nodes
            .into_iter()
            .find(|n| n.kind == "Summary")
            .map(|n| n.text)
            .ok_or_else(|| "the clerk proposed no summary".to_string()),
        Decoded::Declined => Err("the clerk proposed no summary".to_string()),
    }
}

/// The default summary instruction as the chain sends it (re-exported so a caller need not reach into the chain).
pub const SUMMARY_INSTRUCTION: &str = DEFAULT_SUMMARY_INSTRUCTION;

/// A local model that answers a chat prompt (the text after `chat_prompt`'s template) with its greedy continuation.
pub trait TextGenerator: Send + Sync {
    fn generate(&self, chat_prompt: &str) -> Result<String, String>;
}

impl<G: TextGenerator + ?Sized> TextGenerator for std::sync::Arc<G> {
    fn generate(&self, chat_prompt: &str) -> Result<String, String> {
        (**self).generate(chat_prompt)
    }
}

/// `ClerkAbstractiveSummarizer`: the SummarySynthesizer clerk, run on `generator`, as the summary chain's model engine.
pub struct ClerkSummarizer<G: TextGenerator> {
    generator: G,
}

impl<G: TextGenerator> ClerkSummarizer<G> {
    pub fn new(generator: G) -> Self {
        Self { generator }
    }
}

impl<G: TextGenerator> std::fmt::Debug for ClerkSummarizer<G> {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str("ClerkSummarizer")
    }
}

impl<G: TextGenerator> super::summary_chain::AbstractiveSummarizer for ClerkSummarizer<G> {
    fn summarize(
        &self,
        paragraphs: &[String],
        limit: usize,
        instruction: &str,
    ) -> Result<String, String> {
        let role = Role::SummarySynthesizer;
        let packet = summary_chain_packet(paragraphs, limit, instruction);
        let prompt = render_prompt(&packet, role);
        if len16(&prompt) > LOCAL_MAX_INPUT_CHARS {
            return Err(format!(
                "Rendered {} prompt has {} chars; limit is {LOCAL_MAX_INPUT_CHARS}",
                role.name(),
                len16(&prompt)
            ));
        }
        let answer = self.generator.generate(&chat_prompt(role, &prompt))?;
        first_summary(role, &packet, &answer)
    }
}
