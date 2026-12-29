//! The graph of vectors: a vector for each thing in the graph, made of the meanings around it.
//!
//! A name, an act, a phrase or a category is where the memories that speak of it are, in the vector model's space. A memory's context is
//! where the things it speaks of are, as every *other* memory speaks of them. So two memories that share no word, and do not mean the same,
//! are close when what surrounds them is alike: the correlations nobody wrote down ([`Contexts::around`]).
//!
//! It is made only from vectors the bank has saved; no model runs. They are read one at a time and never held together, and a finished
//! vector keeps one bit a number: 48 bytes for the vector model's 384.

use std::collections::{BTreeSet, HashMap, HashSet};

use super::model::{Bank, Node, NodeKind};
use super::semantic::normalized;

/// Reads every saved vector of one space, as (memory id, vector), one at a time.
pub type Load<'a> = dyn FnMut(&mut dyn FnMut(&str, &[f32])) + 'a;

/// What a node is a mention of: a name, an act, a phrase or a category is one thing wherever it is said. None for a memory, which is itself.
fn thing_of(node: &Node) -> Option<String> {
    matches!(
        node.kind,
        NodeKind::NounTag | NodeKind::VerbTag | NodeKind::Phrase | NodeKind::Category
    )
    .then(|| thing(node.kind, &node.text))
}

/// The name [`Contexts`] knows a thing by.
pub fn thing(kind: NodeKind, text: &str) -> String {
    format!("{}:{}", kind.name(), text.trim().to_lowercase())
}

/// Something near in context, and how near: 1 is the same surroundings, 0 unrelated ones.
#[derive(Debug, Clone, PartialEq)]
pub struct Near {
    /// A memory's id, or a thing's name ([`thing`]).
    pub id: String,
    pub closeness: f32,
}

#[derive(Debug, Default)]
pub struct Contexts {
    ids: Vec<Box<str>>,
    at: HashMap<Box<str>, u32>,
    /// `width` words for each of `ids`.
    bits: Vec<u64>,
    width: usize,
    size: usize,
    /// The sections each came from, and the pairs the graph links: what is already connected is no discovery.
    sections: Vec<Box<[u32]>>,
    linked: HashSet<(u32, u32)>,
}

/// A memory and the things it speaks of, by number.
struct Memory<'a> {
    id: &'a str,
    things: Vec<usize>,
}

fn add(to: &mut [f32], v: &[f32], times: f32) {
    to.iter_mut().zip(v).for_each(|(t, x)| *t += x * times);
}

impl Contexts {
    pub fn of(bank: &Bank, load: &mut Load<'_>) -> Self {
        let mut names: Vec<String> = Vec::new();
        let mut number: HashMap<String, usize> = HashMap::new();
        let mut in_section: HashMap<&str, BTreeSet<usize>> = HashMap::new();
        let mut thing_at: HashMap<&str, usize> = HashMap::new();
        for node in &bank.nodes {
            let Some(name) = thing_of(node) else { continue };
            let n = *number.entry(name.clone()).or_insert_with(|| {
                names.push(name);
                names.len() - 1
            });
            thing_at.insert(&node.id, n);
            for section in &node.source_section_ids {
                in_section.entry(section).or_default().insert(n);
            }
        }
        let mut linked_things: HashMap<&str, Vec<usize>> = HashMap::new();
        for edge in &bank.edges {
            for (memory, tag) in [(&edge.to, &edge.from), (&edge.from, &edge.to)] {
                if let Some(n) = thing_at.get(tag.as_str()) {
                    linked_things.entry(memory).or_default().push(*n);
                }
            }
        }
        let mut memories: Vec<Memory<'_>> = Vec::new();
        for node in &bank.nodes {
            if thing_at.contains_key(node.id.as_str()) {
                continue;
            }
            let mut things: BTreeSet<usize> = BTreeSet::new();
            for section in &node.source_section_ids {
                things.extend(in_section.get(section.as_str()).into_iter().flatten());
            }
            things.extend(linked_things.get(node.id.as_str()).into_iter().flatten());
            if !things.is_empty() {
                memories.push(Memory {
                    id: &node.id,
                    things: things.into_iter().collect(),
                });
            }
        }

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
        for (t, name) in names.iter().enumerate() {
            if row[t] != usize::MAX && heard[row[t]] > 1 {
                out.push(name, &sums[row[t] * size..][..size]);
            }
        }
        out.connect(bank);
        out
    }

    fn push(&mut self, id: &str, vector: &[f32]) {
        if vector.iter().all(|x| *x == 0.0) || self.at.contains_key(id) {
            return;
        }
        for part in vector.chunks(64) {
            let word = part.iter().enumerate();
            self.bits
                .push(word.fold(0, |w, (i, x)| w | u64::from(*x > 0.0) << i));
        }
        self.at.insert(id.into(), self.ids.len() as u32);
        self.ids.push(id.into());
    }

    fn connect(&mut self, bank: &Bank) {
        let mut number: HashMap<&str, u32> = HashMap::new();
        let mut sections: Vec<BTreeSet<u32>> = vec![BTreeSet::new(); self.ids.len()];
        let mut of_node: HashMap<&str, u32> = HashMap::new();
        for node in &bank.nodes {
            let id = thing_of(node).unwrap_or_else(|| node.id.clone());
            let Some(at) = self.at.get(id.as_str()) else {
                continue;
            };
            of_node.insert(&node.id, *at);
            for section in &node.source_section_ids {
                let next = number.len() as u32;
                sections[*at as usize].insert(*number.entry(section).or_insert(next));
            }
        }
        for edge in &bank.edges {
            if let (Some(a), Some(b)) = (
                of_node.get(edge.from.as_str()),
                of_node.get(edge.to.as_str()),
            ) {
                self.linked.insert((*a.min(b), *a.max(b)));
            }
        }
        self.sections = sections
            .into_iter()
            .map(|s| s.into_iter().collect())
            .collect();
    }

