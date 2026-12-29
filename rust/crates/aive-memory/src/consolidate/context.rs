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

use super::model::NodeKind;
use super::semantic::normalized;

/// Reads every saved vector of one space, as (memory id, vector), one at a time.
pub type Load<'a> = dyn FnMut(&mut dyn FnMut(&str, &[f32])) + 'a;

/// A node of the graph, as [`Contexts`] reads it.
#[derive(Debug, Clone)]
pub struct Item<'a> {
    pub id: &'a str,
    pub kind: NodeKind,
    pub text: &'a str,
    pub sections: Vec<&'a str>,
}

/// A link of the graph.
#[derive(Debug, Clone, Copy)]
pub struct Link<'a> {
    pub from: &'a str,
    pub to: &'a str,
    /// Whether `from` was made of `to` by consolidation.
    pub made_of: bool,
}

/// What an item is a mention of: a name, an act, a phrase or a category is one thing wherever it is said. None for a memory, which is
/// itself.
fn thing_of(item: &Item<'_>) -> Option<String> {
    is_thing(item.kind).then(|| thing(item.kind, item.text))
}

fn is_thing(kind: NodeKind) -> bool {
    matches!(
        kind,
        NodeKind::NounTag | NodeKind::VerbTag | NodeKind::Phrase | NodeKind::Category
    )
}

/// The name [`Contexts`] knows a thing by.
pub fn thing(kind: NodeKind, text: &str) -> String {
    format!("{}:{}", kind.name(), text.trim().to_lowercase())
}

/// Something near in context, and how near: 1 is the same surroundings, 0 unrelated ones.
#[derive(Debug, Clone, PartialEq)]
pub struct Near {
    pub id: String,
    pub closeness: f32,
}

#[derive(Debug, Default)]
pub struct Contexts {
    /// Every id and the number it goes by, by id. A member of a merged memory goes by that memory's number.
    numbers: Vec<(Box<str>, u32)>,
    /// The memories come first: the numbers below this.
    memories: u32,
    /// Where in `numbers` the id each number stands for is.
    named: Vec<u32>,
    /// `width` words for each number.
    bits: Vec<u64>,
    width: usize,
    size: usize,
    /// The sections each came from, and the pairs the graph links: what is already connected is no discovery.
    sections: Vec<Box<[u32]>>,
    linked: Vec<(u32, u32)>,
}

