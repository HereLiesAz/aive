//! The consolidation passes across the boundary, slice 5 of `docs/RUST-MEMORY-SWITCHOVER.md`: one entry point per pass family.
//!
//! Each is a pure function. The bank is read through a **read-only connection opened for the call** (the same rule slice 1's
//! recall follows until slice 4 gives Rust the connection), the pass runs over that snapshot, and the add-only result comes
//! back as the bank's own JSON record bodies (`ConsolidationBatch`), which Kotlin decodes with the store's codec and commits
//! through the store it still holds, under its own revision check. **Rust writes nothing here**: a commit that raced another
//! writer is Kotlin's to retry, exactly as it is today.
//!
//! The model-backed clerks stay Kotlin. Kotlin's queue builds the packet and chooses the clerk; a clerk that needs a model
//! gets one in Kotlin, and what it wrote crosses back only as text, to be fitted to its size budget
//! ([`consolidate_fit_condensation`]). Rust calling Kotlin back through the provider path needs Rust to drive the queue,
//! which it does not until the store is Rust's (slice 4); until then nothing here calls back.
//!
//! Oracles: the Kotlin clerks (`ProgrammaticMemoryClerks`), `MemoryVariantRegister`, `MemoryPairSummaries`, the condensation
//! cluster search and `MemoryRewrite`; `NativeCoreParityTest` keeps them equal.

use crate::memory::loaded_word_net;
use crate::summary_engine::SummaryEngine;
use crate::FfiError;
use aive_memory::bank::model::{MemoryError, MemorySnapshot};
use aive_memory::bank::store::SqlMemoryStore;
use aive_memory::consolidate::action::{
    action_batch, action_folds, action_sections, ActionIndex, Section as ActionSection,
};
use aive_memory::consolidate::adapter::{
    bank_edge, bank_node, bank_of, edge_of, mutation_of, node_of,
};
use aive_memory::consolidate::clerks::{
    classify_packet, condense_packet, link_packet, summarize_packet, ClerkError, MutationBatch,
    Role, Stage, WorkItem, WorkPacket,
};
use aive_memory::consolidate::condense::{
    bridge_batch, bridge_folds, cluster_key, condensation_clusters, Batch, CondensationInputs,
};
use aive_memory::consolidate::contrast::ContrastLexicon;
use aive_memory::consolidate::language::WordNetLexicon;
use aive_memory::consolidate::model::{NodeKind, Policy};
use aive_memory::consolidate::pair_summary;
use aive_memory::consolidate::rewrite::{condensation_engine_edges, fit_condensation, weigher};
use aive_memory::consolidate::summary_chain::SummarizerChain;
use aive_memory::consolidate::text_clerks::{
    salience_filter, sectioner, synthesize_phrases, tag_packet,
};
use aive_memory::consolidate::variant;
use aive_memory::consolidate::wordnet::WordNetContrast;
use std::collections::{BTreeMap, HashMap, HashSet};
use std::path::Path;
use std::sync::Arc;

/// What a pass adds, as the JSON bodies of the bank's own records (`MemorySection`, `MemoryNode`, `MemoryEdge`: the codec the
/// SQLite file and `SettingsMemoryStore.defaultJson` share). Add-only: nothing is superseded in place, deleted or deduplicated.
#[derive(Clone, Debug, Default, PartialEq, Eq, uniffi::Record)]
pub struct ConsolidationBatch {
    /// `MemorySection` bodies.
    pub sections: Vec<String>,
    /// `MemoryNode` bodies.
    pub nodes: Vec<String>,
    /// `MemoryEdge` bodies.
    pub edges: Vec<String>,
}

/// Which clerk runs (Kotlin `MemoryMicroAgentRole`). The taggers and the salience filter run without the language resources
/// (no analyzer, no WordNet): they are the rule-based path Kotlin takes when those resources are not loaded.
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum ClerkRole {
    /// Typed blocks whole, prose split by topic and sentence.
    Sectioner,
    /// Keeps everything but bookkeeping noise and duplicates; scores what is kept.
    SalienceFilter,
    /// Entity tags.
    NounTagger,
    /// Action tags.
    VerbTagger,
    /// Phrases.
    PhraseSynthesizer,
    /// Summaries.
    SummarySynthesizer,
    /// Categories.
    CategoryClassifier,
    /// Association links.
    AssociationLinker,
    /// The condensation rewriter.
    CondensationRewriter,
}

/// One section or memory a packet shows a clerk (Kotlin `MemoryWorkItem`).
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct ClerkItem {
    /// The section or node id.
    pub id: String,
    /// `section`, or `node:<kind>`.
    pub kind: String,
    /// Its text.
    pub text: String,
    /// What the packet says about it.
    pub metadata: HashMap<String, String>,
}

/// A bounded packet of work (Kotlin `MemoryWorkPacket`).
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct ClerkPacket {
    /// The queue entry's id.
    pub queue_id: String,
    /// The episode being consolidated.
    pub episode_id: String,
    /// The stage's name (`MemoryConsolidationStage`).
    pub stage: String,
    /// Stable within a bounded batch.
    pub packet_key: String,
    /// The primary items.
    pub items: Vec<ClerkItem>,
    /// Neighbouring memories, for the clerks that read them.
    pub neighborhood: Vec<ClerkItem>,
    /// The routed instruction.
    pub instruction: String,
}

fn refused(e: impl std::fmt::Display) -> FfiError {
    FfiError::Memory {
        reason: e.to_string(),
    }
}

fn stage_of(name: &str) -> Result<Stage, FfiError> {
    Ok(match name {
        "Sectioning" => Stage::Sectioning,
        "Salience" => Stage::Salience,
        "Tags" => Stage::Tags,
        "Phrases" => Stage::Phrases,
        "Summaries" => Stage::Summaries,
        "Categories" => Stage::Categories,
        "Associations" => Stage::Associations,
        "Condensation" => Stage::Condensation,
        "Complete" => Stage::Complete,
        other => return Err(refused(format!("no consolidation stage {other:?}"))),
    })
}

