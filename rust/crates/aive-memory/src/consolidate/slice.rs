//! What a pass needs of a bank, read from disk: never the raw chat, and only the memories and links it looks at. Each slice is a [`Bank`]
//! the pass runs over as it would over the whole one, with the same result.
//!
//! Rows are read a page at a time, so what a pass passes over is not held.

use std::collections::{HashMap, HashSet};

use super::action::{self, Section, Step};
use super::adapter::{edge_of, episode_of, node_of};
use super::contrast;
use super::model::{Bank, Batch, Node, NodeKind};
use crate::bank::model::{
    MemoryEpisodeId, MemoryNodeId, MemoryNodeKind, MemoryRelationKind, MemorySectionId, Result,
};
use crate::bank::store::SqlMemoryStore;

/// The kinds that carry statements ([`NodeKind::is_claim`]).
const CLAIMS: [MemoryNodeKind; 3] = [
    MemoryNodeKind::Context,
    MemoryNodeKind::Phrase,
    MemoryNodeKind::Summary,
];

/// The kinds that are merged ([`NodeKind::is_consolidated`]), and the variants, whose names are never one thing.
const MERGED_AND_VARIANTS: [MemoryNodeKind; 5] = [
    MemoryNodeKind::Context,
    MemoryNodeKind::Phrase,
    MemoryNodeKind::Summary,
    MemoryNodeKind::Category,
    MemoryNodeKind::Variant,
];

/// How many episodes or sections are read at once: they hold the chat.
const PAGE: usize = 64;

/// What the contrast step looks at: the memories, the episodes they come from, and which of their sections are actions.
#[derive(Debug, Default)]
pub struct Claims {
    pub bank: Bank,
    pub actions: HashSet<String>,
}

/// A memory of the episode, as the others are compared with it.
struct Own {
    id: String,
    kind: NodeKind,
    words: HashMap<String, usize>,
    step: Option<Step>,
}

fn step_of(text: &str) -> Option<Step> {
    action::parse(text).map(|p| action::raw(&p))
}

impl Own {
    fn of(node: &Node) -> Self {
        Self {
            id: node.id.clone(),
            kind: node.kind,
            words: contrast::content_counts(&node.text),
            step: step_of(&node.text),
        }
    }

    /// Whether the contrast step could find anything between this memory and `other`.
    fn may_contrast(&self, other: &Node, words: &HashMap<String, usize>) -> bool {
        if self.kind != other.kind {
            return false;
        }
        let in_common = self
            .words
            .iter()
            .filter_map(|(w, n)| Some(n.min(words.get(w)?)));
        if contrast::may_share_a_frame(in_common.sum(), &self.words, words) {
            return true;
        }
        self.step.as_ref().is_some_and(|mine| {
            step_of(&other.text).is_some_and(|theirs| action::contrast(mine, &theirs).is_some())
        })
    }
}

/// The memories of `episode_id` and those that could contrast with one of them.
pub fn around(store: &SqlMemoryStore, episode_id: &str) -> Result<Claims> {
    let episode = MemoryEpisodeId::new(episode_id.to_string());
    let own: Vec<Own> = store
        .nodes_in_episode(&episode, &CLAIMS)?
        .iter()
        .map(|n| Own::of(&node_of(n)))
        .collect();
    if own.is_empty() {
        return Ok(Claims::default());
    }
    claims(store, &|node| {
        let words = contrast::content_counts(&node.text);
        own.iter()
            .any(|o| o.id == node.id || o.may_contrast(node, &words))
    })
}

/// Every memory of the bank that states something.
pub fn all_claims(store: &SqlMemoryStore) -> Result<Claims> {
    claims(store, &|_| true)
}

fn claims(store: &SqlMemoryStore, wanted: &dyn Fn(&Node) -> bool) -> Result<Claims> {
    let mut out = Claims::default();
    store.each_node(&CLAIMS, |node| {
        let node = node_of(&node);
        if wanted(&node) {
            out.bank.nodes.push(node);
        }
    })?;
    let ids = |of: &dyn Fn(&Node) -> &Vec<String>| {
        let named = out.bank.nodes.iter().flat_map(|n| of(n).iter().cloned());
        let mut ids: Vec<String> = named.collect::<HashSet<_>>().into_iter().collect();
        ids.sort_unstable();
        ids
    };
    let (episodes, sections) = (
        ids(&|n| &n.source_episode_ids),
        ids(&|n| &n.source_section_ids),
    );
    for page in episodes.chunks(PAGE) {
        let page: Vec<_> = page.iter().cloned().map(MemoryEpisodeId::new).collect();
        let read = store.episodes_by_ids(&page)?;
        out.bank.episodes.extend(read.iter().map(episode_of));
    }
    for page in sections.chunks(PAGE) {
        let page: Vec<_> = page.iter().cloned().map(MemorySectionId::new).collect();
        let read: Vec<Section> = store
            .sections_by_ids(&page)?
            .into_iter()
            .map(|s| Section {
                id: s.id.value,
                metadata: s.metadata.into_iter().collect(),
            })
            .collect();
        out.actions.extend(action::action_sections(&read));
    }
    Ok(out)
}

