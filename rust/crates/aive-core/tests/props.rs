//! Property tests: arena and lifecycle invariants.

use aive_core::lifecycle::{transition, HygieneFlag, LifecycleTrigger, NodeLifecycle};
use aive_core::{Arena, NodeId};
use proptest::prelude::*;

#[derive(Clone, Debug)]
enum Op {
    Insert(u32),
    Remove(usize),
}

fn op() -> impl Strategy<Value = Op> {
    prop_oneof![
        any::<u32>().prop_map(Op::Insert),
        (0usize..64).prop_map(Op::Remove),
    ]
}

proptest! {
    /// The arena agrees with a simple model, and no removed id ever resolves again.
    #[test]
    fn arena_matches_model_and_stale_ids_never_resolve(ops in proptest::collection::vec(op(), 0..200)) {
        let mut arena = Arena::new();
        let mut live: Vec<(NodeId, u32)> = Vec::new();
        let mut dead: Vec<NodeId> = Vec::new();
        for o in ops {
            match o {
                Op::Insert(v) => live.push((arena.insert(v), v)),
                Op::Remove(i) if !live.is_empty() => {
                    let (id, v) = live.remove(i % live.len());
                    prop_assert_eq!(arena.remove(id), Some(v));
                    dead.push(id);
                }
                Op::Remove(_) => {}
            }
            prop_assert_eq!(arena.len(), live.len());
        }
        for (id, v) in &live {
            prop_assert_eq!(arena.get(*id), Some(v));
        }
        for id in &dead {
            prop_assert!(arena.get(*id).is_none());
        }
        let order: Vec<u32> = arena.iter().map(|(id, _)| id.index).collect();
        let mut sorted = order.clone();
        sorted.sort_unstable();
        prop_assert_eq!(order, sorted, "dense slot order");
    }
}

fn trigger() -> impl Strategy<Value = LifecycleTrigger> {
    prop_oneof![
        Just(LifecycleTrigger::Activate),
        Just(LifecycleTrigger::Flag(HygieneFlag::CircularReasoning)),
        Just(LifecycleTrigger::Flag(HygieneFlag::TrustDrift)),
        Just(LifecycleTrigger::Clear),
        Just(LifecycleTrigger::BeginCull),
        any::<u8>().prop_map(LifecycleTrigger::CullStep),
        Just(LifecycleTrigger::Prune),
    ]
}

proptest! {
    /// Pruned is terminal; culling progress never decreases; rejected moves change nothing.
    #[test]
    fn lifecycle_invariants(triggers in proptest::collection::vec(trigger(), 0..100)) {
        let mut s = NodeLifecycle::Spawning;
        for t in triggers {
            let before = s;
            match transition(s, t) {
                Ok(next) => {
                    prop_assert_ne!(before, NodeLifecycle::Pruned);
                    if let (NodeLifecycle::Culling { progress: a }, NodeLifecycle::Culling { progress: b }) = (before, next) {
                        prop_assert!(b >= a);
                    }
                    s = next;
                }
                Err(e) => {
                    prop_assert_eq!(e.from, before);
                    prop_assert_eq!(s, before);
                }
            }
        }
    }
}
