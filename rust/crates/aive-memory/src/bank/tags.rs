//! The graph of tags. A tag is a word or name of the chat, once, however often it is said; a memory is no part of the graph but holds a list
//! of its tags (`memory_tagged`), and that list is its context. The only links are between tags, by what they mean (`memory_tag_link`), so
//! the graph grows with the vocabulary and not with how much is said.
//!
//! **Which tags are linked** is the graph's own doing, not a number's: two tags alike at all are linked unless some third tag is nearer to
//! both than they are to each other. A tag in a crowd has a few links and a tag that joins several crowds has many. Adding a tag can
//! only cut the links it stands between and make its own, so the graph is the same whatever order its tags came in.
//!
//! **Weight** is how many memories a memory was folded from: a merged memory holds the tags of its members, each as heavy as the members
//! that held it together, and no tag of a member is lost.
//!
//! Everything is on disk. A tag's vector is read only when a new tag is linked; recall reads the links of the question's tags and the lists that
//! hold them.

use super::codec::{decode_vector, encode_vector_int8, normalized};
use super::model::{
    MemoryEdge, MemoryNode, MemoryNodeId, MemoryNodeKind, MemoryRelationKind, Result,
};
use super::rows::Row;
use super::store::SqlMemoryStore;
use super::text::{Name, Texts};
use rusqlite::{params, Connection, OptionalExtension, Transaction, TransactionBehavior};
use std::collections::{HashMap, HashSet};

/// The tables of the graph of tags, made in a bank that has none by [`ensure`].
pub const TABLES: [&str; 4] = [
    "CREATE TABLE memory_tagged (\n    tag INTEGER NOT NULL,\n    node_id INTEGER NOT NULL,\n    weight REAL NOT NULL,\n    PRIMARY KEY (tag, node_id)\n) WITHOUT ROWID",
    "CREATE INDEX memory_tagged_node ON memory_tagged(node_id)",
    "CREATE TABLE memory_tag (\n    space INTEGER NOT NULL,\n    tag INTEGER NOT NULL,\n    bytes BLOB NOT NULL,\n    PRIMARY KEY (space, tag)\n) WITHOUT ROWID",
    "CREATE TABLE memory_tag_link (\n    space INTEGER NOT NULL,\n    tag INTEGER NOT NULL,\n    other INTEGER NOT NULL,\n    strength REAL NOT NULL,\n    PRIMARY KEY (space, tag, other)\n) WITHOUT ROWID",
];

/// The tag a tag's record names.
pub fn tag_of(text: &str) -> String {
    text.trim().to_lowercase()
}

fn is_tag(kind: MemoryNodeKind) -> bool {
    matches!(kind, MemoryNodeKind::NounTag | MemoryNodeKind::VerbTag)
}

fn dot(a: &[f32], b: &[f32]) -> f32 {
    a.iter().zip(b).map(|(x, y)| x * y).sum()
}

/// Links two tags unless a third is nearer to both (see the module's own account). Tags are numbers from 0 in the order they were added.
#[derive(Debug, Default)]
pub struct TagLinks {
    vectors: Vec<Vec<f32>>,
    /// The lower number first.
    links: HashMap<(usize, usize), f32>,
}

impl TagLinks {
    /// Tags already linked to each other: `links` is what adding `vectors` in any order made.
    pub fn of(vectors: Vec<Vec<f32>>, links: HashMap<(usize, usize), f32>) -> Self {
        Self { vectors, links }
    }

    /// Adds a tag by its unit vector; returns its number.
    pub fn add(&mut self, vector: Vec<f32>) -> usize {
        let new = self.vectors.len();
        let alike: Vec<f32> = self.vectors.iter().map(|v| dot(v, &vector)).collect();
        // It stands between these.
        self.links
            .retain(|(a, b), strength| !(alike[*a] > *strength && alike[*b] > *strength));
        let mut nearest: Vec<usize> = (0..new).filter(|x| alike[*x] > 0.0).collect();
        nearest.sort_by(|a, b| alike[*b].total_cmp(&alike[*a]).then(a.cmp(b)));
        for (at, x) in nearest.iter().enumerate() {
            let between = nearest[..at].iter().any(|y| {
                alike[*y] > alike[*x] && dot(&self.vectors[*x], &self.vectors[*y]) > alike[*x]
            });
            if !between {
                self.links.insert((*x, new), alike[*x]);
            }
        }
        self.vectors.push(vector);
        new
    }

