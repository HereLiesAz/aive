//! The adapter between the bank's types and the consolidation passes' plain structs (`consolidate::adapter`): every node kind and relation
//! maps both ways, a node, edge and episode survive the trip, Kotlin's `init` refusals come back as the same errors, and what the clerks
//! write lands in a real `SqlMemoryStore` and reads back as written.

use aive_memory::bank::model::{
    MemoryChunkId, MemoryEdge, MemoryEpisode, MemoryEpisodeId, MemoryError, MemoryNode,
    MemoryNodeKind, MemoryRelationKind, MemorySourceChunk, MemorySourceKind, MemoryStoreMutation,
};
use aive_memory::bank::store::SqlMemoryStore;
use aive_memory::consolidate::adapter::{
    bank_edge, bank_node, bank_node_kind, bank_of, bank_relation, edge_of, node_kind, node_of,
    relation,
};
use aive_memory::consolidate::clerks::{summarize_packet, Stage, WorkItem, WorkPacket};
use aive_memory::consolidate::consolidation::consolidate;
use aive_memory::consolidate::model::{Edge, Node, NodeKind, Policy, Relation};

const KINDS: [MemoryNodeKind; 11] = [
    MemoryNodeKind::Context,
    MemoryNodeKind::NounTag,
    MemoryNodeKind::VerbTag,
    MemoryNodeKind::Phrase,
    MemoryNodeKind::Summary,
    MemoryNodeKind::Category,
    MemoryNodeKind::Frame,
    MemoryNodeKind::Variant,
    MemoryNodeKind::Deliberation,
    MemoryNodeKind::Outline,
    MemoryNodeKind::PairSummary,
];

const RELATIONS: [MemoryRelationKind; 13] = [
    MemoryRelationKind::Indexes,
    MemoryRelationKind::Composes,
    MemoryRelationKind::Summarizes,
    MemoryRelationKind::Categorizes,
    MemoryRelationKind::SimilarTo,
    MemoryRelationKind::AssociatedWith,
    MemoryRelationKind::ConsolidatedFrom,
    MemoryRelationKind::Diverges,
    MemoryRelationKind::Attests,
    MemoryRelationKind::VariantOf,
    MemoryRelationKind::Deliberates,
    MemoryRelationKind::Recalled,
    MemoryRelationKind::Outlines,
];

#[test]
fn every_kind_and_relation_maps_both_ways_and_keeps_its_name() {
    for kind in KINDS {
        assert_eq!(bank_node_kind(node_kind(kind)), kind);
        assert_eq!(node_kind(kind).name(), kind.name());
    }
    for rel in RELATIONS {
        assert_eq!(bank_relation(relation(rel)), rel);
        assert_eq!(format!("{:?}", relation(rel)), rel.name());
    }
}

#[test]
fn a_node_and_an_edge_survive_the_trip_with_every_field() {
    let mut node = MemoryNode::new("n1", MemoryNodeKind::Summary, "It works.", 5).unwrap();
    node.source_episode_ids = vec![MemoryEpisodeId::new("e1"), MemoryEpisodeId::new("e2")];
    node.salience = 0.75;
    node.confidence = 0.25;
    node.valid_from_epoch_millis = 3;
    node.metadata.insert("b".into(), "2".into());
    node.metadata.insert("a".into(), "1".into());
    assert_eq!(bank_node(&node_of(&node)).unwrap(), node);

    let mut edge = MemoryEdge::new("x", "n1", "n2", MemoryRelationKind::Recalled, 9).unwrap();
    edge.weight = 0.3;
    edge.metadata.insert("basis".into(), "recollection".into());
    assert_eq!(bank_edge(&edge_of(&edge)).unwrap(), edge);
}

#[test]
fn what_kotlins_init_refuses_is_refused() {
    let mut blank = Node::new("n", NodeKind::Context, "  ", 1);
    assert!(
        matches!(bank_node(&blank), Err(MemoryError::Invalid(m)) if m == "Memory node text must not be blank")
    );
    blank.text = "x".into();
    blank.salience = 1.5;
    assert!(
        matches!(bank_node(&blank), Err(MemoryError::Invalid(m)) if m == "Memory node salience must be normalized")
    );
    blank.salience = 0.5;
    blank.confidence = -0.1;
    assert!(
        matches!(bank_node(&blank), Err(MemoryError::Invalid(m)) if m == "Memory node confidence must be normalized")
    );
    let same = Edge::new("e", "a", "a", Relation::SimilarTo, 0.5, 1);
    assert!(
        matches!(bank_edge(&same), Err(MemoryError::Invalid(m)) if m == "Memory edges must connect distinct nodes")
    );
    let heavy = Edge::new("e", "a", "b", Relation::SimilarTo, 1.5, 1);
    assert!(
        matches!(bank_edge(&heavy), Err(MemoryError::Invalid(m)) if m == "Memory edge weight must be normalized")
    );
}