fn item_of(item: ClerkItem) -> WorkItem {
    WorkItem {
        id: item.id,
        kind: item.kind,
        text: item.text,
        metadata: item.metadata.into_iter().collect::<BTreeMap<_, _>>(),
    }
}

fn packet_of(packet: ClerkPacket) -> Result<WorkPacket, FfiError> {
    Ok(WorkPacket {
        queue_id: packet.queue_id,
        episode_id: packet.episode_id,
        stage: stage_of(&packet.stage)?,
        packet_key: packet.packet_key,
        items: packet.items.into_iter().map(item_of).collect(),
        neighborhood: packet.neighborhood.into_iter().map(item_of).collect(),
        instruction: packet.instruction,
    })
}

fn json<T: serde::Serialize>(value: &T) -> Result<String, FfiError> {
    serde_json::to_string(value).map_err(refused)
}

fn batch_of_mutation(batch: &MutationBatch) -> Result<ConsolidationBatch, FfiError> {
    let m = mutation_of(batch).map_err(|e: MemoryError| refused(e))?;
    Ok(ConsolidationBatch {
        sections: m
            .sections_to_add
            .iter()
            .map(json)
            .collect::<Result<_, _>>()?,
        nodes: m.nodes_to_add.iter().map(json).collect::<Result<_, _>>()?,
        edges: m.edges_to_add.iter().map(json).collect::<Result<_, _>>()?,
    })
}

fn batch_of_fold(batch: &Batch) -> Result<ConsolidationBatch, FfiError> {
    let nodes = batch
        .nodes
        .iter()
        .map(|n| bank_node(n).map_err(refused).and_then(|n| json(&n)))
        .collect::<Result<_, _>>()?;
    let edges = batch
        .edges
        .iter()
        .map(|e| bank_edge(e).map_err(refused).and_then(|e| json(&e)))
        .collect::<Result<_, _>>()?;
    Ok(ConsolidationBatch {
        sections: Vec::new(),
        nodes,
        edges,
    })
}

fn snapshot_of(path: &str) -> Result<MemorySnapshot, FfiError> {
    SqlMemoryStore::open_read_only(Path::new(path), true)
        .and_then(|store| store.read())
        .map_err(refused)
}

fn action_section_ids(snapshot: &MemorySnapshot) -> HashSet<String> {
    let sections: Vec<ActionSection> = snapshot
        .sections
        .iter()
        .map(|s| ActionSection {
            id: s.id.value.clone(),
            metadata: s
                .metadata
                .iter()
                .map(|(k, v)| (k.clone(), v.clone()))
                .collect(),
        })
        .collect();
    action_sections(&sections)
}

/// **Clerks** (the sectioning, tag, phrase, summary, category, association and condensation stages): the deterministic clerk
/// `role` over `packet`, at `now`. No bank is read. A node or edge the clerk built that the bank would refuse
/// (Kotlin's `init` checks) comes back as an error, as the Kotlin constructor throws.
#[uniffi::export]
pub fn consolidate_clerk(
    role: ClerkRole,
    packet: ClerkPacket,
    now: i64,
) -> Result<ConsolidationBatch, FfiError> {
    let packet = packet_of(packet)?;
    let clerk = |r: Result<MutationBatch, ClerkError>| r.map_err(refused);
    let batch = match role {
        ClerkRole::Sectioner => sectioner(&packet),
        ClerkRole::SalienceFilter => salience_filter(&packet, now, None),
        ClerkRole::NounTagger => clerk(tag_packet(&packet, Role::NounTagger, now, None))?,
        ClerkRole::VerbTagger => clerk(tag_packet(&packet, Role::VerbTagger, now, None))?,
        ClerkRole::PhraseSynthesizer => clerk(synthesize_phrases(&packet, now))?,
        ClerkRole::SummarySynthesizer => clerk(summarize_packet(&packet, now))?,
        ClerkRole::CategoryClassifier => {
            let word_net = loaded_word_net();
            let lexicon = word_net.as_deref().map(|w| w as &dyn WordNetLexicon);
            clerk(classify_packet(&packet, now, lexicon))?
        }
        ClerkRole::AssociationLinker => clerk(link_packet(&packet, now))?,
        ClerkRole::CondensationRewriter => {
            let word_net = loaded_word_net();
            let lexicon = word_net.as_deref().map(|w| WordNetContrast::new(w));
            clerk(condense_packet(
                &packet,
                now,
                lexicon.as_ref().map(|l| l as &dyn ContrastLexicon),
            ))?
        }
    };
    batch_of_mutation(&batch)
}

/// **Contrast and variants**: the divergence markers and the variant register for the memories of the finished episode
/// `episode_id` (`MemoryVariantRegister.mutationFor`). Writing it twice is a no-op, since every id derives from content, so
/// a lost race costs nothing.
#[uniffi::export]
pub fn consolidate_contrast(
    path: String,
    episode_id: String,
    now: i64,
) -> Result<ConsolidationBatch, FfiError> {
    let snapshot = snapshot_of(&path)?;
    let bank = bank_of(&snapshot);
    let actions = ActionIndex::of(&bank, action_section_ids(&snapshot));
    let word_net = loaded_word_net();
    let lexicon = word_net.as_deref().map(|w| WordNetContrast::new(w));
    batch_of_fold(&variant::mutation_for(
        &bank,
        &episode_id,
        now,
        &actions,
        lexicon.as_ref().map(|l| l as &dyn ContrastLexicon),
    ))
}

/// The chain a pair-summary pass runs: with no vectors, Kotlin's `MemorySummarizerChain()` (LexRank and Luhn); with `texts` and their
/// `vectors`, the centroid engine over the vectors Kotlin's embedder made (a text outside `texts` fails the embedder, which the chain
/// answers by marking it down, as a failing embedder is in Kotlin).
fn chain_over(texts: Vec<String>, vectors: Vec<Vec<f32>>) -> Result<SummarizerChain, FfiError> {
    if texts.len() != vectors.len() {
        return Err(refused(format!(
            "{} texts but {} vectors",
            texts.len(),
            vectors.len()
        )));
    }
    if texts.is_empty() {
        return Ok(SummarizerChain::new());
    }
    let by_text: HashMap<String, Vec<f32>> = texts.into_iter().zip(vectors).collect();
    Ok(
        SummarizerChain::new().with_embedder(Box::new(move |wanted| {
            wanted
                .iter()
                .map(|t| {
                    by_text
                        .get(t)
                        .cloned()
                        .ok_or_else(|| "no vector was supplied for this text".to_string())
                })
                .collect()
        })),
    )
}

