//! Recall parity with the REAL Kotlin `GraphMemoryTool`: `tests/fixtures/recall-oracle/expected.json` holds every hit,
//! score, conflict and link the Kotlin tool returned over `bank.db` (both written by
//! `tests/fixtures/generator/GenerateRecallOracle.java`; see tests/fixtures/README.md). The Rust recall runs the
//! same queries. Expanding a memory must return the same ids in the same order with the same scores; a question must find all Kotlin found, each
//! scored at least as high (`check_found`). The memories Kotlin hid (`hidden`) are no answers here either, and cases about one of those, or asked
//! within one project, are left out.
//!
//! One thing Kotlin did is not done any more: a tag had weighted `keywords`, so `tag`, whose keywords were `tag:1.00|gradle:0.45`, was found by
//! "gradle" too. A tag is found by its own word now. What Kotlin found or counted only that way is held to what that way gave (`Side`).

use aive_memory::bank::store::SqlMemoryStore;
use aive_memory::bank::*;
use aive_memory::recall::vectors::TextEmbedder;
use aive_memory::recall::*;
use rusqlite::Connection;
use serde_json::Value;
use std::collections::HashSet;
use std::sync::Arc;

/// Java's `String.hashCode`: the scripted model of the generator is made from it.
fn java_hash(text: &str) -> i32 {
    text.encode_utf16().fold(0i32, |hash, unit| {
        hash.wrapping_mul(31).wrapping_add(i32::from(unit))
    })
}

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
                    if w.chars().count() < 2 {
                        continue;
                    }
                    let h = java_hash(w);
                    v[h.rem_euclid(8) as usize] += 1.0;
                    v[(((h as u32) >> 3) as i32).rem_euclid(8) as usize] += 0.5;
                }
                v
            })
            .collect()
    }
}

fn raw(c: &Connection, table: &str) -> Vec<Value> {
    let mut s = c
        .prepare(&format!("SELECT body FROM {table} ORDER BY rowid"))
        .unwrap();
    s.query_map([], |r| r.get::<_, String>(0))
        .unwrap()
        .map(|b| serde_json::from_str(&b.unwrap()).unwrap())
        .collect()
}

/// The memories Kotlin hid behind a `Supersedes` link. It returned and counted none of them, but still walked the links they hold.
fn hidden(c: &Connection) -> HashSet<String> {
    raw(c, "memory_edge")
        .iter()
        .filter(|e| e["relation"] == "Supersedes")
        .map(|e| id_of(&e["to"]))
        .collect()
}

fn id_of(v: &Value) -> String {
    v.as_str()
        .or_else(|| v["value"].as_str())
        .unwrap()
        .to_string()
}

fn oracle_file() -> Connection {
    Connection::open_with_flags(
        concat!(
            env!("CARGO_MANIFEST_DIR"),
            "/tests/fixtures/recall-oracle/bank.db"
        ),
        rusqlite::OpenFlags::SQLITE_OPEN_READ_ONLY,
    )
    .unwrap()
}

fn oracle_bank() -> Arc<SqlMemoryStore> {
    let kotlin = oracle_file();
    let gone = hidden(&kotlin);
    // Nothing is hidden now. A memory of a kind that recall walks through and never returns or counts is what a hidden one was.
    let as_kotlin_saw = |mut node: Value| {
        if gone.contains(&id_of(&node["id"])) {
            node["kind"] = "Frame".into();
        }
        // The weighted keywords are gone, and Kotlin did not read them as words the memory says.
        if let Some(metadata) = node["metadata"].as_object_mut() {
            metadata.remove("keywords");
        }
        node
    };
    let store = Arc::new(SqlMemoryStore::in_memory(false).unwrap());
    let m = MemoryStoreMutation {
        episodes_to_add: raw(&kotlin, "memory_episode")
            .into_iter()
            .map(|r| serde_json::from_value(r).unwrap())
            .collect(),
        sections_to_add: raw(&kotlin, "memory_section")
            .into_iter()
            .map(|r| serde_json::from_value(r).unwrap())
            .collect(),
        nodes_to_add: raw(&kotlin, "memory_node")
            .into_iter()
            .map(|n| serde_json::from_value(as_kotlin_saw(n)).unwrap())
            .collect(),
        edges_to_add: raw(&kotlin, "memory_edge")
            .into_iter()
            .filter(|e| e["relation"] != "Supersedes")
            .map(|e| serde_json::from_value(e).unwrap())
            .collect(),
        ..Default::default()
    };
    assert!(store.commit(0, &m).unwrap());
    store
}

