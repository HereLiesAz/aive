//! What recall asks of a bank, answered from its file. A [`Reading`] lasts as long as one question: it sees the bank as it was when the question
//! was asked, and what it has looked up goes with it, so between questions nothing of the bank is in RAM.
//!
//! Everything here goes by number ([`super::text`]): the walk through the graph passes most of a bank, and only what is recalled in the end
//! is worth turning into words.

use super::codec::{cosine, decode_vector};
use super::model::*;
use super::rows::{corrupt, decode, EpisodeHead, Light, Row};
use super::store::{lengths_of, SqlMemoryStore};
use super::text::{Name, Texts};
use crate::recall::bm25::Lengths;
use rusqlite::{params, Connection, OptionalExtension, Transaction, TransactionBehavior};
use std::collections::HashSet;
use std::sync::Arc;

/// Outline metadata: this node is a leaf paragraph.
pub(crate) const OUTLINE_LEAF: &str = "outlineLeaf";

/// A link, without what its body says.
#[derive(Clone, Copy, Debug)]
pub(crate) struct LightLink {
    pub row: i64,
    /// The hash of its id.
    pub key: i64,
    pub from: Name,
    pub to: Name,
    pub relation: MemoryRelationKind,
    pub weight: f32,
}

/// One bank, for the length of one question.
pub(crate) struct Reading<'c> {
    pub(super) texts: Texts<'c>,
}

impl std::fmt::Debug for Reading<'_> {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("Reading").finish()
    }
}

/// The feature a link says its two memories share with the others of a group: it is their membership of the group, and no link between the two.
pub(crate) fn group_of(link: &MemoryEdge) -> Option<&str> {
    let group = link.metadata.get("group").map(String::as_str);
    group.filter(|g| !g.trim().is_empty())
}

/// The enum variant at `code`, as `code()` counts them.
fn variant<T: serde::de::DeserializeOwned>(code: i64) -> Result<T> {
    let code = u8::try_from(code).map_err(|e| corrupt("code", e))?;
    decode(&[code])
}

