//! Bank-format parity with Kotlin: the schema is the Rust-native layout (was `Memory.sq`'s), and the JSON row bodies the Kotlin serializer wrote
//! (tests/fixtures/kotlin-bank, written by the real Kotlin
//! `SqlMemoryStore`; see tests/fixtures/README.md for its provenance and its one known difference).

use aive_memory::bank::codec::*;
use aive_memory::bank::index_file::*;
use aive_memory::bank::lineage::*;
use aive_memory::bank::store::{ddl, SqlMemoryStore, SCHEMA_VERSION};
use aive_memory::bank::*;
use rusqlite::Connection;
use std::collections::HashSet;
use std::sync::Arc;

fn fixture() -> Connection {
    Connection::open_with_flags(
        concat!(
            env!("CARGO_MANIFEST_DIR"),
            "/tests/fixtures/kotlin-bank/memory.db"
        ),
        rusqlite::OpenFlags::SQLITE_OPEN_READ_ONLY,
    )
    .unwrap()
}

fn bodies(c: &Connection, table: &str) -> Vec<String> {
    let mut s = c
        .prepare(&format!("SELECT body FROM {table} ORDER BY rowid"))
        .unwrap();
    s.query_map([], |r| r.get::<_, String>(0))
        .unwrap()
        .map(|r| r.unwrap())
        // The relation that hid a memory is gone from the bank.
        .filter(|body: &String| !body.contains("\"relation\":\"Supersedes\""))
        .collect()
}

/// de-Java'd: was `schema_is_memory_sq_verbatim` (the schema equalled Kotlin's `Memory.sq`). The schema is now the Rust-native layout:
/// a fresh bank holds exactly what `ddl` says, at the current schema version, in WAL mode.
#[test]
fn a_fresh_bank_holds_exactly_the_rust_native_schema() {
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join("memory.db");
    drop(SqlMemoryStore::open(&path, false).unwrap());
    let c = Connection::open(&path).unwrap();
    let mut stmt = c
        .prepare("SELECT sql FROM sqlite_master WHERE sql IS NOT NULL AND name NOT LIKE 'sqlite_%' ORDER BY rowid")
        .unwrap();
    let held: Vec<String> = stmt
        .query_map([], |r| r.get(0))
        .unwrap()
        .map(|r| r.unwrap())
        .collect();
    assert_eq!(held, ddl());
    assert_eq!(
        c.query_row::<String, _, _>("PRAGMA journal_mode", [], |r| r.get(0))
            .unwrap(),
        "wal"
    );
}

#[test]
fn row_bodies_decode_and_re_encode_byte_for_byte() {
    let c = fixture();
    for body in bodies(&c, "memory_node") {
        let n: MemoryNode = serde_json::from_str(&body).unwrap();
        assert_eq!(serde_json::to_string(&n).unwrap(), body);
    }
    for body in bodies(&c, "memory_edge") {
        let e: MemoryEdge = serde_json::from_str(&body).unwrap();
        assert_eq!(serde_json::to_string(&e).unwrap(), body);
    }
    for body in bodies(&c, "memory_section") {
        let s: MemorySection = serde_json::from_str(&body).unwrap();
        assert_eq!(serde_json::to_string(&s).unwrap(), body);
    }
    for body in bodies(&c, "memory_queue") {
        let q: MemoryQueueEntry = serde_json::from_str(&body).unwrap();
        assert_eq!(serde_json::to_string(&q).unwrap(), body);
    }
    // The fixture's episodes come from a Kotlin build that still had a `purged` field; it is ignored on read.
    let episodes: Vec<MemoryEpisode> = bodies(&c, "memory_episode")
        .iter()
        .map(|b| serde_json::from_str(b).unwrap())
        .collect();
    assert_eq!(episodes[0].id.value, "episode-1000-1a2b");
    assert_eq!(episodes[0].chunks[1].recalled, vec!["n-old".to_string()]);
    assert!(episodes[0].chunks[0].text.contains("Café 😀"));
    assert_eq!(episodes[1].project_id, None);
}

/// The id a memory of the Kotlin bank has here: a tag's is made of the tag.
fn kept_id(id: &str) -> &str {
    match id {
        "noun-gradle" => "tag:gradle",
        "verb-build" => "tag:build",
        id => id,
    }
}

