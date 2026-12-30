//! The graph of vectors ([`Contexts`]) between runs: a file beside the workflow's own bank, `<bank>.graph`.
//!
//! It says which banks it was made from, by the mark each had ([`Reading::mark`]) and how many vectors they had saved. It is used only for
//! those banks, in that order, with nothing but more in them since, and not much more ([`Graph::is_of`]); so what is in RAM is judged too. A
//! file that is not that, or cannot be read, is made again. Nothing is lost with it: everything in it comes from the banks.

use super::index::Lineage;
use crate::bank::model::Result;
use crate::bank::reading::Reading;
use crate::bank::text::hash_after;
use crate::consolidate::context::Contexts;
use serde::{Deserialize, Serialize};
use std::path::Path;
use std::sync::Arc;

/// Stands for the layout of the file and for how a graph is made: another number, and every kept graph is made again.
const VERSION: u32 = 1;

/// A graph of a lineage's vectors, and what it was made from.
#[derive(Debug, Default)]
pub(super) struct Graph {
    pub(super) contexts: Arc<Contexts>,
    origin: Origin,
}

/// The banks a graph was made from, as they were.
#[derive(Clone, Debug, Default, PartialEq, Serialize, Deserialize)]
struct Origin {
    version: u32,
    space: String,
    /// The mark of each bank, the own one first.
    marks: Vec<(i64, i64)>,
    vectors: u64,
}

