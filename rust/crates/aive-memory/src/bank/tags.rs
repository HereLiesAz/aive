//! The graph of tags. A tag is a word or name of the chat, one record however often it is said ([`tag_id`]); a memory is no part of the graph
//! but holds a list of its tags (`memory_tagged`), and that list is its context. A clerk says that a memory holds a tag with a link between
//! the two (`Indexes`); a commit keeps the place in the list and not the link ([`canonical`]). The only links are between tags, by what they
//! mean (`memory_tag.links`), so the graph grows with the vocabulary and not with how much is said.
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
use super::lists::{self, Member, OF_EPISODE, OF_NODE, OF_TAG};
use super::model::{
    MemoryEdge, MemoryEpisodeId, MemoryNodeId, MemoryNodeKind, MemoryRelationKind,
    MemoryStoreMutation, MemoryTagged, Result, Tagged,
};
use super::reading::Reading;
use super::store::SqlMemoryStore;
use super::text::{hash_after, Name, Texts};
use super::vectors;
use rusqlite::{params, Connection, Transaction, TransactionBehavior};
use std::borrow::Cow;
use std::collections::{BTreeMap, BTreeSet, HashMap, HashSet};

/// The tables of the graph of tags. A tag is named by the id of its record, as a memory is. Who holds what is kept from both ends: a tag's
/// memories and a memory's tags. `memory_tag` has a tag's vector (`v`, [`super::vectors`]) and the tags it is linked to, each with how alike the
/// two are ([`lists::encode`]).
pub(super) fn ddl() -> [String; 3] {
    [
        OF_TAG.ddl(),
        OF_NODE.ddl(),
        "CREATE TABLE memory_tag (\n    space INTEGER NOT NULL,\n    tag INTEGER NOT NULL,\n    v INTEGER NOT NULL,\n    links BLOB NOT NULL,\n    PRIMARY KEY (space, tag)\n) WITHOUT ROWID".into(),
    ]
}

/// Changes how heavily the memory `node` holds `tag`, in the lists of both.
fn hold(
    conn: &Connection,
    tag: Name,
    node: Name,
    weight: impl Fn(Option<f32>) -> f32,
) -> Result<()> {
    OF_TAG.change(conn, tag, node, &weight)?;
    OF_NODE.change(conn, node, tag, &weight)
}

/// What the id of every tag's record begins with.
pub(crate) const TAG_ID: &str = "tag:";

/// The tag a tag's record names.
pub fn tag_of(text: &str) -> String {
    text.trim().to_lowercase()
}

/// The id of the one record of the tag `text` names, in every bank.
pub fn tag_id(text: &str) -> String {
    format!("{TAG_ID}{}", tag_of(text))
}

fn is_tag(kind: MemoryNodeKind) -> bool {
    matches!(kind, MemoryNodeKind::NounTag | MemoryNodeKind::VerbTag)
}

/// Eight numbers at a time, which a processor adds at once: linking a tag compares it with every other.
fn dot(a: &[f32], b: &[f32]) -> f32 {
    let ((a, a_rest), (b, b_rest)) = (a.as_chunks::<8>(), b.as_chunks::<8>());
    let mut sums = [0f32; 8];
    for (x, y) in a.iter().zip(b) {
        for (sum, (x, y)) in sums.iter_mut().zip(x.iter().zip(y)) {
            *sum += x * y;
        }
    }
    let rest: f32 = a_rest.iter().zip(b_rest).map(|(x, y)| x * y).sum();
    sums.iter().sum::<f32>() + rest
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

/// A mutation as the bank keeps it ([`canonical`]).
pub(super) struct Canonical<'m> {
    pub mutation: Cow<'m, MemoryStoreMutation>,
    /// The memories its links say hold a tag, as (the tag's id, the memory's, the link's weight).
    pub holds: Vec<(String, String, f32)>,
    /// Every tag it names, with the episodes it was said in.
    pub said: Vec<(String, Vec<MemoryEpisodeId>)>,
    /// The id each tag's record had, and the one it has.
    pub renamed: HashMap<String, String>,
}