/// Everything the Kotlin generator committed, as a Rust mutation (the same logical content).
fn generated_mutations() -> Vec<MemoryStoreMutation> {
    let c = fixture();
    let ep = |b: &str| Arc::new(serde_json::from_str::<MemoryEpisode>(b).unwrap());
    let episodes: Vec<MemoryEpisode> = bodies(&c, "memory_episode")
        .iter()
        .map(|b| (*ep(b)).clone())
        .collect();
    let sections: Vec<MemorySection> = bodies(&c, "memory_section")
        .iter()
        .map(|b| serde_json::from_str(b).unwrap())
        .collect();
    let nodes: Vec<MemoryNode> = bodies(&c, "memory_node")
        .iter()
        .map(|b| serde_json::from_str(b).unwrap())
        .collect();
    let edges: Vec<MemoryEdge> = bodies(&c, "memory_edge")
        .iter()
        .map(|b| serde_json::from_str(b).unwrap())
        .collect();
    let queue: Vec<MemoryQueueEntry> = bodies(&c, "memory_queue")
        .iter()
        .map(|b| serde_json::from_str(b).unwrap())
        .collect();
    // Commit 1: episode 1, section, nodes 0..4, edges 0..3, the queue entry as first written (Pending).
    let mut q1 = queue[0].clone();
    q1.stage = MemoryConsolidationStage::Sectioning;
    q1.cursor = 0;
    q1.part = 0;
    q1.status = MemoryQueueStatus::Pending;
    q1.priority = MemoryQueuePriority::Normal;
    q1.attempt = 0;
    q1.last_error = None;
    vec![
        MemoryStoreMutation {
            episodes_to_add: vec![episodes[0].clone()],
            sections_to_add: sections,
            nodes_to_add: nodes[..4].to_vec(),
            edges_to_add: edges[..3].to_vec(),
            queue_upserts: vec![q1],
            ..Default::default()
        },
        MemoryStoreMutation {
            episodes_to_add: vec![episodes[1].clone()],
            nodes_to_add: nodes[4..].to_vec(),
            edges_to_add: edges[3..].to_vec(),
            ..Default::default()
        },
        MemoryStoreMutation {
            queue_upserts: queue,
            ..Default::default()
        },
    ]
}

fn rust_written_copy() -> SqlMemoryStore {
    let store = SqlMemoryStore::in_memory(false).unwrap();
    for (i, m) in generated_mutations().iter().enumerate() {
        assert!(store.commit(i as i64, m).unwrap());
    }
    store
}

#[test]
fn a_bank_written_by_rust_holds_the_kotlin_rows_with_each_tag_under_its_own_id() {
    let store = rust_written_copy();
    assert_eq!(store.revision().unwrap(), 3);
    let kotlin = fixture();
    let snapshot = store.read().unwrap();
    let kn: Vec<String> = bodies(&kotlin, "memory_node")
        .iter()
        .map(|body| {
            let mut n: MemoryNode = serde_json::from_str(body).unwrap();
            n.id = MemoryNodeId::new(kept_id(&n.id.value));
            serde_json::to_string(&n).unwrap()
        })
        .collect();
    let rn: Vec<String> = snapshot
        .nodes
        .iter()
        .map(|n| serde_json::to_string(&**n).unwrap())
        .collect();
    assert_eq!(rn, kn);
    // Which memory holds which tag is in the memory's list, not among the links.
    let mut ke = bodies(&kotlin, "memory_edge");
    ke.retain(|body| !body.contains("\"Indexes\""));
    let held: Vec<(&str, &str, f32)> = snapshot
        .tagged
        .iter()
        .map(|t| {
            let id = |at: u32| snapshot.nodes[at as usize].id.value.as_str();
            (id(t.tag), id(t.memory), t.weight)
        })
        .collect();
    assert_eq!(
        held,
        [("tag:gradle", "ctx-1", 1.0), ("tag:build", "ctx-1", 0.9)]
    );
    assert_eq!(
        snapshot
            .edges
            .iter()
            .map(|e| serde_json::to_string(&**e).unwrap())
            .collect::<Vec<_>>(),
        ke
    );
    let ks = bodies(&kotlin, "memory_section");
    assert_eq!(
        snapshot
            .sections
            .iter()
            .map(|e| serde_json::to_string(&**e).unwrap())
            .collect::<Vec<_>>(),
        ks
    );
    let kq = bodies(&kotlin, "memory_queue");
    assert_eq!(
        snapshot
            .queue
            .iter()
            .map(|e| serde_json::to_string(e).unwrap())
            .collect::<Vec<_>>(),
        kq
    );
    assert_eq!(snapshot.revision, 3);
}