/// **Associations, pair summaries**: the summaries of the oldest `limit` links that lack one (`MemoryPairSummaries.step`),
/// without writing them. A link whose summary cannot represent both sides is an error and nothing is returned. `texts` and `vectors` are
/// the embeddings of the paragraphs the centroid engine ranks (what [`pair_summary_texts`] named, embedded by Kotlin's embedder); empty
/// for a chain with no embedder. `engine`, when given, is the chain's model engine and answers first (the chain still judges its text
/// and falls through to the centroid, LexRank and Luhn engines when it is refused or fails); with none the chain has no model.
#[uniffi::export]
pub fn consolidate_pair_summaries(
    path: String,
    now: i64,
    limit: u32,
    texts: Vec<String>,
    vectors: Vec<Vec<f32>>,
    engine: Option<Arc<SummaryEngine>>,
) -> Result<ConsolidationBatch, FfiError> {
    let snapshot = snapshot_of(&path)?;
    let bank = bank_of(&snapshot);
    let chain = chain_over(texts, vectors)?;
    let chain = match &engine {
        Some(engine) => engine.into_chain(chain),
        None => chain,
    };
    let word_net = loaded_word_net();
    let lexicon = word_net.as_deref().map(|w| WordNetContrast::new(w));
    let mut nodes = Vec::new();
    for edge in pair_summary::pending(&bank)
        .into_iter()
        .take(limit as usize)
    {
        let node = pair_summary::summary_for(
            &bank,
            &edge,
            now,
            &chain,
            lexicon.as_ref().map(|l| l as &dyn ContrastLexicon),
        )
        .map_err(refused)?;
        nodes.push(json(&bank_node(&node).map_err(refused)?)?);
    }
    Ok(ConsolidationBatch {
        sections: Vec::new(),
        nodes,
        edges: Vec::new(),
    })
}

/// **Associations, pair summaries, the paragraphs to embed**: every text the centroid engine would embed for the oldest `limit` links that
/// lack a summary, in the order it asks for them, each once. Kotlin embeds these with the chain's embedder and passes the vectors to
/// [`consolidate_pair_summaries`]. The pass is run over stand-in vectors to find them: which requests the chain makes depends on the
/// bank and the size budget, never on what the engines answer.
#[uniffi::export]
pub fn pair_summary_texts(path: String, now: i64, limit: u32) -> Result<Vec<String>, FfiError> {
    let snapshot = snapshot_of(&path)?;
    let bank = bank_of(&snapshot);
    let seen: std::sync::Arc<std::sync::Mutex<Vec<String>>> = Default::default();
    let record = seen.clone();
    let chain = SummarizerChain::new().with_embedder(Box::new(move |wanted| {
        record
            .lock()
            .unwrap_or_else(|p| p.into_inner())
            .extend(wanted.iter().cloned());
        Ok(wanted.iter().map(|_| vec![1.0f32]).collect())
    }));
    let word_net = loaded_word_net();
    let lexicon = word_net.as_deref().map(|w| WordNetContrast::new(w));
    for edge in pair_summary::pending(&bank)
        .into_iter()
        .take(limit as usize)
    {
        pair_summary::summary_for(
            &bank,
            &edge,
            now,
            &chain,
            lexicon.as_ref().map(|l| l as &dyn ContrastLexicon),
        )
        .map_err(refused)?;
    }
    let found = seen.lock().unwrap_or_else(|p| p.into_inner()).clone();
    Ok(found)
}

/// What kind of fold a plan is.
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum FoldKind {
    /// A later memory that says both sides of a contrasting pair folds the pair with it: the engine's own wording.
    Bridge,
    /// Repeated actions of one frame fold into one memory with the varying arguments as slots: the engine's own text.
    Action,
    /// An ordinary cluster of similar memories: a clerk writes the wording (in Kotlin, if it needs a model).
    Cluster,
}

/// One condensation Kotlin may run next, in the order Kotlin tries them: bridges, then actions, then clusters.
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct FoldPlan {
    /// The kind of fold.
    pub kind: FoldKind,
    /// The memories folded, in the order the pass gives them (a bridge's first).
    pub member_ids: Vec<String>,
    /// The key a decline is recorded under (`MemoryWorkItem` ids sorted and joined).
    pub cluster_key: String,
    /// The version's text for a bridge or action fold (the engine chose it); empty for a cluster.
    pub text: String,
    /// What a bridge or action fold adds before it is fitted: the version and its `CondensedFrom` links; empty for a cluster.
    pub batch: ConsolidationBatch,
}

/// The fields of `MemoryConsolidationPolicy` the cluster search reads, as the app holds them.
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct CondensationPolicy {
    /// The weakest `SimilarTo` link that joins two memories.
    pub minimum_similarity_weight: f32,
    /// The batch size the newest-settles pass cuts to.
    pub condensation_batch_size: u32,
    /// By `MemoryNodeKind` name: a component of more than this many similar memories is offered. A kind not named never is.
    pub max_similar_per_kind: HashMap<String, u32>,
}

impl CondensationPolicy {
    fn to_policy(&self) -> Result<Policy, FfiError> {
        let max_similar_per_kind = self
            .max_similar_per_kind
            .iter()
            .map(|(name, &most)| {
                NodeKind::ALL
                    .into_iter()
                    .find(|kind| kind.name() == name)
                    .map(|kind| (kind, most as usize))
                    .ok_or_else(|| refused(format!("unknown memory kind {name}")))
            })
            .collect::<Result<Vec<_>, _>>()?;
        Ok(Policy {
            minimum_similarity_weight: self.minimum_similarity_weight,
            condensation_batch_size: self.condensation_batch_size as usize,
            max_similar_per_kind,
        })
    }
}

