//! What GRIP reads over a lineage: the banks' files ([`Reading`]), composed while the question is asked. A [`Lineage`] lasts as long as one
//! question and keeps only what it has already looked up, by number.
//!
//! A memory is found in the first bank that holds it (a lineage's own bank first); BM25's document counts, averages and word frequencies are the
//! banks' sums less the memories an earlier bank's copy shadows, so a score equals the one a single bank with everything in it would give; a
//! memory's links are the links of every bank that touches it, in lineage order.

use super::assoc::{accumulate_association_evidence, accumulate_association_strength, fan_damping};
use super::bm25::Lengths;
use super::engine::MemoryQuery;
use crate::bank::codec::cmp_utf16;
use crate::bank::model::*;
use crate::bank::reading::{group_of, LightLink, Reading};
use crate::bank::rows::{EpisodeHead, Light};
use crate::bank::tags::{tag_id, TAG_ID};
use crate::bank::terms::tag_words;
use crate::bank::text::Name;
use crate::consolidate::language::{Pos, WordNetLexicon};
use indexmap::{IndexMap, IndexSet};
use std::cell::RefCell;
use std::collections::{HashMap, HashSet};
use std::hash::Hash;
use std::rc::Rc;
use std::sync::Arc;

const MAX_OUTLINE_DEPTH: usize = 64;

/// What a memory goes by for the length of a question: its number in the bank when there is one bank, and what every bank calls it (the hash of its
/// id) when there are several.
pub(crate) type Key = i64;

/// Where a memory is: the first bank that holds it, and its number there.
#[derive(Clone, Copy, Debug)]
pub(crate) struct Place {
    pub(crate) bank: usize,
    pub(crate) name: Name,
    pub(crate) kind: MemoryNodeKind,
    /// Where it stands among the bank's memories in the order they were written.
    pub(crate) row: i64,
}

/// A memory one step away, and the strength of the way to it.
#[derive(Clone, Copy, Debug)]
pub(crate) struct Neighbor {
    pub(crate) key: Key,
    pub(crate) weight: f32,
}

type Cache<K, V> = RefCell<HashMap<K, V>>;

/// The lineage view.
pub(crate) struct Lineage<'r, 'c> {
    pub(crate) banks: &'r [Reading<'c>],
    valid_at: Option<i64>,
    places: Cache<Key, Option<Place>>,
    lights: Cache<Key, Rc<Light>>,
    nodes: Cache<Key, Arc<MemoryNode>>,
    keys: Cache<(usize, Name), Key>,
    names: Cache<(usize, Key), Option<Name>>,
    active: Cache<Key, bool>,
    leaves: Cache<(usize, Name), Rc<HashMap<Name, Key>>>,
}

/// What `make` says of `key`, asked once.
fn once<K: Eq + Hash + Copy, V: Clone>(
    cache: &Cache<K, V>,
    key: K,
    make: impl FnOnce() -> Result<V>,
) -> Result<V> {
    if let Some(known) = cache.borrow().get(&key) {
        return Ok(known.clone());
    }
    let made = make()?;
    cache.borrow_mut().insert(key, made.clone());
    Ok(made)
}

fn gone() -> MemoryError {
    MemoryError::Corrupt("Memory database lost a memory while it was read".into())
}