#[test]
fn the_word_index_matches_the_one_kotlin_wrote() {
    // memory_term rows are the memory_index_terms of every clerk memory (Kotlin wrote them with its own tokenizer).
    let kotlin = fixture();
    let mut s = kotlin
        .prepare("SELECT term, node_id FROM memory_term ORDER BY term, node_id")
        .unwrap();
    let kotlin_terms: Vec<(String, String)> = s
        .query_map([], |r| Ok((r.get(0)?, r.get(1)?)))
        .unwrap()
        .map(|r| r.unwrap())
        .map(|(term, id): (String, String)| (term, kept_id(&id).to_string()))
        .collect();
    let store = rust_written_copy();
    let conn_terms: HashSet<(String, String)> = store
        .read()
        .unwrap()
        .nodes
        .iter()
        .filter(|n| n.kind.is_clerk_memory())
        .flat_map(|n| {
            aive_memory::bank::terms::memory_index_terms(n)
                .into_iter()
                .map(|t| (t, n.id.value.clone()))
                .collect::<Vec<_>>()
        })
        .collect();
    // The bank was written when a tag still kept `keywords` with weights (`gradle:1.00|build tool:0.60`), and Kotlin read only their words. No
    // memory is written with them now, so nothing reads them apart: here their decimals are words like any other.
    let mut expected: HashSet<(String, String)> = kotlin_terms.into_iter().collect();
    for decimals in ["00", "60"] {
        assert!(expected.insert((decimals.to_string(), "tag:gradle".to_string())));
    }
    assert_eq!(conn_terms, expected);
}

#[test]
fn vector_blobs_are_the_bytes_kotlin_wrote() {
    let kotlin = fixture();
    let mut s = kotlin
        .prepare(
            "SELECT node_id, bytes FROM memory_vector WHERE space = 'hash:test:4' ORDER BY node_id",
        )
        .unwrap();
    let rows: Vec<(String, Vec<u8>)> = s
        .query_map([], |r| Ok((r.get(0)?, r.get(1)?)))
        .unwrap()
        .map(|r| r.unwrap())
        .collect();
    assert_eq!(rows.len(), 2);
    assert_eq!(rows[0].0, "ctx-1");
    assert_eq!(rows[0].1, encode_vector(&[1.0, 0.0, 0.5, -0.25]));
    assert_eq!(decode_vector(&rows[1].1).unwrap(), vec![0.0, 1.0, 0.0, 0.0]);

    let store = rust_written_copy();
    store
        .save_vectors(
            "hash:test:4",
            &[StoredVector {
                node_id: "ctx-1".into(),
                text_hash: 7,
                vector: vec![1.0, 0.0, 0.5, -0.25],
            }],
        )
        .unwrap();
    let fetched = store
        .fetch_vectors("hash:test:4", &["ctx-1".into(), "missing".into()])
        .unwrap();
    assert_eq!(fetched.len(), 1);
    // One byte a dimension, of unit length: the direction is what recall compares.
    let unit = normalized(&[1.0, 0.0, 0.5, -0.25]);
    for (kept, given) in fetched["ctx-1"].vector.iter().zip(&unit) {
        assert!((kept - given).abs() < 0.005, "{kept} is not {given}");
    }
    let mut seen = Vec::new();
    store
        .load_vectors("hash:test:4", |id, hash, v| {
            seen.push((id.to_string(), hash, v))
        })
        .unwrap();
    assert_eq!(seen.len(), 1);
}