/// **Condensation cluster search**: the ordinary clusters (`condensationClusters`, under the caller's `policy`) as lists of memory ids, in the order Kotlin
/// offers them, largest first. With `newest_settles` only the clusters whose newest member settles its older members' differences are
/// offered, newest first (the pass before the ordinary one). The contrast lexicon is WordNet's when Kotlin loaded it (`load_word_net`),
/// as `MemoryContrast` reads it in Kotlin, and none otherwise. Kotlin keeps the packet: it fits the slice, drops the declined keys and builds
/// the instruction.
#[uniffi::export]
pub fn consolidate_condensation_clusters(
    path: String,
    protected_episode_ids: Vec<String>,
    project_id: Option<String>,
    newest_settles: bool,
    policy: CondensationPolicy,
) -> Result<Vec<Vec<String>>, FfiError> {
    let snapshot = snapshot_of(&path)?;
    let bank = bank_of(&snapshot);
    let policy = policy.to_policy()?;
    let protected: HashSet<String> = protected_episode_ids.into_iter().collect();
    let inputs = CondensationInputs::from_bank(&bank, &policy);
    let word_net = loaded_word_net();
    let lexicon = word_net.as_deref().map(|w| WordNetContrast::new(w));
    Ok(condensation_clusters(
        &inputs,
        &policy,
        &protected,
        project_id.as_deref(),
        newest_settles,
        lexicon.as_ref().map(|l| l as &dyn ContrastLexicon),
    )
    .map(|members| members.iter().map(|n| n.id.clone()).collect())
    .collect())
}

/// **Condensation**: the folds available when condensing `episode_id`: bridge folds, action folds, then the ordinary
/// clusters, largest first (`bridgeFolds`, `actionFolds`, `condensationClusters`, the default policy). `protected_episode_ids`
/// are the other unfinished entries' episodes (their memories are left alone); `project_id` scopes the pass.
#[uniffi::export]
pub fn consolidate_condensation_plans(
    path: String,
    episode_id: String,
    protected_episode_ids: Vec<String>,
    project_id: Option<String>,
    now: i64,
) -> Result<Vec<FoldPlan>, FfiError> {
    let snapshot = snapshot_of(&path)?;
    let bank = bank_of(&snapshot);
    let policy = Policy::default();
    let protected: HashSet<String> = protected_episode_ids.into_iter().collect();
    let sections = action_section_ids(&snapshot);
    let mut plans = Vec::new();
    for fold in bridge_folds(
        &bank,
        &policy,
        &episode_id,
        &protected,
        project_id.as_deref(),
    ) {
        let text = fold.bridge.text.clone();
        plans.push(FoldPlan {
            kind: FoldKind::Bridge,
            member_ids: fold.members.iter().map(|n| n.id.clone()).collect(),
            cluster_key: cluster_key(&fold.members),
            batch: batch_of_fold(&bridge_batch(&fold.members, &text, now))?,
            text,
        });
    }
    for fold in action_folds(
        &bank,
        &sections,
        &policy,
        &episode_id,
        &protected,
        project_id.as_deref(),
    ) {
        plans.push(FoldPlan {
            kind: FoldKind::Action,
            member_ids: fold.members.iter().map(|n| n.id.clone()).collect(),
            cluster_key: cluster_key(&fold.members),
            text: fold.plan.text.clone(),
            batch: batch_of_fold(&action_batch(&fold.plan, now))?,
        });
    }
    let inputs = CondensationInputs::from_bank(&bank, &policy);
    let word_net = loaded_word_net();
    let lexicon = word_net.as_deref().map(|w| WordNetContrast::new(w));
    for members in condensation_clusters(
        &inputs,
        &policy,
        &protected,
        project_id.as_deref(),
        false,
        lexicon.as_ref().map(|l| l as &dyn ContrastLexicon),
    ) {
        plans.push(FoldPlan {
            kind: FoldKind::Cluster,
            member_ids: members.iter().map(|n| n.id.clone()).collect(),
            cluster_key: cluster_key(&members),
            text: String::new(),
            batch: ConsolidationBatch::default(),
        });
    }
    Ok(plans)
}

/// **The size-budget fold**: `batch` (the single version a clerk or an engine fold wrote for `source_ids`) fitted to the
/// sources' size budget by weight (`MemoryRewrite.fit`: a memory never grows), with the detail it drops as a separate linked
/// memory, and the edges only the engine writes: the sources' divergence markers and attestations carried over, then
/// `Supersedes` from the version to every source. A batch of anything but one version is returned as it came.
/// The declines (a fitted claim that no longer restates its sources, a bridge that lost a side, an action that lost its frame)
/// read plan state Kotlin holds and stay Kotlin's.
#[uniffi::export]
pub fn consolidate_fit_condensation(
    path: String,
    source_ids: Vec<String>,
    batch: ConsolidationBatch,
) -> Result<ConsolidationBatch, FfiError> {
    let snapshot = snapshot_of(&path)?;
    let bank = bank_of(&snapshot);
    let decode_nodes = batch
        .nodes
        .iter()
        .map(|b| {
            serde_json::from_str::<aive_memory::bank::model::MemoryNode>(b)
                .map(|n| node_of(&n))
                .map_err(refused)
        })
        .collect::<Result<Vec<_>, _>>()?;
    let decode_edges = batch
        .edges
        .iter()
        .map(|b| {
            serde_json::from_str::<aive_memory::bank::model::MemoryEdge>(b)
                .map(|e| edge_of(&e))
                .map_err(refused)
        })
        .collect::<Result<Vec<_>, _>>()?;
    let [generalized] = decode_nodes.as_slice() else {
        return Ok(batch);
    };
    let weight = weigher(&bank, &source_ids);
    let fitted = fit_condensation(
        &bank,
        &source_ids,
        Batch {
            nodes: decode_nodes.clone(),
            edges: decode_edges,
        },
        &weight,
    );
    let mut out = fitted;
    out.edges
        .extend(condensation_engine_edges(&bank, &source_ids, generalized));
    batch_of_fold(&out)
}

#[cfg(test)]
mod tests {
    use super::*;
    use aive_memory::bank::model::{
        MemoryEdge, MemoryEpisode, MemoryEpisodeId, MemoryNode, MemoryNodeKind, MemoryRelationKind,
        MemoryStoreMutation,
    };

