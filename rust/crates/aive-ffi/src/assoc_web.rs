//! The bounded associators and the Memory Web across the boundary (`docs/RUST-MEMORY-SWITCHOVER.md`, slice 5 and the web).
//!
//! The two associators are pure: the bank is read through a **read-only connection opened for the call**, the rule runs over that
//! snapshot, and the new edges come back as the bank's own JSON bodies for Kotlin to commit under its own revision check (Rust writes
//! nothing). A commit that raced another writer is Kotlin's to retry, as it is today. The lexical associator is the rule-based
//! lexicon's (Kotlin passes the native call only when it holds that lexicon); the programmatic one reads the episode table, which holds
//! ids, scopes and times and no memory.
//!
//! The Memory Web is [`web_graph`] (the lineage's banks merged as Kotlin's `LineageMemoryStore.read` merges them, the habits, sequences
//! and procedures Kotlin hands over, and an optional top-K that builds only the largest nodes and the edges among them) and
//! [`web_layout`] (the force layout over a graph's ids, sizes and links). A limited web's titles are unique among the kept nodes only.
//! The hive reads the whole graph, the graph the world draws and the notes in one call ([`web_hive`]), and the Obsidian export every note's
//! markdown in one ([`web_note_files`]): one crossing per rebuild, not one per node.
//!
//! Oracles: `MemoryLexicalAssociator` (Kotlin, kept); the Java goldens `jvm_programmatic_parity.rs` and `jvm_web_parity.rs` (`MemoryWeb.graph`, `.notes`,
//! `.markdown`, `spatialMemoryGraph`, `MemoryWebLayout.layout`: the Kotlin is removed, the goldens are frozen).

use crate::FfiError;
use aive_memory::bank::model::{MemoryEdge, MemoryEpisode, MemorySnapshot};
use aive_memory::bank::store::SqlMemoryStore;
use aive_memory::bridge;
use aive_memory::consolidate::adapter::{bank_edge, edge_of, node_of};
use aive_memory::consolidate::lexical_assoc::lexical_association_candidates;
use aive_memory::consolidate::model::Edge;
use aive_memory::consolidate::programmatic_assoc::{
    programmatic_association_candidates, EpisodeScope,
};
use aive_memory::pin;
use aive_memory::web::{self, WebHabit, WebProcedure, WebSequence, WebSource};
use aive_memory::web_layout;
use std::collections::HashSet;
use std::path::Path;

fn refused(e: impl std::fmt::Display) -> FfiError {
    FfiError::Memory {
        reason: e.to_string(),
    }
}

fn snapshot_of(path: &str) -> Result<MemorySnapshot, FfiError> {
    SqlMemoryStore::open_read_only(Path::new(path), true)
        .and_then(|store| store.read())
        .map_err(refused)
}

fn bodies(edges: &[Edge]) -> Result<Vec<String>, FfiError> {
    edges
        .iter()
        .map(|e| {
            bank_edge(e)
                .map_err(refused)
                .and_then(|e: MemoryEdge| serde_json::to_string(&e).map_err(refused))
        })
        .collect()
}

/// The edges the lexical associator would add to the bank at `path`, at most `limit` (`MemoryLexicalAssociator`'s candidates under the
/// rule-based lexicon), as `MemoryEdge` bodies in Kotlin's order. Nothing is written.
#[uniffi::export]
pub fn associate_lexical(path: String, now: i64, limit: u32) -> Result<Vec<String>, FfiError> {
    let snapshot = snapshot_of(&path)?;
    let nodes: Vec<_> = snapshot.nodes.iter().map(|n| node_of(n)).collect();
    let edges: Vec<_> = snapshot.edges.iter().map(|e| edge_of(e)).collect();
    bodies(&lexical_association_candidates(
        &nodes,
        &edges,
        now,
        limit as usize,
    ))
}

fn scope_of(episode: &MemoryEpisode) -> EpisodeScope {
    EpisodeScope {
        id: episode.id.value.clone(),
        source_session_id: episode.source_session_id.clone(),
        project_id: episode.project_id.clone(),
        workflow_run_id: episode.workflow_run_id.clone(),
        workflow_definition_id: episode.workflow_definition_id.clone(),
        task_run_id: episode.task_run_id.clone(),
        task_definition_id: episode.task_definition_id.clone(),
        role_id: episode.role_id.clone(),
        created_at: episode.created_at_epoch_millis,
        occurred_at: episode.occurred_at_epoch_millis,
    }
}

