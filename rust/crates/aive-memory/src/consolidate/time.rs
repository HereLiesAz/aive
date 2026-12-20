//! Time on a memory (`MemoryTimeRange.kt`) and valid time (`MemoryValidTime.kt`).
//!
//! A raw memory keeps its exact time: the date its text states (ISO yyyy-mm-dd), else its earliest source episode's time,
//! else its record time. A consolidated version carries the range over all its contributors, and ranges only widen.
//! A memory is valid over `[validFrom, validUntil)`; nodes are add-only, so the end is read from the `Supersedes` edges into it.

use std::collections::{HashMap, HashSet};

use super::model::{Bank, Episode, Node, Relation};

pub const MEMORY_TIME_FROM: &str = "timeFrom";
pub const MEMORY_TIME_TO: &str = "timeTo";
pub const MEMORY_OCCURRENCES: &str = "occurrences";
/// `Supersedes` edge metadata: when the superseded memory stopped being valid (epoch millis).
pub const MEMORY_VALID_UNTIL: &str = "validUntil";

const DAY_MILLIS: i64 = 86_400_000;

/// Howard Hinnant's `days_from_civil` (proleptic Gregorian).
fn days_from_civil(year: i32, month: i32, day: i32) -> i64 {
    let y = i64::from(if month <= 2 { year - 1 } else { year });
    let era = y.div_euclid(400);
    let yoe = y - era * 400;
    let mp = i64::from((month + 9) % 12);
    let doy = (153 * mp + 2) / 5 + i64::from(day) - 1;
    let doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
    era * 146_097 + doe - 719_468
}

/// The first `\b((?:19|20)\d\d)-(0[1-9]|1[0-2])-(0[1-9]|[12]\d|3[01])\b` in `text`, as (year, month, day).
fn stated_date(text: &str) -> Option<(i32, i32, i32)> {
    let c: Vec<char> = text.chars().collect();
    let word = |ch: char| ch.is_ascii_alphanumeric() || ch == '_';
    let digit = |i: usize| c.get(i).is_some_and(char::is_ascii_digit);
    let num =
        |i: usize, n: usize| -> i32 { c[i..i + n].iter().collect::<String>().parse().unwrap() };
    'start: for i in 0..c.len() {
        if i > 0 && word(c[i - 1]) {
            continue;
        }
        if i + 10 > c.len()
            || !((c[i] == '1' && c[i + 1] == '9') || (c[i] == '2' && c[i + 1] == '0'))
        {
            continue;
        }
        if !(digit(i + 2)
            && digit(i + 3)
            && c[i + 4] == '-'
            && digit(i + 5)
            && digit(i + 6)
            && c[i + 7] == '-'
            && digit(i + 8)
            && digit(i + 9))
        {
            continue;
        }
        if i + 10 < c.len() && word(c[i + 10]) {
            continue 'start;
        }
        let (year, month, day) = (num(i, 4), num(i + 5, 2), num(i + 8, 2));
        if (1..=12).contains(&month) && (1..=31).contains(&day) {
            return Some((year, month, day));
        }
    }
    None
}

/// `MemoryTimeRange.exactTime`.
pub fn exact_time(bank: &Bank, node: &Node) -> i64 {
    if let Some((y, m, d)) = stated_date(&node.text) {
        return days_from_civil(y, m, d) * DAY_MILLIS;
    }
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

/// `MemoryValidTime.validUntilByNode`: the end of each superseded memory's valid time (the earliest, if superseded more than once).
pub fn valid_until_by_node(bank: &Bank) -> HashMap<String, i64> {
    let nodes: HashMap<&str, &Node> = bank.nodes.iter().map(|n| (n.id.as_str(), n)).collect();
    let mut result: HashMap<String, i64> = HashMap::new();
    for edge in bank
        .edges
        .iter()
        .filter(|e| e.relation == Relation::Supersedes)
    {
        let Some(target) = nodes.get(edge.to.as_str()) else {
            continue;
        };
        let end = edge
            .metadata
            .get(MEMORY_VALID_UNTIL)
            .and_then(|v| v.parse::<i64>().ok())
            .or_else(|| nodes.get(edge.from.as_str()).map(|n| n.valid_from))
            .unwrap_or(edge.created_at);
        // Never before it began: an interval is at worst empty.
        let clamped = end.max(target.valid_from);
        let slot = result.entry(edge.to.clone()).or_insert(clamped);
        *slot = (*slot).min(clamped);
    }
    result
}