impl<'r, 'c> Lineage<'r, 'c> {
    /// A view over `banks` (own bank first); as of `valid_at` when given (lexical only).
    pub(crate) fn new(banks: &'r [Reading<'c>], valid_at: Option<i64>) -> Self {
        Self {
            banks,
            valid_at,
            places: Cache::default(),
            lights: Cache::default(),
            nodes: Cache::default(),
            keys: Cache::default(),
            names: Cache::default(),
            active: Cache::default(),
            leaves: Cache::default(),
        }
    }

    fn alone(&self) -> bool {
        self.banks.len() == 1
    }

    // ---- names --------------------------------------------------------------------------------------------

    pub(crate) fn key(&self, bank: usize, name: Name) -> Result<Key> {
        if self.alone() {
            return Ok(name);
        }
        once(&self.keys, (bank, name), || self.banks[bank].hash(name))
    }

    /// What `bank` calls `key`, whether or not it holds the memory.
    fn name(&self, bank: usize, key: Key) -> Result<Option<Name>> {
        if self.alone() {
            return Ok(Some(key));
        }
        once(&self.names, (bank, key), || self.banks[bank].named(key))
    }

    /// The key of what every bank calls `text`.
    pub(crate) fn find(&self, text: &str) -> Result<Option<Key>> {
        for (bank, reading) in self.banks.iter().enumerate() {
            if let Some(name) = reading.find(text)? {
                return self.key(bank, name).map(Some);
            }
        }
        Ok(None)
    }

    // ---- lookups: the first bank that holds a record answers --------------------------------------------------

    pub(crate) fn place(&self, key: Key) -> Result<Option<Place>> {
        once(&self.places, key, || {
            for (bank, reading) in self.banks.iter().enumerate() {
                let Some(name) = self.name(bank, key)? else {
                    continue;
                };
                if let Some((kind, row)) = reading.kind(name)? {
                    let place = Place {
                        bank,
                        name,
                        kind,
                        row,
                    };
                    return Ok(Some(place));
                }
            }
            Ok(None)
        })
    }

    pub(crate) fn is_of(&self, key: Key, kinds: &[MemoryNodeKind]) -> Result<bool> {
        Ok(self.place(key)?.is_some_and(|p| kinds.contains(&p.kind)))
    }

    /// The memory's id.
    pub(crate) fn id(&self, key: Key) -> Result<Arc<str>> {
        let at = self.place(key)?.ok_or_else(gone)?;
        self.banks[at.bank].text(at.name)
    }

    /// The memory without its words.
    pub(crate) fn light(&self, key: Key) -> Result<Rc<Light>> {
        once(&self.lights, key, || {
            let at = self.place(key)?.ok_or_else(gone)?;
            let light = self.banks[at.bank].light(at.name)?.ok_or_else(gone)?;
            Ok(Rc::new(light))
        })
    }

    /// The memory, whole.
    pub(crate) fn node(&self, key: Key) -> Result<Arc<MemoryNode>> {
        once(&self.nodes, key, || {
            let at = self.place(key)?.ok_or_else(gone)?;
            let node = self.banks[at.bank].node(at.name)?.ok_or_else(gone)?;
            Ok(Arc::new(node))
        })
    }

    /// The memory, whole, and not kept: for one that is read to be scored and may never be asked for again.
    pub(crate) fn read(&self, key: Key) -> Result<Arc<MemoryNode>> {
        if let Some(known) = self.nodes.borrow().get(&key) {
            return Ok(known.clone());
        }
        let at = self.place(key)?.ok_or_else(gone)?;
        Ok(Arc::new(
            self.banks[at.bank].node(at.name)?.ok_or_else(gone)?,
        ))
    }

    /// The lineage's memories among what each bank says of itself.
    fn all(&self, of: impl Fn(&Reading<'c>) -> Result<Vec<Name>>) -> Result<HashSet<Key>> {
        let mut out = HashSet::new();
        for (bank, reading) in self.banks.iter().enumerate() {
            for name in of(reading)? {
                let key = self.key(bank, name)?;
                if self.is_active_in(bank, key)? {
                    out.insert(key);
                }
            }
        }
        Ok(out)
    }

    /// The recallable memories of one kind.
    pub(crate) fn of_kind(&self, kind: MemoryNodeKind) -> Result<HashSet<Key>> {
        self.all(|bank| bank.of_kind(kind))
    }

    /// The recallable tags whose words `phrase` may hold.
    pub(crate) fn tags_within(&self, phrase: &str) -> Result<HashSet<Key>> {
        self.all(|bank| bank.tags_within(phrase))
    }

    /// How alike `unit` and the vector saved for the memory in `space` are, from the first bank that keeps one.
    pub(crate) fn alike_to(&self, space: &str, key: Key, unit: &[f32]) -> Result<Option<f32>> {
        for (bank, reading) in self.banks.iter().enumerate() {
            if let (Some(space), Some(name)) = (reading.find(space)?, self.name(bank, key)?) {
                if let Some(alike) = reading.alike_to(space, name, unit)? {
                    return Ok(Some(alike));
                }
            }
        }
        Ok(None)
    }

    /// Recallable: clerk-made, and, as of a time, valid by then in some bank (a tag may be said first in an ancestor's).
    pub(crate) fn is_active(&self, key: Key) -> Result<bool> {
        let Some(place) = self.place(key)? else {
            return Ok(false);
        };
        let Some(at) = self.valid_at else {
            return Ok(place.kind.is_clerk_memory());
        };
        if !place.kind.is_clerk_memory() {
            return Ok(false);
        }
        once(&self.active, key, || {
            for (bank, reading) in self.banks.iter().enumerate() {
                if let Some(name) = self.name(bank, key)? {
                    if reading.light(name)?.is_some_and(|l| l.valid_from <= at) {
                        return Ok(true);
                    }
                }
            }
            Ok(false)
        })
    }

    /// Whether `bank`'s copy of the memory is the one the lineage reads, and recallable.
    fn is_active_in(&self, bank: usize, key: Key) -> Result<bool> {
        Ok(self.place(key)?.is_some_and(|p| p.bank == bank) && self.is_active(key)?)
    }

    // ---- words, from the banks' own word tables ------------------------------------------------------------

    /// How long the recallable memories of the lineage are together.
    pub(crate) fn lengths(&self) -> Result<Lengths> {
        let mut all = Lengths::default();
        if self.valid_at.is_some() {
            for (bank, reading) in self.banks.iter().enumerate() {
                let mut then = Vec::new();
                reading.each_light(|name, _, _| {
                    then.push(name);
                    Ok(())
                })?;
                for name in then {
                    if self.is_active_in(bank, self.key(bank, name)?)? {
                        all = all.with(&reading.node(name)?.ok_or_else(gone)?);
                    }
                }
            }
            return Ok(all);
        }
        for (bank, reading) in self.banks.iter().enumerate() {
            all = all.plus(reading.lengths()?);
            for name in self.shadowed(bank)? {
                let node = reading.node(name)?.ok_or_else(gone)?;
                all = all.less(Lengths::default().with(&node));
            }
        }
        Ok(all)
    }

    /// The clerk-made memories of `bank` that an earlier bank holds too: looked for from whichever side has fewer.
    fn shadowed(&self, bank: usize) -> Result<HashSet<Name>> {
        let mut out = HashSet::new();
        let count = |b: usize| -> Result<i64> { Ok(self.banks[b].lengths()?.documents) };
        for earlier in 0..bank {
            let (from, to) = if count(earlier)? <= count(bank)? {
                (earlier, bank)
            } else {
                (bank, earlier)
            };
            self.banks[from].each_hash(|name, hash| {
                if let Some(there) = self.banks[to].named(hash)? {
                    if self.banks[to].kind(there)?.is_some() {
                        out.insert(if from == bank { name } else { there });
                    }
                }
                Ok(())
            })?;
        }
        Ok(out)
    }

    /// The recallable memories that hold `term`.
    pub(crate) fn holders(&self, term: &str) -> Result<HashSet<Key>> {
        self.all(|bank| bank.holders(term))
    }

    /// The recallable memories that may hold `phrase` (lowercase) word for word: those that hold its longest word, or when that may be the
    /// end or the start of a longer one, those that hold a word it is in. Every one of them when the phrase has no word.
    pub(crate) fn may_say(&self, phrase: &str) -> Result<HashSet<Key>> {
        let words = crate::bank::terms::phrase_words(phrase);
        let longest = words
            .iter()
            .max_by_key(|(word, whole)| (*whole, word.len()))
            .cloned();
        self.all(|bank| match &longest {
            Some((word, true)) => bank.holders(word),
            Some((word, false)) => Ok(bank.holders_of_part(word)?.into_iter().collect()),
            None => {
                let mut all = Vec::new();
                bank.each_light(|name, _, _| {
                    all.push(name);
                    Ok(())
                })?;
                Ok(all)
            }
        })
    }

    // ---- tags by their words --------------------------------------------------------------------------------

    /// What the tag `key` says; none when it is no tag.
    pub(crate) fn tag_text(&self, key: Key) -> Result<Option<Arc<str>>> {
        const TAGS: &[MemoryNodeKind] = &[MemoryNodeKind::NounTag, MemoryNodeKind::VerbTag];
        if !self.is_of(key, TAGS)? {
            return Ok(None);
        }
        let id = self.id(key)?;
        Ok(id.strip_prefix(TAG_ID).map(Arc::from))
    }

    /// The tags matched by any of `terms` ([`tag_words`]) and the memories that hold them.
    fn match_tags(&self, terms: &IndexSet<String>) -> Result<HashSet<Key>> {
        let mut tags: HashSet<Key> = HashSet::new();
        for term in terms {
            if let Some(tag) = self.find(&tag_id(term))? {
                if self.tag_text(tag)?.is_some() && self.is_active(tag)? {
                    tags.insert(tag);
                }
            }
            for key in self.holders(term)? {
                if !tags.contains(&key)
                    && self
                        .tag_text(key)?
                        .is_some_and(|text| tag_words(&text).contains(term))
                {
                    tags.insert(key);
                }
            }
        }
        let mut out = tags.clone();
        for tag in tags {
            for (bank, reading) in self.banks.iter().enumerate() {
                let Some(name) = self.name(bank, tag)? else {
                    continue;
                };
                for holder in reading.tagged(name)? {
                    let key = self.key(bank, holder)?;
                    if self.is_active(key)? {
                        out.insert(key);
                    }
                }
            }
        }
        Ok(out)
    }

    /// How many memories `term` finds by tag: the tags and what holds them.
    pub(crate) fn keyword_memory_count(&self, term: &str) -> Result<usize> {
        Ok(self.match_tags(&IndexSet::from([term.to_string()]))?.len())
    }

    /// The memories found by tag for `terms` and for the adjacent pairs and triples of `tokens`. A single word is also tried in its base forms
    /// ([`keyword_forms`]) when a lexicon is loaded.
    pub(crate) fn keyword_matches(
        &self,
        tokens: &[String],
        terms: &[String],
        word_net: Option<&dyn WordNetLexicon>,
    ) -> Result<HashSet<Key>> {
        if terms.is_empty() {
            return Ok(HashSet::new());
        }
        let mut tried: IndexSet<String> = IndexSet::new();
        for term in terms {
            tried.insert(term.clone());
            tried.extend(keyword_forms(term, word_net));
        }
        for n in 2..=3 {
            tried.extend(tokens.windows(n).map(|w| w.join(" ")));
        }
        self.match_tags(&tried)
    }

    /// The tags the memory `key` holds, by number in each bank.
    pub(crate) fn tags_of(&self, key: Key) -> Result<Vec<Key>> {
        let mut out = Vec::new();
        for (bank, reading) in self.banks.iter().enumerate() {
            if let Some(name) = self.name(bank, key)? {
                for tag in reading.tags(name)? {
                    out.push(self.key(bank, tag)?);
                }
            }
        }
        Ok(out)
    }

    /// The memories that hold a tag linked to one of `tags` in `space`, and how near each is.
    pub(crate) fn near_tags(&self, space: &str, tags: &HashSet<Key>) -> Result<HashMap<Key, f32>> {
        let mut near: HashMap<Key, f32> = HashMap::new();
        for (bank, reading) in self.banks.iter().enumerate() {
            let mut asked = HashSet::new();
            for tag in tags {
                asked.extend(self.name(bank, *tag)?);
            }
            for (name, closeness) in reading.near_tags(space, &asked)? {
                let held = near.entry(self.key(bank, name)?).or_default();
                *held = held.max(closeness);
            }
        }
        Ok(near)
    }

    // ---- links, read from every bank that touches a memory, in lineage order -----------------------------------

    /// Every link at `key` in the lineage: each bank's, own bank first, a link an earlier bank holds once. With each, its bank and its two ends.
    fn links(&self, key: Key) -> Result<Vec<(usize, LightLink, Key, Key)>> {
        let mut seen = HashSet::new();
        let mut out = Vec::new();
        for (bank, reading) in self.banks.iter().enumerate() {
            let Some(name) = self.name(bank, key)? else {
                continue;
            };
            for link in reading.links(name)? {
                if self.alone() || seen.insert(link.key) {
                    let (from, to) = (self.key(bank, link.from)?, self.key(bank, link.to)?);
                    out.push((bank, link, from, to));
                }
            }
        }
        Ok(out)
    }

    fn partners_of(&self, key: Key) -> Result<Vec<Key>> {
        Ok(self
            .links(key)?
            .into_iter()
            .filter(|(_, l, _, _)| l.relation == MemoryRelationKind::Diverges)
            .map(|(_, _, from, to)| if from == key { to } else { from })
            .collect())
    }

    fn held_nodes(&self, keys: &IndexSet<Key>) -> Result<Vec<Arc<MemoryNode>>> {
        let mut out = Vec::new();
        for key in keys {
            if self.place(*key)?.is_some() {
                out.push(self.node(*key)?);
            }
        }
        Ok(out)
    }

    /// Every divergent partner of `key`, including out-of-scope ones: a marked pair is one unit.
    pub(crate) fn conflicts_for(&self, key: Key) -> Result<Vec<Arc<MemoryNode>>> {
        self.held_nodes(&self.partners_of(key)?.into_iter().collect())
    }

    /// Deliberations citing `key` or any of its divergent partners, oldest first.
    pub(crate) fn deliberations_for(&self, key: Key) -> Result<Vec<Arc<MemoryNode>>> {
        let mut citing: IndexSet<Key> = IndexSet::new();
        for who in std::iter::once(key).chain(self.partners_of(key)?) {
            citing.extend(
                self.links(who)?
                    .into_iter()
                    .filter(|(_, l, _, to)| {
                        l.relation == MemoryRelationKind::Deliberates && *to == who
                    })
                    .map(|(_, _, from, _)| from),
            );
        }
        let mut nodes = self.held_nodes(&citing)?;
        nodes.sort_by_key(|n| n.created_at_epoch_millis);
        Ok(nodes)
    }

    // ---- outlines -------------------------------------------------------------------------------------------

    fn outline_parent_of(&self, key: Key) -> Result<Option<Key>> {
        Ok(self
            .links(key)?
            .into_iter()
            .rfind(|(_, l, _, to)| l.relation == MemoryRelationKind::Outlines && *to == key)
            .map(|(_, _, from, _)| from))
    }

    /// The leaf paragraph of each section of `episode`, by the numbers `bank` gives them: of several, the one with the smallest id.
    fn leaves_of(&self, bank: usize, episode: Name) -> Result<Rc<HashMap<Name, Key>>> {
        once(&self.leaves, (bank, episode), || {
            let mut out: HashMap<Name, Key> = HashMap::new();
            for (leaf, sections) in self.banks[bank].outline_leaves(episode)? {
                let leaf = self.key(bank, leaf)?;
                if self.place(leaf)?.is_none_or(|p| p.bank != bank) {
                    continue;
                }
                for section in sections {
                    let earlier = match out.get(&section) {
                        Some(held) => cmp_utf16(&*self.id(leaf)?, &*self.id(*held)?).is_lt(),
                        None => true,
                    };
                    if earlier {
                        out.insert(section, leaf);
                    }
                }
            }
            Ok(Rc::new(out))
        })
    }

    /// The summary-tree levels above `key`, root first: from the leaf paragraph of its first source section up to the root, the leaf
    /// itself excluded; or just its episode's root.
    pub(crate) fn outline_for(&self, key: Key) -> Result<Vec<Arc<MemoryNode>>> {
        let light = self.light(key)?;
        let home = self.place(key)?.ok_or_else(gone)?.bank;
        let mut leaf = None;
        for bank in 0..self.banks.len() {
            let there = |name: Name| self.name(bank, self.key(home, name)?);
            for section in &light.sections {
                let Some(section) = there(*section)? else {
                    continue;
                };
                for episode in &light.episodes {
                    if let Some(episode) = there(*episode)? {
                        leaf = leaf.or(self.leaves_of(bank, episode)?.get(&section).copied());
                    }
                }
            }
        }
        let mut path: IndexSet<Key> = IndexSet::new();
        if let Some(leaf) = leaf {
            let mut at = self.outline_parent_of(leaf)?;
            while let Some(current) = at.filter(|_| path.len() < MAX_OUTLINE_DEPTH) {
                if !path.insert(current) {
                    break;
                }
                at = self.outline_parent_of(current)?;
            }
            path.reverse();
        } else if let [episode] = light.episodes[..] {
            let episode = self.banks[home].text(episode)?;
            if let Some(root) = self.find(&format!("outline:{episode}:0"))? {
                if let Some(at) = self.place(root)? {
                    if !self.banks[at.bank].is_outline_leaf(at.name)? {
                        path.insert(root);
                    }
                }
            }
        }
        self.held_nodes(&path)
    }

    // ---- scope ----------------------------------------------------------------------------------------------

    /// The memories of the episodes `query`'s scope admits, and how near each is to it: the nearest episode of each counts. A tag is of every
    /// episode a memory that holds it is of. Without a project to keep to, only those that are nearer than the rest.
    pub(crate) fn affinities(&self, query: &MemoryQuery) -> Result<HashMap<Key, f32>> {
        let mut out: HashMap<Key, f32> = HashMap::new();
        if !query.has_affinity() {
            return Ok(out);
        }
        // The first bank that has an episode says what it is.
        let mut episodes: HashMap<Key, Option<f32>> = HashMap::new();
        for (bank, reading) in self.banks.iter().enumerate() {
            reading.each_episode(|name, head| {
                episodes
                    .entry(self.key(bank, name)?)
                    .or_insert_with(|| affinity(query, &head));
                Ok(())
            })?;
        }
        let narrowed = query.scope.project_id.is_some();
        for (episode, near) in episodes {
            let Some(near) = near.filter(|n| narrowed || *n > 0.0) else {
                continue;
            };
            for (bank, reading) in self.banks.iter().enumerate() {
                let Some(name) = self.name(bank, episode)? else {
                    continue;
                };
                for memory in reading.in_episode(name)? {
                    let held = out.entry(self.key(bank, memory)?).or_default();
                    *held = held.max(near);
                }
            }
        }
        Ok(out)
    }

    // ---- the walk -------------------------------------------------------------------------------------------

    /// A summary tree or a pair's summary is a way to look at memories, and no way between them.
    fn is_view(&self, key: Key) -> Result<bool> {
        self.is_of(key, &[MemoryNodeKind::Outline, MemoryNodeKind::PairSummary])
    }

    /// What is one step from `key`: a tag is next to the memories that hold it, and links between the same two add up only where they are
    /// independent evidence. A link that names a `group` is membership of it, and leads to the group's [`Hub`] instead.
    fn step(&self, key: Key, hubs: &mut Hubs) -> Result<Step> {
        let mut held: IndexMap<Key, f32> = IndexMap::new();
        for (bank, reading) in self.banks.iter().enumerate() {
            let Some(name) = self.name(bank, key)? else {
                continue;
            };
            let mut there: Vec<(Name, f32)> = Vec::new();
            reading.held(name, |other, weight| there.push((other, weight.min(1.0))))?;
            for (other, weight) in there {
                let strength = held.entry(self.key(bank, other)?).or_default();
                *strength = strength.max(weight);
            }
        }
        let mut direct: Vec<Neighbor> = held
            .into_iter()
            .map(|(key, weight)| Neighbor { key, weight })
            .collect();
        let mut evidence: IndexMap<Key, Vec<(usize, LightLink)>> = IndexMap::new();
        let mut groups: IndexSet<String> = IndexSet::new();
        for (bank, link, from, to) in self.links(key)? {
            if !link.relation.is_recall_traversable() || self.is_view(from)? || self.is_view(to)? {
                continue;
            }
            if GROUPED.contains(&link.relation) {
                let whole = self.banks[bank].link(link.row)?;
                if let Some(group) = group_of(&whole) {
                    groups.insert(hub_key(&whole, group));
                    continue;
                }
            }
            let other = if from == key { to } else { from };
            evidence.entry(other).or_default().push((bank, link));
        }
        for (key, links) in evidence {
            let weight = if let [(_, link)] = links[..] {
                accumulate_association_strength([link.weight])
            } else {
                let whole: Vec<MemoryEdge> = links
                    .iter()
                    .map(|(bank, link)| self.banks[*bank].link(link.row))
                    .collect::<Result<_>>()?;
                accumulate_association_evidence(&whole.iter().collect::<Vec<_>>())
            };
            if weight > 0.0 {
                direct.push(Neighbor { key, weight });
            }
        }
        if groups.is_empty() {
            return Ok(Step {
                links: direct.len(),
                neighbors: direct,
            });
        }
        let mut of: Vec<(usize, &Hub)> = Vec::new();
        let hubs = hubs.get(self)?;
        for group in &groups {
            of.extend(
                hubs.get_full(group)
                    .filter(|(_, _, hub)| hub.members.contains(&key))
                    .map(|(at, _, hub)| (at, hub)),
            );
        }
        of.sort_unstable_by_key(|(at, _)| *at);
        Ok(Step {
            links: direct.len() + of.len(),
            neighbors: through_hubs(key, &direct, of.into_iter().map(|(_, hub)| hub)),
        })
    }

    /// Every group of the lineage, in the order its links first name them.
    fn hubs(&self) -> Result<IndexMap<String, Hub>> {
        let mut links: IndexMap<String, Vec<(MemoryEdge, Key, Key)>> = IndexMap::new();
        let mut seen = HashSet::new();
        for reading in self.banks {
            for link in reading.links_of_groups()? {
                let (Some(from), Some(to)) =
                    (self.find(&link.from.value)?, self.find(&link.to.value)?)
                else {
                    continue;
                };
                let group = group_of(&link).map(|g| hub_key(&link, g));
                if self.is_view(from)? || self.is_view(to)? || !seen.insert(link.id.clone()) {
                    continue;
                }
                let of = links.entry(group.unwrap_or_default()).or_default();
                of.push((link, from, to));
            }
        }
        let mut out = IndexMap::new();
        for (key, links) in links {
            let members: IndexSet<Key> = links.iter().flat_map(|l| [l.1, l.2]).collect();
            let mut dated = Vec::with_capacity(members.len());
            for member in members {
                if self.place(member)?.is_some() {
                    dated.push((self.light(member)?.created_at, self.id(member)?, member));
                }
            }
            dated.sort_by(|a, b| a.0.cmp(&b.0).then_with(|| cmp_utf16(&a.1, &b.1)));
            // The newest link's weight stands for the group; ties by id, the later wins.
            let newest = links.iter().map(|l| &l.0).max_by(|a, b| {
                a.created_at_epoch_millis
                    .cmp(&b.created_at_epoch_millis)
                    .then_with(|| cmp_utf16(&a.id.value, &b.id.value))
            });
            if let (Some(newest), true) = (newest, dated.len() > 1) {
                let hub = Hub {
                    weight: newest.weight.clamp(0.0, 1.0),
                    family: hub_family(newest),
                    members: dated.into_iter().map(|(_, _, member)| member).collect(),
                };
                out.insert(key, hub);
            }
        }
        Ok(out)
    }

    /// A walker over the lineage's links; it remembers each memory's neighbours.
    pub(crate) fn walk(&self) -> Walk<'_, 'r, 'c> {
        Walk {
            lineage: self,
            hubs: Hubs::default(),
            steps: HashMap::new(),
        }
    }
}