/// The edges the programmatic associator would add to the bank at `path`, at most `limit` (`overlap_only` is the consolidation-overlap rule
/// alone, which the pass's own edges can feed), as `MemoryEdge` bodies in Kotlin's order. Nothing is written.
#[uniffi::export]
pub fn associate_programmatic(
    path: String,
    now: i64,
    limit: u32,
    overlap_only: bool,
) -> Result<Vec<String>, FfiError> {
    let snapshot = snapshot_of(&path)?;
    let nodes: Vec<_> = snapshot.nodes.iter().map(|n| node_of(n)).collect();
    let edges: Vec<_> = snapshot.edges.iter().map(|e| edge_of(e)).collect();
    let episodes: Vec<_> = snapshot.episodes.iter().map(|e| scope_of(e)).collect();
    bodies(&programmatic_association_candidates(
        &nodes,
        &episodes,
        &edges,
        now,
        limit as usize,
        overlap_only,
    ))
}

/// One node of the Memory Web (Kotlin `WebNode`); `group` is `WebGroup.name`.
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct WebNodeRecord {
    pub id: String,
    pub group: String,
    pub kind: String,
    pub title: String,
    pub text: String,
    pub size: f32,
    pub created_at: i64,
    pub sources: Vec<String>,
}

/// One link of the Memory Web (Kotlin `WebEdge`).
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct WebEdgeRecord {
    pub from: String,
    pub to: String,
    pub relation: String,
    pub weight: f32,
    pub summary: Option<String>,
}

/// The fields of a formed habit the web reads (`strength` is `HabitStrength.name`).
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct WebHabitRecord {
    pub executor_kind: String,
    pub operation: String,
    pub uses: i32,
    pub completed_uses: i32,
    pub failed_uses: i32,
    pub verified_uses: i32,
    pub verified_uses_before_decline: i32,
    pub rejected_uses: i32,
    pub first_used_at: i64,
    pub strength: String,
}

/// The fields of a formed sequence the web reads.
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct WebSequenceRecord {
    pub operations: Vec<String>,
    pub runs: i32,
    pub clean_runs: i32,
    pub last_seen_at: i64,
}

/// The fields of a procedure definition the web reads; `source_episode_ids` in the set's own order.
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct WebProcedureRecord {
    pub workflow_id: String,
    pub name: String,
    pub version: i32,
    pub summary: String,
    pub created_at: i64,
    pub source_episode_ids: Vec<String>,
}

/// What the web reads, made from the lineage's files and the records Kotlin hands over: the banks merged as `LineageMemoryStore.read` merges
/// them (distinct by id, own bank first).
struct WebInputs {
    snapshot: MemorySnapshot,
    habits: Vec<WebHabit>,
    sequences: Vec<WebSequence>,
    procedures: Vec<WebProcedure>,
}

impl WebInputs {
    fn read(
        paths: &[String],
        habits: Vec<WebHabitRecord>,
        sequences: Vec<WebSequenceRecord>,
        procedures: Vec<WebProcedureRecord>,
    ) -> Result<Self, FfiError> {
        let mut merged = MemorySnapshot::default();
        let (mut e, mut s, mut n, mut l) = (
            HashSet::new(),
            HashSet::new(),
            HashSet::new(),
            HashSet::new(),
        );
        for (i, path) in paths.iter().enumerate() {
            let part = snapshot_of(path)?;
            if i == 0 {
                merged.revision = part.revision;
            }
            merged.episodes.extend(
                part.episodes
                    .iter()
                    .filter(|x| e.insert(x.id.clone()))
                    .cloned(),
            );
            merged.sections.extend(
                part.sections
                    .iter()
                    .filter(|x| s.insert(x.id.clone()))
                    .cloned(),
            );
            merged.nodes.extend(
                part.nodes
                    .iter()
                    .filter(|x| n.insert(x.id.clone()))
                    .cloned(),
            );
            merged.edges.extend(
                part.edges
                    .iter()
                    .filter(|x| l.insert(x.id.clone()))
                    .cloned(),
            );
        }
        Ok(Self {
            snapshot: merged,
            habits: habits
                .into_iter()
                .map(|h| WebHabit {
                    executor_kind: h.executor_kind,
                    operation: h.operation,
                    uses: h.uses,
                    completed_uses: h.completed_uses,
                    failed_uses: h.failed_uses,
                    verified_uses: h.verified_uses,
                    verified_uses_before_decline: h.verified_uses_before_decline,
                    rejected_uses: h.rejected_uses,
                    first_used_at: h.first_used_at,
                    strength: h.strength,
                })
                .collect(),
            sequences: sequences
                .into_iter()
                .map(|q| WebSequence {
                    operations: q.operations,
                    runs: q.runs,
                    clean_runs: q.clean_runs,
                    last_seen_at: q.last_seen_at,
                })
                .collect(),
            procedures: procedures
                .into_iter()
                .map(|p| WebProcedure {
                    workflow_id: p.workflow_id,
                    name: p.name,
                    version: p.version,
                    summary: p.summary,
                    created_at: p.created_at,
                    source_episode_ids: p.source_episode_ids,
                })
                .collect(),
        })
    }