    fn episode(id: &str, at: i64) -> MemoryEpisode {
        MemoryEpisode {
            id: MemoryEpisodeId::new(id),
            source_session_id: "s".into(),
            project_id: Some("p".into()),
            workflow_run_id: None,
            workflow_definition_id: None,
            task_run_id: None,
            task_definition_id: None,
            role_id: None,
            user_prompt: "p".into(),
            chunks: Vec::new(),
            created_at_epoch_millis: at,
            occurred_at_epoch_millis: None,
        }
    }

    fn context(id: &str, text: &str, episode: &str, at: i64) -> MemoryNode {
        let mut n = MemoryNode::new(id, MemoryNodeKind::Context, text, at).unwrap();
        n.source_episode_ids = vec![MemoryEpisodeId::new(episode)];
        n
    }

    fn similar(id: &str, a: &str, b: &str, at: i64) -> MemoryEdge {
        let mut e = MemoryEdge::new(id, a, b, MemoryRelationKind::SimilarTo, at).unwrap();
        e.weight = 0.9;
        e
    }

    /// A bank with a contrasting pair (two ports), a triangle of similar memories and an episode each side of the pair.
    fn bank(dir: &tempfile::TempDir) -> String {
        let path = dir.path().join("bank.db");
        let store = SqlMemoryStore::open(&path, false).unwrap();
        let ports = [
            (
                "c1",
                "The service port is 8080 on the staging server.",
                "e1",
            ),
            (
                "c2",
                "The service port is 9090 on the staging server.",
                "e2",
            ),
        ];
        // More similar memories than a cluster of Context memories is allowed before it is offered (the policy's 8).
        let builds: Vec<(String, String, &str)> = (3..=11)
            .map(|i| {
                (
                    format!("c{i}"),
                    format!(
                        "Nightly builds run on the shared runner after midnight, remark {}.",
                        [
                            "alpha", "bravo", "charlie", "delta", "echo", "foxtrot", "golf",
                            "hotel", "india"
                        ][i - 3]
                    ),
                    if i % 2 == 0 { "e2" } else { "e1" },
                )
            })
            .collect();
        let mut nodes: Vec<MemoryNode> = ports
            .iter()
            .enumerate()
            .map(|(i, (id, t, e))| context(id, t, e, 10 + i as i64))
            .collect();
        nodes.extend(
            builds
                .iter()
                .enumerate()
                .map(|(i, (id, t, e))| context(id, t, e, 20 + i as i64)),
        );
        // A chain with one chord, so some members are linked more strongly than others.
        let mut edges: Vec<MemoryEdge> = (3..11)
            .map(|i| {
                similar(
                    &format!("s{i}"),
                    &format!("c{i}"),
                    &format!("c{}", i + 1),
                    30 + i as i64,
                )
            })
            .collect();
        edges.push(similar("s3-5", "c3", "c5", 50));
        assert!(store
            .commit(
                0,
                &MemoryStoreMutation {
                    episodes_to_add: vec![episode("e1", 100), episode("e2", 200)],
                    nodes_to_add: nodes,
                    edges_to_add: edges,
                    ..Default::default()
                },
            )
            .unwrap());
        path.to_string_lossy().into_owned()
    }

    fn item(id: &str, kind: &str, text: &str) -> ClerkItem {
        ClerkItem {
            id: id.into(),
            kind: kind.into(),
            text: text.into(),
            metadata: HashMap::new(),
        }
    }

    fn packet(stage: &str, items: Vec<ClerkItem>) -> ClerkPacket {
        ClerkPacket {
            queue_id: "q".into(),
            episode_id: "e1".into(),
            stage: stage.into(),
            packet_key: "k".into(),
            items,
            neighborhood: Vec::new(),
            instruction: String::new(),
        }
    }

    fn nodes_of(batch: &ConsolidationBatch) -> Vec<MemoryNode> {
        batch
            .nodes
            .iter()
            .map(|b| serde_json::from_str(b).unwrap())
            .collect()
    }

    #[test]
    fn every_clerk_answers_as_the_pass_does_and_what_it_writes_decodes_as_bank_records() {
        let text = "The build failed after the latest commit on the CI runner.";
        let section = |id: &str| item(id, "section", text);
        let node = |id: &str| item(id, "node:Context", text);
        let direct = |role, p: &ClerkPacket| {
            let packet = packet_of(p.clone()).unwrap();
            let r = match role {
                ClerkRole::Sectioner => sectioner(&packet),
                ClerkRole::SalienceFilter => salience_filter(&packet, 9, None),
                ClerkRole::NounTagger => tag_packet(&packet, Role::NounTagger, 9, None).unwrap(),
                ClerkRole::VerbTagger => tag_packet(&packet, Role::VerbTagger, 9, None).unwrap(),
                ClerkRole::PhraseSynthesizer => synthesize_phrases(&packet, 9).unwrap(),
                ClerkRole::SummarySynthesizer => summarize_packet(&packet, 9).unwrap(),
                ClerkRole::CategoryClassifier => classify_packet(&packet, 9, None).unwrap(),
                ClerkRole::AssociationLinker => link_packet(&packet, 9).unwrap(),
                ClerkRole::CondensationRewriter => condense_packet(&packet, 9, None).unwrap(),
            };
            batch_of_mutation(&r).unwrap()
        };
        let cases = [
            (
                ClerkRole::Sectioner,
                packet("Sectioning", vec![section("e1:0")]),
            ),
            (
                ClerkRole::SalienceFilter,
                packet("Salience", vec![section("s1")]),
            ),
            (ClerkRole::NounTagger, packet("Tags", vec![section("s1")])),
            (ClerkRole::VerbTagger, packet("Tags", vec![section("s1")])),
            (
                ClerkRole::PhraseSynthesizer,
                packet("Phrases", vec![section("s1")]),
            ),
            (
                ClerkRole::SummarySynthesizer,
                packet("Summaries", vec![node("a"), node("b")]),
            ),
            (
                ClerkRole::CategoryClassifier,
                packet("Categories", vec![node("a"), node("b")]),
            ),
            (
                ClerkRole::AssociationLinker,
                packet("Associations", vec![node("a"), node("b")]),
            ),
            (
                ClerkRole::CondensationRewriter,
                packet("Condensation", vec![node("a"), node("b")]),
            ),
        ];
        let mut written = 0;
        for (role, p) in cases {
            let got = consolidate_clerk(role, p.clone(), 9).unwrap();
            assert_eq!(got, direct(role, &p), "{role:?}");
            // Every body is a record the bank's codec reads back.
            nodes_of(&got);
            for e in &got.edges {
                serde_json::from_str::<MemoryEdge>(e).unwrap();
            }
            written += got.sections.len() + got.nodes.len() + got.edges.len();
        }
        assert!(written >= 6, "the clerks wrote only {written} records");
        assert!(matches!(
            consolidate_clerk(ClerkRole::Sectioner, packet("Nonsense", vec![]), 1),
            Err(FfiError::Memory { .. })
        ));
    }