#[test]
fn an_episode_reads_with_its_deliberation_and_the_bank_carries_it() {
    let id = MemoryEpisodeId::new("e1");
    let chunk = |n: i32, kind| MemorySourceChunk {
        id: MemoryChunkId::new(format!("e1:{n}")),
        episode_id: id.clone(),
        ordinal: n,
        kind,
        label: "l".into(),
        text: "t".into(),
        recalled: Vec::new(),
    };
    let mut episode = MemoryEpisode {
        id: id.clone(),
        source_session_id: "s".into(),
        project_id: Some("p".into()),
        workflow_run_id: None,
        workflow_definition_id: None,
        task_run_id: Some("t".into()),
        task_definition_id: None,
        role_id: Some("r".into()),
        user_prompt: "u".into(),
        chunks: vec![chunk(0, MemorySourceKind::Message)],
        created_at_epoch_millis: 42,
        occurred_at_epoch_millis: None,
    };
    let plain = aive_memory::consolidate::adapter::episode_of(&episode);
    assert!(!plain.has_deliberation);
    assert_eq!(
        (
            plain.project_id.as_deref(),
            plain.task_run_id.as_deref(),
            plain.role_id.as_deref(),
            plain.created_at
        ),
        (Some("p"), Some("t"), Some("r"), 42)
    );
    episode
        .chunks
        .push(chunk(1, MemorySourceKind::Deliberation));
    assert!(aive_memory::consolidate::adapter::episode_of(&episode).has_deliberation);
    let snapshot = aive_memory::bank::model::MemorySnapshot {
        episodes: vec![std::sync::Arc::new(episode)],
        ..Default::default()
    };
    assert_eq!(bank_of(&snapshot).episodes.len(), 1);
}

fn packet(stage: Stage, items: Vec<WorkItem>) -> WorkPacket {
    WorkPacket {
        queue_id: "q".into(),
        episode_id: "e".into(),
        stage,
        packet_key: "k".into(),
        items,
        neighborhood: Vec::new(),
        instruction: String::new(),
    }
}

#[test]
fn what_the_clerks_write_commits_to_a_real_store_and_reads_back_as_written() {
    let store = SqlMemoryStore::in_memory(false).unwrap();
    let text_a = "The build failed after the latest commit on the CI runner.";
    let text_b = text_a;
    // Only memories whose episode is known are consolidated.
    let heard = MemoryEpisodeId::new("heard");
    let episode = MemoryEpisode {
        id: heard.clone(),
        source_session_id: "s".into(),
        project_id: None,
        workflow_run_id: None,
        workflow_definition_id: None,
        task_run_id: None,
        task_definition_id: None,
        role_id: None,
        user_prompt: String::new(),
        chunks: vec![MemorySourceChunk {
            id: MemoryChunkId::new("heard:0"),
            episode_id: heard.clone(),
            ordinal: 0,
            kind: MemorySourceKind::Message,
            label: "l".into(),
            text: text_a.into(),
            recalled: Vec::new(),
        }],
        created_at_epoch_millis: 1,
        occurred_at_epoch_millis: None,
    };
    let seed: Vec<MemoryNode> = [("a", text_a), ("b", text_b)]
        .iter()
        .map(|(id, t)| {
            let mut node = MemoryNode::new(id, MemoryNodeKind::Context, t, 1).unwrap();
            node.source_episode_ids = vec![heard.clone()];
            node
        })
        .collect();
    assert!(store
        .commit(
            0,
            &MemoryStoreMutation {
                episodes_to_add: vec![episode],
                nodes_to_add: seed,
                ..Default::default()
            }
        )
        .unwrap());
    let mut linked =
        MemoryEdge::new("l", "a", "b", MemoryRelationKind::AssociatedWith, 10).unwrap();
    linked.weight = 0.9;
    linked
        .metadata
        .insert("evidenceClass".into(), "semantic-model".into());
    let mutation = MemoryStoreMutation {
        edges_to_add: vec![linked.clone()],
        ..Default::default()
    };
    assert!(store.commit(1, &mutation).unwrap());

    let policy = Policy {
        minimum_similarity_weight: 0.0,
    };
    let made = consolidate(
        &bank_of(&store.read().unwrap()),
        &policy,
        &Default::default(),
        None,
        11,
        None,
        &Default::default(),
    );
    assert_eq!(made.nodes.len(), 1);
    assert!(store
        .commit(
            2,
            &MemoryStoreMutation {
                nodes_to_add: made.nodes.iter().map(|n| bank_node(n).unwrap()).collect(),
                edges_to_add: made.edges.iter().map(|e| bank_edge(e).unwrap()).collect(),
                ..Default::default()
            }
        )
        .unwrap());

    let read = store.read().unwrap();
    let stored_edge = read
        .edges
        .iter()
        .find(|e| e.relation == MemoryRelationKind::AssociatedWith)
        .expect("the link was stored");
    assert_eq!(edge_of(stored_edge), edge_of(&linked));
    let stored_node = read
        .nodes
        .iter()
        .find(|n| n.id.value == made.nodes[0].id)
        .expect("the consolidated memory was stored");
    assert_eq!(node_of(stored_node), made.nodes[0]);
    assert_eq!(
        read.edges
            .iter()
            .filter(|e| e.relation == MemoryRelationKind::ConsolidatedFrom)
            .count(),
        2
    );

    // A summary clerk's node round-trips the same way (phrases carry the source sentences it picks from).
    let phrase = {
        let mut p = WorkItem::new("p", "node:Phrase", "fails build");
        p.metadata
            .insert("sourceSentence".into(), "The build fails.".into());
        p
    };
    let summary = summarize_packet(&packet(Stage::Summaries, vec![phrase]), 12).unwrap();
    let node = &summary.nodes_to_add[0];
    assert_eq!(node_of(&bank_node(node).unwrap()), *node);
}