    fn source(&self) -> WebSource<'_> {
        WebSource {
            snapshot: &self.snapshot,
            habits: &self.habits,
            sequences: &self.sequences,
            procedures: &self.procedures,
        }
    }
}

fn graph_record(graph: web::WebGraph) -> WebGraphRecord {
    WebGraphRecord {
        nodes: graph
            .nodes
            .into_iter()
            .map(|n| WebNodeRecord {
                id: n.id,
                group: n.group.name().to_string(),
                kind: n.kind,
                title: n.title,
                text: n.text,
                size: n.size,
                created_at: n.created_at,
                sources: n.sources,
            })
            .collect(),
        edges: graph
            .edges
            .into_iter()
            .map(|e| WebEdgeRecord {
                from: e.from,
                to: e.to,
                relation: e.relation,
                weight: e.weight,
                summary: e.summary,
            })
            .collect(),
    }
}

fn link_records(links: Vec<web::WebLink>) -> Vec<WebLinkRecord> {
    links
        .into_iter()
        .map(|l| WebLinkRecord {
            target: l.target,
            title: l.title,
            relation: l.relation,
            weight: l.weight,
            summary: l.summary,
        })
        .collect()
}

/// The Memory Web (Kotlin `MemoryWeb.graph`) of the lineage whose banks' files are `paths` (own bank first), the banks merged as
/// `LineageMemoryStore.read` merges them (distinct by id, own bank first). With `limit` it is `spatialMemoryGraph(MemoryWeb.graph(source))`
/// built without the rest: only the `limit` largest nodes and the edges among them.
#[uniffi::export]
pub fn web_graph(
    paths: Vec<String>,
    habits: Vec<WebHabitRecord>,
    sequences: Vec<WebSequenceRecord>,
    procedures: Vec<WebProcedureRecord>,
    limit: Option<u32>,
) -> Result<WebGraphRecord, FfiError> {
    let inputs = WebInputs::read(&paths, habits, sequences, procedures)?;
    Ok(graph_record(web::graph(
        &inputs.source(),
        limit.map(|k| k as usize),
    )))
}

/// What the hive reads of the Memory Web, made in one call: the whole graph (every node, for its notes and the bursts), the graph the world
/// draws (`spatialMemoryGraph`: the `limit` largest nodes and the edges among them) and the notes (`MemoryWeb.notes`), one per node of `graph`,
/// in its order.
#[uniffi::export]
pub fn web_hive(
    paths: Vec<String>,
    habits: Vec<WebHabitRecord>,
    sequences: Vec<WebSequenceRecord>,
    procedures: Vec<WebProcedureRecord>,
    limit: u32,
) -> Result<WebHiveRecord, FfiError> {
    let inputs = WebInputs::read(&paths, habits, sequences, procedures)?;
    let graph = web::graph(&inputs.source(), None);
    let spatial = web::spatial(&graph, limit as usize);
    let notes = web::notes(&graph)
        .into_iter()
        .map(|n| WebNoteRecord {
            outgoing: link_records(n.outgoing),
            backlinks: link_records(n.backlinks),
        })
        .collect();
    Ok(WebHiveRecord {
        graph: graph_record(graph),
        spatial: graph_record(spatial),
        notes,
    })
}

/// One side of a bridge gap.
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct BridgeSideRecord {
    pub node_ids: Vec<String>,
    pub hub: String,
    pub terms: Vec<String>,
}

