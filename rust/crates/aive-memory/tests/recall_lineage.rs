//! Recall over a lineage of banks, vectors and the bounded-RAM rules, on records built here.

use aive_memory::bank::budget::BankBudget;
use aive_memory::bank::codec::java_string_hash;
use aive_memory::bank::store::SqlMemoryStore;
use aive_memory::bank::*;
use aive_memory::recall::vectors::TextEmbedder;
use aive_memory::recall::*;
use std::collections::BTreeMap;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::Arc;

fn node(id: &str, kind: MemoryNodeKind, text: &str, at: i64) -> MemoryNode {
    MemoryNode::new(id, kind, text, at).unwrap()
}

fn bank(nodes: Vec<MemoryNode>, edges: Vec<MemoryEdge>) -> Arc<SqlMemoryStore> {
    let store = Arc::new(SqlMemoryStore::in_memory(true).unwrap());
    assert!(store
        .commit(
            0,
            &MemoryStoreMutation {
                nodes_to_add: nodes,
                edges_to_add: edges,
                ..Default::default()
            }
        )
        .unwrap());
    store
}

fn lineage(banks: &[(&str, &Arc<SqlMemoryStore>)], budget: &Arc<BankBudget>) -> GraphRecall {
    GraphRecall::new(
        banks
            .iter()
            .map(|(i, s)| RecallBank {
                identity: i.to_string(),
                store: (*s).clone(),
            })
            .collect(),
        budget.clone(),
    )
}

fn scores(b: &MemoryRecallBundle) -> BTreeMap<String, f32> {
    b.hits
        .iter()
        .map(|h| (h.node.id.value.clone(), h.score))
        .collect()
}

fn corpus() -> Vec<MemoryNode> {
    let texts = [
        "gradle build daemon restarts every run",
        "the rust build is quick",
        "daemon startup repeats on each gradle build",
        "kotlin compile cache helps the build",
        "unrelated words about weather and tea",
        "build build build repeated word",
        "cache invalidation of the gradle daemon",
    ];
    texts
        .iter()
        .enumerate()
        .map(|(i, t)| node(&format!("m{i}"), MemoryNodeKind::Context, t, 100 + i as i64))
        .collect()
}

#[test]
fn a_lineage_scores_as_one_merged_bank_does_and_supersession_crosses_banks() {
    let all = corpus();
    let supersede =
        vec![MemoryEdge::new("sup", "m7", "m0", MemoryRelationKind::Supersedes, 900).unwrap()];
    let newer = node("m7", MemoryNodeKind::Context, "gradle daemon reuse", 500);

    // One bank holding everything.
    let mut merged_nodes = all.clone();
    merged_nodes.push(newer.clone());
    let merged = bank(merged_nodes, supersede.clone());
    // The same records over two banks: the parent holds the old memories, the child holds the new one and the link.
    let parent = bank(all, vec![]);
    let child = bank(vec![newer], supersede);

    let budget = Arc::new(BankBudget::default());
    let one = lineage(&[("merged", &merged)], &budget);
    let two = lineage(&[("child", &child), ("parent", &parent)], &budget);
    let mut q = MemoryQuery::new("gradle daemon build").unwrap();
    q.resolution = MemoryResolution::Context;
    q.max_results = 50;
    let a = one.grip(&q).unwrap();
    let b = two.grip(&q).unwrap();
    assert!(
        !scores(&a).contains_key("m0"),
        "a memory a link in any bank supersedes is not recalled"
    );
    assert_eq!(
        scores(&a),
        scores(&b),
        "BM25 over the lineage equals BM25 over the merged bank"
    );
    assert_eq!(
        one.term_frequency("gradle").unwrap(),
        two.term_frequency("gradle").unwrap()
    );
    assert!(scores(&b).contains_key("m7") && scores(&b).contains_key("m2"));
    // As of a time before the link: the superseded memory is valid then.
    let mut then = q.clone();
    then.valid_at_epoch_millis = Some(300);
    let past = two.grip(&then).unwrap();
    assert!(scores(&past).contains_key("m0") && !scores(&past).contains_key("m7"));
    assert_eq!(
        past.hits
            .iter()
            .find(|h| h.node.id.value == "m0")
            .unwrap()
            .valid_until_epoch_millis,
        Some(500),
        "a supersession ends validity at the superseding memory's valid-from"
    );
}

