//! Recall over a lineage of banks, vectors and the bounded-RAM rules, on records built here.

use aive_memory::bank::budget::{snapshot_size, BankBudget};
use aive_memory::bank::codec::java_string_hash;
use aive_memory::bank::store::SqlMemoryStore;
use aive_memory::bank::*;
use aive_memory::recall::bank_recall::SharedBankRecalls;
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
fn a_memory_that_says_all_of_the_question_is_not_crowded_out_by_those_that_share_a_word() {
    // Many memories tagged with one of the words score as much as the one that has them all; it comes last in the bank.
    let mut nodes = Vec::new();
    let mut edges = Vec::new();
    let texts = (0..60)
        .map(|i| format!("gradle note number {i}"))
        .chain(["gradle daemon restarts nightly".to_string()]);
    for (i, text) in texts.enumerate() {
        let (id, tag) = (format!("m{i}"), format!("t{i}"));
        nodes.push(node(&id, MemoryNodeKind::Context, &text, 100));
        nodes.push(node(&tag, MemoryNodeKind::NounTag, "gradle", 100));
        let link = format!("e{i}");
        edges.push(
            MemoryEdge::new(
                link.as_str(),
                tag.as_str(),
                id.as_str(),
                MemoryRelationKind::Indexes,
                100,
            )
            .unwrap(),
        );
    }
    let store = bank(nodes, edges);
    let recall = lineage(&[("own", &store)], &Arc::new(BankBudget::default()));
    let mut q = MemoryQuery::new("gradle daemon restarts nightly").unwrap();
    q.resolution = MemoryResolution::Context;
    q.max_results = 3;
    let found = recall.grip(&q).unwrap();
    assert!(scores(&found).contains_key("m60"));
}

#[test]
fn a_lineage_scores_as_one_merged_bank_does_and_a_consolidated_member_is_recalled() {
    let all = corpus();
    let from = vec![MemoryEdge::new(
        "from",
        "m7",
        "m0",
        MemoryRelationKind::ConsolidatedFrom,
        900,
    )
    .unwrap()];
    let newer = node("m7", MemoryNodeKind::Context, "gradle daemon reuse", 500);

    // One bank holding everything.
    let mut merged_nodes = all.clone();
    merged_nodes.push(newer.clone());
    let merged = bank(merged_nodes, from.clone());
    // The same records over two banks: the parent holds the old memories, the child holds the new one and the link.
    let parent = bank(all, vec![]);
    let child = bank(vec![newer], from);

    let budget = Arc::new(BankBudget::default());
    let one = lineage(&[("merged", &merged)], &budget);
    let two = lineage(&[("child", &child), ("parent", &parent)], &budget);
    let mut q = MemoryQuery::new("gradle daemon build").unwrap();
    q.resolution = MemoryResolution::Context;
    q.max_results = 50;
    let a = one.grip(&q).unwrap();
    let b = two.grip(&q).unwrap();
    assert!(
        scores(&a).contains_key("m0"),
        "a memory another was made from is recalled like any other"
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
    // As of a time before the later memory was made: only what was valid by then.
    let mut then = q.clone();
    then.valid_at_epoch_millis = Some(300);
    let past = two.grip(&then).unwrap();
    assert!(scores(&past).contains_key("m0") && !scores(&past).contains_key("m7"));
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
    let b1 = bank(corpus(), vec![]);
    let one_bank = snapshot_size(&b1.read().unwrap());
    let small = BankBudget::new(one_bank * 3 / 2);
    let b2 = bank(corpus(), vec![]);
    small.snapshot("one", &b1).unwrap();
    small.snapshot("two", &b2).unwrap();
    assert_eq!(
        small.held_banks(),
        1,
        "two banks exceed the room for one and a half: the older is dropped"
    );
    assert_eq!(small.evictions(), 1);
    // Dropped is not lost: recall over both banks still reads every memory of both.
    let r = lineage(
        &[("one", &b1), ("two", &b2)],
        &Arc::new(BankBudget::new(one_bank * 3 / 2)),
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
fn the_budget_counts_the_text_of_a_chat_nothing_was_made_of_yet() {
    let store = bank(vec![], vec![]);
    let empty = snapshot_size(&store.read().unwrap());
    let mut snapshot = store.read().unwrap();
    snapshot.episodes.push(Arc::new(MemoryEpisode {
        id: MemoryEpisodeId::new("long"),
        source_session_id: "session".into(),
        project_id: None,
        workflow_run_id: None,
        workflow_definition_id: None,
        task_run_id: None,
        task_definition_id: None,
        role_id: None,
        user_prompt: "x".repeat(50_000),
        chunks: vec![],
        created_at_epoch_millis: 1,
        occurred_at_epoch_millis: None,
    }));
    assert!(snapshot_size(&snapshot) >= empty + 50_000);
}

#[test]
fn two_lineages_with_a_bank_in_common_read_one_index_of_it() {
    let store = bank(corpus(), vec![]);
    let own = bank(
        vec![node("own", MemoryNodeKind::Context, "gradle of its own", 5)],
        vec![],
    );
    let budget = Arc::new(BankBudget::default());
    let shared = Arc::new(SharedBankRecalls::default());
    let a = lineage(&[("b", &store)], &budget).with_shared_parts(shared.clone());
    let c = lineage(&[("own", &own), ("b", &store)], &budget).with_shared_parts(shared.clone());
    let q = MemoryQuery::new("gradle").unwrap();
    a.grip(&q).unwrap();
    let index = shared.held("b").unwrap();
    c.grip(&q).unwrap();
    assert!(Arc::ptr_eq(&index, &shared.held("b").unwrap()));
    assert_eq!(
        Arc::strong_count(&index),
        3,
        "both lineages and this test hold the one index"
    );
    drop((a, c, index));
    assert!(
        shared.held("b").is_none(),
        "it goes with the last lineage that reads it"
    );
}

#[test]
fn a_memory_hardly_like_the_query_comes_last_but_is_not_left_out() {
    let store = bank(corpus(), vec![]);
    let r = lineage(&[("b", &store)], &Arc::new(BankBudget::default()))
        .with_embedder(Arc::new(Counting(AtomicUsize::new(0))));
    let mut q = MemoryQuery::new("zzz").unwrap();
    q.resolution = MemoryResolution::Context;
    q.max_results = 50;
    assert_eq!(r.grip(&q).unwrap().hits.len(), 7);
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
