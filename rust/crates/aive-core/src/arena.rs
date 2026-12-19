//! Generational arena. Slots are iterated in dense slot order (never hash
//! order); removing a slot bumps its generation so old [`NodeId`]s fail lookup.

use serde::{Deserialize, Serialize};
use std::collections::BTreeSet;

/// Handle into an [`Arena`]. Generation `0` is never issued, so a zeroed id is
/// always invalid.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, PartialOrd, Ord, Serialize, Deserialize)]
pub struct NodeId {
    /// Slot index.
    pub index: u32,
    /// Generation of the slot when the id was issued (starts at 1).
    pub generation: u32,
}

impl NodeId {
    /// Packs as `(generation << 32) | index`, the snapshot's picking format.
    pub const fn pack(self) -> u64 {
        ((self.generation as u64) << 32) | self.index as u64
    }

    /// Inverse of [`NodeId::pack`].
    pub const fn unpack(packed: u64) -> Self {
        Self {
            index: packed as u32,
            generation: (packed >> 32) as u32,
        }
    }
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
struct Slot<T> {
    generation: u32,
    value: Option<T>,
}

/// Flat generational arena with deterministic slot reuse (lowest free index).
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Arena<T> {
    slots: Vec<Slot<T>>,
    free: BTreeSet<u32>,
    len: usize,
}

impl<T> Default for Arena<T> {
    fn default() -> Self {
        Self::new()
    }
}

impl<T> Arena<T> {
    /// An empty arena.
    pub fn new() -> Self {
        Self {
            slots: Vec::new(),
            free: BTreeSet::new(),
            len: 0,
        }
    }

    /// Live element count.
    pub fn len(&self) -> usize {
        self.len
    }

    /// True when no element is live.
    pub fn is_empty(&self) -> bool {
        self.len == 0
    }

    /// Slots ever allocated (live plus free).
    pub fn slot_count(&self) -> usize {
        self.slots.len()
    }

    /// Inserts, reusing the lowest free slot (its generation was already bumped
    /// on removal) or appending a new slot at generation 1.
    pub fn insert(&mut self, value: T) -> NodeId {
        self.len += 1;
        if let Some(index) = self.free.pop_first() {
            let slot = &mut self.slots[index as usize];
            slot.value = Some(value);
            NodeId {
                index,
                generation: slot.generation,
            }
        } else {
            let index = u32::try_from(self.slots.len()).expect("arena exceeds u32 slots");
            self.slots.push(Slot {
                generation: 1,
                value: Some(value),
            });
            NodeId {
                index,
                generation: 1,
            }
        }
    }

    /// Removes the element; `None` for a stale or unknown id.
    pub fn remove(&mut self, id: NodeId) -> Option<T> {
        let slot = self.slots.get_mut(id.index as usize)?;
        if slot.generation != id.generation || slot.value.is_none() {
            return None;
        }
        let value = slot.value.take();
        slot.generation = slot.generation.wrapping_add(1).max(1);
        self.free.insert(id.index);
        self.len -= 1;
        value
    }

    /// Shared lookup; `None` if the id is stale.
    pub fn get(&self, id: NodeId) -> Option<&T> {
        let slot = self.slots.get(id.index as usize)?;
        if slot.generation == id.generation {
            slot.value.as_ref()
        } else {
            None
        }
    }

    /// Mutable lookup; `None` if the id is stale.
    pub fn get_mut(&mut self, id: NodeId) -> Option<&mut T> {
        let slot = self.slots.get_mut(id.index as usize)?;
        if slot.generation == id.generation {
            slot.value.as_mut()
        } else {
            None
        }
    }

    /// True if the id currently names a live element.
    pub fn contains(&self, id: NodeId) -> bool {
        self.get(id).is_some()
    }

    /// Live elements in dense slot order.
    pub fn iter(&self) -> impl Iterator<Item = (NodeId, &T)> {
        self.slots.iter().enumerate().filter_map(|(i, s)| {
            s.value.as_ref().map(|v| {
                (
                    NodeId {
                        index: i as u32,
                        generation: s.generation,
                    },
                    v,
                )
            })
        })
    }

    /// Mutable live elements in dense slot order.
    pub fn iter_mut(&mut self) -> impl Iterator<Item = (NodeId, &mut T)> {
        self.slots.iter_mut().enumerate().filter_map(|(i, s)| {
            let generation = s.generation;
            s.value.as_mut().map(|v| {
                (
                    NodeId {
                        index: i as u32,
                        generation,
                    },
                    v,
                )
            })
        })
    }

    /// Current generation of a slot (live or free), if the slot exists.
    pub fn slot_generation(&self, index: u32) -> Option<u32> {
        self.slots.get(index as usize).map(|s| s.generation)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn first_ids_are_generation_one_and_pack_round_trips() {
        let mut a = Arena::new();
        let id = a.insert("root");
        assert_eq!(
            id,
            NodeId {
                index: 0,
                generation: 1
            }
        );
        assert_eq!(NodeId::unpack(id.pack()), id);
        assert_eq!(id.pack(), 1u64 << 32);
    }

    #[test]
    fn removal_bumps_generation_and_reuses_lowest_slot() {
        let mut a = Arena::new();
        let ids: Vec<_> = (0..5).map(|i| a.insert(i)).collect();
        assert_eq!(a.remove(ids[3]), Some(3));
        assert_eq!(a.remove(ids[1]), Some(1));
        let r = a.insert(99);
        assert_eq!(
            r,
            NodeId {
                index: 1,
                generation: 2
            }
        );
        assert_eq!(
            a.get(ids[1]),
            None,
            "stale id must not see the new occupant"
        );
        assert_eq!(a.get(r), Some(&99));
        assert_eq!(
            a.insert(100),
            NodeId {
                index: 3,
                generation: 2
            }
        );
        assert_eq!(a.len(), 5);
    }

    #[test]
    fn double_remove_and_unknown_ids_are_none() {
        let mut a = Arena::new();
        let id = a.insert(1);
        assert_eq!(a.remove(id), Some(1));
        assert_eq!(a.remove(id), None);
        assert_eq!(
            a.get(NodeId {
                index: 77,
                generation: 1
            }),
            None
        );
        assert!(a
            .get(NodeId {
                index: 0,
                generation: 0
            })
            .is_none());
    }

    #[test]
    fn iteration_is_dense_slot_order() {
        let mut a = Arena::new();
        let ids: Vec<_> = (0..4).map(|i| a.insert(i * 10)).collect();
        a.remove(ids[1]);
        let order: Vec<u32> = a.iter().map(|(id, _)| id.index).collect();
        assert_eq!(order, vec![0, 2, 3]);
        for (_, v) in a.iter_mut() {
            *v += 1;
        }
        assert_eq!(a.get(ids[2]), Some(&21));
    }
}