/// What consolidation looks at: the memories not merged yet, what links them, and the names the graph holds as alternatives.
pub fn open(store: &SqlMemoryStore) -> Result<Bank> {
    Ok(open_all(&[store])?.0)
}

/// [`open`] over several banks read as one, and the place in `stores` of the first that holds each memory. A memory that any of them has
/// merged is left out, whichever holds it.
pub fn open_all(stores: &[&SqlMemoryStore]) -> Result<(Bank, HashMap<String, usize>)> {
    let mut merged = HashSet::new();
    for store in stores {
        merged.extend(store.ends_of_relation(MemoryRelationKind::ConsolidatedFrom)?);
    }
    let mut bank = Bank::default();
    let mut home: HashMap<String, usize> = HashMap::new();
    for (at, store) in stores.iter().enumerate() {
        store.each_node(&MERGED_AND_VARIANTS, |node| {
            if !merged.contains(&node.id.value) && !home.contains_key(&node.id.value) {
                home.insert(node.id.value.clone(), at);
                bank.nodes.push(node_of(&node));
            }
        })?;
    }
    let relations = [
        MemoryRelationKind::SimilarTo,
        MemoryRelationKind::AssociatedWith,
        MemoryRelationKind::Diverges,
        MemoryRelationKind::Attests,
        MemoryRelationKind::VariantOf,
    ];
    let (mut links, mut episodes) = (HashSet::new(), HashSet::new());
    for store in stores {
        store.each_edge(&relations, |edge| {
            let edge = edge_of(&edge);
            // What a merged memory diverges from went to the memory it is in.
            let told = home.contains_key(&edge.from) || home.contains_key(&edge.to);
            if told && links.insert(edge.id.clone()) {
                bank.edges.push(edge);
            }
        })?;
        store.each_episode(|episode| {
            let episode = episode_of(&episode);
            if episodes.insert(episode.id.clone()) {
                bank.episodes.push(episode);
            }
        })?;
    }
    Ok((bank, home))
}

/// `batch` without the records one of `stores` holds: a slice leaves out what the bank has.
pub fn only_new(mut batch: Batch, stores: &[&SqlMemoryStore]) -> Result<Batch> {
    let nodes: Vec<_> = batch
        .nodes
        .iter()
        .map(|n| MemoryNodeId::new(n.id.clone()))
        .collect();
    let edges: Vec<String> = batch.edges.iter().map(|e| e.id.clone()).collect();
    for store in stores {
        let held: HashSet<String> = store
            .nodes_by_ids(&nodes)?
            .into_iter()
            .map(|n| n.id.value)
            .collect();
        batch.nodes.retain(|n| !held.contains(&n.id));
        let held = store.held_edges(&edges)?;
        batch.edges.retain(|e| !held.contains(&e.id));
    }
    Ok(batch)
}

#[cfg(test)]
mod tests {
    use super::super::action::ActionIndex;
    use super::super::adapter::{bank_edge, bank_node, bank_of};
    use super::super::consolidation::{consolidate, Vectors};
    use super::super::model::{Edge, Policy, Relation};
    use super::super::variant;
    use super::*;
    use crate::bank::model::{MemoryEpisode, MemorySection, MemoryStoreMutation};

    fn store() -> SqlMemoryStore {
        let store = SqlMemoryStore::in_memory(true).unwrap();
        let run = |ok: &str| {
            format!("ACTION mcp:ci/run {ok} gate=None effect=false\n ref = \"main\"\nRESULT\ndone")
        };
        let told = [
            (
                "a",
                "e1",
                NodeKind::Context,
                "The billing port is 8080.".to_string(),
            ),
            (
                "b",
                "e2",
                NodeKind::Context,
                "The billing port is 9090.".to_string(),
            ),
            (
                "c",
                "e1",
                NodeKind::Context,
                "Turnips grow in the orchard.".to_string(),
            ),
            (
                "d",
                "e1",
                NodeKind::Summary,
                "The billing port is 7070.".to_string(),
            ),
            ("ok", "e1", NodeKind::Context, run("ok")),
            ("error", "e2", NodeKind::Context, run("error")),
        ];
        let nodes = told.iter().map(|(id, episode, kind, text)| {
            let mut node = Node::new(id, *kind, text, 5);
            node.source_episode_ids = vec![episode.to_string()];
            node.source_section_ids = vec![format!("s:{id}")];
            bank_node(&node).unwrap()
        });
        let similar = Edge::new("near", "a", "b", Relation::SimilarTo, 0.9, 5);
        let mutation = MemoryStoreMutation {
            episodes_to_add: ["e1", "e2"].map(episode).to_vec(),
            sections_to_add: told
                .iter()
                .map(|(id, episode, _, text)| section(id, episode, text))
                .collect(),
            nodes_to_add: nodes.collect(),
            edges_to_add: vec![bank_edge(&similar).unwrap()],
            ..Default::default()
        };
        assert!(store.commit(0, &mutation).unwrap());
        store
    }

