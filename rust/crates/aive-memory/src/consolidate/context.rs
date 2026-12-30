//! The graph of vectors: a vector for each thing in the graph, made of the meanings around it.
//!
//! A name, an act, a phrase or a category is where the memories that speak of it are, in the vector model's space. A memory's context is
//! where the things it speaks of are, as every *other* memory speaks of them. So two memories that share no word, and do not mean the same,
//! are close when what surrounds them is alike: the correlations nobody wrote down ([`Contexts::around`]).
//!
//! It generalizes as consolidation goes on. A memory made of others speaks for them here: what they said counts once, in the words it
//! became, and its context is that of all they spoke of. The members are found through it, and stay where they are in the bank.
//!
//! It is made only from vectors the bank has saved; no model runs. They are read one at a time and never held together, and a finished
//! vector keeps one bit a number: 48 bytes for the vector model's 384.

use std::cmp::Reverse;
use std::collections::{BTreeMap, BTreeSet, BinaryHeap, HashMap, HashSet};

use super::alike::normalized;
use super::model::NodeKind;
use crate::bank::model::Result;
use crate::bank::text::text_key;
use serde::{Deserialize, Serialize};

/// Reads every saved vector of one space, as (memory, vector), one at a time.
pub type Load<'a> = dyn FnMut(&mut dyn FnMut(i64, &[f32]) -> Result<()>) -> Result<()> + 'a;

/// A node of the graph, as [`Contexts`] reads it: everything goes by the number the caller knows it by.
#[derive(Debug, Clone)]
pub struct Item {
    pub id: i64,
    /// What it is a mention of ([`thing`]). None for a memory, which is itself.
    pub thing: Option<i64>,
    pub sections: Vec<i64>,
}

/// A link of the graph.
#[derive(Debug, Clone, Copy)]
pub struct Link {
    pub from: i64,
    pub to: i64,
    /// Whether `from` was made of `to` by consolidation.
    pub made_of: bool,
}

/// What [`Contexts`] knows a name, an act, a phrase or a category by: it is one thing wherever it is said.
pub fn thing(kind: NodeKind, text: &str) -> i64 {
    text_key(&format!("{}:{}", kind.name(), text.trim().to_lowercase()))
}

/// Something near in context, and how near: 1 is the same surroundings, 0 unrelated ones.
#[derive(Debug, Clone, PartialEq)]
pub struct Near {
    pub id: i64,
    pub closeness: f32,
}

#[derive(Debug, Default, PartialEq, Serialize, Deserialize)]
pub struct Contexts {
    /// Every id and the number it goes by, by id. A member of a merged memory goes by that memory's number.
    numbers: Vec<(i64, u32)>,
    /// The memories come first: the numbers below this.
    memories: u32,
    /// Where in `numbers` the id each number stands for is.
    named: Vec<u32>,
    /// `width` words for each number.
    #[serde(with = "words")]
    bits: Vec<u64>,
    width: usize,
    size: usize,
    /// The sections each came from, and the pairs the graph links: what is already connected is no discovery.
    sections: Vec<Box<[u32]>>,
    linked: Vec<(u32, u32)>,
}

/// Words as the bytes they are: half of them are too large for a shorter form.
mod words {
    use serde::{Deserialize, Deserializer, Serializer};

    pub(super) fn serialize<S: Serializer>(words: &[u64], to: S) -> Result<S::Ok, S::Error> {
        let bytes: Vec<u8> = words.iter().flat_map(|w| w.to_le_bytes()).collect();
        to.serialize_bytes(&bytes)
    }

    pub(super) fn deserialize<'d, D: Deserializer<'d>>(from: D) -> Result<Vec<u64>, D::Error> {
        let bytes = <&[u8]>::deserialize(from)?;
        let (words, _) = bytes.as_chunks::<8>();
        Ok(words.iter().map(|w| u64::from_le_bytes(*w)).collect())
    }
}

/// A memory and the things it speaks of, by number.
struct Memory {
    id: i64,
    things: Vec<usize>,
}