    pub fn links(&self) -> &HashMap<(usize, usize), f32> {
        &self.links
    }
}

/// Makes the graph's tables in a bank that has none, and gives its memories the tags its records already name. Its tags have no links until
/// they have vectors ([`SqlMemoryStore::link_tags`]).
pub(super) fn ensure(conn: &Connection) -> Result<()> {
    if exists(conn)? {
        return Ok(());
    }
    let tx = Transaction::new_unchecked(conn, TransactionBehavior::Immediate)?;
    if exists(&tx)? {
        return Ok(());
    }
    for ddl in TABLES {
        tx.execute_batch(ddl)?;
    }
    {
        let texts = Texts::new(&tx);
        let mut stmt =
            tx.prepare("SELECT body FROM memory_edge WHERE relation IN (?, ?) ORDER BY rowid")?;
        let mut rows = stmt.query([
            MemoryRelationKind::Indexes.code(),
            MemoryRelationKind::ConsolidatedFrom.code(),
        ])?;
        let mut edges = Vec::new();
        while let Some(row) = rows.next()? {
            edges.push(MemoryEdge::unpack(row.get_ref(0)?.as_blob()?, &texts)?);
        }
        write(&texts, &[], &edges)?;
    }
    tx.commit()?;
    Ok(())
}

/// Whether the bank has the graph's tables: one opened read-only may not have had them made yet.
fn exists(conn: &Connection) -> Result<bool> {
    Ok(conn
        .prepare_cached(
            "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = 'memory_tag_link'",
        )?
        .query_row([], |_| Ok(()))
        .optional()?
        .is_some())
}

/// Gives the memories of a commit their tags: those its tag records index, and for a merged memory those of its members.
pub(super) fn write(texts: &Texts<'_>, nodes: &[MemoryNode], edges: &[MemoryEdge]) -> Result<()> {
    let conn = texts.conn;
    let mut named: HashMap<&str, Option<String>> = nodes
        .iter()
        .map(|n| (n.id.value.as_str(), is_tag(n.kind).then(|| tag_of(&n.text))))
        .collect();
    let mut hold = conn.prepare_cached(
        "INSERT OR IGNORE INTO memory_tagged(tag, node_id, weight) VALUES (?, ?, 1)",
    )?;
    for e in edges
        .iter()
        .filter(|e| e.relation == MemoryRelationKind::Indexes)
    {
        if !named.contains_key(e.from.value.as_str()) {
            let body = match texts.find(&e.from.value)? {
                Some(name) => texts.body_of("SELECT body FROM memory_node WHERE id = ?", name)?,
                None => None,
            };
            let node = body.map(|b| MemoryNode::unpack(&b, texts)).transpose()?;
            let tag = node.filter(|n| is_tag(n.kind)).map(|n| tag_of(&n.text));
            named.insert(&e.from.value, tag);
        }
        if let Some(Some(tag)) = named.get(e.from.value.as_str()) {
            if !tag.is_empty() {
                hold.execute(params![texts.put(tag)?, texts.put_id(&e.to.value)?])?;
            }
        }
    }
    let mut fold = conn.prepare_cached(
        "INSERT INTO memory_tagged(tag, node_id, weight) SELECT tag, ?1, weight FROM memory_tagged WHERE node_id = ?2 \
         ON CONFLICT(tag, node_id) DO UPDATE SET weight = weight + excluded.weight",
    )?;
    for e in edges
        .iter()
        .filter(|e| e.relation == MemoryRelationKind::ConsolidatedFrom)
    {
        fold.execute(params![
            texts.put_id(&e.from.value)?,
            texts.put_id(&e.to.value)?
        ])?;
    }
    Ok(())
}

/// How much sharing a tag says when `holders` of `memories` hold it: the fewer, the more.
fn rarity(holders: i64, memories: i64) -> f32 {
    let (d, n) = (holders as f32, memories as f32);
    (1.0 + (n - d + 0.5).max(0.0) / (d + 0.5)).ln()
}

impl SqlMemoryStore {
    /// Up to `limit` tags with no vector in `space` yet: embed them and hand them to [`Self::link_tags`].
    pub fn tags_without_vectors(&self, space: &str, limit: usize) -> Result<Vec<String>> {
        let conn = self.lock();
        if !exists(&conn)? {
            return Ok(Vec::new());
        }
        let texts = Texts::new(&conn);
        let mut stmt = conn.prepare_cached(
            "SELECT DISTINCT tag FROM memory_tagged WHERE NOT EXISTS \
             (SELECT 1 FROM memory_tag WHERE memory_tag.space = ?1 AND memory_tag.tag = memory_tagged.tag) LIMIT ?2",
        )?;
        let names: Vec<Name> = stmt
            .query_map(params![texts.find(space)?, limit as i64], |r| r.get(0))?
            .collect::<std::result::Result<_, _>>()?;
        names.into_iter().map(|n| texts.string(n)).collect()
    }