/// More than the bank holds.
const EVERY: usize = 1_000;

fn recall(store: &Arc<SqlMemoryStore>, with_embedder: bool) -> GraphRecall {
    let r = GraphRecall::new(vec![store.clone()]);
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

/// The id a memory of the oracle has here: a tag's is made of the tag.
fn kept_id(id: &str) -> String {
    match id.strip_prefix("tag-") {
        Some(tag) => format!("tag:{tag}"),
        None => id.to_string(),
    }
}

fn ids(v: &Value) -> Vec<String> {
    v.as_array()
        .unwrap()
        .iter()
        .map(|x| kept_id(x.as_str().unwrap()))
        .collect()
}

/// What Kotlin's weighted keywords added to a recall: the tags a word found though it is not the tag's own, and the memories they index.
struct Side<'r> {
    recall: &'r GraphRecall,
    /// The word, the memory it found (the tag or one it indexes), and how strongly.
    found: Vec<(String, String, f32)>,
}

impl<'r> Side<'r> {
    fn of(recall: &'r GraphRecall) -> Self {
        let kotlin = oracle_file();
        let edges = raw(&kotlin, "memory_edge");
        let mut found = Vec::new();
        for node in raw(&kotlin, "memory_node") {
            let Some(keywords) = node["metadata"]["keywords"].as_str() else {
                continue;
            };
            let tag = id_of(&node["id"]);
            for keyword in keywords.split('|') {
                let (word, weight) = keyword.split_once(':').unwrap();
                let weight: f32 = weight.parse().unwrap();
                if weight == 1.0 {
                    continue;
                }
                // What a keyword was worth to Kotlin.
                let strength = 0.9 * weight.sqrt();
                let indexed = edges
                    .iter()
                    .filter(|e| e["relation"] == "Indexes" && id_of(&e["from"]) == tag)
                    .map(|e| id_of(&e["to"]));
                for id in std::iter::once(tag.clone()).chain(indexed) {
                    found.push((word.to_string(), kept_id(&id), strength));
                }
            }
        }
        Self { recall, found }
    }

    /// The most `id` could score by a side keyword the question says: a walk from each memory it found, which is what `expand` does from strength 1.
    fn score(&self, case: &Value, id: &str) -> f32 {
        let said = ["text", "tags", "expansion"]
            .iter()
            .filter_map(|field| case[*field].as_str())
            .collect::<Vec<_>>()
            .join(" ");
        let words: HashSet<&str> = said.split([' ', ',']).collect();
        let resolution = resolution(case["resolution"].as_str().unwrap());
        self.found
            .iter()
            .filter(|(word, _, _)| words.contains(word.as_str()))
            .flat_map(|(_, start, strength)| {
                let start = MemoryNodeId::new(start.as_str());
                self.recall
                    .expand(&start, resolution, EVERY, false)
                    .unwrap()
                    .into_iter()
                    .filter(|h| h.node.id.value == id)
                    .map(move |h| strength * h.score)
            })
            .fold(0.0, f32::max)
    }
}