/// How many vectors `banks` have saved in `space`.
pub(super) fn vectors_of(banks: &[Reading<'_>], space: &str) -> Result<u64> {
    let mut vectors = 0;
    for bank in banks {
        vectors += bank.vector_count(space)? as u64;
    }
    Ok(vectors)
}

impl Origin {
    /// Whether it is of `banks` still: no more than a tenth more (or fewer) vectors are saved since. A memory newer than the graph is recalled
    /// in every other way until then.
    fn is_of(&self, banks: &[Reading<'_>], space: &str) -> Result<bool> {
        if self.version != VERSION || self.space != space || self.marks.len() != banks.len() {
            return Ok(false);
        }
        if vectors_of(banks, space)?.abs_diff(self.vectors) * 10 > self.vectors {
            return Ok(false);
        }
        for (bank, mark) in banks.iter().zip(&self.marks) {
            if !bank.had(*mark)? {
                return Ok(false);
            }
        }
        Ok(true)
    }
}

impl Graph {
    /// The graph of `lineage` that `make` makes now.
    pub(super) fn made(
        lineage: &Lineage<'_, '_>,
        space: &str,
        make: impl FnOnce() -> Result<Contexts>,
    ) -> Result<Self> {
        let marks = lineage.banks.iter().map(Reading::mark);
        Ok(Self {
            origin: Origin {
                version: VERSION,
                space: space.to_string(),
                marks: marks.collect::<Result<_>>()?,
                vectors: vectors_of(lineage.banks, space)?,
            },
            contexts: Arc::new(make()?),
        })
    }

    /// Whether it is the graph of `lineage`, near enough.
    pub(super) fn is_of(&self, lineage: &Lineage<'_, '_>, space: &str) -> Result<bool> {
        self.origin.is_of(lineage.banks, space)
    }

    /// The graph kept at `path`, when it is the one of `lineage`.
    pub(super) fn kept(
        path: &Path,
        lineage: &Lineage<'_, '_>,
        space: &str,
    ) -> Result<Option<Self>> {
        let Ok(bytes) = std::fs::read(path) else {
            return Ok(None);
        };
        let Some((sum, said)) = bytes.split_first_chunk::<8>() else {
            return Ok(None);
        };
        // What it says is not looked at before it is known to be what was written.
        if i64::from_le_bytes(*sum) != hash_after(0, said) {
            return Ok(None);
        }
        let Ok((origin, contexts)) = postcard::take_from_bytes::<Origin>(said) else {
            return Ok(None);
        };
        if !origin.is_of(lineage.banks, space)? {
            return Ok(None);
        }
        Ok(postcard::from_bytes(contexts).ok().map(|contexts| Self {
            contexts: Arc::new(contexts),
            origin,
        }))
    }

    /// Keeps it at `path`, for those who may read `bank`. Where that cannot be written the next run makes the graph again, and nothing else is
    /// different.
    pub(super) fn keep(&self, path: &Path, bank: &Path) {
        let mut new = path.as_os_str().to_owned();
        new.push(".new");
        let write = || -> std::io::Result<()> {
            let said = postcard::to_stdvec(&self.origin)
                .and_then(|said| postcard::to_extend(&*self.contexts, said))
                .map_err(std::io::Error::other)?;
            std::fs::write(&new, [])?;
            std::fs::set_permissions(&new, std::fs::metadata(bank)?.permissions())?;
            std::fs::write(
                &new,
                [&hash_after(0, &said).to_le_bytes()[..], &said].concat(),
            )?;
            // Whole or not at all: another reader never sees half of it.
            std::fs::rename(&new, path)
        };
        if write().is_err() {
            let _ = std::fs::remove_file(&new);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::bank::model::*;
    use crate::bank::reading::with_readings;
    use crate::bank::store::SqlMemoryStore;
    use crate::recall::{GraphRecall, MemoryQuery, MemoryResolution};

    const SPACE: &str = "model:test@1/4";

    fn vector(id: &str, x: f32) -> StoredVector {
        StoredVector {
            node_id: id.into(),
            text_hash: 1,
            vector: vec![x, 0.3, 1.0 - x, 0.1],
        }
    }

    /// A bank of `memories` memories, half of them tagged with one word and half with another, each with a vector.
    fn bank(path: &Path, name: &str, memories: usize) -> Arc<SqlMemoryStore> {
        let store = SqlMemoryStore::open(path, true).unwrap();
        let mut all = MemoryStoreMutation::default();
        let mut vectors = Vec::new();
        for i in 0..memories {
            let id = format!("{name}{i}");
            let text = format!("gradle note {id}");
            let kind = MemoryNodeKind::Context;
            all.nodes_to_add
                .push(MemoryNode::new(&id, kind, &text, 1).unwrap());
            let (tag, said) = (format!("{id}/tag"), ["till", "ledger"][i % 2]);
            let kind = MemoryNodeKind::NounTag;
            all.nodes_to_add
                .push(MemoryNode::new(&tag, kind, said, 1).unwrap());
            let holds = MemoryRelationKind::Indexes;
            all.edges_to_add
                .push(MemoryEdge::new(&format!("e:{tag}"), &tag, &id, holds, 1).unwrap());
            vectors.push(vector(&id, (i * 7 % 11) as f32 / 11.0));
        }
        assert!(store.commit(0, &all).unwrap());
        store.save_vectors(SPACE, &vectors).unwrap();
        Arc::new(store)
    }

    fn file(path: &Path) -> std::path::PathBuf {
        format!("{}.graph", path.display()).into()
    }

    fn recall(banks: &[&Arc<SqlMemoryStore>]) -> GraphRecall {
        GraphRecall::new(banks.iter().map(|b| (*b).clone()).collect()).with_contexts(SPACE)
    }

    fn ask(recall: &GraphRecall) -> Vec<(String, f32)> {
        let mut query = MemoryQuery::new("gradle note").unwrap();
        query.resolution = MemoryResolution::Context;
        let hits = recall.grip(&query).unwrap().hits;
        hits.into_iter()
            .map(|h| (h.node.id.value.clone(), h.score))
            .collect()
    }

    /// Whether the file at `path` holds the graph of `banks`.
    fn holds(path: &Path, banks: &[&Arc<SqlMemoryStore>], space: &str) -> bool {
        let banks: Vec<Arc<SqlMemoryStore>> = banks.iter().map(|b| (*b).clone()).collect();
        with_readings(&banks, |readings| {
            Graph::kept(&file(path), &Lineage::new(readings, None), space)
        })
        .unwrap()
        .is_some()
    }

    #[test]
    fn the_next_run_uses_the_graph_the_last_one_kept() {
        let dir = tempfile::tempdir().unwrap();
        let path = dir.path().join("own.db");
        let own = bank(&path, "m", 30);
        let first = recall(&[&own]);
        let found = ask(&first);
        assert!(!found.is_empty() && first.held_bytes() > 0);
        assert!(holds(&path, &[&own], SPACE));
        let next = recall(&[&own]);
        assert_eq!(ask(&next), found);
        assert_eq!(next.held_bytes(), first.held_bytes());

        // One that says nothing in its place: recall then holds nothing, so it was read and not made again.
        with_readings(std::slice::from_ref(&own), |readings| {
            let lineage = Lineage::new(readings, None);
            Graph::made(&lineage, SPACE, || Ok(Contexts::default()))
        })
        .unwrap()
        .keep(&file(&path), &path);
        let next = recall(&[&own]);
        ask(&next);
        assert_eq!(next.held_bytes(), 0);
    }

    #[test]
    fn a_graph_is_of_its_own_banks_only() {
        let dir = tempfile::tempdir().unwrap();
        let (path, parent) = (dir.path().join("own.db"), dir.path().join("parent.db"));
        let (own, parent) = (bank(&path, "m", 30), bank(&parent, "p", 30));
        ask(&recall(&[&own, &parent]));
        assert!(holds(&path, &[&own, &parent], SPACE));
        assert!(!holds(&path, &[&parent, &own], SPACE));
        assert!(!holds(&path, &[&own], SPACE));
        assert!(!holds(&path, &[&own, &parent], "model:other@1/4"));
        // Another bank with as many memories and vectors, at another place of the same name.
        let other = bank(&dir.path().join("other.db"), "o", 30);
        assert!(!holds(&path, &[&own, &other], SPACE));
        assert!(!holds(&path, &[&other, &parent], SPACE));
        // Nothing was written beside the ancestor's.
        assert!(!file(&dir.path().join("parent.db")).exists());
    }

    #[test]
    fn a_graph_goes_on_until_a_tenth_more_is_saved_and_is_then_made_again() {
        let dir = tempfile::tempdir().unwrap();
        let path = dir.path().join("own.db");
        let own = bank(&path, "m", 30);
        let held = recall(&[&own]);
        ask(&held);
        let add = |ids: std::ops::Range<usize>| {
            let mut more = MemoryStoreMutation::default();
            let mut vectors = Vec::new();
            for id in ids.map(|i| format!("late{i}")) {
                let kind = MemoryNodeKind::Context;
                more.nodes_to_add
                    .push(MemoryNode::new(&id, kind, "gradle later", 2).unwrap());
                vectors.push(vector(&id, 0.5));
            }
            assert!(own.commit(own.revision().unwrap(), &more).unwrap());
            own.save_vectors(SPACE, &vectors).unwrap();
        };
        add(0..3);
        assert!(holds(&path, &[&own], SPACE));
        add(3..4);
        assert!(!holds(&path, &[&own], SPACE));
        // The one in RAM is judged as the file is.
        ask(&held);
        assert!(holds(&path, &[&own], SPACE));
    }

    #[test]
    fn a_vector_replaced_makes_the_graph_again() {
        let dir = tempfile::tempdir().unwrap();
        let path = dir.path().join("own.db");
        let own = bank(&path, "m", 30);
        let held = recall(&[&own]);
        ask(&held);
        // Saved again as it is: nothing has changed.
        own.save_vectors(SPACE, &[vector("m0", 0.0)]).unwrap();
        assert!(holds(&path, &[&own], SPACE));
        own.save_vectors(SPACE, &[vector("m0", -3.0)]).unwrap();
        assert!(!holds(&path, &[&own], SPACE));
        ask(&held);
        assert!(holds(&path, &[&own], SPACE));
    }

    #[test]
    fn a_file_that_cannot_be_read_is_made_again_and_one_that_cannot_be_written_changes_nothing() {
        let dir = tempfile::tempdir().unwrap();
        let path = dir.path().join("own.db");
        let own = bank(&path, "m", 30);
        let found = ask(&recall(&[&own]));
        let whole = std::fs::read(file(&path)).unwrap();
        let mut wrong = whole.clone();
        *wrong.last_mut().unwrap() ^= 1;
        for damaged in [&wrong[..], &whole[..whole.len() / 2], &whole[..5], &[]] {
            std::fs::write(file(&path), damaged).unwrap();
            assert!(!holds(&path, &[&own], SPACE));
            assert_eq!(ask(&recall(&[&own])), found);
            assert_eq!(std::fs::read(file(&path)).unwrap(), whole);
        }
        std::fs::remove_file(file(&path)).unwrap();
        std::fs::create_dir(file(&path)).unwrap();
        assert_eq!(ask(&recall(&[&own])), found);
        let left: Vec<_> = std::fs::read_dir(dir.path())
            .unwrap()
            .filter(|f| {
                f.as_ref()
                    .unwrap()
                    .path()
                    .extension()
                    .is_some_and(|e| e == "new")
            })
            .collect();
        assert!(left.is_empty());
    }
}
