//! Recall parity with the REAL Kotlin `GraphMemoryTool`: `tests/fixtures/recall-oracle/expected.json` holds every hit,
//! score, conflict, link and valid-until the Kotlin tool returned over `bank.db` (both written by
//! `tests/fixtures/generator/GenerateRecallOracle.java`; see tests/fixtures/README.md). The Rust recall runs the same
//! queries over the same records and must return the same ids in the same order with the same scores.

use aive_memory::bank::budget::BankBudget;
use aive_memory::bank::codec::java_string_hash;
use aive_memory::bank::store::SqlMemoryStore;
use aive_memory::bank::*;
use aive_memory::recall::vectors::TextEmbedder;
use aive_memory::recall::*;
use rusqlite::Connection;
use serde_json::Value;
use std::sync::Arc;

/// The toy embedder `GenerateRecallOracle.Toy` implements: 8 dimensions from word hashes.
struct Toy;

impl TextEmbedder for Toy {
    fn space(&self) -> String {
        "toy@1/8".into()
    }
    fn dimension(&self) -> usize {
        8
    }
    fn embed(&self, texts: &[String]) -> Vec<Vec<f32>> {
        texts
            .iter()
            .map(|t| {
                let mut v = vec![0f32; 8];
                for w in t.to_lowercase().split(|c: char| !c.is_alphanumeric()) {
                    if w.encode_utf16().count() < 2 {
                        continue;
                    }
                    let h = java_string_hash(w);
                    v[h.rem_euclid(8) as usize] += 1.0;
                    v[(((h as u32) >> 3) as i32).rem_euclid(8) as usize] += 0.5;
                }
                v
            })
            .collect()
    }
}

fn bodies<T: serde::de::DeserializeOwned>(c: &Connection, table: &str) -> Vec<T> {
    let mut s = c
        .prepare(&format!("SELECT body FROM {table} ORDER BY rowid"))
        .unwrap();
    s.query_map([], |r| r.get::<_, String>(0))
        .unwrap()
        .map(|b| serde_json::from_str(&b.unwrap()).unwrap())
        .collect()
}

fn oracle_bank() -> Arc<SqlMemoryStore> {
    let kotlin = Connection::open_with_flags(
        concat!(
            env!("CARGO_MANIFEST_DIR"),
            "/tests/fixtures/recall-oracle/bank.db"
        ),
        rusqlite::OpenFlags::SQLITE_OPEN_READ_ONLY,
    )
    .unwrap();
    let store = Arc::new(SqlMemoryStore::in_memory(false).unwrap());
    let m = MemoryStoreMutation {
        episodes_to_add: bodies(&kotlin, "memory_episode"),
        sections_to_add: bodies(&kotlin, "memory_section"),
        nodes_to_add: bodies(&kotlin, "memory_node"),
        edges_to_add: bodies(&kotlin, "memory_edge"),
        ..Default::default()
    };
    assert!(store.commit(0, &m).unwrap());
    store
}

fn recall(store: &Arc<SqlMemoryStore>, with_embedder: bool) -> GraphRecall {
    let r = GraphRecall::new(
        vec![RecallBank {
            identity: "bank".into(),
            store: store.clone(),
        }],
        Arc::new(BankBudget::default()),
    );
    if with_embedder {
        r.with_embedder(Arc::new(Toy))
    } else {
        r
    }
}

fn resolution(name: &str) -> MemoryResolution {
    match name {
        "Category" => MemoryResolution::Category,
        "Summary" => MemoryResolution::Summary,
        "Phrase" => MemoryResolution::Phrase,
        "Tag" => MemoryResolution::Tag,
        _ => MemoryResolution::Context,
    }
}

fn ids(v: &Value) -> Vec<String> {
    v.as_array()
        .unwrap()
        .iter()
        .map(|x| x.as_str().unwrap().to_string())
        .collect()
}