/// The relations a link that is membership of a group may have.
const GROUPED: [MemoryRelationKind; 2] = [
    MemoryRelationKind::SimilarTo,
    MemoryRelationKind::AssociatedWith,
];
/// Members of a hub reached either side of a memory.
const HUB_WINDOW: usize = 32;

/// Memories that share one feature (a session, a time bucket), joined through it: in the order they were made.
#[derive(Debug)]
struct Hub {
    members: Vec<Key>,
    weight: f32,
    family: Option<&'static str>,
}

fn hub_key(link: &MemoryEdge, group: &str) -> String {
    let basis = link.metadata.get("basis").map_or("", String::as_str);
    format!("{basis}|{group}")
}

fn hub_family(link: &MemoryEdge) -> Option<&'static str> {
    let basis = link.metadata.get("basis").map_or("", String::as_str);
    if basis.starts_with("scope:") {
        Some("scope")
    } else if basis.starts_with("temporal:") {
        Some("temporal-co-bucket")
    } else {
        None
    }
}

/// The groups, read once a walk comes to one.
#[derive(Debug, Default)]
struct Hubs(Option<IndexMap<String, Hub>>);

impl Hubs {
    fn get(&mut self, lineage: &Lineage<'_, '_>) -> Result<&IndexMap<String, Hub>> {
        if self.0.is_none() {
            self.0 = Some(lineage.hubs()?);
        }
        Ok(self.0.get_or_insert_default())
    }
}

