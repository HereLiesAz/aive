//! Habits and the macro maker, ported from Kotlin (`memory/procedural/` and the macro code, the parity
//! oracle until this replaces it). Pure logic over plain structs: nothing here performs I/O except
//! [`store`], which is the procedure store (SQLite, the schema Kotlin's `Procedure.sq` defines).
//!
//! Rulings the code keeps (docs/architecture/HABITS_AS_MEMORY.md, sections 9 and 10): a text habit
//! replays with no approval; an effect habit needs continued-use approval through the gates that already
//! exist; a decline restarts the count and never disqualifies for good; an executable body stays in the
//! sidecar and memory holds only its address; the runs of one action fold into its habit, which keeps their counts and the
//! values that varied ([`fold`]).

/// A regex compiled once, matching a whole string (Kotlin's `Regex.matches`). Patterns are the `regex` crate's own: `\s`, `\d`,
/// `\w` and `\b` are Unicode, `.` and `^`/`$` follow the crate (an `(?R)` flag where CRLF lines are read).
macro_rules! full {
    ($p:expr) => {{
        static C: ::std::sync::OnceLock<::regex::Regex> = ::std::sync::OnceLock::new();
        C.get_or_init(|| {
            ::regex::Regex::new(&format!("\\A(?:{})\\z", $p)).expect("pattern compiles")
        })
    }};
}

/// A regex compiled once, for searching (Kotlin's `Regex.find`, `containsMatchIn`).
macro_rules! find {
    ($p:expr) => {{
        static C: ::std::sync::OnceLock<::regex::Regex> = ::std::sync::OnceLock::new();
        C.get_or_init(|| ::regex::Regex::new($p).expect("pattern compiles"))
    }};
}

/// Whether `re` matches.
fn hit(re: &regex::Regex, text: &str) -> bool {
    re.is_match(text)
}

/// Group `n` of a match, or the empty string when it did not take part.
fn cap<'a>(caps: &regex::Captures<'a>, n: usize) -> &'a str {
    caps.get(n).map_or("", |m| m.as_str())
}

/// `items` by `key`: groups in the order their keys first appear, each group in the items' order.
fn group_by<K: Eq + std::hash::Hash, T>(
    items: impl IntoIterator<Item = T>,
    key: impl Fn(&T) -> K,
) -> Vec<(K, Vec<T>)> {
    let mut groups: indexmap::IndexMap<K, Vec<T>> = indexmap::IndexMap::new();
    for item in items {
        groups.entry(key(&item)).or_default().push(item);
    }
    groups.into_iter().collect()
}

pub mod action;
pub mod archives;
pub mod caution;
pub mod codex;
pub mod cues;
pub mod decisions;
pub mod executor;
pub mod fold;
pub mod formation;
pub mod invalid;
pub mod invocation;
pub mod json;
pub mod ledger;
pub mod log;
pub mod macros;
pub mod observers;
pub mod offers;
pub mod redact;
pub mod redactor;
pub mod replay;
pub mod sequences;
pub mod store;
pub mod trace;

#[cfg(test)]
mod testkit;