/// `stores` with each locked for a question that reads them all, in one order whoever asks, so two questions never wait for each other.
pub(crate) fn with_readings<T>(
    stores: &[Arc<SqlMemoryStore>],
    ask: impl FnOnce(&[Reading<'_>]) -> Result<T>,
) -> Result<T> {
    let mut order: Vec<usize> = (0..stores.len()).collect();
    order.sort_by_key(|i| Arc::as_ptr(&stores[*i]));
    let mut locked: Vec<_> = order.iter().map(|i| (*i, stores[*i].lock())).collect();
    locked.sort_by_key(|(i, _)| *i);
    // A deferred transaction is what keeps every read of a question at one revision while another connection writes.
    let _at_once: Vec<Transaction<'_>> = locked
        .iter()
        .map(|(_, conn)| Transaction::new_unchecked(conn, TransactionBehavior::Deferred))
        .collect::<std::result::Result<_, _>>()?;
    let readings: Vec<Reading<'_>> = locked.iter().map(|(_, c)| Reading::new(c)).collect();
    ask(&readings)
}

impl<'c> Reading<'c> {
    pub(super) fn new(conn: &'c Connection) -> Self {
        Self {
            texts: Texts::new(conn),
        }
    }

    fn names(&self, sql: &str, of: Name) -> Result<Vec<Name>> {
        let mut stmt = self.texts.conn.prepare_cached(sql)?;
        let names = stmt.query_map([of], |r| r.get(0))?;
        Ok(names.collect::<std::result::Result<_, _>>()?)
    }

    pub(crate) fn revision(&self) -> Result<i64> {
        SqlMemoryStore::revision_of(self.texts.conn)
    }

    /// How long the clerk-made memories are together.
    pub(crate) fn lengths(&self) -> Result<Lengths> {
        lengths_of(self.texts.conn)
    }

    // ---- names --------------------------------------------------------------------------------------------

    pub(crate) fn text(&self, name: Name) -> Result<Arc<str>> {
        self.texts.get(name)
    }

    pub(crate) fn find(&self, text: &str) -> Result<Option<Name>> {
        self.texts.find(text)
    }

    /// What `name` is called in every bank: the hash of its text.
    pub(crate) fn hash(&self, name: Name) -> Result<i64> {
        Ok(self
            .texts
            .conn
            .prepare_cached("SELECT hash FROM memory_text WHERE n = ?")?
            .query_row([name], |r| r.get(0))?)
    }

    /// The name in this bank of what every bank calls `hash`.
    pub(crate) fn named(&self, hash: i64) -> Result<Option<Name>> {
        Ok(self
            .texts
            .conn
            .prepare_cached("SELECT n FROM memory_text WHERE hash = ? ORDER BY n LIMIT 1")?
            .query_row([hash], |r| r.get(0))
            .optional()?)
    }

    // ---- memories -----------------------------------------------------------------------------------------

    /// The kind of the memory `name`, and where it stands among the memories in the order they were written, when the bank holds it.
    pub(crate) fn kind(&self, name: Name) -> Result<Option<(MemoryNodeKind, i64)>> {
        self.texts
            .conn
            .prepare_cached("SELECT kind, rowid FROM memory_node WHERE id = ?")?
            .query_row([name], |r| Ok((r.get(0)?, r.get(1)?)))
            .optional()?
            .map(|(kind, row)| Ok((variant(kind)?, row)))
            .transpose()
    }

    /// The memory `name` without its words.
    pub(crate) fn light(&self, name: Name) -> Result<Option<Light>> {
        self.texts
            .body_of("SELECT body FROM memory_node WHERE id = ?", name)?
            .map(|body| Light::of(&body))
            .transpose()
    }

    /// The memory `name`, whole.
    pub(crate) fn node(&self, name: Name) -> Result<Option<MemoryNode>> {
        self.texts
            .body_of("SELECT body FROM memory_node WHERE id = ?", name)?
            .map(|body| MemoryNode::unpack(&body, &self.texts))
            .transpose()
    }

    /// The memories of one kind.
    pub(crate) fn of_kind(&self, kind: MemoryNodeKind) -> Result<Vec<Name>> {
        self.names("SELECT id FROM memory_node WHERE kind = ?", kind.code())
    }

    /// Every clerk-made memory in the order they were written, one at a time and without its words.
    pub(crate) fn each_light(
        &self,
        mut say: impl FnMut(Name, MemoryNodeKind, Light) -> Result<()>,
    ) -> Result<()> {
        let mut stmt = self
            .texts
            .conn
            .prepare("SELECT id, kind, body FROM memory_node WHERE clerk = 1 ORDER BY rowid")?;
        let mut rows = stmt.query([])?;
        while let Some(row) = rows.next()? {
            let light = Light::of(row.get_ref(2)?.as_blob()?)?;
            say(row.get(0)?, variant(row.get(1)?)?, light)?;
        }
        Ok(())
    }

    /// Every clerk-made memory, with what every bank calls it.
    pub(crate) fn each_hash(&self, mut say: impl FnMut(Name, i64) -> Result<()>) -> Result<()> {
        let mut stmt = self.texts.conn.prepare(
            "SELECT memory_node.id, memory_text.hash FROM memory_node \
             JOIN memory_text ON memory_text.n = memory_node.id WHERE memory_node.clerk = 1",
        )?;
        let mut rows = stmt.query([])?;
        while let Some(row) = rows.next()? {
            say(row.get(0)?, row.get(1)?)?;
        }
        Ok(())
    }

    // ---- words --------------------------------------------------------------------------------------------

    /// The clerk-made memories that hold `term` among their indexed words ([`super::terms::memory_index_terms`]).
    pub(crate) fn holders(&self, term: &str) -> Result<Vec<Name>> {
        match self.texts.find(term)? {
            Some(name) => self.names("SELECT node_id FROM memory_term WHERE term = ?", name),
            None => Ok(Vec::new()),
        }
    }

    /// The clerk-made memories that hold a word `part` is in, and perhaps some that do not (a word long enough to be deflated is not
    /// looked into).
    pub(crate) fn holders_of_part(&self, part: &str) -> Result<HashSet<Name>> {
        let mut stmt = self.texts.conn.prepare_cached(
            "SELECT node_id FROM memory_term WHERE term IN (SELECT n FROM memory_text \
             WHERE typeof(text) = 'blob' OR instr(text, ?) > 0)",
        )?;
        let names = stmt.query_map([part], |r| r.get(0))?;
        Ok(names.collect::<std::result::Result<_, _>>()?)
    }

    /// The tags whose words `phrase` holds.
    pub(crate) fn tags_within(&self, phrase: &str) -> Result<Vec<Name>> {
        // An id that starts as many others do holds only its own ending: it is let through, for the caller to read.
        let mut stmt = self.texts.conn.prepare_cached(
            "SELECT memory_node.id FROM memory_node JOIN memory_text ON memory_text.n = memory_node.id \
             WHERE memory_node.kind IN (?1, ?2) AND (memory_text.start IS NOT NULL OR \
             typeof(memory_text.text) = 'blob' OR instr(?3, substr(memory_text.text, ?4)) > 0)",
        )?;
        let names = stmt.query_map(
            params![
                MemoryNodeKind::NounTag.code(),
                MemoryNodeKind::VerbTag.code(),
                phrase,
                super::tags::TAG_ID.len() as i64 + 1
            ],
            |r| r.get(0),
        )?;
        Ok(names.collect::<std::result::Result<_, _>>()?)
    }

    /// The links that are membership of a group ([`group_of`]), in the order they were written.
    pub(crate) fn links_of_groups(&self) -> Result<Vec<MemoryEdge>> {
        let mut stmt = self.texts.conn.prepare_cached(
            "SELECT body FROM memory_edge WHERE relation IN (?, ?) ORDER BY rowid",
        )?;
        let of = [
            MemoryRelationKind::SimilarTo,
            MemoryRelationKind::AssociatedWith,
        ];
        let mut rows = stmt.query(of.map(MemoryRelationKind::code))?;
        let mut out = Vec::new();
        while let Some(row) = rows.next()? {
            let link = MemoryEdge::unpack(row.get_ref(0)?.as_blob()?, &self.texts)?;
            if group_of(&link).is_some() {
                out.push(link);
            }
        }
        Ok(out)
    }

    // ---- links and tags -----------------------------------------------------------------------------------

    /// The links at a memory by either end, in the order they were written.
    pub(crate) fn links(&self, name: Name) -> Result<Vec<LightLink>> {
        const OF: &str = "SELECT rowid, key, from_id, to_id, relation, weight FROM memory_edge";
        let mut stmt = self.texts.conn.prepare_cached(&format!(
            "{OF} WHERE from_id = ?1 UNION {OF} WHERE to_id = ?1 ORDER BY 1"
        ))?;
        let mut rows = stmt.query([name])?;
        let mut out = Vec::new();
        while let Some(row) = rows.next()? {
            out.push(LightLink {
                row: row.get(0)?,
                key: row.get(1)?,
                from: row.get(2)?,
                to: row.get(3)?,
                relation: variant(row.get(4)?)?,
                weight: row.get::<_, f64>(5)? as f32,
            });
        }
        Ok(out)
    }

    /// Every link: what it joins, and whether the first was made of the second.
    pub(crate) fn each_link(&self, mut say: impl FnMut(Name, Name, bool)) -> Result<()> {
        let mut stmt = self
            .texts
            .conn
            .prepare("SELECT from_id, to_id, relation FROM memory_edge")?;
        let mut rows = stmt.query([])?;
        while let Some(row) = rows.next()? {
            let made_of = row.get::<_, i64>(2)? == MemoryRelationKind::ConsolidatedFrom.code();
            say(row.get(0)?, row.get(1)?, made_of);
        }
        Ok(())
    }

    /// The link in `row`, whole.
    pub(crate) fn link(&self, row: i64) -> Result<MemoryEdge> {
        let body = self
            .texts
            .body_of("SELECT body FROM memory_edge WHERE rowid = ?", row)?
            .ok_or_else(|| corrupt("link", "it is gone"))?;
        MemoryEdge::unpack(&body, &self.texts)
    }

    /// What `name` holds or is held by, with how strongly: the memories when it is a tag, the tags when it is a memory.
    pub(crate) fn held(&self, name: Name, mut say: impl FnMut(Name, f32)) -> Result<()> {
        for sql in [
            "SELECT node_id, weight FROM memory_tagged WHERE tag = ?",
            "SELECT tag, weight FROM memory_tagged WHERE node_id = ?",
        ] {
            let mut stmt = self.texts.conn.prepare_cached(sql)?;
            let mut rows = stmt.query([name])?;
            while let Some(row) = rows.next()? {
                say(row.get(0)?, row.get::<_, f64>(1)? as f32);
            }
        }
        Ok(())
    }

    /// The memories that hold the tag `name`.
    pub(crate) fn tagged(&self, name: Name) -> Result<Vec<Name>> {
        self.names("SELECT node_id FROM memory_tagged WHERE tag = ?", name)
    }

    /// The tags the memory `name` holds.
    pub(crate) fn tags(&self, name: Name) -> Result<Vec<Name>> {
        self.names("SELECT tag FROM memory_tagged WHERE node_id = ?", name)
    }

    /// Who holds which tag, all of it, as (tag, memory).
    pub(crate) fn each_tagged(&self, mut say: impl FnMut(Name, Name)) -> Result<()> {
        let mut stmt = self
            .texts
            .conn
            .prepare("SELECT tag, node_id FROM memory_tagged")?;
        let mut rows = stmt.query([])?;
        while let Some(row) = rows.next()? {
            say(row.get(0)?, row.get(1)?);
        }
        Ok(())
    }

    // ---- chats --------------------------------------------------------------------------------------------

    /// Every episode, without what was said in it.
    pub(crate) fn each_episode(
        &self,
        mut say: impl FnMut(Name, EpisodeHead) -> Result<()>,
    ) -> Result<()> {
        let mut stmt = self
            .texts
            .conn
            .prepare_cached("SELECT id, body FROM memory_episode")?;
        let mut rows = stmt.query([])?;
        while let Some(row) = rows.next()? {
            say(
                row.get(0)?,
                EpisodeHead::of(row.get_ref(1)?.as_blob()?, &self.texts)?,
            )?;
        }
        Ok(())
    }

    /// The memories that came from `episode`, and the tags they hold.
    pub(crate) fn in_episode(&self, episode: Name) -> Result<Vec<Name>> {
        self.names(
            "SELECT node_id FROM memory_node_episode WHERE episode_id = ?1 \
             UNION SELECT memory_tagged.tag FROM memory_node_episode \
             JOIN memory_tagged ON memory_tagged.node_id = memory_node_episode.node_id WHERE episode_id = ?1",
            episode,
        )
    }

    /// The paragraphs `episode` was outlined in, and the sections each covers.
    pub(crate) fn outline_leaves(&self, episode: Name) -> Result<Vec<(Name, Vec<Name>)>> {
        let mut stmt = self.texts.conn.prepare_cached(
            "SELECT memory_node.id, memory_node.body FROM memory_node_episode \
             JOIN memory_node ON memory_node.id = memory_node_episode.node_id \
             WHERE memory_node_episode.episode_id = ? AND memory_node.kind = ?",
        )?;
        let mut rows = stmt.query(params![episode, MemoryNodeKind::Outline.code()])?;
        let mut out = Vec::new();
        while let Some(row) = rows.next()? {
            let light = Light::of(row.get_ref(1)?.as_blob()?)?;
            if light.says(OUTLINE_LEAF, "true", &self.texts)? {
                out.push((row.get(0)?, light.sections));
            }
        }
        Ok(out)
    }

    /// Whether the memory `name` is an outline of one paragraph.
    pub(crate) fn is_outline_leaf(&self, name: Name) -> Result<bool> {
        match self.light(name)? {
            Some(light) => light.says(OUTLINE_LEAF, "true", &self.texts),
            None => Ok(false),
        }
    }

    // ---- vectors ------------------------------------------------------------------------------------------

    /// How alike `unit` (of length one) and each saved vector of `space` are, with the hash of the text the vector was made from. One of another size is
    /// left out, as is one that cannot be read.
    pub(crate) fn alike(&self, space: &str, unit: &[f32]) -> Result<Vec<(Name, i32, f32)>> {
        let mut out = Vec::new();
        let Some(space) = self.texts.find(space)? else {
            return Ok(out);
        };
        let mut stmt = self.texts.conn.prepare_cached(
            "SELECT node_id, text_hash, bytes FROM memory_vector WHERE space = ?",
        )?;
        let mut rows = stmt.query([space])?;
        while let Some(row) = rows.next()? {
            if let Some(alike) = cosine(unit, row.get_ref(2)?.as_blob()?) {
                out.push((row.get(0)?, row.get::<_, i64>(1)? as i32, alike));
            }
        }
        Ok(out)
    }

    /// How alike `unit` and the vector of `name` saved in `space` are.
    pub(crate) fn alike_to(&self, space: Name, name: Name, unit: &[f32]) -> Result<Option<f32>> {
        let bytes: Option<Vec<u8>> = self
            .texts
            .conn
            .prepare_cached("SELECT bytes FROM memory_vector WHERE space = ? AND node_id = ?")?
            .query_row([space, name], |r| r.get(0))
            .optional()?;
        Ok(bytes.and_then(|b| cosine(unit, &b)))
    }

    /// Every saved vector of `space`, one at a time.
    pub(crate) fn each_vector(
        &self,
        space: &str,
        mut say: impl FnMut(Name, &[f32]) -> Result<()>,
    ) -> Result<()> {
        let Some(space) = self.texts.find(space)? else {
            return Ok(());
        };
        let mut stmt = self
            .texts
            .conn
            .prepare("SELECT node_id, bytes FROM memory_vector WHERE space = ? ORDER BY node_id")?;
        let mut rows = stmt.query([space])?;
        while let Some(row) = rows.next()? {
            if let Ok(vector) = decode_vector(row.get_ref(1)?.as_blob()?) {
                say(row.get(0)?, &vector)?;
            }
        }
        Ok(())
    }

    pub(crate) fn vector_count(&self, space: &str) -> Result<usize> {
        let count: i64 = self
            .texts
            .conn
            .prepare_cached("SELECT COUNT(*) FROM memory_vector WHERE space = ?")?
            .query_row([self.texts.find(space)?], |r| r.get(0))?;
        Ok(count as usize)
    }

    /// The clerk-made memories with no saved vector in `space`, as (id, text).
    pub(super) fn without_vectors(&self, space: &str) -> Result<Vec<(String, String)>> {
        let mut stmt = self.texts.conn.prepare_cached(
            "SELECT body FROM memory_node WHERE clerk = 1 AND NOT EXISTS \
             (SELECT 1 FROM memory_vector WHERE memory_vector.space = ? AND memory_vector.node_id = memory_node.id)",
        )?;
        let mut rows = stmt.query([self.texts.find(space)?])?;
        let mut out = Vec::new();
        while let Some(row) = rows.next()? {
            let node = MemoryNode::unpack(row.get_ref(0)?.as_blob()?, &self.texts)?;
            out.push((node.id.value, node.text));
        }
        Ok(out)
    }
}
