//! Time on a memory (`MemoryTimeRange.kt`) and valid time (`MemoryValidTime.kt`).
//!
//! A raw memory keeps its exact time: its earliest source episode's, else its record time. A date in the text is what the text is
//! about, not when it was said. A consolidated version carries the range over all its contributors, and ranges only widen.
//! A memory is valid from its `validFrom` on.

use std::collections::{HashMap, HashSet};

use super::model::{Bank, Episode, Node};

pub const MEMORY_TIME_FROM: &str = "timeFrom";
pub const MEMORY_TIME_TO: &str = "timeTo";
pub const MEMORY_OCCURRENCES: &str = "occurrences";

/// `MemoryTimeRange.exactTime`: the earliest source episode's time, else the record time.
pub fn exact_time(bank: &Bank, node: &Node) -> i64 {
    let episodes: HashMap<&str, &Episode> =
        bank.episodes.iter().map(|e| (e.id.as_str(), e)).collect();
    node.source_episode_ids
        .iter()
        .filter_map(|id| episodes.get(id.as_str()))
        .map(|e| e.created_at)
        .min()
        .unwrap_or(node.created_at)
}

/// `MemoryTimeRange.of`: the node's `[from, to]`.
pub fn time_range_of(bank: &Bank, node: &Node) -> (i64, i64) {
    let from = node
        .metadata
        .get(MEMORY_TIME_FROM)
        .and_then(|v| v.parse::<i64>().ok());
    let to = node
        .metadata
        .get(MEMORY_TIME_TO)
        .and_then(|v| v.parse::<i64>().ok());
    if let (Some(from), Some(to)) = (from, to) {
        return (from, to);
    }
    let exact = exact_time(bank, node);
    (exact, exact)
}

/// `MemoryTimeRange.metadataFor`: the union of the contributors' ranges, as version metadata (empty when none is in the bank).
pub fn time_range_metadata(bank: &Bank, contributors: &[String]) -> Vec<(String, String)> {
    let ids: HashSet<&str> = contributors.iter().map(String::as_str).collect();
    let ranges: Vec<(i64, i64)> = bank
        .nodes
        .iter()
        .filter(|n| ids.contains(n.id.as_str()))
        .map(|n| time_range_of(bank, n))
        .collect();
    if ranges.is_empty() {
        return Vec::new();
    }
    vec![
        (
            MEMORY_TIME_FROM.to_string(),
            ranges.iter().map(|r| r.0).min().unwrap().to_string(),
        ),
        (
            MEMORY_TIME_TO.to_string(),
            ranges.iter().map(|r| r.1).max().unwrap().to_string(),
        ),
    ]
}

/// `MemoryTimeRange.occurrences`: distinct source episodes (deliberations excluded) over the contributors.
pub fn occurrences(bank: &Bank, contributors: &[String]) -> usize {
    let ids: HashSet<&str> = contributors.iter().map(String::as_str).collect();
    let deliberations: HashSet<&str> = bank
        .episodes
        .iter()
        .filter(|e| e.has_deliberation)
        .map(|e| e.id.as_str())
        .collect();
    bank.nodes
        .iter()
        .filter(|n| ids.contains(n.id.as_str()))
        .flat_map(|n| n.source_episode_ids.iter())
        .filter(|e| !deliberations.contains(e.as_str()))
        .collect::<HashSet<_>>()
        .len()
}

/// `MemoryValidTime.versionValidFrom`: a version restating `sources` holds once every one of them does, the latest of their
/// valid-from times, or `None` when none of them is in the bank.
pub fn version_valid_from(bank: &Bank, sources: &[String]) -> Option<i64> {
    let ids: HashSet<&str> = sources.iter().map(String::as_str).collect();
    bank.nodes
        .iter()
        .filter(|n| ids.contains(n.id.as_str()))
        .map(|n| n.valid_from)
        .max()
}