/// `direct` and the members near `key` in each of `hubs`: what comes through hubs of one family counts once, at its strongest.
fn through_hubs<'h>(
    key: Key,
    direct: &[Neighbor],
    hubs: impl Iterator<Item = &'h Hub>,
) -> Vec<Neighbor> {
    let mut independent: IndexMap<Key, Vec<f32>> = IndexMap::new();
    let mut families: IndexMap<Key, IndexMap<&'static str, f32>> = IndexMap::new();
    for n in direct {
        independent.entry(n.key).or_default().push(n.weight);
    }
    for hub in hubs {
        let at = hub.members.iter().position(|m| *m == key).unwrap_or(0);
        let weight = hub.weight * fan_damping(hub.members.len() - 1);
        let near = at.saturating_sub(HUB_WINDOW)..=(hub.members.len() - 1).min(at + HUB_WINDOW);
        for member in hub.members[near].iter().filter(|m| **m != key) {
            match hub.family {
                None => independent.entry(*member).or_default().push(weight),
                Some(family) => {
                    let strongest = families.entry(*member).or_default();
                    let held = strongest.entry(family).or_default();
                    *held = held.max(weight);
                }
            }
        }
    }
    let targets: IndexSet<Key> = independent.keys().chain(families.keys()).copied().collect();
    let strength = |key: &Key| {
        let of_families = families.get(key).into_iter().flat_map(IndexMap::values);
        let weights = independent.get(key).into_iter().flatten();
        accumulate_association_strength(weights.chain(of_families).copied())
    };
    targets
        .iter()
        .map(|key| Neighbor {
            key: *key,
            weight: strength(key),
        })
        .collect()
}