/// A memory and the things it speaks of, by number.
struct Memory<'a> {
    id: &'a str,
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
    pub fn of(items: &[Item<'_>], links: &[Link<'_>], load: &mut Load<'_>) -> Self {
        // A merged memory speaks for its members once it has a vector to do it with.
        let mut heard_of: HashSet<String> = HashSet::new();
        load(&mut |id, _| {
            heard_of.insert(id.to_string());
        });
        if heard_of.is_empty() {
            return Self::default();
        }
        let made: HashMap<&str, &str> = links
            .iter()
            .filter(|l| l.made_of && heard_of.contains(l.from))
            .map(|l| (l.to, l.from))
            .collect();
        let speaker = |id: &'_ str| -> Option<&str> {
            let mut at = *made.get(id)?;
            // As many steps as there are links at most, so a ring of them ends.
            for _ in 0..made.len() {
                match made.get(at) {
                    Some(next) => at = next,
                    None => break,
                }
            }
            Some(at)
        };

        let mut names: Vec<String> = Vec::new();
        let mut number: HashMap<String, usize> = HashMap::new();
        let mut in_section: HashMap<&str, BTreeSet<usize>> = HashMap::new();
        let mut thing_at: HashMap<&str, usize> = HashMap::new();
        for item in items {
            let Some(name) = thing_of(item) else { continue };
            let n = *number.entry(name.clone()).or_insert_with(|| {
                names.push(name);
                names.len() - 1
            });
            thing_at.insert(item.id, n);
            for section in &item.sections {
                in_section.entry(section).or_default().insert(n);
            }
        }
        let mut linked_things: HashMap<&str, Vec<usize>> = HashMap::new();
        for link in links {
            for (memory, tag) in [(link.to, link.from), (link.from, link.to)] {
                if let Some(n) = thing_at.get(tag) {
                    linked_things.entry(memory).or_default().push(*n);
                }
            }
        }
        let mut spoken_of: BTreeMap<&str, BTreeSet<usize>> = BTreeMap::new();
        for item in items.iter().filter(|i| !thing_at.contains_key(i.id)) {
            let things = spoken_of
                .entry(speaker(item.id).unwrap_or(item.id))
                .or_default();
            for section in &item.sections {
                things.extend(in_section.get(section).into_iter().flatten());
            }
            things.extend(linked_things.get(item.id).into_iter().flatten());
        }
        let memories: Vec<Memory<'_>> = spoken_of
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
        let by_id: HashMap<&str, &Memory<'_>> = memories.iter().map(|m| (m.id, m)).collect();

        // The first reading: what the memories that speak of each thing mean together.
        let mut size = 0;
        let mut sums: Vec<f32> = Vec::new();
        let mut heard = vec![0u32; rows];
        let (mut middle, mut read): (Vec<f32>, u32) = (Vec::new(), 0);
        load(&mut |id, vector| {
            let Some(memory) = by_id.get(id) else { return };
            if size == 0 {
                size = vector.len();
                sums = vec![0.0; rows * size];
                middle = vec![0.0; size];
            }
            if vector.len() != size || size == 0 {
                return;
            }
            let v = normalized(vector);
            add(&mut middle, &v, 1.0);
            read += 1;
            for r in memory.things.iter().map(|t| row[*t]).filter(|r| *r < rows) {
                add(&mut sums[r * size..][..size], &v, 1.0);
                heard[r] += 1;
            }
        });
        let mut out = Self {
            width: size.div_ceil(64),
            size,
            ..Self::default()
        };
        if read == 0 {
            return out;
        }
        // What all memories have in common tells none of them apart.
        middle.iter_mut().for_each(|x| *x /= read as f32);
        for (sum, times) in sums.chunks_mut(size).zip(&heard) {
            add(sum, &middle, -(*times as f32));
        }

        // A memory's context, from what every other one says of its things.
        let context_of = |memory: &Memory<'_>, vector: &[f32]| -> Vec<f32> {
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
            if let (Some(memory), true) = (by_id.get(id), vector.len() == size) {
                let context = context_of(memory, vector);
                if context.iter().any(|x| *x != 0.0) {
                    add(&mut common, &context, 1.0);
                    contexts += 1;
                }
            }
        });
        common.iter_mut().for_each(|x| *x /= contexts.max(1) as f32);
        load(&mut |id, vector| {
            if let (Some(memory), true) = (by_id.get(id), vector.len() == size) {
                let mut context = context_of(memory, vector);
                if context.iter().any(|x| *x != 0.0) {
                    add(&mut context, &common, -1.0);
                    out.push(id, &context);
                }
            }
        });
        out.memories = out.numbers.len() as u32;
        for (t, name) in names.iter().enumerate() {
            if row[t] != usize::MAX && heard[row[t]] > 1 {
                out.push(name, &sums[row[t] * size..][..size]);
            }
        }
        let entries = std::mem::take(&mut out.numbers);
        out.numbers = entries.clone();
        out.numbers.sort_unstable();
        let members: Vec<(Box<str>, u32)> = items
            .iter()
            .filter_map(|i| Some((i.id.into(), out.number(speaker(i.id)?)?)))
            .collect();
        out.numbers.extend(members);
        out.numbers.sort_unstable();
        out.numbers.dedup_by(|a, b| a.0 == b.0);
        out.named = entries
            .iter()
            .map(|(id, _)| out.place(id).unwrap_or_default() as u32)
            .collect();
        out.connect(items, links);
        out
    }

    fn push(&mut self, id: &str, vector: &[f32]) {
        if vector.iter().all(|x| *x == 0.0) {
            return;
        }
        self.bits.extend(signs(vector));
        self.numbers.push((id.into(), self.numbers.len() as u32));
    }

    fn place(&self, id: &str) -> Option<usize> {
        self.numbers.binary_search_by(|(k, _)| (**k).cmp(id)).ok()
    }

    fn number(&self, id: &str) -> Option<u32> {
        self.place(id).map(|at| self.numbers[at].1)
    }

    fn connect(&mut self, items: &[Item<'_>], links: &[Link<'_>]) {
        let mut section_number: HashMap<&str, u32> = HashMap::new();
        let mut sections: Vec<BTreeSet<u32>> = vec![BTreeSet::new(); self.named.len()];
        let mut of_item: HashMap<&str, u32> = HashMap::new();
        for item in items {
            let found = match thing_of(item) {
                Some(name) => self.number(&name),
                None => self.number(item.id),
            };
            let Some(at) = found else { continue };
            of_item.insert(item.id, at);
            for section in &item.sections {
                let next = section_number.len() as u32;
                sections[at as usize].insert(*section_number.entry(section).or_insert(next));
            }
        }
        for link in links {
            if let (Some(a), Some(b)) = (of_item.get(link.from), of_item.get(link.to)) {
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
    pub fn around(&self, id: &str, most: usize, wanted: &dyn Fn(&str) -> bool) -> Vec<Near> {
        let Some(own) = self.number(id) else {
            return Vec::new();
        };
        let of = |n: u32| &self.bits[n as usize * self.width..][..self.width];
        let name = |n: u32| &*self.numbers[self.named[n as usize] as usize].0;
        // Only the first few are wanted: a heap finds them without sorting the rest.
        let mut apart: BinaryHeap<Reverse<(u32, u32)>> = (0..self.memories)
            .map(|n| {
                let differ = of(own).iter().zip(of(n)).map(|(x, y)| (x ^ y).count_ones());
                Reverse((differ.sum(), n))
            })
            .collect();
        std::iter::from_fn(|| apart.pop())
            .map(|Reverse(next)| next)
            .filter(|(_, n)| !self.connected(own, *n) && wanted(name(*n)))
            .take(most)
            .map(|(differ, n)| Near {
                id: name(n).to_string(),
                closeness: 1.0 - 2.0 * differ as f32 / self.size as f32,
            })
            .collect()
    }

    pub fn len(&self) -> usize {
        self.named.len()
    }

    pub fn is_empty(&self) -> bool {
        self.named.is_empty()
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
    fn contexts(told: &[Told], links: &[Link<'_>]) -> Contexts {
        let ids: Vec<(String, Vec<String>)> = told
            .iter()
            .map(|(id, things, _)| {
                let tags = things.iter().map(|t| format!("{id}:{t}"));
                (format!("s:{id}"), tags.collect())
            })
            .collect();
        let mut items = Vec::new();
        for ((id, things, _), (section, tags)) in told.iter().zip(&ids) {
            let sections = vec![section.as_str()];
            items.push(Item {
                id,
                kind: NodeKind::Context,
                text: id,
                sections: sections.clone(),
            });
            for (text, tag) in things.iter().zip(tags) {
                items.push(Item {
                    id: tag,
                    kind: NodeKind::NounTag,
                    text,
                    sections: sections.clone(),
                });
            }
        }
        Contexts::of(&items, links, &mut |each| {
            told.iter().for_each(|(id, _, v)| each(id, v));
        })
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
        let near = contexts(TOLD, &[]).around("slow", 20, &|_| true);
        let place = |id: &str| near.iter().position(|n| n.id == id);
        assert!(
            place("refund").is_some() && place("paint").is_some(),
            "{near:?}"
        );
        assert!(place("refund") < place("paint"), "{near:?}");
    }

    #[test]
    fn things_have_a_context_and_not_only_memories() {
        let near = contexts(TOLD, &[]).around(&thing(NodeKind::NounTag, "Checkout"), 20, &|_| true);
        assert!(near.iter().any(|n| n.id == "refund"), "{near:?}");
    }

    #[test]
    fn what_is_already_connected_is_left_out() {
        let link = Link {
            from: "slow",
            to: "refund",
            made_of: false,
        };
        let near = contexts(TOLD, &[link]).around("slow", 20, &|_| true);
        assert!(!near.is_empty());
        assert!(near.iter().all(|n| n.id != "refund"));
    }

    #[test]
    fn a_merged_memory_speaks_for_its_members() {
        let mut told = TOLD.to_vec();
        told.push(("refund, about invoice", &["invoice"], [0.0, 1.0, 0.0, 1.0]));
        told.push(("more about invoice", &["invoice"], [0.0, 0.2, 0.0, 1.0]));
        let of = |to| Link {
            from: "refund, about invoice",
            to,
            made_of: true,
        };
        let apart = contexts(&told, &[]);
        let merged = contexts(&told, &[of("refund"), of("about invoice")]);
        assert_eq!(merged.len(), apart.len() - 2);
        let near = merged.around("slow", 20, &|_| true);
        assert!(near.iter().any(|n| n.id == "refund, about invoice"));
        assert!(near
            .iter()
            .all(|n| n.id != "refund" && n.id != "about invoice"));
        // A member still leads to what is around the memory it is part of.
        assert_eq!(
            merged.around("refund", 20, &|_| true),
            merged.around("refund, about invoice", 20, &|_| true)
        );
        assert!(!merged.around("refund", 20, &|_| true).is_empty());
    }

    #[test]
    fn a_vector_takes_a_bit_a_number() {
        let made = contexts(TOLD, &[]);
        assert!(!made.is_empty());
        assert_eq!(made.vector_bytes(), made.len() * 8);
    }

    #[test]
    fn a_bank_with_no_vectors_has_no_contexts() {
        let item = Item {
            id: "m",
            kind: NodeKind::Context,
            text: "m",
            sections: vec!["s"],
        };
        let none = Contexts::of(&[item], &[], &mut |_| {});
        assert!(none.is_empty() && none.around("m", 5, &|_| true).is_empty());
    }
}
