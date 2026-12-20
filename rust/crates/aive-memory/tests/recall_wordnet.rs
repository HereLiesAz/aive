//! Keyword matching with a loaded WordNet: a query word is also tried in its base forms (`keywordForms`), so "running" finds a tag whose stored
//! keyword is "run". Without a lexicon, only the word as written is tried (Kotlin before `MemoryLanguageResources` loads).

use aive_memory::bank::budget::BankBudget;
use aive_memory::bank::store::SqlMemoryStore;
use aive_memory::bank::*;
use aive_memory::consolidate::wordnet::PackedWordNet;
use aive_memory::recall::*;
use std::sync::Arc;

fn recall(word_net: bool) -> Vec<String> {
    let mut tag = MemoryNode::new("tag", MemoryNodeKind::NounTag, "zebra", 1).unwrap();
    tag.metadata
        .insert("keywords".to_string(), "run:1.0".to_string());
    let other =
        MemoryNode::new("other", MemoryNodeKind::Context, "nothing relevant here", 2).unwrap();
    let store = Arc::new(SqlMemoryStore::in_memory(true).unwrap());
    assert!(store
        .commit(
            0,
            &MemoryStoreMutation {
                nodes_to_add: vec![tag, other],
                ..Default::default()
            }
        )
        .unwrap());
    let mut recall = GraphRecall::new(
        vec![RecallBank {
            identity: "b".to_string(),
            store,
        }],
        Arc::new(BankBudget::new(1 << 30)),
    );
    if word_net {
        let path = concat!(
            env!("CARGO_MANIFEST_DIR"),
            "/../../../shared/src/commonMain/composeResources/files/aive-wordnet-v1.txt.gz"
        );
        let wn = PackedWordNet::from_gz(&std::fs::read(path).unwrap()).unwrap();
        recall = recall.with_word_net(Arc::new(wn));
    }
    let query = MemoryQuery::new("running").unwrap();
    recall
        .grip(&query)
        .unwrap()
        .hits
        .iter()
        .map(|h| h.node.id.value.clone())
        .collect()
}

#[test]
fn a_loaded_wordnet_finds_a_tag_by_the_base_form_of_a_query_word() {
    assert!(
        recall(false).is_empty(),
        "no lexicon: the word as written only"
    );
    assert_eq!(recall(true), vec!["tag".to_string()]);
}