/// A gap to draw a bridge card across (`aive_memory::bridge::BridgeGap`); `kind` is `ClusterGap` or `StalledHandoff`.
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct BridgeGapRecord {
    pub id: String,
    pub kind: String,
    pub a: BridgeSideRecord,
    pub b: BridgeSideRecord,
    pub only_a: Vec<String>,
    pub only_b: Vec<String>,
    pub shared: Vec<String>,
    pub owners: Vec<String>,
    pub link_weight: f32,
}

/// Two specialists' handoff as the run has it, and the notes each side touched.
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct HandoffSignalRecord {
    pub first: String,
    pub second: String,
    pub round_trips: u32,
    pub progressed: bool,
    pub first_notes: Vec<String>,
    pub second_notes: Vec<String>,
}

fn side_record(s: bridge::BridgeSide) -> BridgeSideRecord {
    BridgeSideRecord {
        node_ids: s.node_ids,
        hub: s.hub,
        terms: s.terms,
    }
}

/// The gaps between dense clusters of `graph` (the graph the world draws) and the stalled handoffs, at most a few, in the order to draw their
/// cards: one call per change of the web, never per node. Pure; reads and changes nothing.
#[uniffi::export]
pub fn web_bridges(
    graph: WebGraphRecord,
    handoffs: Vec<HandoffSignalRecord>,
) -> Vec<BridgeGapRecord> {
    let nodes = graph
        .nodes
        .into_iter()
        .map(|n| web::WebNode {
            id: n.id,
            group: web::WebGroup::Source,
            kind: n.kind,
            title: n.title,
            text: n.text,
            size: n.size,
            created_at: n.created_at,
            sources: n.sources,
        })
        .collect();
    let edges = graph
        .edges
        .into_iter()
        .map(|e| web::WebEdge {
            from: e.from,
            to: e.to,
            relation: e.relation,
            weight: e.weight,
            summary: e.summary,
        })
        .collect();
    let signals: Vec<bridge::HandoffSignal> = handoffs
        .into_iter()
        .map(|h| bridge::HandoffSignal {
            first: h.first,
            second: h.second,
            round_trips: h.round_trips,
            progressed: h.progressed,
            first_notes: h.first_notes,
            second_notes: h.second_notes,
        })
        .collect();
    bridge::bridge_gaps(
        &web::WebGraph { nodes, edges },
        &signals,
        &bridge::BridgeParams::default(),
    )
    .into_iter()
    .map(|g| BridgeGapRecord {
        id: g.id,
        kind: match g.kind {
            bridge::BridgeKind::ClusterGap => "ClusterGap",
            bridge::BridgeKind::StalledHandoff => "StalledHandoff",
        }
        .to_string(),
        a: side_record(g.a),
        b: side_record(g.b),
        only_a: g.only_a,
        only_b: g.only_b,
        shared: g.shared,
        owners: g.owners,
        link_weight: g.link_weight,
    })
    .collect()
}

/// Every note of the Memory Web as the markdown file Obsidian opens (`MemoryWeb.markdown`), in the graph's order, with its title (the file's name).
#[uniffi::export]
pub fn web_note_files(
    paths: Vec<String>,
    habits: Vec<WebHabitRecord>,
    sequences: Vec<WebSequenceRecord>,
    procedures: Vec<WebProcedureRecord>,
) -> Result<Vec<WebNoteFileRecord>, FfiError> {
    let inputs = WebInputs::read(&paths, habits, sequences, procedures)?;
    let graph = web::graph(&inputs.source(), None);
    Ok(web::notes(&graph)
        .iter()
        .zip(&graph.nodes)
        .map(|(note, node)| WebNoteFileRecord {
            title: node.title.clone(),
            markdown: web::markdown(node, note),
        })
        .collect())
}

/// One link of a note: the other note, how it relates, how strongly (`WebLink`).
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct WebLinkRecord {
    pub target: String,
    pub title: String,
    pub relation: String,
    pub weight: f32,
    pub summary: Option<String>,
}

/// A node's links and backlinks, strongest first (`WebNote` without its node).
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct WebNoteRecord {
    pub outgoing: Vec<WebLinkRecord>,
    pub backlinks: Vec<WebLinkRecord>,
}

/// What the hive reads of the Memory Web.
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct WebHiveRecord {
    pub graph: WebGraphRecord,
    pub spatial: WebGraphRecord,
    pub notes: Vec<WebNoteRecord>,
}