    fn episode(id: &str) -> MemoryEpisode {
        serde_json::from_value(serde_json::json!({
            "id": {"value": id}, "sourceSessionId": format!("session-{id}"), "userPrompt": "What port?", "chunks": [], "createdAtEpochMillis": 5,
        }))
        .unwrap()
    }

    fn section(id: &str, episode: &str, text: &str) -> MemorySection {
        let kind = if text.starts_with("ACTION") {
            "Action"
        } else {
            "AgentNote"
        };
        serde_json::from_value(serde_json::json!({
            "id": {"value": format!("s:{id}")}, "episodeId": {"value": episode}, "sourceChunkIds": [], "ordinal": 0, "text": text,
            "metadata": {"sourceKind": kind},
        }))
        .unwrap()
    }

    fn whole(store: &SqlMemoryStore) -> (Bank, HashSet<String>) {
        let snapshot = store.read().unwrap();
        let sections: Vec<Section> = snapshot
            .sections
            .iter()
            .map(|s| Section {
                id: s.id.value.clone(),
                metadata: s
                    .metadata
                    .iter()
                    .map(|(k, v)| (k.clone(), v.clone()))
                    .collect(),
            })
            .collect();
        (bank_of(&snapshot), action::action_sections(&sections))
    }

    fn contrasts(bank: &Bank, actions: &HashSet<String>) -> Batch {
        let index = ActionIndex::of(bank, actions.clone());
        variant::mutation_for(bank, "e2", 9, &index, None)
    }

    #[test]
    fn the_contrast_step_finds_in_the_slice_what_it_finds_in_the_whole_bank() {
        let store = store();
        let (bank, actions) = whole(&store);
        let want = contrasts(&bank, &actions);
        let marks = want
            .edges
            .iter()
            .filter(|e| e.relation == Relation::Diverges);
        assert_eq!(marks.count(), 2, "the two ports, and the run that failed");
        let slice = around(&store, "e2").unwrap();
        assert_eq!(contrasts(&slice.bank, &slice.actions), want);
        let mut held: Vec<&str> = slice.bank.nodes.iter().map(|n| n.id.as_str()).collect();
        held.sort_unstable();
        assert_eq!(
            held,
            ["a", "b", "error", "ok"],
            "what cannot contrast is not read into it"
        );
        let every = all_claims(&store).unwrap();
        assert_eq!(contrasts(&every.bank, &every.actions), want);
        assert!(around(&store, "none").unwrap().bank.nodes.is_empty());
    }

    #[test]
    fn what_the_bank_holds_is_not_made_again() {
        let store = store();
        let slice = around(&store, "e2").unwrap();
        let made = contrasts(&slice.bank, &slice.actions);
        let mutation = MemoryStoreMutation {
            nodes_to_add: made.nodes.iter().map(|n| bank_node(n).unwrap()).collect(),
            edges_to_add: made.edges.iter().map(|e| bank_edge(e).unwrap()).collect(),
            ..Default::default()
        };
        assert_eq!(only_new(made.clone(), &[&store]).unwrap(), made);
        assert!(store.commit(store.revision().unwrap(), &mutation).unwrap());
        assert_eq!(only_new(made, &[&store]).unwrap(), Batch::default());
    }

    #[test]
    fn consolidation_makes_of_the_slice_what_it_makes_of_the_whole_bank_and_the_merged_are_not_read_again(
    ) {
        let store = store();
        let made = |bank: &Bank| {
            consolidate(
                bank,
                &Policy::default(),
                &HashSet::new(),
                None,
                9,
                None,
                &Vectors::default(),
            )
        };
        let slice = open(&store).unwrap();
        let one = made(&slice);
        assert_eq!(one.nodes.len(), 1);
        assert_eq!(one, made(&whole(&store).0));
        let mutation = MemoryStoreMutation {
            nodes_to_add: one.nodes.iter().map(|n| bank_node(n).unwrap()).collect(),
            edges_to_add: one.edges.iter().map(|e| bank_edge(e).unwrap()).collect(),
            ..Default::default()
        };
        assert!(store.commit(store.revision().unwrap(), &mutation).unwrap());
        let after = open(&store).unwrap();
        assert!(after.nodes.iter().all(|n| n.id != "a" && n.id != "b"));
        assert!(after.nodes.iter().any(|n| n.id == one.nodes[0].id));
        assert_eq!(made(&after), made(&whole(&store).0));
    }
}
