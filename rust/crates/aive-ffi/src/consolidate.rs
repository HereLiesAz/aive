//! The consolidation passes across the boundary, slice 5 of `docs/RUST-MEMORY-SWITCHOVER.md`: one entry point per pass family.
//!
//! Each is a pure function. The bank is read through a **read-only connection opened for the call** (the same rule slice 1's
//! recall follows until slice 4 gives Rust the connection), the pass runs over that snapshot, and the add-only result comes
//! back as the bank's own JSON record bodies (`ConsolidationBatch`), which Kotlin decodes with the store's codec and commits
//! through the store it still holds, under its own revision check. **Rust writes nothing here**: a commit that raced another
//! writer is Kotlin's to retry, exactly as it is today.
//!
//! The built-in clerks are only here ([`consolidate_clerk`]); the model-backed ones are Kotlin's. Kotlin's queue builds the packet and
//! chooses the clerk, and nothing here calls back. Consolidation itself ([`consolidate_similar`]) is only here too.

use crate::memory::{language, loaded_word_net};
use crate::FfiError;
use aive_memory::bank::model::{MemoryError, MemorySnapshot};
use aive_memory::bank::store::SqlMemoryStore;
use aive_memory::consolidate::action::{action_sections, ActionIndex, Section as ActionSection};
use aive_memory::consolidate::adapter::{bank_edge, bank_node, bank_of, mutation_of};
use aive_memory::consolidate::alike::alike;
use aive_memory::consolidate::analyzer::Analyzer;
use aive_memory::consolidate::clerks::{
    classify_packet, summarize_packet, ClerkError, MutationBatch, Role, Stage, WorkItem, WorkPacket,
};
use aive_memory::consolidate::consolidation::{self, Vectors};
use aive_memory::consolidate::contrast::ContrastLexicon;
use aive_memory::consolidate::model::{Bank, Batch, Policy};
use aive_memory::consolidate::names::Reading;
use aive_memory::consolidate::text_clerks::{
    salience_filter, sectioner, synthesize_phrases, tag_packet,
};
use aive_memory::consolidate::variant;
use aive_memory::consolidate::wordnet::WordNetContrast;
use std::collections::{BTreeMap, HashMap, HashSet};
use std::path::Path;

/// A memory's metadata key for the workflow whose session it came from (Kotlin `PRODUCED_BY_WORKFLOW`).
const PRODUCED_BY_WORKFLOW: &str = "producedByWorkflow";

/// What a pass adds, as the JSON bodies of the bank's own records (`MemorySection`, `MemoryNode`, `MemoryEdge`: the codec the
/// SQLite file and `SettingsMemoryStore.defaultJson` share). Add-only: nothing is changed in place, deleted or deduplicated.
#[derive(Clone, Debug, Default, PartialEq, Eq, uniffi::Record)]
pub struct ConsolidationBatch {
    /// `MemorySection` bodies.
    pub sections: Vec<String>,
    /// `MemoryNode` bodies.
    pub nodes: Vec<String>,
    /// `MemoryEdge` bodies.
    pub edges: Vec<String>,
}