/// `m` with each tag it names once, under the tag's own id: a tag the bank has is not added again, and a link that says a memory holds a tag
/// is a place in the memory's list and no link.
pub(super) fn canonical<'m>(
    texts: &Texts<'_>,
    m: &'m MemoryStoreMutation,
) -> Result<Canonical<'m>> {
    let holding = |e: &MemoryEdge| e.relation == MemoryRelationKind::Indexes;
    let mut out = Canonical {
        mutation: Cow::Borrowed(m),
        holds: Vec::new(),
        said: Vec::new(),
        renamed: HashMap::new(),
    };
    if !m.nodes_to_add.iter().any(|n| is_tag(n.kind)) && !m.edges_to_add.iter().any(holding) {
        return Ok(out);
    }
    let mut kept = m.clone();
    let mut held = texts
        .conn
        .prepare_cached("SELECT 1 FROM memory_node WHERE id = ?")?;
    let mut added: HashSet<String> = HashSet::new();
    for mut node in std::mem::take(&mut kept.nodes_to_add) {
        if is_tag(node.kind) {
            let id = tag_id(&node.text);
            out.said.push((id.clone(), node.source_episode_ids.clone()));
            out.renamed.insert(node.id.value, id.clone());
            let known = match texts.find(&id)? {
                Some(name) => held.exists([name])?,
                None => false,
            };
            if known || !added.insert(id.clone()) {
                continue;
            }
            node.id = MemoryNodeId::new(id);
        }
        kept.nodes_to_add.push(node);
    }
    for mut edge in std::mem::take(&mut kept.edges_to_add) {
        for end in [&mut edge.from, &mut edge.to] {
            if let Some(id) = out.renamed.get(&end.value) {
                end.value.clone_from(id);
            }
        }
        let from_tag = edge.from.value.starts_with(TAG_ID) && holding(&edge);
        match from_tag {
            true if edge.to.value.starts_with(TAG_ID) => {}
            true => out
                .holds
                .push((edge.from.value, edge.to.value, edge.weight)),
            false if edge.from == edge.to => {}
            false => kept.edges_to_add.push(edge),
        }
    }
    out.mutation = Cow::Owned(kept);
    Ok(out)
}

/// Gives the memories of a commit their tags: the lists it brings, those its links say, and for a merged memory whose list it does not bring
/// those of its members. Returns a hash of all it was given to write; 0 when that was nothing.
pub(super) fn write(texts: &Texts<'_>, m: &Canonical<'_>) -> Result<i64> {
    let conn = texts.conn;
    let mut written = 0;
    let mut wrote = |what: [Name; 2], weight: f32| {
        for part in what {
            written = hash_after(written, &part.to_le_bytes());
        }
        written = hash_after(written, &weight.to_le_bytes());
    };
    let mut say = |tag: Name, episodes: &[MemoryEpisodeId]| -> Result<()> {
        for episode in episodes {
            let episode = texts.put_id(&episode.value)?;
            OF_EPISODE.add(conn, episode, tag)?;
            wrote([episode, tag], 0.0);
        }
        Ok(())
    };
    for (tag, episodes) in &m.said {
        say(texts.put_id(tag)?, episodes)?;
    }
    let episodes: HashMap<&str, &[MemoryEpisodeId]> = m
        .mutation
        .nodes_to_add
        .iter()
        .map(|n| (n.id.value.as_str(), n.source_episode_ids.as_slice()))
        .collect();
    let mut listed: HashSet<&str> = HashSet::new();
    let mut held: Vec<(Name, Name, f32)> = Vec::new();
    for tagged in &m.mutation.tagged_to_add {
        let tag = texts.put_id(&tagged.tag.value)?;
        for (memory, weight) in &tagged.memories {
            held.push((tag, texts.put_id(memory)?, *weight));
            listed.insert(memory);
            if let Some(episodes) = episodes.get(memory.as_str()) {
                say(tag, episodes)?;
            }
        }
    }
    for (tag, memory, weight) in held {
        hold(conn, tag, memory, |held| {
            held.map_or(weight, |h| h.max(weight))
        })?;
        wrote([tag, memory], weight);
    }
    for (tag, memory, weight) in &m.holds {
        let (tag, memory) = (texts.put_id(tag)?, texts.put_id(memory)?);
        hold(conn, tag, memory, |held| held.unwrap_or(*weight))?;
        wrote([tag, memory], *weight);
    }
    for e in m.mutation.edges_to_add.iter().filter(|e| {
        e.relation == MemoryRelationKind::ConsolidatedFrom
            && !listed.contains(e.from.value.as_str())
    }) {
        let (merged, member) = (texts.put_id(&e.from.value)?, texts.put_id(&e.to.value)?);
        for (tag, weight) in OF_NODE.members(conn, member)? {
            hold(conn, tag, merged, |held| held.unwrap_or_default() + weight)?;
            wrote([tag, merged], weight);
        }
    }
    Ok(written)
}