    #[test]
    fn contrast_marks_the_two_ports_and_registers_the_variants_without_writing() {
        let dir = tempfile::tempdir().unwrap();
        let path = bank(&dir);
        let before = std::fs::read(&path).unwrap();
        let got = consolidate_contrast(path.clone(), "e2".into(), 500).unwrap();
        assert_eq!(
            std::fs::read(&path).unwrap(),
            before,
            "the bank was written"
        );
        let kinds: Vec<MemoryNodeKind> = nodes_of(&got).iter().map(|n| n.kind).collect();
        assert!(kinds.contains(&MemoryNodeKind::Frame), "{kinds:?}");
        assert_eq!(
            kinds
                .iter()
                .filter(|k| **k == MemoryNodeKind::Variant)
                .count(),
            2
        );
        let relations: Vec<MemoryRelationKind> = got
            .edges
            .iter()
            .map(|e| serde_json::from_str::<MemoryEdge>(e).unwrap().relation)
            .collect();
        assert!(relations.contains(&MemoryRelationKind::Diverges));
        assert!(relations.contains(&MemoryRelationKind::Attests));
        // The same batch the pass gives over the same snapshot.
        let snapshot = snapshot_of(&path).unwrap();
        let bank = bank_of(&snapshot);
        let want = variant::mutation_for(&bank, "e2", 500, &ActionIndex::none(), None);
        assert_eq!(got, batch_of_fold(&want).unwrap());
    }

    #[test]
    fn pair_summaries_cover_the_oldest_links_first_up_to_the_limit() {
        let dir = tempfile::tempdir().unwrap();
        let path = bank(&dir);
        let two =
            consolidate_pair_summaries(path.clone(), 600, 2, Vec::new(), Vec::new(), None).unwrap();
        let nodes = nodes_of(&two);
        assert_eq!(
            nodes
                .iter()
                .map(|n| n.id.value.as_str())
                .collect::<Vec<_>>(),
            vec!["pair:s3", "pair:s4"],
            "oldest first"
        );
        assert!(nodes.iter().all(|n| n.kind == MemoryNodeKind::PairSummary));
        assert_eq!(
            consolidate_pair_summaries(path.clone(), 600, 0, Vec::new(), Vec::new(), None).unwrap(),
            ConsolidationBatch::default()
        );
        // Every link has one to write: the chain's eight and the chord.
        assert_eq!(
            nodes_of(
                &consolidate_pair_summaries(path, 600, 99, Vec::new(), Vec::new(), None).unwrap()
            )
            .len(),
            9
        );
    }

    /// A bank with one link between two memories of several long paragraphs each, so the chain must choose paragraphs.
    fn long_pair_bank(dir: &tempfile::TempDir) -> String {
        let path = dir.path().join("long.db");
        let store = SqlMemoryStore::open(&path, false).unwrap();
        let body = |topic: &str| {
            (0..6)
                .map(|i| {
                    format!(
                        "The {topic} stage {i} reported that the runner finished step number {i} after {} seconds and nothing else changed.",
                        10 + i * 7
                    )
                })
                .collect::<Vec<_>>()
                .join("\n\n")
        };
        let mut a = context("a", &body("build"), "e1", 10);
        a.salience = 0.8;
        let b = context("b", &body("deploy"), "e1", 11);
        assert!(store
            .commit(
                0,
                &MemoryStoreMutation {
                    episodes_to_add: vec![episode("e1", 1)],
                    nodes_to_add: vec![a, b],
                    edges_to_add: vec![similar("l", "a", "b", 20)],
                    ..Default::default()
                },
            )
            .unwrap());
        path.to_string_lossy().into_owned()
    }

    /// Stand-in embeddings: a vector from the text's bytes, the same for the same text.
    fn vector_of(text: &str) -> Vec<f32> {
        (0..4u32)
            .map(|d| {
                let sum: u32 = text.bytes().map(|b| u32::from(b).wrapping_mul(d + 3)).sum();
                (sum % 2001) as f32 / 1000.0 - 1.0
            })
            .collect()
    }