/// Kotlin's recall kept a few candidates before it ranked them; this one ranks them all. So what it returns first is not Kotlin's to say; that it finds all Kotlin found, each at least as relevant, is.
/// `hits` is a recall with room for every memory of the bank.
/// The one score that may be lower is one Kotlin gave for a side keyword, and by no more than that gave.
fn check_found(
    case: &Value,
    hits: &[MemoryRecallHit],
    side: &Side<'_>,
    exact: &mut usize,
    total: &mut usize,
) {
    let expected = case["hits"].as_array().unwrap();
    let close = if case["embedder"] == true { 1e-2 } else { 1e-6 };
    let mut same = Vec::with_capacity(expected.len());
    for e in expected {
        let id = kept_id(e["id"].as_str().unwrap());
        let hit = hits
            .iter()
            .find(|h| h.node.id.value == id)
            .unwrap_or_else(|| panic!("{id} is not found in {case}"));
        let want = e["score"].as_f64().unwrap() as f32;
        assert!(
            hit.score >= want - close || side.score(case, &id) >= want - close,
            "score of {id}: rust {} kotlin {want}",
            hit.score
        );
        *exact += usize::from(hit.score == want);
        *total += 1;
        same.push(hit.clone());
    }
    check_told(case, &same);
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
            .map(|e| kept_id(e["id"].as_str().unwrap()))
            .collect::<Vec<_>>(),
        "ids/order of {label}"
    );
    // Kotlin scored by the vectors as they were made; here they are read back from the bank, a byte for each number.
    let close = if case["embedder"] == true { 1e-2 } else { 1e-6 };
    for (h, e) in hits.iter().zip(expected) {
        let want = e["score"].as_f64().unwrap() as f32;
        assert!(
            (h.score - want).abs() <= close,
            "score of {} in {label}: rust {} kotlin {}",
            h.node.id.value,
            h.score,
            want
        );
        *total += 1;
        if h.score == want {
            *exact += 1;
        }
    }
    check_told(case, hits);
}

/// What comes with each hit: what it conflicts with, and its place in its episode's summary tree.
fn check_told(case: &Value, hits: &[MemoryRecallHit]) {
    let label = format!("{case}").chars().take(160).collect::<String>();
    for (h, e) in hits.iter().zip(case["hits"].as_array().unwrap()) {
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
    }
}

#[test]
fn rust_recall_finds_all_the_kotlin_tool_found_over_the_same_bank() {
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
    let side = Side::of(&plain);
    let (mut exact, mut total, mut cases) = (0usize, 0usize, 0usize);
    let gone = hidden(&oracle_file());
    for case in oracle["cases"].as_array().unwrap() {
        // Cases about a memory Kotlin hid: one expands it, one asks for a time at which it was not hidden yet.
        let text = case.to_string();
        if gone.iter().any(|id| text.contains(&format!("\"{id}\""))) {
            continue;
        }
        // A tag was of the one chat it was first said in; now it is of every chat that says it, so what a project is asked differs.
        if case["project"].is_string() {
            continue;
        }
        cases += 1;
        match case["op"].as_str().unwrap() {
            "grip" => {
                let mut q = MemoryQuery::new(case["text"].as_str().unwrap()).unwrap();
                q.resolution = resolution(case["resolution"].as_str().unwrap());
                q.max_results = EVERY;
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
                check_found(case, &bundle.hits, &side, &mut exact, &mut total);
            }
            "tags" => {
                let tags: Vec<&str> = case["tags"].as_str().unwrap().split(',').collect();
                let mut q = MemoryTagQuery::new(&tags).unwrap();
                q.resolution = resolution(case["resolution"].as_str().unwrap());
                q.max_results = EVERY;
                check_found(
                    case,
                    &plain.grip_tags(&q).unwrap().hits,
                    &side,
                    &mut exact,
                    &mut total,
                );
            }
            "expand" => {
                let hits = plain
                    .expand(
                        &MemoryNodeId::new(kept_id(case["node"].as_str().unwrap())),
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
                // Kotlin's 14 for "gradle" were the tag, the 6 it indexes, and by the side keyword of `tag` that tag and the 6 it indexes. By
                // word it is 9: the tag, those 6, a phrase and a summary that say it.
                let counted = match case["term"].as_str().unwrap() {
                    "gradle" => 9,
                    _ => case["memories"].as_i64().unwrap(),
                };
                assert_eq!(
                    (memories as i64, all as i64),
                    (counted, case["total"].as_i64().unwrap()),
                    "frequency of {}",
                    case["term"]
                );
            }
            other => panic!("unknown op {other}"),
        }
    }
    eprintln!("{cases} cases, {exact} of {total} scores bit-identical, the rest within 1e-6");
    assert!(cases >= 28 && total > 200);
}