fn add(to: &mut [f32], v: &[f32], times: f32) {
    to.iter_mut().zip(v).for_each(|(t, x)| *t += x * times);
}

/// One bit a number: whether it is above zero.
fn signs(vector: &[f32]) -> Vec<u64> {
    let word = |part: &[f32]| {
        let bits = part.iter().enumerate();
        bits.fold(0, |w, (i, x)| w | u64::from(*x > 0.0) << i)
    };
    vector.chunks(64).map(word).collect()
}

impl Contexts {
    pub fn of(items: &[Item], links: &[Link], load: &mut Load<'_>) -> Result<Self> {
        // A merged memory speaks for its members once it has a vector to do it with.
        let mut heard_of: HashSet<i64> = HashSet::new();
        load(&mut |id, _| {
            heard_of.insert(id);
            Ok(())
        })?;
        if heard_of.is_empty() {
            return Ok(Self::default());
        }
        let made: HashMap<i64, i64> = links
            .iter()
            .filter(|l| l.made_of && heard_of.contains(&l.from))
            .map(|l| (l.to, l.from))
            .collect();
        let speaker = |id: i64| -> Option<i64> {
            let mut at = *made.get(&id)?;
            // As many steps as there are links at most, so a ring of them ends.
            for _ in 0..made.len() {
                match made.get(&at) {
                    Some(next) => at = *next,
                    None => break,
                }
            }
            Some(at)
        };

        let mut names: Vec<i64> = Vec::new();
        let mut number: HashMap<i64, usize> = HashMap::new();
        let mut in_section: HashMap<i64, BTreeSet<usize>> = HashMap::new();
        let mut thing_at: HashMap<i64, usize> = HashMap::new();
        for item in items {
            let Some(name) = item.thing else { continue };
            let n = *number.entry(name).or_insert_with(|| {
                names.push(name);
                names.len() - 1
            });
            thing_at.insert(item.id, n);
            for section in &item.sections {
                in_section.entry(*section).or_default().insert(n);
            }
        }
        let mut linked_things: HashMap<i64, Vec<usize>> = HashMap::new();
        for link in links {
            for (memory, tag) in [(link.to, link.from), (link.from, link.to)] {
                if let Some(n) = thing_at.get(&tag) {
                    linked_things.entry(memory).or_default().push(*n);
                }
            }
        }
        let mut spoken_of: BTreeMap<i64, BTreeSet<usize>> = BTreeMap::new();
        for item in items.iter().filter(|i| i.thing.is_none()) {
            let things = spoken_of
                .entry(speaker(item.id).unwrap_or(item.id))
                .or_default();
            for section in &item.sections {
                things.extend(in_section.get(section).into_iter().flatten());
            }
            things.extend(linked_things.get(&item.id).into_iter().flatten());
        }
        let memories: Vec<Memory> = spoken_of
            .into_iter()
            .filter(|(_, things)| !things.is_empty())
            .map(|(id, things)| Memory {
                id,
                things: things.into_iter().collect(),
            })
            .collect();

        // A thing only one memory speaks of connects nothing, so no room is made for it.
        let mut spoken = vec![0u32; names.len()];
        memories
            .iter()
            .flat_map(|m| &m.things)
            .for_each(|t| spoken[*t] += 1);
        let mut row = vec![usize::MAX; names.len()];
        let mut rows = 0;
        for (t, times) in spoken.iter().enumerate() {
            if *times > 1 {
                row[t] = rows;
                rows += 1;
            }
        }
        let by_id: HashMap<i64, &Memory> = memories.iter().map(|m| (m.id, m)).collect();

        // The first reading: what the memories that speak of each thing mean together.
        let mut size = 0;
        let mut sums: Vec<f32> = Vec::new();
        let mut heard = vec![0u32; rows];
        let (mut middle, mut read): (Vec<f32>, u32) = (Vec::new(), 0);
        load(&mut |id, vector| {
            let Some(memory) = by_id.get(&id) else {
                return Ok(());
            };
            if size == 0 {
                size = vector.len();
                sums = vec![0.0; rows * size];
                middle = vec![0.0; size];
            }
            if vector.len() != size || size == 0 {
                return Ok(());
            }
            let v = normalized(vector);
            add(&mut middle, &v, 1.0);
            read += 1;
            for r in memory.things.iter().map(|t| row[*t]).filter(|r| *r < rows) {
                add(&mut sums[r * size..][..size], &v, 1.0);
                heard[r] += 1;
            }
            Ok(())
        })?;
        let mut out = Self {
            width: size.div_ceil(64),
            size,
            ..Self::default()
        };
        if read == 0 {
            return Ok(out);
        }
        // What all memories have in common tells none of them apart.
        middle.iter_mut().for_each(|x| *x /= read as f32);
        for (sum, times) in sums.chunks_mut(size).zip(&heard) {
            add(sum, &middle, -(*times as f32));
        }

        // A memory's context, from what every other one says of its things.
        let context_of = |memory: &Memory, vector: &[f32]| -> Vec<f32> {
            let mut own = normalized(vector);
            add(&mut own, &middle, -1.0);
            let mut context = vec![0.0f32; size];
            for t in &memory.things {
                let r = row[*t];
                if r == usize::MAX || heard[r] < 2 {
                    continue;
                }
                let mut others = sums[r * size..][..size].to_vec();
                add(&mut others, &own, -1.0);
                // A thing spoken of everywhere tells little of this memory.
                let telling = (read as f32 / heard[r] as f32).ln();
                add(&mut context, &normalized(&others), telling);
            }
            normalized(&context)
        };
        // The second reading: what all contexts have in common, which again tells none apart. The third keeps the bits of what is left.
        let mut common = vec![0.0f32; size];
        let mut contexts = 0u32;
        load(&mut |id, vector| {
            if let (Some(memory), true) = (by_id.get(&id), vector.len() == size) {
                let context = context_of(memory, vector);
                if context.iter().any(|x| *x != 0.0) {
                    add(&mut common, &context, 1.0);
                    contexts += 1;
                }
            }
            Ok(())
        })?;
        common.iter_mut().for_each(|x| *x /= contexts.max(1) as f32);
        load(&mut |id, vector| {
            if let (Some(memory), true) = (by_id.get(&id), vector.len() == size) {
                let mut context = context_of(memory, vector);
                if context.iter().any(|x| *x != 0.0) {
                    add(&mut context, &common, -1.0);
                    out.push(id, &context);
                }
            }
            Ok(())
        })?;
        out.memories = out.numbers.len() as u32;
        for (t, name) in names.iter().enumerate() {
            if row[t] != usize::MAX && heard[row[t]] > 1 {
                out.push(*name, &sums[row[t] * size..][..size]);
            }
        }
        let entries = std::mem::take(&mut out.numbers);
        out.numbers = entries.clone();
        out.numbers.sort_unstable();
        let members: Vec<(i64, u32)> = items
            .iter()
            .filter_map(|i| Some((i.id, out.number(speaker(i.id)?)?)))
            .collect();
        out.numbers.extend(members);
        out.numbers.sort_unstable();
        out.numbers.dedup_by(|a, b| a.0 == b.0);
        out.named = entries
            .iter()
            .map(|(id, _)| out.place(*id).unwrap_or_default() as u32)
            .collect();
        out.numbers.shrink_to_fit();
        out.bits.shrink_to_fit();
        out.connect(items, links);
        Ok(out)
    }