#[test]
fn keyed_reads() {
    let store = rust_written_copy();
    let ids = |v: Vec<MemoryNode>| v.into_iter().map(|n| n.id.value).collect::<Vec<_>>();
    assert_eq!(
        ids(store
            .nodes_by_ids(&[MemoryNodeId::new("tag:build"), MemoryNodeId::new("nope")])
            .unwrap()),
        vec!["tag:build"]
    );
    let touching = store
        .edges_touching(&MemoryNodeId::new("ctx-1"), 10)
        .unwrap();
    assert_eq!(
        touching
            .iter()
            .map(|e| e.id.value.as_str())
            .collect::<Vec<_>>(),
        vec!["sum-1:summarizes:ctx-1", "caf:similar:ctx-1"]
    );
    assert_eq!(
        store
            .edges_touching(&MemoryNodeId::new("ctx-1"), 1)
            .unwrap()
            .len(),
        1
    );
    assert_eq!(store.memory_count().unwrap(), 6);
    assert_eq!(store.term_memory_count("build").unwrap(), 4);
    let top = store
        .candidates_by_terms(&["gradle".into(), "daemon".into(), "build".into()], 3)
        .unwrap();
    assert_eq!(top.len(), 3);
    // ctx-1 holds all three words, so it is first; ties are in the order they were written.
    assert_eq!(top[0].value, "ctx-1");
    let related = store
        .related_candidates(&["café".into()], &[MemoryNodeId::new("tag:build")])
        .unwrap();
    assert_eq!(ids(related), vec!["tag:build", "ctx-2"]);
    assert_eq!(
        ids(store
            .nodes_in_episode(
                &MemoryEpisodeId::new("episode-1000-1a2b"),
                &[MemoryNodeKind::NounTag, MemoryNodeKind::VerbTag]
            )
            .unwrap()),
        vec!["tag:gradle", "tag:build"]
    );
    assert_eq!(
        store
            .edges_of_relation(MemoryRelationKind::SimilarTo, 0.95)
            .unwrap()
            .len(),
        0
    );
    assert_eq!(
        store
            .edges_of_relation(MemoryRelationKind::SimilarTo, 0.0)
            .unwrap()
            .len(),
        1
    );
    assert_eq!(
        store
            .edges_of_relation_touching(
                MemoryRelationKind::SimilarTo,
                &[MemoryNodeId::new("ctx-1")]
            )
            .unwrap()
            .len(),
        1
    );
    assert_eq!(
        ids(store.recent_clerk_nodes(2, 0).unwrap()),
        vec!["ctx-2", "sum-2"]
    );
    assert_eq!(
        store
            .clerk_nodes_without_vectors("hash:test:4", 10)
            .unwrap()
            .len(),
        6
    );
    assert_eq!(store.episodes_by_source("session-b").unwrap().len(), 1);
    assert_eq!(
        store
            .queue_entries(MemoryQueueStatus::Failed)
            .unwrap()
            .len(),
        1
    );
    assert_eq!(
        store
            .queue_entries(MemoryQueueStatus::Pending)
            .unwrap()
            .len(),
        0
    );
    assert_eq!(store.first_node_id().unwrap().unwrap().value, "ctx-1");
    let all = store.episode_ids().unwrap();
    assert_eq!(all.len(), 2);
    assert_eq!(
        store.episode_ids_after(1, Some(&all[0])).unwrap().unwrap(),
        vec![all[1].clone()]
    );
    assert_eq!(store.episode_ids_after(1, Some(&all[1])).unwrap(), None);
    assert_eq!(store.episode_ids_after(0, None).unwrap().unwrap().len(), 2);
    assert_eq!(
        store
            .sections_by_ids(&[MemorySectionId::new("section-1")])
            .unwrap()
            .len(),
        1
    );
    assert_eq!(
        store
            .episodes_by_ids(&[MemoryEpisodeId::new("episode-2000-3c4d")])
            .unwrap()
            .len(),
        1
    );
}

#[test]
fn commits_are_validated_and_stale_ones_refused() {
    let store = rust_written_copy();
    let dup = MemoryStoreMutation {
        nodes_to_add: vec![MemoryNode::new("ctx-1", MemoryNodeKind::Context, "again", 5).unwrap()],
        ..Default::default()
    };
    assert!(
        matches!(store.commit(3, &dup), Err(MemoryError::Invalid(m)) if m.contains("already exists"))
    );
    assert!(
        !store.commit(2, &dup).unwrap(),
        "a stale revision is refused, not an error"
    );
    let untagged = MemoryStoreMutation {
        edges_to_add: vec![MemoryEdge::new(
            "e-t",
            "tag:build",
            "ghost",
            MemoryRelationKind::Indexes,
            5,
        )
        .unwrap()],
        ..Default::default()
    };
    assert!(
        matches!(store.commit(3, &untagged), Err(MemoryError::Invalid(m)) if m.contains("is missing"))
    );
    let dangling = MemoryStoreMutation {
        edges_to_add: vec![MemoryEdge::new(
            "e-x",
            "ctx-1",
            "ghost",
            MemoryRelationKind::Indexes,
            5,
        )
        .unwrap()],
        ..Default::default()
    };
    assert!(
        matches!(store.commit(3, &dangling), Err(MemoryError::Invalid(m)) if m.contains("missing node"))
    );
    let bad_seq = MemoryStoreMutation {
        queue_upserts: vec![MemoryQueueEntry {
            id: MemoryQueueId::new("q-2"),
            sequence: 1,
            episode_id: MemoryEpisodeId::new("episode-1000-1a2b"),
            stage: MemoryConsolidationStage::Sectioning,
            cursor: 0,
            part: 0,
            status: MemoryQueueStatus::Pending,
            priority: MemoryQueuePriority::Normal,
            attempt: 0,
            last_error: None,
            created_at_epoch_millis: 1,
        }],
        ..Default::default()
    };
    assert!(
        matches!(store.commit(3, &bad_seq), Err(MemoryError::Invalid(m)) if m.contains("sequence 1 already exists"))
    );
    assert_eq!(store.revision().unwrap(), 3, "nothing was written");
    assert!(MemoryNode::new("n", MemoryNodeKind::Context, "   ", 1).is_err());
    assert!(MemoryEdge::new("e", "a", "a", MemoryRelationKind::Indexes, 1).is_err());
    // A lineage bank's own store may point at its ancestors' records.
    let lineage_bank = SqlMemoryStore::in_memory(true).unwrap();
    let cites = MemoryStoreMutation {
        edges_to_add: vec![MemoryEdge::new(
            "e1",
            "mine",
            "ancestors",
            MemoryRelationKind::AssociatedWith,
            1,
        )
        .unwrap()],
        ..Default::default()
    };
    assert!(lineage_bank.commit(0, &cites).unwrap());
}