/// Which clerk runs (Kotlin `MemoryMicroAgentRole`).
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum ClerkRole {
    /// Cuts the chat into sections; together they are the chat.
    Sectioner,
    /// Makes every section a memory and scores how it stands out.
    SalienceFilter,
    /// Tags of the names and noun phrases the chat uses.
    NounTagger,
    /// Tags of the verbs the chat uses.
    VerbTagger,
    /// A verb and what the chat says it of.
    PhraseSynthesizer,
    /// Summaries made of the text they summarize.
    SummarySynthesizer,
    /// Groups summaries by a word they share.
    CategoryClassifier,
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
        "Consolidation" => Stage::Consolidation,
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

/// **Clerks** (the sectioning, salience, tag, phrase, summary and category stages): the built-in clerk
/// `role` over `packet`, at `now`. No bank is read. The taggers and the category clerk need [`crate::memory::load_word_net`] and
/// [`crate::memory::load_pos_tagger`]; without them they are an error. So is a node or edge the bank would refuse.
#[uniffi::export]
pub fn consolidate_clerk(
    role: ClerkRole,
    packet: ClerkPacket,
    now: i64,
) -> Result<ConsolidationBatch, FfiError> {
    let packet = packet_of(packet)?;
    let clerk = |r: Result<MutationBatch, ClerkError>| r.map_err(refused);
    let reading = |run: &dyn Fn(&Analyzer<'_>) -> Result<MutationBatch, ClerkError>| {
        let (word_net, tagger) = language()?;
        clerk(run(&Analyzer {
            word_net: word_net.as_ref(),
            tagger: tagger.as_ref(),
        }))
    };
    let batch = match role {
        ClerkRole::Sectioner => sectioner(&packet),
        ClerkRole::SalienceFilter => salience_filter(&packet, now),
        ClerkRole::NounTagger => reading(&|a| tag_packet(&packet, Role::NounTagger, now, a))?,
        ClerkRole::VerbTagger => reading(&|a| tag_packet(&packet, Role::VerbTagger, now, a))?,
        ClerkRole::PhraseSynthesizer => reading(&|a| synthesize_phrases(&packet, now, a))?,
        ClerkRole::SummarySynthesizer => clerk(summarize_packet(&packet, now))?,
        ClerkRole::CategoryClassifier => reading(&|a| classify_packet(&packet, now, a))?,
    };
    batch_of_mutation(&batch)
}

/// **Contrast and variants**: the divergence markers and the variant register for the memories of the finished episode
/// `episode_id` (`MemoryVariantRegister.mutationFor`). Writing it twice is a no-op, since every id derives from content, so
/// a lost race costs nothing.
/// One paragraph-level block of a text, as the text writes it.
#[derive(uniffi::Record, Debug, Clone, PartialEq)]
pub struct TextBlock {
    /// A heading with nothing under it; any other heading is in the block it is over.
    pub heading: bool,
    pub text: String,
}

/// The blocks of `text`, in order: what the sectioner cuts between.
#[uniffi::export]
pub fn text_blocks(text: String) -> Vec<TextBlock> {
    let blocks = aive_memory::consolidate::section::typed_blocks(&text);
    blocks
        .into_iter()
        .map(|b| TextBlock {
            heading: b.kind == aive_memory::consolidate::section::BlockType::Heading,
            text: b.text,
        })
        .collect()
}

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

/// **Contrast across a merge**: the divergence markers and the variant register between the lineages a workflow was made from. `paths` are the
/// banks of its view, and `sides` the workflows of each parent's lineage (a common ancestor is on every side): a memory is compared with
/// those that came from another side only. Nothing is written.
#[uniffi::export]
pub fn consolidate_merge_contrast(
    paths: Vec<String>,
    sides: Vec<Vec<String>>,
    now: i64,
) -> Result<ConsolidationBatch, FfiError> {
    let mut merged = Bank::default();
    let mut actions = HashSet::new();
    let (mut nodes, mut edges, mut episodes) = (HashSet::new(), HashSet::new(), HashSet::new());
    for path in &paths {
        let snapshot = snapshot_of(path)?;
        actions.extend(action_section_ids(&snapshot));
        let bank = bank_of(&snapshot);
        merged.nodes.extend(
            bank.nodes
                .into_iter()
                .filter(|n| nodes.insert(n.id.clone())),
        );
        merged.edges.extend(
            bank.edges
                .into_iter()
                .filter(|e| edges.insert(e.id.clone())),
        );
        merged.episodes.extend(
            bank.episodes
                .into_iter()
                .filter(|e| episodes.insert(e.id.clone())),
        );
    }
    let members: Vec<HashSet<String>> = sides
        .iter()
        .map(|side| {
            merged
                .nodes
                .iter()
                .filter(|n| {
                    n.metadata
                        .get(PRODUCED_BY_WORKFLOW)
                        .is_some_and(|w| side.contains(w))
                })
                .map(|n| n.id.clone())
                .collect()
        })
        .collect();
    let index = ActionIndex::of(&merged, actions);
    let word_net = loaded_word_net();
    let lexicon = word_net.as_deref().map(|w| WordNetContrast::new(w));
    batch_of_fold(&variant::merge_mutation_for(
        &merged,
        &members,
        now,
        &index,
        lexicon.as_ref().map(|l| l as &dyn ContrastLexicon),
    ))
}

/// The fields of `MemoryConsolidationPolicy` consolidation reads, as the app holds them.
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct ConsolidationPolicy {
    /// The weakest `SimilarTo` link that joins two memories.
    pub minimum_similarity_weight: f32,
}

/// What [`consolidate_similar`] made, and the texts it has no vector for.
#[derive(Clone, Debug, Default, PartialEq, uniffi::Record)]
pub struct SimilarConsolidated {
    pub batch: ConsolidationBatch,
    /// Embed these and call again with them as well: until none is wanted, `batch` is not final.
    pub wanted: Vec<String>,
}

/// **Consolidation**: memories the bank's saved vectors and the graphs put together become one that says what they said, in their place in the graph; the
/// members stay as they are, linked from it ([`consolidation`]). `protected_episode_ids` are the other unfinished entries' episodes (their
/// memories are left alone); `project_id` scopes the pass. `vectors` are those of `texts`, in the vector model's space; without a model
/// (`by_vectors` false) the first way of saying two in one is taken. Before [`crate::memory::load_word_net`] and
/// [`crate::memory::load_pos_tagger`] only sentences that share words are made one.
#[uniffi::export]
#[allow(clippy::too_many_arguments)]
pub fn consolidate_similar(
    path: String,
    protected_episode_ids: Vec<String>,
    project_id: Option<String>,
    policy: ConsolidationPolicy,
    now: i64,
    by_vectors: bool,
    texts: Vec<String>,
    vectors: Vec<Vec<f32>>,
) -> Result<SimilarConsolidated, FfiError> {
    if texts.len() != vectors.len() {
        return Err(refused(format!(
            "{} texts but {} vectors",
            texts.len(),
            vectors.len()
        )));
    }
    let store = SqlMemoryStore::open_read_only(Path::new(&path), true).map_err(refused)?;
    let mut bank = bank_of(&store.read().map_err(refused)?);
    let found = alike(&store, &bank).map_err(refused)?;
    bank.edges.extend(found);
    let protected: HashSet<String> = protected_episode_ids.into_iter().collect();
    let vectors = if by_vectors {
        Vectors::new(texts.into_iter().zip(vectors).collect())
    } else {
        Vectors::default()
    };
    let language = language().ok();
    let batch = consolidation::consolidate(
        &bank,
        &Policy {
            minimum_similarity_weight: policy.minimum_similarity_weight,
        },
        &protected,
        project_id.as_deref(),
        now,
        language.as_ref().map(|(word_net, tagger)| Reading {
            tagger: tagger.as_ref(),
            word_net: word_net.as_ref(),
        }),
        &vectors,
    );
    Ok(SimilarConsolidated {
        batch: batch_of_fold(&batch)?,
        wanted: vectors.wanted(),
    })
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
    fn what_every_clerk_writes_decodes_as_bank_records() {
        let resource = |name: &str| {
            let root = concat!(env!("CARGO_MANIFEST_DIR"), "/../../..");
            std::fs::read(format!(
                "{root}/shared/src/commonMain/composeResources/files/{name}"
            ))
            .unwrap()
        };
        crate::memory::load_word_net(resource("aive-wordnet-v1.txt.gz")).unwrap();
        crate::memory::load_pos_tagger(resource("aive-pos-tagger-v1.txt.gz")).unwrap();
        let text = "The build failed after the latest commit on the CI runner.";
        let section = |id: &str| item(id, "section", text);
        let node = |id: &str| item(id, "node:Context", text);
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
        ];
        let mut written = 0;
        for (role, p) in cases {
            let got = consolidate_clerk(role, p.clone(), 9).unwrap();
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

    fn default_policy() -> ConsolidationPolicy {
        ConsolidationPolicy {
            minimum_similarity_weight: Policy::default().minimum_similarity_weight,
        }
    }

    #[test]
    fn similar_memories_are_consolidated_into_one_made_from_all_of_them_without_writing() {
        let dir = tempfile::tempdir().unwrap();
        let path = bank(&dir);
        let before = std::fs::read(&path).unwrap();
        let of = |protected: Vec<String>, project: Option<String>| {
            consolidate_similar(
                path.clone(),
                protected,
                project,
                default_policy(),
                700,
                false,
                vec![],
                vec![],
            )
            .unwrap()
            .batch
        };
        let got = of(vec![], Some("p".into()));
        assert_eq!(std::fs::read(&path).unwrap(), before, "nothing is written");
        let nodes = nodes_of(&got);
        let edges: Vec<MemoryEdge> = got
            .edges
            .iter()
            .map(|e| serde_json::from_str(e).unwrap())
            .collect();
        let mut members: Vec<String> = edges
            .iter()
            .filter(|e| e.relation == MemoryRelationKind::ConsolidatedFrom)
            .map(|e| e.to.value.clone())
            .collect();
        members.sort();
        let mut builds: Vec<String> = (3..=11).map(|i| format!("c{i}")).collect();
        builds.sort();
        assert_eq!(members, builds, "every member, once");
        assert!(nodes.iter().all(|n| n.text.contains("Nightly builds run")));
        // Another project's memories, and those of an episode still being worked on, are left alone.
        assert_eq!(
            of(vec![], Some("other".into())),
            ConsolidationBatch::default()
        );
        assert_eq!(
            of(vec!["e1".into(), "e2".into()], Some("p".into())),
            ConsolidationBatch::default()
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
        assert!(!missing.exists());
    }
}