/// Who holds which tag, for a snapshot of the whole bank: the Nth record's row is N, so a row is a place in the snapshot's memories.
pub(super) fn snapshot(texts: &Texts<'_>) -> Result<Vec<Tagged>> {
    let mut places: HashMap<Name, u32> = HashMap::new();
    {
        let mut stmt = texts
            .conn
            .prepare_cached("SELECT id, rowid FROM memory_node")?;
        let mut rows = stmt.query([])?;
        while let Some(row) = rows.next()? {
            let place = u32::try_from(row.get::<_, i64>(1)? - 1).unwrap_or(u32::MAX);
            places.insert(row.get(0)?, place);
        }
    }
    let mut out = Vec::new();
    OF_TAG.each(texts.conn, |tag, (memory, weight)| {
        // A tag's record may be in an ancestor's bank.
        if let (Some(tag), Some(memory)) = (places.get(&tag), places.get(&memory)) {
            out.push(Tagged {
                tag: *tag,
                memory: *memory,
                weight,
            });
        }
    })?;
    out.sort_unstable_by_key(|t| (t.tag, t.memory));
    Ok(out)
}

/// Every tag's list of the memories that hold it, as a bank's export carries them.
pub(super) fn lists(texts: &Texts<'_>) -> Result<Vec<MemoryTagged>> {
    let mut all: Vec<(Name, Vec<Member>)> = Vec::new();
    OF_TAG.each(texts.conn, |tag, member| match all.last_mut() {
        Some((last, members)) if *last == tag => members.push(member),
        _ => all.push((tag, vec![member])),
    })?;
    all.into_iter()
        .map(|(tag, members)| {
            Ok(MemoryTagged {
                tag: MemoryNodeId::new(texts.string(tag)?),
                memories: members
                    .into_iter()
                    .map(|(memory, weight)| Ok((texts.string(memory)?, weight)))
                    .collect::<Result<BTreeMap<_, _>>>()?,
            })
        })
        .collect()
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
        let texts = Texts::new(&conn);
        let mut stmt = conn.prepare_cached(
            "SELECT DISTINCT tag FROM memory_tagged WHERE NOT EXISTS \
             (SELECT 1 FROM memory_tag WHERE memory_tag.space = ?1 AND memory_tag.tag = memory_tagged.tag) LIMIT ?2",
        )?;
        let names: Vec<Name> = stmt
            .query_map(params![texts.find(space)?, limit as i64], |r| r.get(0))?
            .collect::<std::result::Result<_, _>>()?;
        names.into_iter().map(|n| said(&texts, n)).collect()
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
            let mut linked: Vec<Vec<Member>> = Vec::new();
            {
                let mut stmt = tx.prepare_cached(
                    "SELECT tag, bytes, links FROM memory_tag JOIN memory_vector_bytes USING (v) \
                     WHERE memory_tag.space = ? ORDER BY tag",
                )?;
                let mut rows = stmt.query([space])?;
                while let Some(row) = rows.next()? {
                    names.push(row.get(0)?);
                    vectors.push(normalized(&decode_vector(row.get_ref(1)?.as_blob()?)?));
                    linked.push(lists::decode(0, row.get_ref(2)?.as_blob()?)?);
                }
            }
            let at: HashMap<Name, usize> = names.iter().enumerate().map(|(i, n)| (*n, i)).collect();
            let mut links = HashMap::new();
            for (a, others) in linked.iter().enumerate() {
                for (other, strength) in others {
                    // Each of the two has the link: it is taken from the lower.
                    if let Some(b) = at.get(other).filter(|b| a < **b) {
                        links.insert((a, *b), *strength);
                    }
                }
            }
            let before: HashSet<(usize, usize)> = links.keys().copied().collect();
            let mut graph = TagLinks::of(vectors, links);
            let mut held: HashSet<Name> = names.iter().copied().collect();
            let mut keep = tx.prepare_cached(
                "INSERT INTO memory_tag(space, tag, v, links) VALUES (?, ?, ?, x'')",
            )?;
            for (tag, vector) in tags {
                let name = texts.put_id(&tag_id(tag))?;
                if !held.insert(name) {
                    continue;
                }
                // Linked by what is kept, so a tag added later meets the vector this one was linked by.
                let bytes = encode_vector_int8(vector);
                graph.add(normalized(&decode_vector(&bytes)?));
                keep.execute(params![space, name, vectors::put(&tx, space, &bytes)?])?;
                names.push(name);
            }
            let cut = before.iter().filter(|k| !graph.links().contains_key(k));
            let made = graph.links().keys().filter(|k| !before.contains(k));
            let changed: BTreeSet<usize> = cut.chain(made).flat_map(|(a, b)| [*a, *b]).collect();
            let mut now: HashMap<usize, Vec<Member>> =
                changed.iter().map(|tag| (*tag, Vec::new())).collect();
            for ((a, b), strength) in graph.links() {
                for (tag, other) in [(a, b), (b, a)] {
                    if let Some(others) = now.get_mut(tag) {
                        others.push((names[*other], *strength));
                    }
                }
            }
            let mut relink =
                tx.prepare_cached("UPDATE memory_tag SET links = ? WHERE space = ? AND tag = ?")?;
            for tag in changed {
                let mut others = now.remove(&tag).unwrap_or_default();
                others.sort_unstable_by_key(|o| o.0);
                relink.execute(params![lists::encode(0, &others), space, names[tag]])?;
            }
        }
        tx.commit()?;
        Ok(())
    }

    /// The tags of a memory, heaviest first.
    pub fn tags_of(&self, id: &MemoryNodeId) -> Result<Vec<(String, f32)>> {
        let conn = self.lock();
        let texts = Texts::new(&conn);
        let Some(name) = texts.find(&id.value)? else {
            return Ok(Vec::new());
        };
        let mut tags = OF_NODE.members(&conn, name)?;
        tags.sort_by(|a, b| b.1.total_cmp(&a.1).then(a.0.cmp(&b.0)));
        tags.into_iter()
            .map(|(tag, weight)| Ok((said(&texts, tag)?, weight)))
            .collect()
    }

    /// [`Reading::near_tags`], by name.
    pub fn memories_near_tags(
        &self,
        space: &str,
        tags: &[String],
    ) -> Result<Vec<(MemoryNodeId, f32)>> {
        let conn = self.lock();
        let reading = Reading::new(&conn);
        let ids: Vec<String> = tags.iter().map(|t| tag_id(t)).collect();
        let asked = reading.texts.find_all(ids.iter().map(String::as_str))?;
        reading
            .near_tags(space, &asked.into_iter().collect())?
            .into_iter()
            .map(|(n, s)| Ok((MemoryNodeId::new(reading.texts.string(n)?), s)))
            .collect()
    }
}