    fn connected(&self, a: u32, b: u32) -> bool {
        let (of_a, of_b) = (&self.sections[a as usize], &self.sections[b as usize]);
        a == b
            || self.linked.contains(&(a.min(b), a.max(b)))
            || of_a.iter().any(|s| of_b.binary_search(s).is_ok())
    }

    /// The `most` things and memories nearest to `id` in context that nothing yet connects to it, nearest first.
    pub fn around(&self, id: &str, most: usize) -> Vec<Near> {
        let Some(&own) = self.at.get(id) else {
            return Vec::new();
        };
        let of = |n: u32| &self.bits[n as usize * self.width..][..self.width];
        let mine = of(own);
        let mut apart: Vec<(u32, u32)> = (0..self.ids.len() as u32)
            .map(|n| {
                let differ = mine.iter().zip(of(n)).map(|(x, y)| (x ^ y).count_ones());
                (differ.sum(), n)
            })
            .collect();
        apart.sort_unstable();
        apart
            .into_iter()
            .filter(|(_, n)| !self.connected(own, *n))
            .take(most)
            .map(|(differ, n)| Near {
                id: self.ids[n as usize].to_string(),
                closeness: 1.0 - 2.0 * differ as f32 / self.size as f32,
            })
            .collect()
    }

    pub fn len(&self) -> usize {
        self.ids.len()
    }

    pub fn is_empty(&self) -> bool {
        self.ids.is_empty()
    }

    /// The bytes the vectors take in memory.
    pub fn vector_bytes(&self) -> usize {
        self.bits.len() * 8
    }
}

#[cfg(test)]
mod tests {
    use super::super::model::{Edge, Relation};
    use super::*;

    /// Memories, each with what it speaks of and where it is in the space.
    fn made(memories: &[(&str, &[&str], [f32; 4])]) -> (Bank, Vec<(String, Vec<f32>)>) {
        let mut bank = Bank::default();
        let mut vectors = Vec::new();
        for (id, things, vector) in memories {
            let mut node = Node::new(id, NodeKind::Context, id, 0);
            node.source_section_ids = vec![format!("s:{id}")];
            bank.nodes.push(node);
            vectors.push(((*id).to_string(), vector.to_vec()));
            for name in *things {
                let mut tag = Node::new(&format!("{id}:{name}"), NodeKind::NounTag, name, 0);
                tag.source_section_ids = vec![format!("s:{id}")];
                bank.nodes.push(tag);
            }
        }
        (bank, vectors)
    }

    fn contexts(bank: &Bank, vectors: &[(String, Vec<f32>)]) -> Contexts {
        Contexts::of(bank, &mut |each| {
            vectors.iter().for_each(|(id, v)| each(id, v));
        })
    }

    /// "slow" and "refund" share no thing and mean different things; what is elsewhere said of their things is alike.
    const TOLD: &[(&str, &[&str], [f32; 4])] = &[
        ("slow", &["checkout"], [1.0, 0.0, 0.0, 0.0]),
        ("refund", &["invoice"], [0.0, 1.0, 0.0, 0.0]),
        ("paint", &["wall"], [0.0, 0.0, 1.0, 0.0]),
        ("about checkout", &["checkout"], [0.1, 0.1, 0.0, 1.0]),
        ("about invoice", &["invoice"], [0.1, 0.1, 0.0, 1.0]),
        ("about wall", &["wall"], [0.1, 0.0, 1.0, -1.0]),
    ];

    #[test]
    fn what_shares_no_word_is_found_by_what_surrounds_it() {
        let (bank, vectors) = made(TOLD);
        let near = contexts(&bank, &vectors).around("slow", 20);
        let place = |id: &str| near.iter().position(|n| n.id == id);
        assert!(place("refund") < place("paint"), "{near:?}");
        assert!(place("refund").is_some());
    }

    #[test]
    fn things_have_a_context_and_not_only_memories() {
        let (bank, vectors) = made(TOLD);
        let near = contexts(&bank, &vectors).around(&thing(NodeKind::NounTag, "Checkout"), 20);
        assert!(near.iter().any(|n| n.id == "NounTag:invoice"), "{near:?}");
    }

    #[test]
    fn what_is_already_connected_is_left_out() {
        let (mut bank, vectors) = made(TOLD);
        bank.edges.push(Edge::new(
            "e",
            "slow",
            "refund",
            Relation::AssociatedWith,
            1.0,
            0,
        ));
        let near = contexts(&bank, &vectors).around("slow", 20);
        assert!(near
            .iter()
            .all(|n| n.id != "refund" && n.id != "NounTag:checkout"));
    }

    #[test]
    fn a_vector_takes_a_bit_a_number() {
        let (bank, _) = made(TOLD);
        let wide: Vec<(String, Vec<f32>)> = TOLD
            .iter()
            .enumerate()
            .map(|(n, (id, _, _))| {
                let v = (0..384).map(|i| ((i * (n + 3)) % 7) as f32 - 3.0);
                ((*id).to_string(), v.collect())
            })
            .collect();
        let made = contexts(&bank, &wide);
        assert!(!made.is_empty());
        assert_eq!(made.vector_bytes(), made.len() * 48);
    }

    #[test]
    fn a_bank_with_no_vectors_has_no_contexts() {
        let (bank, _) = made(TOLD);
        assert!(contexts(&bank, &[]).is_empty());
        assert!(contexts(&bank, &[]).around("slow", 5).is_empty());
    }
}