/// What is one step from a memory, and how many links lead there: the count its spreading is damped by.
#[derive(Debug)]
pub(crate) struct Step {
    pub(crate) neighbors: Vec<Neighbor>,
    pub(crate) links: usize,
}

pub(crate) struct Walk<'l, 'r, 'c> {
    lineage: &'l Lineage<'r, 'c>,
    hubs: Hubs,
    steps: HashMap<Key, Rc<Step>>,
}

impl Walk<'_, '_, '_> {
    /// The memories one step from `key`, with the strength of the way to each.
    pub(crate) fn step(&mut self, key: Key) -> Result<Rc<Step>> {
        if let Some(known) = self.steps.get(&key) {
            return Ok(known.clone());
        }
        let made = Rc::new(self.lineage.step(key, &mut self.hubs)?);
        self.steps.insert(key, made.clone());
        Ok(made)
    }
}

/// How near an episode is to what `query` is asked for; none when the scope does not admit it.
fn affinity(query: &MemoryQuery, episode: &EpisodeHead) -> Option<f32> {
    let s = &query.scope;
    if s.project_id.is_some() && s.project_id != episode.project {
        return None;
    }
    let score = [
        (&s.project_id, &episode.project, 0.05),
        (&s.role_id, &episode.role, 0.08),
        (
            &s.workflow_definition_id,
            &episode.workflow_definition,
            0.12,
        ),
        (&s.workflow_run_id, &episode.workflow_run, 0.16),
        (&s.task_definition_id, &episode.task_definition, 0.18),
        (&s.task_run_id, &episode.task_run, 0.25),
    ]
    .into_iter()
    .filter(|(asked, is, _)| asked.is_some() && asked == is)
    .fold(0f32, |sum, (_, _, by)| sum + by);
    Some(score.min(0.45))
}

/// `keywordForms`: the base forms a keyword is also tried in (single words only, and only when WordNet is loaded): the noun forms, then the verb forms.
pub fn keyword_forms(term: &str, word_net: Option<&dyn WordNetLexicon>) -> Vec<String> {
    match word_net {
        Some(wn) if !term.contains(' ') => {
            let mut forms = wn.base_forms(term, Pos::Noun);
            forms.extend(wn.base_forms(term, Pos::Verb));
            forms
        }
        _ => Vec::new(),
    }
}