/// What the tag whose record is `name` says.
fn said(texts: &Texts<'_>, name: Name) -> Result<String> {
    let id = texts.get(name)?;
    Ok(id.strip_prefix(TAG_ID).unwrap_or(&id).to_string())
}

impl Reading<'_> {
    /// The memories that hold a tag linked to one of `asked` in `space`, the nearest first: how alike what they are about is to what `asked`
    /// are about, though they need not share a word. A tag few memories hold counts for more, and so does one more was folded into.
    pub(crate) fn near_tags(&self, space: &str, asked: &HashSet<Name>) -> Result<Vec<(Name, f32)>> {
        let Some(space) = self.texts.find(space)? else {
            return Ok(Vec::new());
        };
        let conn = self.texts.conn;
        let memories: i64 = conn
            .prepare_cached("SELECT COUNT(DISTINCT node_id) FROM memory_node_tag")?
            .query_row([], |r| r.get(0))?;
        let mut known: HashMap<Name, f32> = HashMap::new();
        let mut worth = |tag: Name| -> Result<f32> {
            if let Some(w) = known.get(&tag) {
                return Ok(*w);
            }
            let w = rarity(OF_TAG.members(conn, tag)?.len() as i64, memories);
            known.insert(tag, w);
            Ok(w)
        };
        // From the question's tags to those linked to them.
        let mut reached: HashMap<Name, f32> = HashMap::new();
        let mut length = 0.0f32;
        let mut linked =
            conn.prepare_cached("SELECT links FROM memory_tag WHERE space = ? AND tag = ?")?;
        for tag in asked {
            let own = worth(*tag)?;
            length += own * own;
            let mut rows = linked.query([space, *tag])?;
            while let Some(row) = rows.next()? {
                for (other, strength) in lists::decode(0, row.get_ref(0)?.as_blob()?)? {
                    *reached.entry(other).or_default() += own * strength;
                }
            }
        }
        // From those to the memories that hold them.
        let mut found: HashMap<Name, f32> = HashMap::new();
        for (tag, by) in &reached {
            let own = worth(*tag)?;
            for (node, weight) in OF_TAG.members(conn, *tag)? {
                *found.entry(node).or_default() += by * own * weight;
            }
        }
        // As a share of all a memory is about, so one that mentions everything is not near everything.
        let mut out = Vec::with_capacity(found.len());
        for (node, sum) in found {
            let mut size = 0.0f32;
            for (tag, weight) in OF_NODE.members(conn, node)? {
                let part = worth(tag)? * weight;
                size += part * part;
            }
            let scale = (length * size).sqrt();
            if scale > 0.0 {
                out.push((node, sum / scale));
            }
        }
        out.sort_by(|a, b| b.1.total_cmp(&a.1).then(a.0.cmp(&b.0)));
        Ok(out)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::bank::model::MemoryNode;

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
                        x,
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

    #[test]
    fn a_tag_is_one_record_however_often_it_is_said() {
        let store = SqlMemoryStore::in_memory(true).unwrap();
        tagged(&store, "a", &["Till", "till "]);
        tagged(&store, "b", &["till"]);
        let read = store.read().unwrap();
        let ids: Vec<&str> = read.nodes.iter().map(|n| n.id.value.as_str()).collect();
        assert_eq!(ids, ["a", "tag:till", "b"]);
        assert!(read.edges.is_empty());
        let places: Vec<(u32, u32)> = read.tagged.iter().map(|t| (t.tag, t.memory)).collect();
        assert_eq!(places, [(1, 0), (1, 2)]);
    }

    #[test]
    fn a_bank_restored_from_its_rows_weighs_the_same() {
        let store = SqlMemoryStore::in_memory(true).unwrap();
        tagged(&store, "a", &["till"]);
        tagged(&store, "b", &["till"]);
        let mut m = MemoryStoreMutation::default();
        m.nodes_to_add
            .push(MemoryNode::new("ab", MemoryNodeKind::Context, "ab", 2).unwrap());
        for x in ["a", "b"] {
            let made_of = MemoryRelationKind::ConsolidatedFrom;
            m.edges_to_add
                .push(MemoryEdge::new(x, "ab", x, made_of, 2).unwrap());
        }
        assert!(store.commit(store.revision().unwrap(), &m).unwrap());
        let rows = store.read_raw().unwrap();
        fn all<T: serde::de::DeserializeOwned>(rows: &[String]) -> Vec<T> {
            rows.iter()
                .map(|r| serde_json::from_str(r).unwrap())
                .collect()
        }
        let copy = SqlMemoryStore::in_memory(true).unwrap();
        let whole = MemoryStoreMutation {
            nodes_to_add: all(&rows.nodes),
            edges_to_add: all(&rows.edges),
            tagged_to_add: all(&rows.tagged),
            ..Default::default()
        };
        assert!(copy.commit(0, &whole).unwrap());
        let ab = MemoryNodeId::new("ab");
        assert_eq!(copy.tags_of(&ab).unwrap(), [("till".to_string(), 2.0)]);
        assert_eq!(copy.read().unwrap().tagged, store.read().unwrap().tagged);
    }
}