    fn push(&mut self, id: i64, vector: &[f32]) {
        if vector.iter().all(|x| *x == 0.0) {
            return;
        }
        self.bits.extend(signs(vector));
        self.numbers.push((id, self.numbers.len() as u32));
    }

    fn place(&self, id: i64) -> Option<usize> {
        self.numbers.binary_search_by_key(&id, |(k, _)| *k).ok()
    }

    fn number(&self, id: i64) -> Option<u32> {
        self.place(id).map(|at| self.numbers[at].1)
    }

    fn connect(&mut self, items: &[Item], links: &[Link]) {
        let mut section_number: HashMap<i64, u32> = HashMap::new();
        let mut sections: Vec<BTreeSet<u32>> = vec![BTreeSet::new(); self.named.len()];
        let mut of_item: HashMap<i64, u32> = HashMap::new();
        for item in items {
            let Some(at) = self.number(item.thing.unwrap_or(item.id)) else {
                continue;
            };
            of_item.insert(item.id, at);
            for section in &item.sections {
                let next = section_number.len() as u32;
                sections[at as usize].insert(*section_number.entry(*section).or_insert(next));
            }
        }
        for link in links {
            if let (Some(a), Some(b)) = (of_item.get(&link.from), of_item.get(&link.to)) {
                self.linked.push((*a.min(b), *a.max(b)));
            }
        }
        self.linked.sort_unstable();
        self.linked.dedup();
        self.linked.shrink_to_fit();
        self.sections = sections
            .into_iter()
            .map(|s| s.into_iter().collect())
            .collect();
    }

