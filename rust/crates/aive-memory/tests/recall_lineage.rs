//! Recall over a lineage of banks and vectors, on records built here.

use aive_memory::bank::codec::text_hash;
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

fn lineage(banks: &[&Arc<SqlMemoryStore>]) -> GraphRecall {
    GraphRecall::new(banks.iter().map(|s| (*s).clone()).collect())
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
    let recall = lineage(&[&store]);
    let mut q = MemoryQuery::new("gradle daemon restarts nightly").unwrap();
    q.resolution = MemoryResolution::Context;
    q.max_results = 3;
    let found = recall.grip(&q).unwrap();
    assert!(scores(&found).contains_key("m60"));
}

/// Forty memories that say "gradle" alike, and a digest that only the last of them leads to.
fn forty_and_a_digest(first: MemoryNodeKind, link: MemoryRelationKind) -> Arc<SqlMemoryStore> {
    let mut nodes: Vec<MemoryNode> = (0..40)
        .map(|i| node(&format!("m{i:02}"), first, &format!("gradle {i:02}"), 100))
        .collect();
    nodes.push(node(
        "digest",
        MemoryNodeKind::Summary,
        "monthly report",
        100,
    ));
    let edge = MemoryEdge::new("e", "digest", "m39", link, 100).unwrap();
    bank(nodes, vec![edge])
}

#[test]
fn no_memory_is_left_out_before_the_ranking_has_seen_it() {
    // Asked for one summary: a list of seeds cut short never comes to the memory that leads to it.
    let by_words = forty_and_a_digest(MemoryNodeKind::Context, MemoryRelationKind::Summarizes);
    let mut q = MemoryQuery::new("gradle").unwrap();
    q.resolution = MemoryResolution::Summary;
    q.max_results = 1;
    let found = lineage(&[&by_words]).grip(&q).unwrap();
    assert!(scores(&found).contains_key("digest"));

    let by_tag = forty_and_a_digest(MemoryNodeKind::Category, MemoryRelationKind::AssociatedWith);
    let mut q = MemoryTagQuery::new(&["gradle"]).unwrap();
    q.resolution = MemoryResolution::Summary;
    q.max_results = 1;
    let found = lineage(&[&by_tag]).grip_tags(&q).unwrap();
    assert!(scores(&found).contains_key("digest"));
}

/// More memories hold one word than one piece of a list has room for, and they come in many commits: each is in the answer, and each is found by
/// the one word nobody else says, whether its bank is asked alone or as an ancestor's.
#[test]
fn every_memory_of_a_large_bank_is_recalled() {
    const MEMORIES: usize = 1_500;
    let store = Arc::new(SqlMemoryStore::in_memory(true).unwrap());
    let id = |i: usize| format!("episode-1:node:{i}");
    for (revision, some) in (0..MEMORIES).collect::<Vec<_>>().chunks(100).enumerate() {
        let mut nodes = Vec::new();
        // Written backwards, so the numbers of a list do not come in order.
        for i in some.iter().rev() {
            let text = format!("gradle keeps word{i}x");
            nodes.push(node(&id(*i), MemoryNodeKind::Context, &text, 100));
        }
        let added = MemoryStoreMutation {
            nodes_to_add: nodes,
            ..Default::default()
        };
        assert!(store.commit(revision as i64, &added).unwrap());
    }
    let own = bank(corpus(), vec![]);
    for (recall, others) in [
        (lineage(&[&store]), 0),
        // Three of the own bank's say it too.
        (lineage(&[&own, &store]), 3),
    ] {
        let mut q = MemoryQuery::new("gradle").unwrap();
        q.resolution = MemoryResolution::Context;
        q.max_results = MEMORIES * 2;
        let found = scores(&recall.grip(&q).unwrap());
        assert!((0..MEMORIES).all(|i| found.contains_key(&id(i))));
        assert_eq!(
            recall.term_frequency("gradle").unwrap().0,
            MEMORIES + others
        );
        for i in (0..MEMORIES).step_by(97) {
            let mut q = MemoryQuery::new(&format!("word{i}x")).unwrap();
            q.resolution = MemoryResolution::Context;
            q.max_results = 1;
            let hits = recall.grip(&q).unwrap().hits;
            assert_eq!(hits[0].node.id.value, id(i));
        }
    }
}

