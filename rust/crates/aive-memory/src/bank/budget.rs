//! One decoded copy of each bank, under one budget (docs/architecture/BOUNDED_MEMORY.md).
//!
//! A [`super::store::SqlMemoryStore`] holds no copy of its bank. Whoever wants a bank in memory (recall's
//! index, a consolidator, a screen) asks the budget, which keeps the latest snapshot of each bank
//! once, advances it by the rows added since ([`super::store::SqlMemoryStore::read_since`], which
//! shares every record already decoded), and lets the least recently used go past the budget. A
//! dropped snapshot deletes nothing and changes no result: the next ask reads the bank again.
//! Every retained bank still takes part in recall; the budget bounds only what is held.

use super::model::{MemorySnapshot, Result};
use super::store::SqlMemoryStore;
use std::collections::HashMap;
use std::sync::{Arc, Mutex};

/// How many memories (nodes) the held snapshots may cover in all, by default.
pub const DEFAULT_MAX_MEMORIES: u64 = 250_000;

#[derive(Default)]
struct Inner {
    /// Least recently used first.
    order: Vec<String>,
    held: HashMap<String, Arc<MemorySnapshot>>,
    gates: HashMap<String, Arc<Mutex<()>>>,
    evictions: u64,
}

/// The budget. Share it between every reader of every bank (it is `Sync`).
#[derive(Debug)]
pub struct BankBudget {
    max_memories: u64,
    inner: Mutex<Inner>,
}

impl std::fmt::Debug for Inner {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("Inner").field("held", &self.order).finish()
    }
}

impl Default for BankBudget {
    fn default() -> Self {
        Self::new(DEFAULT_MAX_MEMORIES)
    }
}

impl BankBudget {
    /// A budget allowing `max_memories` held in all (`u64::MAX` holds everything).
    pub fn new(max_memories: u64) -> Self {
        assert!(
            max_memories > 0,
            "A bank budget must allow at least one memory"
        );
        Self {
            max_memories,
            inner: Mutex::new(Inner::default()),
        }
    }

    fn lock(&self) -> std::sync::MutexGuard<'_, Inner> {
        self.inner.lock().unwrap_or_else(|p| p.into_inner())
    }

    /// `identity`'s bank as it is now: the held snapshot advanced by the rows written since, or read
    /// whole the first time. Reads of one bank are one at a time (two asks are one decode); reads of
    /// different banks go on together.
    pub fn snapshot(&self, identity: &str, store: &SqlMemoryStore) -> Result<Arc<MemorySnapshot>> {
        let gate = self
            .lock()
            .gates
            .entry(identity.to_string())
            .or_default()
            .clone();
        let _one_at_a_time = gate.lock().unwrap_or_else(|p| p.into_inner());
        let previous = self.lock().held.get(identity).cloned();
        let current = match previous {
            Some(p) => store.read_since(&p)?,
            None => Arc::new(store.read()?),
        };
        let mut inner = self.lock();
        inner.order.retain(|i| i != identity);
        inner.order.push(identity.to_string());
        inner.held.insert(identity.to_string(), current.clone());
        self.trim(&mut inner, identity);
        Ok(current)
    }

    fn total(inner: &Inner) -> u64 {
        inner.held.values().map(|s| s.nodes.len() as u64).sum()
    }

    /// Drops the least recently used snapshots until the rest fit; never `keep`'s.
    fn trim(&self, inner: &mut Inner, keep: &str) {
        while Self::total(inner) > self.max_memories {
            let Some(victim) = inner.order.iter().find(|i| i.as_str() != keep).cloned() else {
                break;
            };
            inner.order.retain(|i| i != &victim);
            inner.held.remove(&victim);
            inner.evictions += 1;
        }
    }

    /// Lets a bank's snapshot go now (a bank read for one call).
    pub fn let_go(&self, identity: &str) {
        let mut inner = self.lock();
        inner.order.retain(|i| i != identity);
        inner.held.remove(identity);
    }

    /// The memories the held snapshots cover.
    pub fn held_memories(&self) -> u64 {
        Self::total(&self.lock())
    }

    /// How many banks are held.
    pub fn held_banks(&self) -> usize {
        self.lock().held.len()
    }

    /// How many snapshots were dropped to stay within the budget.
    pub fn evictions(&self) -> u64 {
        self.lock().evictions
    }
}