#[test]
fn a_bank_is_held_once_however_many_views_read_it() {
    let store = bank(corpus(), vec![]);
    let budget = Arc::new(BankBudget::default());
    let a = lineage(&[("b", &store)], &budget);
    let c = lineage(&[("b", &store)], &budget);
    let q = MemoryQuery::new("gradle").unwrap();
    a.grip(&q).unwrap();
    c.grip(&q).unwrap();
    assert_eq!(budget.held_banks(), 1);
    assert_eq!(budget.held_memories(), 7);
    let first = budget.snapshot("b", &store).unwrap();
    assert!(
        Arc::ptr_eq(&first, &budget.snapshot("b", &store).unwrap()),
        "one decoded copy"
    );
    // The bank grows: the new snapshot shares every record the first decoded, and recall sees the new memory.
    assert!(store
        .commit(
            1,
            &MemoryStoreMutation {
                nodes_to_add: vec![node(
                    "late",
                    MemoryNodeKind::Context,
                    "gradle arrived late",
                    999
                )],
                ..Default::default()
            }
        )
        .unwrap());
    let grown = budget.snapshot("b", &store).unwrap();
    assert!(Arc::ptr_eq(&first.nodes[0], &grown.nodes[0]));
    let mut q = MemoryQuery::new("gradle late").unwrap();
    q.resolution = MemoryResolution::Context;
    assert!(a
        .grip(&q)
        .unwrap()
        .hits
        .iter()
        .any(|h| h.node.id.value == "late"));
    assert_eq!(budget.held_memories(), 8);
}

#[test]
fn the_budget_drops_the_least_recently_used_bank_and_deletes_nothing() {
    let small = BankBudget::new(10);
    let b1 = bank(corpus(), vec![]);
    let b2 = bank(corpus(), vec![]);
    small.snapshot("one", &b1).unwrap();
    small.snapshot("two", &b2).unwrap();
    assert_eq!(
        small.held_banks(),
        1,
        "7 + 7 memories exceed 10: the older bank is dropped"
    );
    assert_eq!(small.evictions(), 1);
    // Dropped is not lost: recall over both banks still reads every memory of both.
    let r = lineage(
        &[("one", &b1), ("two", &b2)],
        &Arc::new(BankBudget::new(10)),
    );
    let mut q = MemoryQuery::new("gradle daemon").unwrap();
    q.resolution = MemoryResolution::Context;
    q.max_results = 50;
    let hits = r.grip(&q).unwrap().hits;
    assert!(!hits.is_empty());
    // Shadowed duplicates (the same id in both banks) are one memory: the first bank's copy.
    let ids: Vec<&str> = hits.iter().map(|h| h.node.id.value.as_str()).collect();
    assert_eq!(
        ids.len(),
        ids.iter().collect::<std::collections::HashSet<_>>().len()
    );
}

/// Counts how many texts it was asked to embed.
struct Counting(AtomicUsize);

impl TextEmbedder for Counting {
    fn space(&self) -> String {
        "count@1/4".into()
    }
    fn dimension(&self) -> usize {
        4
    }
    fn embed(&self, texts: &[String]) -> Vec<Vec<f32>> {
        self.0.fetch_add(texts.len(), Ordering::SeqCst);
        texts
            .iter()
            .map(|t| {
                (0..4)
                    .map(|i| ((java_string_hash(t).wrapping_add(i * 7919)) % 17) as f32 + 1.0)
                    .collect()
            })
            .collect()
    }
}

#[test]
fn vectors_are_saved_in_the_own_bank_and_not_made_again() {
    let store = bank(corpus(), vec![]);
    let embedder = Arc::new(Counting(AtomicUsize::new(0)));
    let first = GraphRecall::new(
        vec![RecallBank {
            identity: "b".into(),
            store: store.clone(),
        }],
        Arc::new(BankBudget::default()),
    )
    .with_embedder(embedder.clone());
    let q = MemoryQuery::new("gradle daemon").unwrap();
    first.grip(&q).unwrap();
    assert_eq!(
        embedder.0.load(Ordering::SeqCst),
        7 + 1,
        "every memory once, and the query"
    );
    assert_eq!(
        store
            .fetch_vectors("count@1/4", &["m0".into(), "m6".into()])
            .unwrap()
            .len(),
        2,
        "saved with the bank"
    );
    // A restart: a new recall over the same bank embeds only the query.
    let again = GraphRecall::new(
        vec![RecallBank {
            identity: "b".into(),
            store: store.clone(),
        }],
        Arc::new(BankBudget::default()),
    )
    .with_embedder(embedder.clone());
    again.grip(&q).unwrap();
    assert_eq!(embedder.0.load(Ordering::SeqCst), 7 + 1 + 1);
    // A memory whose text changed under the same id is made again; a vector for old text is ignored.
    let hash = java_string_hash("gradle build daemon restarts every run");
    let mut stale = store
        .fetch_vectors("count@1/4", &["m0".into()])
        .unwrap()
        .remove("m0")
        .unwrap();
    assert_eq!(stale.text_hash, hash);
    stale.text_hash = 1;
    store.save_vectors("count@1/4", &[stale]).unwrap();
    let third = GraphRecall::new(
        vec![RecallBank {
            identity: "b".into(),
            store: store.clone(),
        }],
        Arc::new(BankBudget::default()),
    )
    .with_embedder(embedder.clone());
    third.grip(&q).unwrap();
    assert_eq!(embedder.0.load(Ordering::SeqCst), 7 + 1 + 1 + 1 + 1);
}