    /// Puts `tags`, each with its vector in `space`, into the graph. One already there is left as it is.
    pub fn link_tags(&self, space: &str, tags: &[(String, Vec<f32>)]) -> Result<()> {
        if tags.is_empty() {
            return Ok(());
        }
        let conn = self.lock();
        let tx = Transaction::new_unchecked(&conn, TransactionBehavior::Immediate)?;
        {
            let texts = Texts::new(&tx);
            let space = texts.put(space)?;
            let mut names: Vec<Name> = Vec::new();
            let mut vectors: Vec<Vec<f32>> = Vec::new();
            {
                let mut stmt = tx.prepare_cached(
                    "SELECT tag, bytes FROM memory_tag WHERE space = ? ORDER BY tag",
                )?;
                let mut rows = stmt.query([space])?;
                while let Some(row) = rows.next()? {
                    names.push(row.get(0)?);
                    vectors.push(normalized(&decode_vector(row.get_ref(1)?.as_blob()?)?));
                }
            }
            let at: HashMap<Name, usize> = names.iter().enumerate().map(|(i, n)| (*n, i)).collect();
            let mut links = HashMap::new();
            {
                let mut stmt = tx.prepare_cached(
                    "SELECT tag, other, strength FROM memory_tag_link WHERE space = ? AND tag < other",
                )?;
                let mut rows = stmt.query([space])?;
                while let Some(row) = rows.next()? {
                    let (a, b): (Name, Name) = (row.get(0)?, row.get(1)?);
                    if let (Some(a), Some(b)) = (at.get(&a), at.get(&b)) {
                        links.insert((*a.min(b), *a.max(b)), row.get::<_, f64>(2)? as f32);
                    }
                }
            }
            let before: HashSet<(usize, usize)> = links.keys().copied().collect();
            let mut graph = TagLinks::of(vectors, links);
            let mut held: HashSet<Name> = names.iter().copied().collect();
            let mut keep =
                tx.prepare_cached("INSERT INTO memory_tag(space, tag, bytes) VALUES (?, ?, ?)")?;
            for (tag, vector) in tags {
                let name = texts.put(tag)?;
                if !held.insert(name) {
                    continue;
                }
                // Linked by what is kept, so a tag added later meets the vector this one was linked by.
                let bytes = encode_vector_int8(vector);
                graph.add(normalized(&decode_vector(&bytes)?));
                keep.execute(params![space, name, bytes])?;
                names.push(name);
            }
            let mut cut = tx.prepare_cached(
                "DELETE FROM memory_tag_link WHERE space = ? AND tag = ? AND other = ?",
            )?;
            for (a, b) in before.iter().filter(|k| !graph.links().contains_key(k)) {
                cut.execute(params![space, names[*a], names[*b]])?;
                cut.execute(params![space, names[*b], names[*a]])?;
            }
            let mut join = tx.prepare_cached(
                "INSERT INTO memory_tag_link(space, tag, other, strength) VALUES (?, ?, ?, ?)",
            )?;
            for ((a, b), strength) in graph.links().iter().filter(|(k, _)| !before.contains(k)) {
                let strength = f64::from(*strength);
                join.execute(params![space, names[*a], names[*b], strength])?;
                join.execute(params![space, names[*b], names[*a], strength])?;
            }
        }
        tx.commit()?;
        Ok(())
    }

    /// The tags of a memory, heaviest first.
    pub fn tags_of(&self, id: &MemoryNodeId) -> Result<Vec<(String, f32)>> {
        let conn = self.lock();
        let texts = Texts::new(&conn);
        let (true, Some(name)) = (exists(&conn)?, texts.find(&id.value)?) else {
            return Ok(Vec::new());
        };
        let mut stmt = conn.prepare_cached(
            "SELECT tag, weight FROM memory_tagged WHERE node_id = ? ORDER BY weight DESC, tag",
        )?;
        let rows: Vec<(Name, f64)> = stmt
            .query_map([name], |r| Ok((r.get(0)?, r.get(1)?)))?
            .collect::<std::result::Result<_, _>>()?;
        rows.into_iter()
            .map(|(n, w)| Ok((texts.string(n)?, w as f32)))
            .collect()
    }