/// A note as the file Obsidian opens.
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct WebNoteFileRecord {
    pub title: String,
    pub markdown: String,
}

/// A Memory Web as flat records.
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct WebGraphRecord {
    pub nodes: Vec<WebNodeRecord>,
    pub edges: Vec<WebEdgeRecord>,
}

/// One node's place in a layout.
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct WebPointRecord {
    pub id: String,
    pub x: f32,
    pub y: f32,
}

/// Where each node sits, in the graph's node order, and the radii.
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct WebLayoutRecord {
    pub positions: Vec<WebPointRecord>,
    pub radius: f32,
    pub fit_radius: f32,
}

/// What the layout reads of a node.
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct LayoutNode {
    pub id: String,
    pub size: f32,
}

/// What the layout reads of a link.
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct LayoutEdge {
    pub from: String,
    pub to: String,
    pub weight: f32,
}

/// `MemoryWebLayout.layout`: the deterministic force layout of a graph's nodes and links, `iterations` ticks, bit equal to Kotlin's.
#[uniffi::export]
pub fn web_layout(
    nodes: Vec<LayoutNode>,
    edges: Vec<LayoutEdge>,
    iterations: i32,
) -> WebLayoutRecord {
    let graph = web::WebGraph {
        nodes: nodes
            .into_iter()
            .map(|n| web::WebNode {
                id: n.id,
                group: web::WebGroup::Source,
                kind: String::new(),
                title: String::new(),
                text: String::new(),
                size: n.size,
                created_at: 0,
                sources: Vec::new(),
            })
            .collect(),
        edges: edges
            .into_iter()
            .map(|e| web::WebEdge {
                from: e.from,
                to: e.to,
                relation: String::new(),
                weight: e.weight,
                summary: None,
            })
            .collect(),
    };
    let layout = web_layout::layout(&graph, iterations);
    WebLayoutRecord {
        positions: layout
            .positions
            .into_iter()
            .map(|(id, p)| WebPointRecord { id, x: p.x, y: p.y })
            .collect(),
        radius: layout.radius,
        fit_radius: layout.fit_radius,
    }
}

/// A hold on the notes around a touched node or card (`aive_memory::pin::Pin`): where they were frozen, when it was released, how long the ease takes.
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct PinRecord {
    pub frozen: Vec<WebPointRecord>,
    pub released_at: Option<i64>,
    pub settle_ms: i64,
}

/// What a pin makes of a new layout at one moment: every note's place, whether the pin changed any (a re-layout is owed once it is over), and
/// whether it is over.
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct PinResolveRecord {
    pub positions: Vec<WebPointRecord>,
    pub moved: bool,
    pub settled: bool,
}

fn pin_points(points: Vec<WebPointRecord>) -> Vec<pin::PinPoint> {
    points
        .into_iter()
        .map(|p| pin::PinPoint {
            id: p.id,
            x: p.x,
            y: p.y,
        })
        .collect()
}

fn point_records(points: Vec<pin::PinPoint>) -> Vec<WebPointRecord> {
    points
        .into_iter()
        .map(|p| WebPointRecord {
            id: p.id,
            x: p.x,
            y: p.y,
        })
        .collect()
}

/// Begins a hold: freezes the notes of `current` within `radius` of (`center_x`, `center_y`). Pure (`aive_memory::pin::hold`).
#[uniffi::export]
pub fn pin_hold(
    center_x: f32,
    center_y: f32,
    radius: f32,
    settle_ms: i64,
    current: Vec<WebPointRecord>,
) -> PinRecord {
    let held = pin::hold(center_x, center_y, radius, settle_ms, &pin_points(current));
    PinRecord {
        frozen: point_records(held.frozen),
        released_at: None,
        settle_ms: held.settle_ms,
    }
}

