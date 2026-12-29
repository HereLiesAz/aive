//! The reads a consolidation pass and the cue lookup make by key, so that neither reads the bank whole
//! (docs/architecture/BOUNDED_MEMORY.md).

use aive_memory::bank::model::{
    MemoryChunkId, MemoryEpisode, MemoryEpisodeId, MemoryNode, MemoryNodeKind, MemoryQueueEntry,
    MemorySection, MemorySectionId, MemoryStoreMutation, Metadata,
};
use aive_memory::bank::store::SqlMemoryStore;

fn episode(id: &str) -> MemoryEpisode {
    serde_json::from_value(serde_json::json!({
        "id": { "value": id }, "sourceSessionId": id, "userPrompt": "p", "chunks": [], "createdAtEpochMillis": 1
    }))
    .unwrap()
}

fn section(id: &str, episode: &str, ordinal: i32) -> MemorySection {
    MemorySection {
        id: MemorySectionId::new(id),
        episode_id: MemoryEpisodeId::new(episode),
        source_chunk_ids: Vec::<MemoryChunkId>::new(),
        ordinal,
        text: format!("the text of {id}"),
        metadata: Metadata::default(),
    }
}

fn queued(sequence: i64, episode: &str, status: &str) -> MemoryQueueEntry {
    serde_json::from_value(serde_json::json!({
        "id": { "value": format!("q{sequence}") }, "sequence": sequence, "episodeId": { "value": episode },
        "status": status, "createdAtEpochMillis": 1
    }))
    .unwrap()
}

fn commit(store: &SqlMemoryStore, m: MemoryStoreMutation) {
    assert!(store.commit(store.revision().unwrap(), &m).unwrap());
}

#[test]
fn an_episodes_sections_are_its_own_in_the_order_written() {
    let store = SqlMemoryStore::in_memory(true).unwrap();
    commit(
        &store,
        MemoryStoreMutation {
            episodes_to_add: vec![episode("a"), episode("b")],
            sections_to_add: vec![
                section("a0", "a", 0),
                section("b0", "b", 0),
                section("a1", "a", 1),
            ],
            ..Default::default()
        },
    );
    let of = |id: &str| -> Vec<String> {
        let found = store
            .sections_in_episode(&MemoryEpisodeId::new(id))
            .unwrap();
        found.into_iter().map(|s| s.id.value).collect()
    };
    assert_eq!(of("a"), ["a0", "a1"]);
    assert_eq!(of("b"), ["b0"]);
    assert!(of("none").is_empty());
}

#[test]
fn the_last_sequence_counts_entries_that_are_done() {
    let store = SqlMemoryStore::in_memory(true).unwrap();
    assert_eq!(store.last_queue_sequence().unwrap(), 0);
    commit(
        &store,
        MemoryStoreMutation {
            episodes_to_add: vec![episode("a"), episode("b")],
            queue_upserts: vec![queued(3, "a", "Pending"), queued(7, "b", "Complete")],
            ..Default::default()
        },
    );
    assert_eq!(store.last_queue_sequence().unwrap(), 7);
}

#[test]
fn a_tag_is_found_by_its_words_and_by_all_of_its_text() {
    let store = SqlMemoryStore::in_memory(true).unwrap();
    let node = |id: &str, kind, text: &str| MemoryNode::new(id, kind, text, 1).unwrap();
    commit(
        &store,
        MemoryStoreMutation {
            nodes_to_add: vec![
                node("t1", MemoryNodeKind::NounTag, "Release build"),
                node("t2", MemoryNodeKind::VerbTag, "release"),
                node("t3", MemoryNodeKind::NounTag, "C"),
                node("m", MemoryNodeKind::Context, "The release build failed"),
            ],
            ..Default::default()
        },
    );
    let named = |words: &[&str]| -> Vec<String> {
        let words: Vec<String> = words.iter().map(|w| w.to_string()).collect();
        let found = store.tags_by_words(&words).unwrap();
        found.into_iter().map(|t| t.id.value).collect()
    };
    let mut release = named(&["release"]);
    release.sort();
    assert_eq!(release, ["tag:release", "tag:release build"]);
    assert_eq!(named(&["release build"]), ["tag:release build"]);
    assert_eq!(named(&["build", "release build"]), ["tag:release build"]);
    assert_eq!(named(&["c"]), ["tag:c"]);
    // A memory that says the word is no tag, and a phrase no tag says names none.
    assert!(named(&["failed", "build release"]).is_empty());
}