    #[test]
    fn pair_summaries_run_the_centroid_engine_over_the_vectors_kotlin_supplies() {
        let dir = tempfile::tempdir().unwrap();
        let path = long_pair_bank(&dir);
        let texts = pair_summary_texts(path.clone(), 600, 8).unwrap();
        assert!(!texts.is_empty(), "two long memories need an engine");
        let unique: HashSet<&String> = texts.iter().collect();
        assert_eq!(unique.len(), texts.len(), "each text once");
        let vectors: Vec<Vec<f32>> = texts.iter().map(|t| vector_of(t)).collect();
        let with =
            consolidate_pair_summaries(path.clone(), 600, 8, texts.clone(), vectors.clone(), None)
                .unwrap();
        let summarizer = |batch: &ConsolidationBatch| {
            nodes_of(batch)[0]
                .metadata
                .get("summarizer")
                .cloned()
                .unwrap()
        };
        assert!(
            summarizer(&with).contains("centroid"),
            "{}",
            summarizer(&with)
        );
        // The same pass, built here from the library: the FFI adds nothing of its own.
        let snapshot = snapshot_of(&path).unwrap();
        let bank = bank_of(&snapshot);
        let lookup: HashMap<String, Vec<f32>> = texts.into_iter().zip(vectors.clone()).collect();
        let chain = SummarizerChain::new().with_embedder(Box::new(move |wanted| {
            Ok(wanted.iter().map(|t| lookup[t].clone()).collect())
        }));
        let edge = pair_summary::pending(&bank).remove(0);
        let direct = pair_summary::summary_for(&bank, &edge, 600, &chain, None).unwrap();
        let mut got = nodes_of(&with).remove(0);
        let mut want = bank_node(&direct).unwrap();
        for node in [&mut got, &mut want] {
            node.metadata.shift_remove("summaryMillis");
        }
        assert_eq!(got, want);
        // No vectors: the chain has no embedder, as in Kotlin, and LexRank answers.
        let without =
            consolidate_pair_summaries(path.clone(), 600, 8, Vec::new(), Vec::new(), None).unwrap();
        assert!(!summarizer(&without).contains("centroid"));
        // A text the vectors do not cover takes the embedder down, and the pass still answers.
        let short = consolidate_pair_summaries(
            path.clone(),
            600,
            8,
            vec!["something else".into()],
            vec![vec![1.0]],
            None,
        )
        .unwrap();
        assert!(!summarizer(&short).contains("centroid"));
        // Texts and vectors that do not pair up are refused.
        assert!(
            consolidate_pair_summaries(path, 600, 8, vec!["x".into()], Vec::new(), None).is_err()
        );
    }

    /// A model engine that answers with `text` (or fails, when it is `None`), counting its calls.
    struct Canned {
        text: Option<String>,
        calls: std::sync::atomic::AtomicUsize,
    }
    struct Fake(Arc<Canned>);
    impl aive_memory::consolidate::summary_chain::AbstractiveSummarizer for Fake {
        fn summarize(&self, _: &[String], _: usize, _: &str) -> Result<String, String> {
            self.0
                .calls
                .fetch_add(1, std::sync::atomic::Ordering::SeqCst);
            self.0
                .text
                .clone()
                .ok_or_else(|| "the model failed".to_string())
        }
    }

    #[test]
    fn pair_summaries_ask_the_model_engine_first_and_fall_through_when_it_fails() {
        let dir = tempfile::tempdir().unwrap();
        let path = long_pair_bank(&dir);
        let summarizer = |batch: &ConsolidationBatch| {
            nodes_of(batch)[0]
                .metadata
                .get("summarizer")
                .cloned()
                .unwrap()
        };
        let without =
            consolidate_pair_summaries(path.clone(), 600, 8, Vec::new(), Vec::new(), None).unwrap();
        assert!(
            !summarizer(&without).contains("model"),
            "{}",
            summarizer(&without)
        );
        // The first paragraph restates itself: it passes the chain's own checks as an abstractive answer.
        let snapshot = snapshot_of(&path).unwrap();
        let first = bank_of(&snapshot).nodes[0]
            .text
            .split("\n\n")
            .next()
            .unwrap()
            .to_string();
        let good = Arc::new(Canned {
            text: Some(first),
            calls: Default::default(),
        });
        let with = consolidate_pair_summaries(
            path.clone(),
            600,
            8,
            Vec::new(),
            Vec::new(),
            Some(SummaryEngine::over(Fake(good.clone()))),
        )
        .unwrap();
        assert!(
            good.calls.load(std::sync::atomic::Ordering::SeqCst) > 0,
            "the engine is asked"
        );
        let engines = summarizer(&with);
        assert!(engines.contains("model"), "{engines}");
        // An engine that fails is counted and the chain answers as it does without one.
        let bad = Arc::new(Canned {
            text: None,
            calls: Default::default(),
        });
        let fell = consolidate_pair_summaries(
            path,
            600,
            8,
            Vec::new(),
            Vec::new(),
            Some(SummaryEngine::over(Fake(bad.clone()))),
        )
        .unwrap();
        assert!(bad.calls.load(std::sync::atomic::Ordering::SeqCst) > 0);
        assert_eq!(summarizer(&fell), summarizer(&without));
    }

    /// The real epoch-8 Summary Synthesizer (merged fp16) through the FFI object, then as the pair-summary pass's model engine. Skips
    /// when `AIVE_SPECIALIST_DIR` (the extracted export) or `ORT_DYLIB_PATH` (ONNX Runtime 1.31 or newer) is not set.
    #[test]
    fn the_real_summary_synthesizer_loads_once_and_drives_the_pair_summary_pass() {
        let (Some(dir), Some(ort)) = (
            std::env::var_os("AIVE_SPECIALIST_DIR"),
            std::env::var_os("ORT_DYLIB_PATH"),
        ) else {
            eprintln!("skipped: AIVE_SPECIALIST_DIR or ORT_DYLIB_PATH is not set");
            return;
        };
        let (dir, ort) = (
            dir.to_string_lossy().into_owned(),
            ort.to_string_lossy().into_owned(),
        );
        // A library that is not there is an error, not a panic, and a directory with no model is one too.
        assert!(matches!(
            SummaryEngine::load(dir.clone(), "/nonexistent/libonnxruntime.so".into()),
            Err(FfiError::Memory { .. })
        ));
        let engine = SummaryEngine::load(dir.clone(), ort.clone()).expect("the export loads");
        let t = std::time::Instant::now();
        let summary = engine
            .summarize(vec![
                "Requested postgresql.".into(),
                "Caught connection timeout on port 5432.".into(),
            ])
            .expect("the model answers in its schema");
        eprintln!("summary {summary:?} in {:?}", t.elapsed());
        assert_eq!(
            summary,
            "Setup postgresql, hit connection timeout on port 5432."
        );
        // The same object serves the pass; the model is not loaded again.
        let dir_b = tempfile::tempdir().unwrap();
        let path = long_pair_bank(&dir_b);
        let batch =
            consolidate_pair_summaries(path, 600, 8, Vec::new(), Vec::new(), Some(engine.clone()))
                .unwrap();
        let nodes = nodes_of(&batch);
        assert!(!nodes.is_empty());
        for node in &nodes {
            eprintln!(
                "pair {:?} by {:?}",
                node.text,
                node.metadata.get("summarizer")
            );
        }
        assert!(
            SummaryEngine::load("/nonexistent".into(), ort).is_err(),
            "no model.onnx there"
        );
    }