fn check(case: &Value, hits: &[MemoryRecallHit], exact: &mut usize, total: &mut usize) {
    let expected = case["hits"].as_array().unwrap();
    let label = format!("{case}").chars().take(160).collect::<String>();
    assert_eq!(
        hits.iter()
            .map(|h| h.node.id.value.clone())
            .collect::<Vec<_>>(),
        expected
            .iter()
            .map(|e| e["id"].as_str().unwrap().to_string())
            .collect::<Vec<_>>(),
        "ids/order of {label}"
    );
    for (h, e) in hits.iter().zip(expected) {
        let want = e["score"].as_f64().unwrap() as f32;
        assert!(
            (h.score - want).abs() <= 1e-6,
            "score of {} in {label}: rust {} kotlin {}",
            h.node.id.value,
            h.score,
            want
        );
        *total += 1;
        if h.score == want {
            *exact += 1;
        }
        assert_eq!(
            h.conflicts
                .iter()
                .map(|n| n.id.value.clone())
                .collect::<Vec<_>>(),
            ids(&e["conflicts"]),
            "conflicts of {} in {label}",
            h.node.id.value
        );
        assert_eq!(
            h.deliberations
                .iter()
                .map(|n| n.id.value.clone())
                .collect::<Vec<_>>(),
            ids(&e["deliberations"])
        );
        assert_eq!(
            h.outline
                .iter()
                .map(|n| n.id.value.clone())
                .collect::<Vec<_>>(),
            ids(&e["outline"])
        );
        assert_eq!(
            h.valid_until_epoch_millis,
            e["validUntil"].as_i64(),
            "validUntil of {} in {label}",
            h.node.id.value
        );
        assert_eq!(
            h.pair_summaries
                .iter()
                .map(|p| p.edge_id.value.clone())
                .collect::<Vec<_>>(),
            ids(&e["pairs"]),
            "linked pairs of {} in {label}",
            h.node.id.value
        );
    }
}

#[test]
fn rust_recall_equals_the_kotlin_tool_over_the_same_bank() {
    let oracle: Value = serde_json::from_str(
        &std::fs::read_to_string(concat!(
            env!("CARGO_MANIFEST_DIR"),
            "/tests/fixtures/recall-oracle/expected.json"
        ))
        .unwrap(),
    )
    .unwrap();
    let store = oracle_bank();
    let plain = recall(&store, false);
    let semantic = recall(&store, true);
    let (mut exact, mut total, mut cases) = (0usize, 0usize, 0usize);
    for case in oracle["cases"].as_array().unwrap() {
        cases += 1;
        match case["op"].as_str().unwrap() {
            "grip" => {
                let mut q = MemoryQuery::new(case["text"].as_str().unwrap()).unwrap();
                q.resolution = resolution(case["resolution"].as_str().unwrap());
                q.max_results = case["max"].as_u64().unwrap() as usize;
                q.include_conflicts = case["conflicts"].as_bool().unwrap();
                q.scope.project_id = case["project"].as_str().map(str::to_string);
                q.expansion_terms = case["expansion"]
                    .as_str()
                    .unwrap()
                    .split(',')
                    .filter(|s| !s.is_empty())
                    .map(str::to_string)
                    .collect();
                q.valid_at_epoch_millis = case["validAt"].as_i64();
                let r = if case["embedder"].as_bool().unwrap() {
                    &semantic
                } else {
                    &plain
                };
                let bundle = r.grip(&q).unwrap();
                check(case, &bundle.hits, &mut exact, &mut total);
            }
            "tags" => {
                let tags: Vec<&str> = case["tags"].as_str().unwrap().split(',').collect();
                let mut q = MemoryTagQuery::new(&tags).unwrap();
                q.resolution = resolution(case["resolution"].as_str().unwrap());
                q.max_results = case["max"].as_u64().unwrap() as usize;
                check(
                    case,
                    &plain.grip_tags(&q).unwrap().hits,
                    &mut exact,
                    &mut total,
                );
            }
            "expand" => {
                let hits = plain
                    .expand(
                        &MemoryNodeId::new(case["node"].as_str().unwrap()),
                        resolution(case["resolution"].as_str().unwrap()),
                        case["max"].as_u64().unwrap() as usize,
                        true,
                    )
                    .unwrap();
                check(case, &hits, &mut exact, &mut total);
            }
            "frequency" => {
                let (memories, all) = plain
                    .term_frequency(case["term"].as_str().unwrap())
                    .unwrap();
                assert_eq!(
                    (memories as i64, all as i64),
                    (
                        case["memories"].as_i64().unwrap(),
                        case["total"].as_i64().unwrap()
                    ),
                    "frequency of {}",
                    case["term"]
                );
            }
            other => panic!("unknown op {other}"),
        }
    }
    eprintln!("{cases} cases, {exact} of {total} scores bit-identical, the rest within 1e-6");
    assert!(cases >= 30 && total > 200);
}
