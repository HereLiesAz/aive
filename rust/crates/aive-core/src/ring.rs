//! Fixed-capacity append-only event log: the oldest entry is overwritten, and
//! memory never grows past `capacity`.

use serde::{Deserialize, Serialize};

/// Bounded ring buffer.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct EventRing<T> {
    buf: Vec<T>,
    capacity: usize,
    /// Index of the oldest element once the buffer is full.
    head: usize,
    total_pushed: u64,
}

impl<T> EventRing<T> {
    /// A ring holding at most `capacity` entries (clamped to at least 1).
    pub fn new(capacity: usize) -> Self {
        let capacity = capacity.max(1);
        Self {
            buf: Vec::with_capacity(capacity),
            capacity,
            head: 0,
            total_pushed: 0,
        }
    }

    /// Appends, overwriting the oldest entry when full.
    pub fn push(&mut self, item: T) {
        if self.buf.len() < self.capacity {
            self.buf.push(item);
        } else {
            self.buf[self.head] = item;
            self.head = (self.head + 1) % self.capacity;
        }
        self.total_pushed += 1;
    }

    /// Entries currently held.
    pub fn len(&self) -> usize {
        self.buf.len()
    }

    /// True when nothing is held.
    pub fn is_empty(&self) -> bool {
        self.buf.is_empty()
    }

    /// Maximum entries held.
    pub fn capacity(&self) -> usize {
        self.capacity
    }

    /// Entries ever pushed, including overwritten ones.
    pub fn total_pushed(&self) -> u64 {
        self.total_pushed
    }

    /// Entries lost to overwriting.
    pub fn dropped(&self) -> u64 {
        self.total_pushed - self.buf.len() as u64
    }

    /// Oldest-to-newest iteration.
    pub fn iter(&self) -> impl Iterator<Item = &T> {
        let (newer, older) = self.buf.split_at(self.head);
        older.iter().chain(newer.iter())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn keeps_newest_in_order_and_counts_drops() {
        let mut r = EventRing::new(3);
        for i in 0..5 {
            r.push(i);
        }
        assert_eq!(r.iter().copied().collect::<Vec<_>>(), vec![2, 3, 4]);
        assert_eq!((r.len(), r.total_pushed(), r.dropped()), (3, 5, 2));
    }

    #[test]
    fn under_capacity_and_zero_capacity_clamp() {
        let mut r = EventRing::new(0);
        assert_eq!(r.capacity(), 1);
        assert!(r.is_empty());
        r.push('a');
        r.push('b');
        assert_eq!(r.iter().copied().collect::<Vec<_>>(), vec!['b']);
        let mut s = EventRing::new(4);
        s.push(1);
        s.push(2);
        assert_eq!(s.iter().copied().collect::<Vec<_>>(), vec![1, 2]);
        assert_eq!(s.dropped(), 0);
    }
}