    #[test]
    fn the_cluster_search_gives_the_ids_the_pass_gives_with_the_lexicon_kotlin_loaded() {
        let dir = tempfile::tempdir().unwrap();
        let path = bank(&dir);
        let bank = bank_of(&snapshot_of(&path).unwrap());
        let policy = Policy::default();
        let inputs = CondensationInputs::from_bank(&bank, &policy);
        let word_net = loaded_word_net();
        let lexicon = word_net.as_deref().map(|w| WordNetContrast::new(w));
        for settles in [false, true] {
            let direct: Vec<Vec<String>> = condensation_clusters(
                &inputs,
                &policy,
                &HashSet::new(),
                Some("p"),
                settles,
                lexicon.as_ref().map(|l| l as &dyn ContrastLexicon),
            )
            .map(|m| m.iter().map(|n| n.id.clone()).collect())
            .collect();
            let got = consolidate_condensation_clusters(
                path.clone(),
                vec![],
                Some("p".into()),
                settles,
                default_policy(),
            )
            .unwrap();
            assert_eq!(got, direct, "newest_settles = {settles}");
        }
        assert_eq!(
            consolidate_condensation_clusters(
                path.clone(),
                vec![],
                Some("p".into()),
                false,
                default_policy()
            )
            .unwrap()
            .len(),
            1
        );
        // Every episode protected: nothing to offer.
        let protected = bank.episodes.iter().map(|e| e.id.clone()).collect();
        assert!(consolidate_condensation_clusters(
            path.clone(),
            protected,
            Some("p".into()),
            false,
            default_policy()
        )
        .unwrap()
        .is_empty());
        // The threshold is the caller's: a kind allowed fewer similar memories is offered, one allowed more is not.
        let offered = |most: u32| {
            let mut policy = default_policy();
            policy.max_similar_per_kind = HashMap::from([("Context".to_owned(), most)]);
            consolidate_condensation_clusters(path.clone(), vec![], Some("p".into()), false, policy)
                .unwrap()
                .len()
        };
        assert_eq!(offered(2), 1);
        assert_eq!(offered(1_000), 0);
    }

    fn default_policy() -> CondensationPolicy {
        let policy = Policy::default();
        CondensationPolicy {
            minimum_similarity_weight: policy.minimum_similarity_weight,
            condensation_batch_size: policy.condensation_batch_size as u32,
            max_similar_per_kind: policy
                .max_similar_per_kind
                .iter()
                .map(|(kind, most)| (kind.name().to_owned(), *most as u32))
                .collect(),
        }
    }

    #[test]
    fn condensation_plans_offer_the_clusters_and_fit_writes_a_version_that_does_not_grow() {
        let dir = tempfile::tempdir().unwrap();
        let path = bank(&dir);
        let plans = consolidate_condensation_plans(
            path.clone(),
            "e1".into(),
            vec![],
            Some("p".into()),
            700,
        )
        .unwrap();
        let cluster = plans
            .iter()
            .find(|p| p.kind == FoldKind::Cluster)
            .unwrap_or_else(|| panic!("no cluster in {plans:?}"));
        let members = cluster.member_ids.clone();
        assert_eq!(members.len(), 3, "the batch size");
        let mut sorted = members.clone();
        sorted.sort();
        assert_eq!(cluster.cluster_key, sorted.join("|"));
        // Whatever the pass offers over this snapshot, the call offers.
        let bank = bank_of(&snapshot_of(&path).unwrap());
        let policy = Policy::default();
        let inputs = CondensationInputs::from_bank(&bank, &policy);
        let direct: Vec<Vec<String>> =
            condensation_clusters(&inputs, &policy, &HashSet::new(), Some("p"), false, None)
                .map(|m| m.iter().map(|n| n.id.clone()).collect())
                .collect();
        assert_eq!(direct, vec![members.clone()]);
        assert!(cluster.batch.nodes.is_empty() && cluster.text.is_empty());

        // A clerk's version of the cluster, longer than its sources allow: the fit shortens it, never grows it.
        let long = "Nightly builds run on the shared runner after midnight. ".repeat(12);
        let mut version = MemoryNode::new("v", MemoryNodeKind::Context, long.trim(), 700).unwrap();
        version.source_episode_ids = vec![MemoryEpisodeId::new("e1")];
        let batch = ConsolidationBatch {
            sections: vec![],
            nodes: vec![json(&version).unwrap()],
            edges: vec![],
        };
        let fitted =
            consolidate_fit_condensation(path.clone(), members.clone(), batch.clone()).unwrap();
        let out = nodes_of(&fitted);
        assert_eq!(out[0].id.value, "v");
        assert!(
            out[0].text.chars().count() < long.chars().count(),
            "the version grew or kept its length"
        );
        assert!(
            out[0].metadata.contains_key("originalSize"),
            "{:?}",
            out[0].metadata
        );
        let supersedes = fitted
            .edges
            .iter()
            .map(|e| serde_json::from_str::<MemoryEdge>(e).unwrap())
            .filter(|e| e.relation == MemoryRelationKind::Supersedes)
            .count();
        assert_eq!(supersedes, 3, "one Supersedes link to each source");
        // Anything but one version comes back as it came.
        let none = ConsolidationBatch::default();
        assert_eq!(
            consolidate_fit_condensation(path, members, none.clone()).unwrap(),
            none
        );
    }

    #[test]
    fn a_missing_or_foreign_bank_is_refused() {
        let missing = std::env::temp_dir().join("aive-ffi-consolidate-missing.db");
        let _ = std::fs::remove_file(&missing);
        let p = missing.to_string_lossy().into_owned();
        assert!(matches!(
            consolidate_contrast(p.clone(), "e".into(), 1),
            Err(FfiError::Memory { .. })
        ));
        assert!(matches!(
            consolidate_pair_summaries(p.clone(), 1, 1, Vec::new(), Vec::new(), None),
            Err(FfiError::Memory { .. })
        ));
        assert!(!missing.exists());
    }
}