    fn connected(&self, a: u32, b: u32) -> bool {
        let (of_a, of_b) = (&self.sections[a as usize], &self.sections[b as usize]);
        a == b
            || self.linked.binary_search(&(a.min(b), a.max(b))).is_ok()
            || of_a.iter().any(|s| of_b.binary_search(s).is_ok())
    }

    /// The `most` memories nearest to `id` in context that are `wanted` and that nothing yet connects to it, nearest first. `id` is a memory
    /// or a [`thing`]; a member of a merged memory is looked up as that memory.
    pub fn around(
        &self,
        id: i64,
        most: usize,
        wanted: &mut dyn FnMut(i64) -> Result<bool>,
    ) -> Result<Vec<Near>> {
        let Some(own) = self.number(id) else {
            return Ok(Vec::new());
        };
        let of = |n: u32| &self.bits[n as usize * self.width..][..self.width];
        let name = |n: u32| self.numbers[self.named[n as usize] as usize].0;
        // Only the first few are wanted: a heap finds them without sorting the rest.
        let mut apart: BinaryHeap<Reverse<(u32, u32)>> = (0..self.memories)
            .map(|n| {
                let differ = of(own).iter().zip(of(n)).map(|(x, y)| (x ^ y).count_ones());
                Reverse((differ.sum(), n))
            })
            .collect();
        let mut near = Vec::with_capacity(most);
        while let Some(Reverse((differ, n))) = apart.pop() {
            if near.len() == most {
                break;
            }
            if !self.connected(own, n) && wanted(name(n))? {
                near.push(Near {
                    id: name(n),
                    closeness: 1.0 - 2.0 * differ as f32 / self.size as f32,
                });
            }
        }
        Ok(near)
    }

    pub fn len(&self) -> usize {
        self.named.len()
    }

    pub fn is_empty(&self) -> bool {
        self.named.is_empty()
    }

    /// The bytes it takes in memory.
    pub fn bytes(&self) -> usize {
        let sections: usize = self.sections.iter().map(|s| 16 + s.len() * 4).sum();
        self.vector_bytes()
            + self.numbers.len() * 16
            + self.named.len() * 4
            + self.linked.len() * 8
            + sections
    }

