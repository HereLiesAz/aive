//! A link recalled before its pair summary exists gets one written to the own bank, counted as a violation.

use std::sync::Arc;

use aive_memory::bank::budget::BankBudget;
use aive_memory::bank::model::{
    MemoryEdge, MemoryNode, MemoryNodeId, MemoryNodeKind, MemoryRelationKind, MemoryStoreMutation,
};
use aive_memory::bank::store::SqlMemoryStore;
use aive_memory::consolidate::summary_chain::SummarizerChain;
use aive_memory::recall::engine::{GraphRecall, MemoryQuery, RecallBank};

fn memory(id: &str, text: &str) -> MemoryNode {
    MemoryNode::new(id, MemoryNodeKind::Context, text, 10).unwrap()
}

#[test]
fn a_link_recalled_before_its_summary_gets_one_written_and_counted() {
    let store = Arc::new(SqlMemoryStore::in_memory(false).unwrap());
    let edge = MemoryEdge::new("e1", "a", "b", MemoryRelationKind::SimilarTo, 20).unwrap();
    assert!(store
        .commit(
            0,
            &MemoryStoreMutation {
                nodes_to_add: vec![
                    memory(
                        "a",
                        "The gradle build failed after the cache went stale on the runner."
                    ),
                    memory(
                        "b",
                        "The gradle build failed after the cache went stale on the CI host."
                    ),
                    memory("c", "Tea and weather are unrelated words."),
                    memory("d", "Kotlin compiles quickly with a warm daemon."),
                    memory("e", "The release notes were drafted on Friday."),
                ],
                edges_to_add: vec![edge],
                ..Default::default()
            }
        )
        .unwrap());
    let chain = Arc::new(SummarizerChain::new());
    let bank = || RecallBank {
        identity: "own".into(),
        store: store.clone(),
    };
    let recall = |with: bool| {
        let r = GraphRecall::new(vec![bank()], Arc::new(BankBudget::default()));
        if with {
            r.with_summarizer(chain.clone())
        } else {
            r
        }
    };
    let mut query = MemoryQuery::new("gradle build failed cache stale").unwrap();
    query.resolution = aive_memory::recall::engine::MemoryResolution::Context;

    // Without a summarizer the link is listed without one and nothing is written.
    let bare = recall(false).grip(&query).unwrap();
    let links: Vec<_> = bare.hits.iter().flat_map(|h| &h.pair_summaries).collect();
    assert!(!links.is_empty() && links.iter().all(|l| l.summary.is_none()));
    assert!(!store
        .read()
        .unwrap()
        .nodes
        .iter()
        .any(|n| n.id.value == "pair:e1"));

    // With one the summary is written to the own bank and handed back, and the violation is counted.
    let bundle = recall(true).grip(&query).unwrap();
    let links: Vec<_> = bundle.hits.iter().flat_map(|h| &h.pair_summaries).collect();
    assert!(links.iter().all(|l| l.summary.is_some()));
    let written = store
        .read()
        .unwrap()
        .nodes
        .iter()
        .find(|n| n.id == MemoryNodeId::new("pair:e1"))
        .cloned()
        .expect("the summary is in the bank");
    assert_eq!(written.kind, MemoryNodeKind::PairSummary);
    assert_eq!(chain.metrics().pair_summary_violations, 1);
    assert_eq!(chain.metrics().pair_summaries, 1);

    // A second recall finds it there: no new violation.
    let again = recall(true).grip(&query).unwrap();
    assert!(again
        .hits
        .iter()
        .flat_map(|h| &h.pair_summaries)
        .all(|l| l.summary.as_ref().is_some_and(|s| s.text == written.text)));
    assert_eq!(chain.metrics().pair_summary_violations, 1);
}