#[test]
fn importance_orders_memories_that_are_alike_in_all_else() {
    let mut slight = node("a", MemoryNodeKind::Context, "gradle build daemon", 100);
    (slight.salience, slight.confidence) = (0.01, 0.01);
    let mut weighty = node("b", MemoryNodeKind::Context, "gradle build daemon", 100);
    (weighty.salience, weighty.confidence) = (1.0, 1.0);
    let store = bank(vec![weighty, slight], vec![]);
    let mut q = MemoryQuery::new("gradle daemon").unwrap();
    q.resolution = MemoryResolution::Context;
    let found = lineage(&[&store]).grip(&q).unwrap();
    let order: Vec<&str> = found
        .hits
        .iter()
        .map(|h| h.node.id.value.as_str())
        .collect();
    assert_eq!(order, ["b", "a"], "the more important comes first");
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

    let one = lineage(&[&merged]);
    let two = lineage(&[&child, &parent]);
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
fn between_questions_recall_holds_nothing_of_the_bank_and_sees_what_is_added() {
    let store = bank(corpus(), vec![]);
    let r = lineage(&[&store]);
    let mut q = MemoryQuery::new("gradle late").unwrap();
    q.resolution = MemoryResolution::Context;
    assert!(!scores(&r.grip(&q).unwrap()).contains_key("late"));
    assert_eq!(r.held_bytes(), 0);
    let late = node("late", MemoryNodeKind::Context, "gradle arrived late", 999);
    let added = MemoryStoreMutation {
        nodes_to_add: vec![late],
        ..Default::default()
    };
    assert!(store.commit(1, &added).unwrap());
    assert!(scores(&r.grip(&q).unwrap()).contains_key("late"));
    assert_eq!(r.held_bytes(), 0);
}

#[test]
fn a_memory_two_banks_hold_is_one_memory() {
    let (one, two) = (bank(corpus(), vec![]), bank(corpus(), vec![]));
    let mut q = MemoryQuery::new("gradle daemon").unwrap();
    q.resolution = MemoryResolution::Context;
    q.max_results = 50;
    let both = lineage(&[&one, &two]).grip(&q).unwrap();
    assert_eq!(both.hits.len(), scores(&both).len());
    assert_eq!(scores(&both), scores(&lineage(&[&one]).grip(&q).unwrap()));
    assert_eq!(
        lineage(&[&one, &two]).term_frequency("gradle").unwrap(),
        lineage(&[&one]).term_frequency("gradle").unwrap()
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
        // Every number is positive, as a hash is not: any two texts are at least a little alike.
        texts
            .iter()
            .map(|t| {
                (0..4)
                    .map(|i| (text_hash(t).wrapping_add(i * 7919)).rem_euclid(17) as f32 + 1.0)
                    .collect()
            })
            .collect()
    }
}

#[test]
fn vectors_are_saved_in_the_own_bank_and_not_made_again() {
    let store = bank(corpus(), vec![]);
    let embedder = Arc::new(Counting(AtomicUsize::new(0)));
    let first = lineage(&[&store]).with_embedder(embedder.clone());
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
    let again = lineage(&[&store]).with_embedder(embedder.clone());
    again.grip(&q).unwrap();
    assert_eq!(embedder.0.load(Ordering::SeqCst), 7 + 1 + 1);
    // A memory whose text changed under the same id is made again; a vector for old text is ignored.
    let hash = text_hash("gradle build daemon restarts every run");
    let mut stale = store
        .fetch_vectors("count@1/4", &["m0".into()])
        .unwrap()
        .remove("m0")
        .unwrap();
    assert_eq!(stale.text_hash, hash);
    stale.text_hash = 1;
    store.save_vectors("count@1/4", &[stale]).unwrap();
    let third = lineage(&[&store]).with_embedder(embedder.clone());
    third.grip(&q).unwrap();
    assert_eq!(embedder.0.load(Ordering::SeqCst), 7 + 1 + 1 + 1 + 1);
}

#[test]
fn a_memory_hardly_like_the_query_comes_last_but_is_not_left_out() {
    let store = bank(corpus(), vec![]);
    let r = lineage(&[&store]).with_embedder(Arc::new(Counting(AtomicUsize::new(0))));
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
    leaf.source_episode_ids = vec![MemoryEpisodeId::new("ep-1")];
    let mid = node("mid", MemoryNodeKind::Outline, "segment", 4);
    let root = node(
        "outline:ep-1:0",
        MemoryNodeKind::Outline,
        "the whole episode",
        3,
    );
    let mut memory = node("mem", MemoryNodeKind::Context, "gradle daemon restarts", 6);
    memory.source_section_ids = vec![MemorySectionId::new("sec-1")];
    memory.source_episode_ids = vec![MemoryEpisodeId::new("ep-1")];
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
    let r = lineage(&[&store]);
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
    let r = lineage(&[&store]);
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

#[test]
fn memories_of_one_group_lead_to_each_other_and_the_group_counts_as_one_link() {
    let mut nodes = vec![node("seed", MemoryNodeKind::Context, "gradle daemon", 1)];
    let mut edges = Vec::new();
    for i in 0..4 {
        let id = format!("other{i}");
        nodes.push(node(&id, MemoryNodeKind::Context, "nothing alike", 2 + i));
        let mut link = MemoryEdge::new(
            format!("g{i}").as_str(),
            "seed",
            id.as_str(),
            MemoryRelationKind::AssociatedWith,
            10 + i,
        )
        .unwrap();
        link.weight = 0.8;
        link.metadata.insert("group".into(), "today".into());
        edges.push(link);
    }
    let r = lineage(&[&bank(nodes, edges)]);
    let mut q = MemoryQuery::new("gradle daemon").unwrap();
    q.resolution = MemoryResolution::Context;
    q.max_results = 50;
    let found = scores(&r.grip(&q).unwrap());
    // Every member is found, each as strongly as the others: none is nearer for having been linked first.
    assert_eq!(found.len(), 5);
    assert!((1..4).all(|i| found[&format!("other{i}")] == found["other0"]));
}