#[test]
fn the_outline_above_a_hit_is_its_summary_tree_path() {
    let mut leaf = node("leaf", MemoryNodeKind::Outline, "paragraph one", 5);
    leaf.metadata.insert("outlineLeaf".into(), "true".into());
    leaf.source_section_ids = vec![MemorySectionId::new("sec-1")];
    let mid = node("mid", MemoryNodeKind::Outline, "segment", 4);
    let root = node(
        "outline:ep-1:0",
        MemoryNodeKind::Outline,
        "the whole episode",
        3,
    );
    let mut memory = node("mem", MemoryNodeKind::Context, "gradle daemon restarts", 6);
    memory.source_section_ids = vec![MemorySectionId::new("sec-1")];
    let edges = vec![
        MemoryEdge::new("o1", "mid", "leaf", MemoryRelationKind::Outlines, 7).unwrap(),
        MemoryEdge::new(
            "o2",
            "outline:ep-1:0",
            "mid",
            MemoryRelationKind::Outlines,
            8,
        )
        .unwrap(),
    ];
    let store = bank(vec![memory, leaf, mid, root], edges);
    let r = lineage(&[("b", &store)], &Arc::new(BankBudget::default()));
    let mut q = MemoryQuery::new("gradle daemon").unwrap();
    q.resolution = MemoryResolution::Context;
    let hit = &r.grip(&q).unwrap().hits[0];
    assert_eq!(hit.node.id.value, "mem");
    assert_eq!(
        hit.outline
            .iter()
            .map(|n| n.id.value.as_str())
            .collect::<Vec<_>>(),
        vec!["outline:ep-1:0", "mid"]
    );
}

#[test]
fn a_divergent_pair_comes_back_as_one_unit_and_ties_are_deterministic() {
    let a = node(
        "a",
        MemoryNodeKind::Context,
        "the deploy uses blue green",
        10,
    );
    let b = node("b", MemoryNodeKind::Context, "the deploy uses canary", 11);
    let c1 = node("c1", MemoryNodeKind::Context, "identical tie text here", 12);
    let c2 = node("c2", MemoryNodeKind::Context, "identical tie text here", 12);
    let c0 = node("c0", MemoryNodeKind::Context, "identical tie text here", 12);
    let store = bank(
        vec![a, b, c1, c2, c0],
        vec![MemoryEdge::new("d", "a", "b", MemoryRelationKind::Diverges, 20).unwrap()],
    );
    let r = lineage(&[("b", &store)], &Arc::new(BankBudget::default()));
    let mut q = MemoryQuery::new("blue green deploy").unwrap();
    q.resolution = MemoryResolution::Context;
    let hit = &r.grip(&q).unwrap().hits[0];
    assert_eq!(hit.node.id.value, "a");
    assert_eq!(
        hit.conflicts
            .iter()
            .map(|n| n.id.value.as_str())
            .collect::<Vec<_>>(),
        vec!["b"]
    );
    assert_eq!(hit.pair_summaries.len(), 1, "the divergent partner is delivered with it, so their link is listed (no summary written yet)");
    assert_eq!(
        (
            hit.pair_summaries[0].partner.value.as_str(),
            hit.pair_summaries[0].summary.is_none()
        ),
        ("b", true)
    );
    // Equal scores, equal everything: the final order is the id's.
    let mut t = MemoryQuery::new("identical tie text").unwrap();
    t.resolution = MemoryResolution::Context;
    let order: Vec<String> = r
        .grip(&t)
        .unwrap()
        .hits
        .iter()
        .map(|h| h.node.id.value.clone())
        .collect();
    assert_eq!(order, vec!["c0", "c1", "c2"]);
    for _ in 0..5 {
        let again: Vec<String> = r
            .grip(&t)
            .unwrap()
            .hits
            .iter()
            .map(|h| h.node.id.value.clone())
            .collect();
        assert_eq!(again, order);
    }
}