    /// The bytes the vectors take in memory.
    pub fn vector_bytes(&self) -> usize {
        self.bits.len() * 8
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    type Told = (&'static str, &'static [&'static str], [f32; 4]);

    /// The contexts of memories, each with what it speaks of and where it is in the space, linked so.
    fn contexts(told: &[Told], links: &[Link]) -> Contexts {
        let mut items = Vec::new();
        for (id, things, _) in told {
            let sections = vec![text_key(&format!("s:{id}"))];
            items.push(Item {
                id: text_key(id),
                thing: None,
                sections: sections.clone(),
            });
            items.extend(things.iter().map(|text| Item {
                id: text_key(&format!("{id}:{text}")),
                thing: Some(thing(NodeKind::NounTag, text)),
                sections: sections.clone(),
            }));
        }
        Contexts::of(&items, links, &mut |each| {
            told.iter().try_for_each(|(id, _, v)| each(text_key(id), v))
        })
        .unwrap()
    }

    fn link(from: &str, to: &str, made_of: bool) -> Link {
        Link {
            from: text_key(from),
            to: text_key(to),
            made_of,
        }
    }

    fn around(contexts: &Contexts, id: i64) -> Vec<Near> {
        contexts.around(id, 20, &mut |_| Ok(true)).unwrap()
    }

    fn has(near: &[Near], id: &str) -> bool {
        near.iter().any(|n| n.id == text_key(id))
    }

    /// "slow" and "refund" share no thing and mean different things; what is elsewhere said of their things is alike.
    const TOLD: &[Told] = &[
        ("slow", &["checkout"], [1.0, 0.0, 0.0, 0.0]),
        ("refund", &["invoice"], [0.0, 1.0, 0.0, 0.0]),
        ("paint", &["wall"], [0.0, 0.0, 1.0, 0.0]),
        ("about checkout", &["checkout"], [0.1, 0.1, 0.0, 1.0]),
        ("about invoice", &["invoice"], [0.1, 0.1, 0.0, 1.0]),
        ("about wall", &["wall"], [0.1, 0.0, 1.0, -1.0]),
    ];

    #[test]
    fn what_shares_no_word_is_found_by_what_surrounds_it() {
        let near = around(&contexts(TOLD, &[]), text_key("slow"));
        let place = |id: &str| near.iter().position(|n| n.id == text_key(id));
        assert!(
            place("refund").is_some() && place("paint").is_some(),
            "{near:?}"
        );
        assert!(place("refund") < place("paint"), "{near:?}");
    }

    #[test]
    fn things_have_a_context_and_not_only_memories() {
        let near = around(&contexts(TOLD, &[]), thing(NodeKind::NounTag, "Checkout"));
        assert!(has(&near, "refund"), "{near:?}");
    }

    #[test]
    fn what_is_already_connected_is_left_out() {
        let joined = contexts(TOLD, &[link("slow", "refund", false)]);
        let near = around(&joined, text_key("slow"));
        assert!(!near.is_empty());
        assert!(!has(&near, "refund"));
    }

    #[test]
    fn a_merged_memory_speaks_for_its_members() {
        let mut told = TOLD.to_vec();
        told.push(("refund, about invoice", &["invoice"], [0.0, 1.0, 0.0, 1.0]));
        told.push(("more about invoice", &["invoice"], [0.0, 0.2, 0.0, 1.0]));
        let of = |to| link("refund, about invoice", to, true);
        let apart = contexts(&told, &[]);
        let merged = contexts(&told, &[of("refund"), of("about invoice")]);
        assert_eq!(merged.len(), apart.len() - 2);
        let near = around(&merged, text_key("slow"));
        assert!(has(&near, "refund, about invoice"));
        assert!(!has(&near, "refund") && !has(&near, "about invoice"));
        // A member still leads to what is around the memory it is part of.
        assert_eq!(
            around(&merged, text_key("refund")),
            around(&merged, text_key("refund, about invoice"))
        );
        assert!(!around(&merged, text_key("refund")).is_empty());
    }

    #[test]
    fn a_vector_takes_a_bit_a_number() {
        let made = contexts(TOLD, &[]);
        assert!(!made.is_empty());
        assert_eq!(made.vector_bytes(), made.len() * 8);
    }

    #[test]
    fn contexts_read_back_as_they_were_written() {
        let made = contexts(TOLD, &[link("slow", "refund", false)]);
        let bytes = postcard::to_stdvec(&made).unwrap();
        assert_eq!(postcard::from_bytes::<Contexts>(&bytes).unwrap(), made);
    }

    #[test]
    fn a_bank_with_no_vectors_has_no_contexts() {
        let item = Item {
            id: 1,
            thing: None,
            sections: vec![2],
        };
        let none = Contexts::of(&[item], &[], &mut |_| Ok(())).unwrap();
        assert!(none.is_empty() && around(&none, 1).is_empty());
    }
}