    /// The memories that hold a tag linked to one of `tags` in `space`, the nearest first: how alike what they are about is to what `tags`
    /// are about, though they need not share a word. A tag few memories hold counts for more, and so does one more was folded into.
    pub fn memories_near_tags(
        &self,
        space: &str,
        tags: &[String],
    ) -> Result<Vec<(MemoryNodeId, f32)>> {
        let conn = self.lock();
        let texts = Texts::new(&conn);
        let (true, Some(space)) = (exists(&conn)?, texts.find(space)?) else {
            return Ok(Vec::new());
        };
        let asked: HashSet<Name> = texts
            .find_all(tags.iter().map(String::as_str))?
            .into_iter()
            .collect();
        let memories: i64 = conn
            .prepare_cached("SELECT COUNT(*) FROM (SELECT DISTINCT node_id FROM memory_tagged)")?
            .query_row([], |r| r.get(0))?;
        let mut holders =
            conn.prepare_cached("SELECT COUNT(*) FROM memory_tagged WHERE tag = ?")?;
        let mut known: HashMap<Name, f32> = HashMap::new();
        let mut worth = |tag: Name| -> Result<f32> {
            if let Some(w) = known.get(&tag) {
                return Ok(*w);
            }
            let w = rarity(holders.query_row([tag], |r| r.get(0))?, memories);
            known.insert(tag, w);
            Ok(w)
        };
        // From the question's tags to those linked to them.
        let mut reached: HashMap<Name, f32> = HashMap::new();
        let mut length = 0.0f32;
        let mut linked = conn.prepare_cached(
            "SELECT other, strength FROM memory_tag_link WHERE space = ? AND tag = ?",
        )?;
        for tag in &asked {
            let own = worth(*tag)?;
            length += own * own;
            let mut rows = linked.query([space, *tag])?;
            while let Some(row) = rows.next()? {
                *reached.entry(row.get(0)?).or_default() += own * row.get::<_, f64>(1)? as f32;
            }
        }
        // From those to the memories that hold them.
        let mut found: HashMap<Name, f32> = HashMap::new();
        let mut hold =
            conn.prepare_cached("SELECT node_id, weight FROM memory_tagged WHERE tag = ?")?;
        for (tag, by) in &reached {
            let own = worth(*tag)?;
            let mut rows = hold.query([*tag])?;
            while let Some(row) = rows.next()? {
                *found.entry(row.get(0)?).or_default() += by * own * row.get::<_, f64>(1)? as f32;
            }
        }
        // As a share of all a memory is about, so one that mentions everything is not near everything.
        let mut all =
            conn.prepare_cached("SELECT tag, weight FROM memory_tagged WHERE node_id = ?")?;
        let mut out = Vec::with_capacity(found.len());
        for (node, sum) in found {
            let mut size = 0.0f32;
            let mut rows = all.query([node])?;
            while let Some(row) = rows.next()? {
                let part = worth(row.get(0)?)? * row.get::<_, f64>(1)? as f32;
                size += part * part;
            }
            let scale = (length * size).sqrt();
            if scale > 0.0 {
                out.push((node, sum / scale));
            }
        }
        out.sort_by(|a, b| b.1.total_cmp(&a.1).then(a.0.cmp(&b.0)));
        out.into_iter()
            .map(|(n, s)| Ok((MemoryNodeId::new(texts.string(n)?), s)))
            .collect()
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::bank::model::MemoryStoreMutation;

    fn unit(x: f32, y: f32, z: f32) -> Vec<f32> {
        normalized(&[x, y, z])
    }

    fn graph(vectors: &[Vec<f32>], order: &[usize]) -> HashSet<(usize, usize)> {
        let mut links = TagLinks::default();
        for i in order {
            links.add(vectors[*i].clone());
        }
        let named = |(a, b): &(usize, usize)| {
            let (a, b) = (order[*a], order[*b]);
            (a.min(b), a.max(b))
        };
        links.links().keys().map(named).collect()
    }

    #[test]
    fn a_tag_between_two_others_takes_their_link() {
        let v = [
            unit(1.0, 0.0, 0.0),
            unit(0.0, 1.0, 0.1),
            unit(1.0, 1.0, 0.0),
        ];
        // The first two are not alike at all until the third joins them.
        assert_eq!(graph(&v, &[0, 1]), HashSet::new());
        assert_eq!(graph(&v, &[0, 1, 2]), HashSet::from([(0, 2), (1, 2)]));
    }

    #[test]
    fn the_graph_is_the_same_whatever_order_its_tags_came_in() {
        let v: Vec<Vec<f32>> = (0..12)
            .map(|i| {
                let t = i as f32;
                unit(
                    (t * 1.7).sin() + 1.1,
                    (t * 0.9).cos() + 1.1,
                    (t * 2.3).sin() + 1.1,
                )
            })
            .collect();
        let forward: Vec<usize> = (0..12).collect();
        let back: Vec<usize> = (0..12).rev().collect();
        let mixed = [5, 0, 11, 3, 8, 1, 10, 2, 9, 4, 7, 6];
        let want = graph(&v, &forward);
        assert!(want.len() >= 11, "every tag is reached: {want:?}");
        assert_eq!(graph(&v, &back), want);
        assert_eq!(graph(&v, &mixed), want);
    }

    fn tagged(store: &SqlMemoryStore, id: &str, tags: &[&str]) {
        let mut m = MemoryStoreMutation::default();
        m.nodes_to_add
            .push(MemoryNode::new(id, MemoryNodeKind::Context, id, 1).unwrap());
        for t in tags {
            let tag = format!("{id}/{t}");
            m.nodes_to_add
                .push(MemoryNode::new(tag.as_str(), MemoryNodeKind::NounTag, t, 1).unwrap());
            m.edges_to_add.push(
                MemoryEdge::new(
                    format!("e:{tag}").as_str(),
                    tag.as_str(),
                    id,
                    MemoryRelationKind::Indexes,
                    1,
                )
                .unwrap(),
            );
        }
        assert!(store.commit(store.revision().unwrap(), &m).unwrap());
    }

    #[test]
    fn a_memory_is_reached_through_a_linked_tag_it_shares_with_no_one() {
        let store = SqlMemoryStore::in_memory(true).unwrap();
        tagged(&store, "a", &["Checkout"]);
        tagged(&store, "b", &["till"]);
        tagged(&store, "c", &["wallpaper"]);
        let mut wanted = store.tags_without_vectors("s", 9).unwrap();
        wanted.sort();
        assert_eq!(wanted, ["checkout", "till", "wallpaper"]);
        let vectors = [
            ("checkout".to_string(), unit(1.0, 0.1, 0.0)),
            ("till".to_string(), unit(1.0, 0.3, 0.0)),
            ("wallpaper".to_string(), unit(-1.0, 0.2, 1.0)),
        ];
        // One at a time, as they would come.
        for v in &vectors {
            store.link_tags("s", std::slice::from_ref(v)).unwrap();
        }
        assert!(store.tags_without_vectors("s", 9).unwrap().is_empty());
        let near = store.memories_near_tags("s", &["checkout".into()]).unwrap();
        assert_eq!(near.len(), 1, "{near:?}");
        assert_eq!(near[0].0.value, "b");
        assert!(store
            .memories_near_tags("another space", &["checkout".into()])
            .unwrap()
            .is_empty());
    }

    #[test]
    fn a_merged_memory_weighs_what_went_into_it() {
        let store = SqlMemoryStore::in_memory(true).unwrap();
        tagged(&store, "a", &["till", "rare"]);
        tagged(&store, "b", &["till"]);
        let merge = |id: &str, members: &[&str]| {
            let mut m = MemoryStoreMutation::default();
            m.nodes_to_add
                .push(MemoryNode::new(id, MemoryNodeKind::Context, id, 2).unwrap());
            for x in members {
                m.edges_to_add.push(
                    MemoryEdge::new(
                        format!("{id}<{x}").as_str(),
                        id,
                        *x,
                        MemoryRelationKind::ConsolidatedFrom,
                        2,
                    )
                    .unwrap(),
                );
            }
            assert!(store.commit(store.revision().unwrap(), &m).unwrap());
        };
        merge("ab", &["a", "b"]);
        tagged(&store, "c", &["till"]);
        merge("abc", &["ab", "c"]);
        let of = |id: &str| store.tags_of(&MemoryNodeId::new(id)).unwrap();
        assert_eq!(
            of("ab"),
            [("till".to_string(), 2.0), ("rare".to_string(), 1.0)]
        );
        // Folded again, it keeps weighing what it was made of, and the word only one of them said is still there.
        assert_eq!(
            of("abc"),
            [("till".to_string(), 3.0), ("rare".to_string(), 1.0)]
        );
    }
}