#[test]
fn a_node_row_without_valid_from_reads_as_its_creation_time() {
    let n: MemoryNode = serde_json::from_str(
        r#"{"id":{"value":"n"},"kind":"Context","text":"t","createdAtEpochMillis":77,"extra":1}"#,
    )
    .unwrap();
    assert_eq!(n.valid_from_epoch_millis, 77);
    assert_eq!((n.salience, n.confidence), (0.5, 1.0));
    assert!(serde_json::from_str::<MemoryNode>(
        r#"{"id":{"value":"n"},"kind":"Context","text":" ","createdAtEpochMillis":1}"#
    )
    .is_err());
    assert!(serde_json::from_str::<MemoryEdge>(r#"{"id":{"value":"e"},"from":{"value":"a"},"to":{"value":"b"},"relation":"Indexes","weight":1.5,"createdAtEpochMillis":1}"#).is_err());
}

#[test]
fn a_bank_file_reopens_and_a_corrupt_row_is_reported() {
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join("bank").join("memory.db");
    {
        let store = SqlMemoryStore::open(&path, false).unwrap();
        for (i, m) in generated_mutations().iter().enumerate() {
            assert!(store.commit(i as i64, m).unwrap());
        }
    }
    let conn = Connection::open(&path).unwrap();
    assert_eq!(
        conn.query_row::<i64, _, _>("PRAGMA user_version", [], |r| r.get(0))
            .unwrap(),
        SCHEMA_VERSION
    );
    conn.execute("UPDATE memory_node SET body = x'ff' WHERE rowid = 3", [])
        .unwrap();
    drop(conn);
    let reopened = SqlMemoryStore::open(&path, false).unwrap();
    assert!(matches!(reopened.read(), Err(MemoryError::Corrupt(_))));
    assert!(matches!(
        reopened.nodes_by_ids(&[MemoryNodeId::new("tag:build")]),
        Err(MemoryError::Corrupt(_))
    ));
    assert_eq!(
        reopened
            .nodes_by_ids(&[MemoryNodeId::new("ctx-1")])
            .unwrap()
            .len(),
        1
    );
}

#[test]
fn lineage_is_add_only_and_acyclic() {
    let mut l = MemoryLineage::new();
    assert!(l
        .register_workflow("root", Some("p1"), &[], 1)
        .unwrap()
        .changed());
    l.register_workflow("a", Some("p1"), &["root"], 2).unwrap();
    l.register_workflow("b", Some("p1"), &["root"], 3).unwrap();
    let merge = l
        .register_workflow("m", Some("p1"), &["a", "b"], 4)
        .unwrap();
    assert_eq!(merge.new_parents, vec!["a", "b"]);
    assert!(l.is_merge("m"));
    assert_eq!(l.ancestors_of("m"), vec!["a", "b", "root"]);
    assert_eq!(l.children_of("root"), vec!["a", "b"]);
    assert_eq!(l.lineage_path("root", "m").unwrap(), vec!["root", "a", "m"]);
    assert_eq!(l.lineage_path("m", "m").unwrap(), vec!["m"]);
    assert!(l.lineage_path("m", "root").is_none());
    assert!(
        l.register_workflow("root", None, &["m"], 5).is_err(),
        "a cycle is refused"
    );
    assert!(
        !l.register_workflow("m", Some("p1"), &["a"], 6)
            .unwrap()
            .changed(),
        "known links are not recorded twice"
    );
    l.register_workflow("other", Some("p2"), &[], 7).unwrap();
    assert_eq!(l.read_only_neighbours_of("a"), vec!["b", "m"]);
    l.expand_project("p1", "p2", "owner", "related work", 8)
        .unwrap();
    assert_eq!(l.project_workflows("p1").last().unwrap(), "other");
    assert!(l.expand_project("p1", "p1", "x", "y", 9).is_err());
    assert_eq!(l.project_of("a").as_deref(), Some("p1"));
}

/// Projects linked to one repository share it: the walk is project, then repository, and nothing else.
#[test]
fn projects_of_one_repository_share_a_collective() {
    let mut l = MemoryLineage::new();
    l.register_workflow("mine", Some("p1"), &[], 1).unwrap();
    l.register_workflow("far", Some("p2"), &[], 2).unwrap();
    l.register_workflow("elsewhere", Some("p3"), &[], 3)
        .unwrap();
    l.register_workflow("near", Some("p1"), &[], 4).unwrap();
    assert!(l.link_repository("p1", "github:o/r", 5).unwrap());
    assert!(l.link_repository("p2", "github:o/r", 6).unwrap());
    assert!(l.link_repository("p3", "github:o/other", 7).unwrap());
    assert!(!l.link_repository("p1", "github:o/r", 8).unwrap());
    assert!(l.link_repository("p1", " ", 9).is_err());
    assert_eq!(l.heredity_of("mine"), vec!["near", "far"]);
    assert_eq!(l.read_only_neighbours_of("mine"), vec!["near", "far"]);
    assert_eq!(
        l.repository_workflows("github:o/r"),
        vec!["mine", "far", "near"]
    );
    // Linking elsewhere later removes nothing.
    l.link_repository("p1", "github:o/other", 10).unwrap();
    assert_eq!(l.heredity_of("mine"), vec!["near", "far", "elsewhere"]);

    let dir = tempfile::tempdir().unwrap();
    let mut index = IndexFile::open(&dir.path().join(INDEX_FILE), false).unwrap();
    l.save(&mut index).unwrap();
    assert_eq!(MemoryLineage::load(&index).unwrap().log(), l.log());
}

#[test]
fn index_file_holds_the_lineage_and_bank_registry() {
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join(INDEX_FILE);
    let mut index = IndexFile::open(&path, false).unwrap();
    let mut l = MemoryLineage::new();
    l.register_workflow("run-1", Some("proj"), &[], 1).unwrap();
    l.register_workflow("run-2", Some("proj"), &["run-1"], 2)
        .unwrap();
    l.save(&mut index).unwrap();
    add_bank(&mut index, "run-1").unwrap();
    add_bank(&mut index, "run-1").unwrap();
    add_bank(&mut index, "run-2").unwrap();
    let again = IndexFile::open(&path, false).unwrap();
    assert_eq!(MemoryLineage::load(&again).unwrap().log(), l.log());
    assert_eq!(known_banks(&again).unwrap(), vec!["run-1", "run-2"]);
    let text = std::fs::read_to_string(&path).unwrap();
    assert!(
        text.starts_with(r#"{"entries":["#) || text.contains(r#""format":"aive-memory-index-v1""#)
    );
    // A long log is chunked under a generation and reads back whole; an older generation is retired.
    let big = "x".repeat(CHUNK_SIZE * 2 + 17);
    let mut idx = IndexFile::open(&dir.path().join("big.json"), false).unwrap();
    idx.put_string("k", &big).unwrap();
    idx.put_string("k", &format!("{big}y")).unwrap();
    let back = IndexFile::open(&dir.path().join("big.json"), false).unwrap();
    assert_eq!(back.get_string("k").unwrap().unwrap(), format!("{big}y"));
    let raw = std::fs::read_to_string(dir.path().join("big.json")).unwrap();
    assert!(
        raw.contains("k.__chunks")
            && raw.contains("k.__chunk.2.0")
            && !raw.contains("k.__chunk.1.0")
    );
    let ro = IndexFile::open(&dir.path().join("missing.json"), true).unwrap();
    assert_eq!(ro.get_string("anything").unwrap(), None);
}

/// U+FF5E comes before U+1F600 as a character, and came after it as a UTF-16 unit.
#[test]
fn a_supplementary_character_sorts_after_every_character_below_it() {
    let dir = tempfile::tempdir().unwrap();
    let mut index = IndexFile::open(&dir.path().join("memory-index.json"), false).unwrap();
    for key in ["\u{1F600}", "\u{FF5E}", "a"] {
        index.put_string(key, "x").unwrap();
    }
    let written = index.to_json();
    let at = |key: &str| written.find(key).unwrap();
    assert!(at("\"k\":\"a\"") < at("\u{FF5E}") && at("\u{FF5E}") < at("\u{1F600}"));
}

#[test]
fn bank_file_stem() {
    assert_eq!(
        memory_bank_file_stem("run-1").unwrap(),
        format!("w-{}-run-1", stable_hash("run-1"))
    );
    assert_eq!(
        memory_bank_file_stem("session:Task 7 / Ünï").unwrap(),
        format!("w-{}-session-task-7-n", stable_hash("session:Task 7 / Ünï"))
    );
    // Over the bytes of the id (Kotlin `StableHashTest` pins the same name).
    assert_eq!(
        memory_bank_file_stem("Ünï \u{1F600}").unwrap(),
        "w-33745479f3c658cb-n"
    );
    assert!(memory_bank_file_stem("   ").is_err());
    let long = "a".repeat(40);
    assert_eq!(
        memory_bank_file_stem(&long).unwrap(),
        format!("w-{}-{}", stable_hash(&long), "a".repeat(32))
    );
}

/// de-Java'd: was `created_at_index_is_added_to_a_kotlin_made_bank_without_a_version_change` (an extra index added to a version-1 bank on open).
/// The index is part of the schema now (a partial index on the clerk-made memories) and the page query walks it.
#[test]
fn the_recent_index_is_in_the_schema_and_the_page_query_walks_it() {
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join("memory.db");
    drop(SqlMemoryStore::open(&path, false).unwrap());
    let c = Connection::open(&path).unwrap();
    let v: i64 = c
        .query_row("PRAGMA user_version", [], |r| r.get(0))
        .unwrap();
    assert_eq!(v, SCHEMA_VERSION);
    let plan: Vec<String> = c
        .prepare(
            "EXPLAIN QUERY PLAN SELECT body FROM memory_node WHERE clerk = 1 ORDER BY created_at DESC, id LIMIT 2",
        )
        .unwrap()
        .query_map([], |r| r.get(3))
        .unwrap()
        .map(|r| r.unwrap())
        .collect();
    assert!(plan[0].contains("memory_node_recent"), "{plan:?}");
    // Only memories of one moment are put in order: the page is not.
    let sorted = plan.iter().find(|p| p.contains("TEMP B-TREE"));
    assert!(sorted.is_none_or(|p| p.contains("LAST TERM")), "{plan:?}");
}

/// A chat is in the file once: its sections, the memories in its own words and its prompt are stretches of it.
#[test]
fn what_is_said_in_a_chat_is_stored_once() {
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join("memory.db");
    // Words that do not repeat, so deflating them saves little.
    let chat: String = (0..4_000u64)
        .map(|i| format!("{:x} ", (i + 1).wrapping_mul(0x9E37_79B9_7F4A_7C15) >> 24))
        .collect();
    let (first, second) = chat.split_at(chat.len() / 2);
    let id = MemoryEpisodeId::new("episode-1");
    let chunk = |n: i32, text: &str| MemorySourceChunk {
        id: MemoryChunkId::new(format!("episode-1:chunk:0:{n}")),
        episode_id: id.clone(),
        ordinal: n,
        kind: MemorySourceKind::UserPrompt,
        label: "User prompt".into(),
        text: text.into(),
        recalled: vec![],
    };
    let episode = MemoryEpisode {
        id: id.clone(),
        source_session_id: "session".into(),
        project_id: None,
        workflow_run_id: None,
        workflow_definition_id: None,
        task_run_id: None,
        task_definition_id: None,
        role_id: None,
        user_prompt: chat.clone(),
        chunks: vec![chunk(0, first), chunk(1, second)],
        created_at_epoch_millis: 1,
        occurred_at_epoch_millis: None,
    };
    let mut all = MemoryStoreMutation {
        episodes_to_add: vec![episode],
        ..Default::default()
    };
    for (i, text) in first.as_bytes().chunks(2_000).enumerate() {
        let text = std::str::from_utf8(text).unwrap();
        let section = MemorySectionId::new(format!("episode-1:section:{i}"));
        all.sections_to_add.push(MemorySection {
            id: section.clone(),
            episode_id: id.clone(),
            source_chunk_ids: vec![MemoryChunkId::new("episode-1:chunk:0:0")],
            ordinal: i as i32,
            text: text.into(),
            metadata: Default::default(),
        });
        let mut node = MemoryNode::new(
            &format!("episode-1:node:{i}"),
            MemoryNodeKind::Deliberation,
            text,
            1,
        )
        .unwrap();
        node.source_section_ids = vec![section];
        all.nodes_to_add.push(node);
    }
    let store = SqlMemoryStore::open(&path, false).unwrap();
    assert!(store.commit(0, &all).unwrap());
    let read = store.read().unwrap();
    assert_eq!(*read.episodes[0], all.episodes_to_add[0]);
    assert!(read.sections.iter().map(|s| &**s).eq(&all.sections_to_add));
    assert!(read.nodes.iter().map(|n| &**n).eq(&all.nodes_to_add));
    drop(store);
    let empty = dir.path().join("empty.db");
    drop(SqlMemoryStore::open(&empty, false).unwrap());
    let bytes = |path: &std::path::Path| std::fs::metadata(path).unwrap().len() as usize;
    let size = bytes(&path) - bytes(&empty);
    assert!(
        size < chat.len() * 3 / 2,
        "{size} bytes for a chat of {}",
        chat.len()
    );
}

/// A link's id names both its ends; the ids that read alike share what is alike, and each comes back as it was.
#[test]
fn every_id_comes_back_as_it_was_written() {
    let store = SqlMemoryStore::in_memory(true).unwrap();
    let ends = [("a", "ab"), ("ab", "a"), ("n:1", "n:11"), ("x|y", "y")];
    let mut edges = Vec::new();
    for (from, to) in ends {
        for id in [
            format!("semantic:s:{from}|{to}"),
            format!("semantic:s:{to}|{from}"),
            format!("no ends {from}"),
            format!("\u{1}{from}\u{2}{to}"),
        ] {
            let edge = MemoryEdge::new(&id, from, to, MemoryRelationKind::SimilarTo, 1).unwrap();
            if !edges.iter().any(|e: &MemoryEdge| e.id == edge.id) {
                edges.push(edge);
            }
        }
    }
    let written = MemoryStoreMutation {
        edges_to_add: edges.clone(),
        ..Default::default()
    };
    assert!(store.commit(0, &written).unwrap());
    let read = store.read().unwrap();
    assert!(read.edges.iter().map(|e| &**e).eq(&edges));
    assert!(
        store.commit(1, &written).is_err(),
        "each is known by its id"
    );
}

fn count(path: &std::path::Path, sql: &str) -> i64 {
    let c = Connection::open(path).unwrap();
    c.query_row(sql, [], |r| r.get(0)).unwrap()
}

/// However many records say a text, and in however many commits, the bank has one row for it.
#[test]
fn a_text_is_one_row_whoever_says_it() {
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join("memory.db");
    let store = SqlMemoryStore::open(&path, true).unwrap();
    let said =
        "The exporter waits for the archive before it writes the ledger of the harbour. ".repeat(3);
    for i in 0..4 {
        let mut nodes = Vec::new();
        for (kind, text) in [
            (MemoryNodeKind::Context, said.as_str()),
            (MemoryNodeKind::Summary, said.as_str()),
            (MemoryNodeKind::NounTag, "ledger"),
        ] {
            let mut node = MemoryNode::new(&format!("{kind:?}-{i}"), kind, text, i).unwrap();
            node.metadata.insert("said".into(), said.clone());
            nodes.push(node);
        }
        let mutation = MemoryStoreMutation {
            nodes_to_add: nodes,
            ..Default::default()
        };
        assert!(store.commit(i, &mutation).unwrap());
    }
    let read = store.read().unwrap();
    let saying = read
        .nodes
        .iter()
        .filter(|n| n.text == said.trim() || n.text == said);
    assert_eq!(saying.count(), 8);
    drop(store);
    let rows = "SELECT count(*) FROM memory_text";
    let distinct = "SELECT count(*) FROM (SELECT DISTINCT start, text FROM memory_text)";
    assert_eq!(count(&path, rows), count(&path, distinct));
    // Each text has one place in the index too.
    assert_eq!(
        count(&path, rows),
        count(&path, "SELECT count(*) FROM memory_text_hash")
    );
    // The long text is deflated, and there is one of it.
    let long = "SELECT count(*) FROM memory_text WHERE typeof(text) = 'blob'";
    assert_eq!(count(&path, long), 1);
}

/// Memories that say the same share a vector, and so does a tag with its own record. One that is replaced goes when nothing is at it.
#[test]
fn a_vector_is_one_row_whoever_is_at_it() {
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join("memory.db");
    let store = SqlMemoryStore::open(&path, true).unwrap();
    let vector = |id: &str, x: f32| StoredVector {
        node_id: id.into(),
        text_hash: 1,
        vector: vec![x, 0.5, -0.25],
    };
    let space = "s@1/3";
    let of = |ids: &[&str]| {
        let ids: Vec<String> = ids.iter().map(|i| i.to_string()).collect();
        let held = store.fetch_vectors(space, &ids).unwrap();
        ids.iter()
            .map(|id| held[id].vector.clone())
            .collect::<Vec<_>>()
    };
    let rows = |table: &str| count(&path, &format!("SELECT count(*) FROM {table}"));
    let all = [vector("a", 1.0), vector("b", 1.0), vector("c", 1.0)];
    store.save_vectors(space, &all).unwrap();
    store
        .link_tags(space, &[("till".into(), vec![1.0, 0.5, -0.25])])
        .unwrap();
    assert_eq!((rows("memory_vector"), rows("memory_vector_bytes")), (3, 1));
    // The same numbers in another space are another vector.
    store.save_vectors("other@1/3", &all[..1]).unwrap();
    assert_eq!(rows("memory_vector_bytes"), 2);

    let shared = of(&["a"]);
    store.save_vectors(space, &[vector("a", -1.0)]).unwrap();
    assert_eq!(rows("memory_vector_bytes"), 3);
    assert_eq!(of(&["b", "c"]), [shared[0].clone(), shared[0].clone()]);
    assert_ne!(of(&["a"]), shared);
    // Nothing is left at the one it had.
    store.save_vectors(space, &[vector("a", 1.0)]).unwrap();
    assert_eq!(rows("memory_vector_bytes"), 2);
    assert_eq!(rows("memory_vector_key"), 2);
    assert_eq!(of(&["a"]), shared);
}
