//! `MemoryTemporalIndex.kt`: episodes bucketed by time (fifteen minutes up to a week), a level over its cap rolled into the next. A derived
//! index of the episodes' own timestamps; nothing is deleted.

use std::collections::{BTreeMap, BTreeSet};

use crate::bank::codec::cmp_utf16;

/// `MemoryTemporalLevel`, in declaration order.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord)]
pub enum Level {
    FifteenMinutes,
    OneHour,
    SixHours,
    TwelveHours,
    Day,
    Week,
}

const LEVELS: [Level; 6] = [
    Level::FifteenMinutes,
    Level::OneHour,
    Level::SixHours,
    Level::TwelveHours,
    Level::Day,
    Level::Week,
];

impl Level {
    pub fn name(self) -> &'static str {
        match self {
            Level::FifteenMinutes => "FifteenMinutes",
            Level::OneHour => "OneHour",
            Level::SixHours => "SixHours",
            Level::TwelveHours => "TwelveHours",
            Level::Day => "Day",
            Level::Week => "Week",
        }
    }

    pub fn duration_millis(self) -> i64 {
        const MINUTE: i64 = 60_000;
        match self {
            Level::FifteenMinutes => 15 * MINUTE,
            Level::OneHour => 60 * MINUTE,
            Level::SixHours => 6 * 60 * MINUTE,
            Level::TwelveHours => 12 * 60 * MINUTE,
            Level::Day => 24 * 60 * MINUTE,
            Level::Week => 7 * 24 * 60 * MINUTE,
        }
    }

    fn max_active(self) -> Option<usize> {
        match self {
            Level::FifteenMinutes => Some(8),
            Level::OneHour => Some(6),
            Level::SixHours => Some(3),
            Level::TwelveHours => Some(2),
            Level::Day => Some(7),
            Level::Week => None,
        }
    }

    fn parent(self) -> Option<Level> {
        match self {
            Level::FifteenMinutes => Some(Level::OneHour),
            Level::OneHour => Some(Level::SixHours),
            Level::SixHours => Some(Level::TwelveHours),
            Level::TwelveHours => Some(Level::Day),
            Level::Day => Some(Level::Week),
            Level::Week => None,
        }
    }
}

/// One bucket: its level, start and the episodes in it.
#[derive(Debug, Clone, PartialEq)]
pub struct Bucket {
    pub level: Level,
    pub start: i64,
    pub episode_ids: Vec<String>,
}

impl Bucket {
    /// `MemoryTemporalBucket.id`.
    pub fn id(&self) -> String {
        format!("{}:{}", self.level.name(), self.start)
    }
}

/// An episode's id and the time the index buckets it by.
pub type Timed = (String, i64);

/// Kotlin `(timestamp / duration) * duration`: division truncates toward zero.
fn align(timestamp: i64, duration: i64) -> i64 {
    (timestamp / duration) * duration
}

/// `MemoryTemporalIndex.build(...).buckets`: by level, then start.
pub fn build(episodes: &[Timed]) -> Vec<Bucket> {
    if episodes.is_empty() {
        return Vec::new();
    }
    // Per level: start -> episode ids in insertion order.
    let mut by_level: Vec<BTreeMap<i64, Vec<String>>> = vec![BTreeMap::new(); LEVELS.len()];
    let mut sorted: Vec<&Timed> = episodes.iter().collect();
    sorted.sort_by(|a, b| a.1.cmp(&b.1).then_with(|| cmp_utf16(&a.0, &b.0)));
    for (id, time) in sorted {
        let start = align(*time, Level::FifteenMinutes.duration_millis());
        by_level[0].entry(start).or_default().push(id.clone());
    }
    for (li, level) in LEVELS.iter().enumerate() {
        let (Some(cap), Some(parent)) = (level.max_active(), level.parent()) else {
            continue;
        };
        if by_level[li].len() <= cap {
            continue;
        }
        // Group once by parent window, oldest parent groups first.
        let mut children_by_parent: BTreeMap<i64, Vec<i64>> = BTreeMap::new();
        for &start in by_level[li].keys() {
            children_by_parent
                .entry(align(start, parent.duration_millis()))
                .or_default()
                .push(start);
        }
        let pi = li + 1;
        for (parent_start, children) in children_by_parent {
            if by_level[li].len() <= cap {
                break;
            }
            let mut rolled: Vec<String> = by_level[pi].remove(&parent_start).unwrap_or_default();
            for child in children {
                if let Some(ids) = by_level[li].remove(&child) {
                    for id in ids {
                        if !rolled.contains(&id) {
                            rolled.push(id);
                        }
                    }
                }
            }
            by_level[pi].insert(parent_start, rolled);
        }
    }
    let mut out = Vec::new();
    for (li, level) in LEVELS.iter().enumerate() {
        for (start, ids) in &by_level[li] {
            let mut seen = BTreeSet::new();
            let ids: Vec<String> = ids
                .iter()
                .filter(|i| seen.insert((*i).clone()))
                .cloned()
                .collect();
            out.push(Bucket {
                level: *level,
                start: *start,
                episode_ids: ids,
            });
        }
    }
    out
}