/// Where the notes of a new layout stand at `now_ms` under `pin`: one call per layout, never per node (`aive_memory::pin::resolve`).
#[uniffi::export]
pub fn pin_resolve(pin: PinRecord, incoming: Vec<WebPointRecord>, now_ms: i64) -> PinResolveRecord {
    let state = pin::Pin {
        frozen: pin_points(pin.frozen),
        released_at: pin.released_at,
        settle_ms: pin.settle_ms,
    };
    let incoming = pin_points(incoming);
    let settled = state.settled(now_ms);
    PinResolveRecord {
        moved: !settled && state.moves_anything(&incoming),
        positions: point_records(pin::resolve(&state, &incoming, now_ms)),
        settled,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use aive_memory::bank::model::{
        MemoryEpisodeId, MemoryNode, MemoryNodeKind, MemoryStoreMutation,
    };

    #[test]
    fn layout_places_every_node_and_is_deterministic() {
        let nodes: Vec<LayoutNode> = (0..6)
            .map(|i| LayoutNode {
                id: format!("n{i}"),
                size: 0.4,
            })
            .collect();
        let edges = vec![LayoutEdge {
            from: "n0".into(),
            to: "n1".into(),
            weight: 0.8,
        }];
        let a = web_layout(nodes.clone(), edges.clone(), 60);
        let b = web_layout(nodes, edges, 60);
        assert_eq!(a, b);
        assert_eq!(a.positions.len(), 6);
        assert!(a.radius > 0.0);
        assert!(web_layout(vec![], vec![], 10).positions.is_empty());
    }

    #[test]
    fn a_missing_bank_is_refused_not_empty() {
        assert!(matches!(
            associate_lexical("/no/such/bank.db".into(), 0, 10),
            Err(FfiError::Memory { .. })
        ));
        assert!(matches!(
            web_graph(
                vec!["/no/such/bank.db".into()],
                vec![],
                vec![],
                vec![],
                None
            ),
            Err(FfiError::Memory { .. })
        ));
        assert!(matches!(
            web_hive(vec!["/no/such/bank.db".into()], vec![], vec![], vec![], 5),
            Err(FfiError::Memory { .. })
        ));
        assert!(matches!(
            web_note_files(vec!["/no/such/bank.db".into()], vec![], vec![], vec![]),
            Err(FfiError::Memory { .. })
        ));
    }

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

    /// The bank `NativeCoreParityTest.associationBank` writes: three episodes (two projects), memories sharing code identifiers, categories and
    /// actions. Both associators find edges in it, so the parity test compares something; the web holds it all and is cut to the largest.
    #[test]
    fn bridges_cross_as_records_and_an_empty_web_has_none() {
        assert!(web_bridges(
            WebGraphRecord {
                nodes: vec![],
                edges: vec![]
            },
            vec![]
        )
        .is_empty());
        let node = |id: &str, text: &str| WebNodeRecord {
            id: id.into(),
            group: "Context".into(),
            kind: "Context".into(),
            title: id.into(),
            text: text.into(),
            size: 0.5,
            created_at: 0,
            sources: vec![],
        };
        let mut nodes = Vec::new();
        let mut edges = Vec::new();
        for (prefix, words) in [("a", "retries backoff"), ("b", "retries pricing")] {
            for i in 0..5 {
                nodes.push(node(&format!("{prefix}{i}"), words));
                edges.push(WebEdgeRecord {
                    from: format!("{prefix}{i}"),
                    to: format!("{prefix}{}", (i + 1) % 5),
                    relation: "SimilarTo".into(),
                    weight: 0.8,
                    summary: None,
                });
            }
        }
        let gaps = web_bridges(WebGraphRecord { nodes, edges }, vec![]);
        assert_eq!(gaps.len(), 1);
        assert_eq!(gaps[0].kind, "ClusterGap");
        assert_eq!(gaps[0].a.node_ids.len(), 5);
    }

    #[test]
    fn a_pin_holds_the_frozen_notes_and_lets_go_after_its_settle() {
        let at = |id: &str, x: f32, y: f32| WebPointRecord {
            id: id.into(),
            x,
            y,
        };
        let mut held = pin_hold(
            0.0,
            0.0,
            5.0,
            100,
            vec![at("a", 1.0, 0.0), at("b", 50.0, 0.0)],
        );
        assert_eq!(held.frozen, vec![at("a", 1.0, 0.0)]);
        let layout = vec![at("a", 9.0, 0.0), at("b", 51.0, 0.0)];
        let now = pin_resolve(held.clone(), layout.clone(), 10);
        assert_eq!(now.positions, vec![at("a", 1.0, 0.0), at("b", 51.0, 0.0)]);
        assert!(now.moved && !now.settled);
        held.released_at = Some(10);
        let over = pin_resolve(held, layout.clone(), 110);
        assert_eq!(over.positions, layout);
        assert!(over.settled && !over.moved);
    }

    #[test]
    fn the_associators_and_the_web_read_a_bank_file() {
        let dir = tempfile::tempdir().unwrap();
        let path = dir.path().join("bank.db");
        let store = SqlMemoryStore::open(&path, false).unwrap();
        let mut episodes = vec![
            episode("e1", 1_000),
            episode("e2", 1_000 + 20 * 60_000),
            episode("e3", 90_000_000),
        ];
        episodes[2].project_id = Some("q".into());
        episodes[2].source_session_id = "session-b".into();
        let nodes = vec![
            context(
                "c1",
                "Edit MemoryWeb.kt so the layout stays bounded; run ./gradlew test afterwards.",
                "e1",
                10,
            ),
            context(
                "c2",
                "MemoryWeb.kt was edited again; the layout now keeps only the largest nodes.",
                "e2",
                20,
            ),
            context(
                "c3",
                "Release 1.4.2 of the app fixes issue #4821 in MemoryWebLayout.kt.",
                "e3",
                30,
            ),
            context(
                "c4",
                "We deployed the build to staging and the build failed on the runner.",
                "e1",
                40,
            ),
            context(
                "c5",
                "The deploy to staging passed after the runner was restarted.",
                "e2",
                50,
            ),
        ];
        assert!(store
            .commit(
                0,
                &MemoryStoreMutation {
                    episodes_to_add: episodes,
                    nodes_to_add: nodes,
                    ..Default::default()
                },
            )
            .unwrap());
        let p = path.to_string_lossy().into_owned();
        let lexical = associate_lexical(p.clone(), 5_000, u32::MAX).unwrap();
        let programmatic = associate_programmatic(p.clone(), 5_000, u32::MAX, false).unwrap();
        assert!(
            !lexical.is_empty(),
            "the shared MemoryWeb.kt is a lexical feature"
        );
        assert!(!programmatic.is_empty(), "the shared episodes associate");
        for body in lexical.iter().chain(&programmatic) {
            let edge: MemoryEdge = serde_json::from_str(body).unwrap();
            assert_ne!(edge.from, edge.to);
        }
        assert_eq!(
            associate_lexical(p.clone(), 5_000, 1).unwrap(),
            lexical[..1]
        );
        assert!(associate_lexical(p.clone(), 1, 0).unwrap().is_empty());
        let web = web_graph(vec![p.clone()], vec![], vec![], vec![], None).unwrap();
        assert!(web.nodes.iter().any(|n| n.id == "node:c1"));
        let top = web_graph(vec![p.clone()], vec![], vec![], vec![], Some(2)).unwrap();
        assert_eq!(top.nodes.len(), 2);

        // The hive's one call: the whole graph, the graph the world draws and one note per node, in the graph's order.
        let hive = web_hive(vec![p.clone()], vec![], vec![], vec![], 4).unwrap();
        assert_eq!(hive.graph, web);
        assert_eq!(hive.notes.len(), hive.graph.nodes.len());
        assert_eq!(hive.spatial.nodes.len(), 4);
        let kept: HashSet<&str> = hive.spatial.nodes.iter().map(|n| n.id.as_str()).collect();
        assert!(hive
            .spatial
            .edges
            .iter()
            .all(|e| kept.contains(e.from.as_str()) && kept.contains(e.to.as_str())));
        let at = |id: &str| hive.graph.nodes.iter().position(|n| n.id == id).unwrap();
        let episode = &hive.notes[at("episode:e1")];
        assert!(episode
            .outgoing
            .iter()
            .any(|l| l.target == "node:c1" && l.relation == "SourceOf"));
        assert!(hive.notes[at("node:c1")].backlinks.iter().any(
            |l| l.target == "episode:e1" && l.title == hive.graph.nodes[at("episode:e1")].title
        ));
        let unlimited = web_hive(vec![p.clone()], vec![], vec![], vec![], 1_000).unwrap();
        assert_eq!(unlimited.spatial.nodes.len(), web.nodes.len());

        // The export's one call: a file per note, named by its title.
        let files = web_note_files(vec![p], vec![], vec![], vec![]).unwrap();
        assert_eq!(files.len(), web.nodes.len());
        assert_eq!(files[at("node:c1")].title, web.nodes[at("node:c1")].title);
        assert!(files[at("node:c1")]
            .markdown
            .starts_with("---\nid: node:c1\n"));
        assert!(files[at("node:c1")].markdown.contains("## Backlinks\n- [["));
    }
}
