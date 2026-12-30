//! The collective's records as she reads them: what the evidence ledger shows and hands on, what anchors a ruling, who
//! is asked for advice, what a later turn is told of a conversation, how observed specialist outcomes are counted, the
//! new wording of a step and what the disputes' endings suggest.
//!
//! The app keeps the stores, redacts what it sends and applies what comes back. Lengths are counted in UTF-16 units, as
//! the app counts them.

use std::borrow::Cow;
use std::cmp::Ordering;
use std::collections::HashMap;

use aive_memory::recall::embedder::BuiltInTextEmbedder;
use serde::de::DeserializeOwned;
use serde::Serialize;

use crate::{read, unknown, write};

mod anchors;
mod conversation;
mod decision;
mod ledger;
mod profiles;
mod specialists;
mod wording;

/// Runs one evidence operation on `json`.
pub(crate) fn call(op: &str, json: &str) -> Result<String, String> {
    match op {
        "kept" => answer(json, ledger::kept),
        "reconsider" => answer(json, ledger::reconsider),
        "linked" => answer(json, ledger::linked),
        "linkedText" => answer(json, ledger::linked_text),
        "delivered" => answer(json, ledger::delivered),
        "review" => answer(json, ledger::review),
        "peerKind" => answer(json, ledger::peer_kind),
        "researchKinds" => answer(json, ledger::research_kinds),
        "peerOverflow" => answer(json, ledger::peer_overflow),
        "links" => answer(json, ledger::links),
        "stage" => answer(json, ledger::stage),
        "receipts" => answer(json, ledger::receipts),
        "anchors" => answer(json, anchors::check),
        "candidates" => answer(json, specialists::candidates),
        "specialists" => answer(json, specialists::select),
        "context" => answer(json, conversation::context),
        "history" => answer(json, conversation::history),
        "due" => answer(json, conversation::due),
        "managedBound" => answer(json, profiles::bound),
        "callOutcome" => answer(json, profiles::observed),
        "relationship" => answer(json, profiles::relationship),
        "skill" => answer(json, profiles::skill),
        "provisioned" => answer(json, profiles::provisioned),
        "restricted" => answer(json, profiles::restricted),
        "skillKind" => answer(json, profiles::skill_kind),
        "skillCount" => answer(json, profiles::skill_count),
        "checkpoint" => answer(json, wording::checkpoint),
        "wordingPrompt" => answer(json, wording::prompt),
        "wordings" => answer(json, wording::parse),
        "wordingCandidates" => answer(json, wording::candidates),
        "ending" => answer(json, decision::ending),
        "proposal" => answer(json, decision::proposal),
        _ => Err(unknown(op)),
    }
}

/// Reads the call as what `rule` takes and writes what it gives.
fn answer<I: DeserializeOwned, O: Serialize>(
    json: &str,
    rule: impl FnOnce(I) -> O,
) -> Result<String, String> {
    write(&rule(read(json)?))
}

/// Whether the app's JVM counts `c` as white space: not U+0085, but the separators U+001C to U+001F.
fn space(c: char) -> bool {
    matches!(c, '\u{1C}'..='\u{1F}') || (c.is_whitespace() && c != '\u{85}')
}

/// `text` without the white space at its ends, as the app trims it.
pub(crate) fn trim(text: &str) -> &str {
    text.trim_matches(space)
}

/// Whether `text` is nothing but white space.
pub(crate) fn blank(text: &str) -> bool {
    text.chars().all(space)
}

/// The length of `text` as the app counts it.
fn units(text: &str) -> usize {
    text.encode_utf16().count()
}

/// The first `max` UTF-16 units of `text`. A character the cut would split leaves U+FFFD in the half that was kept, as
/// the boundary would have made of it.
pub(crate) fn take(text: &str, max: usize) -> Cow<'_, str> {
    let mut used = 0;
    for (at, c) in text.char_indices() {
        if used + c.len_utf16() > max {
            return if used < max {
                Cow::Owned(format!("{}\u{FFFD}", &text[..at]))
            } else {
                Cow::Borrowed(&text[..at])
            };
        }
        used += c.len_utf16();
    }
    Cow::Borrowed(text)
}

/// The last `max` UTF-16 units of `text`, a split character mended as by [`take`].
pub(crate) fn take_last(text: &str, max: usize) -> Cow<'_, str> {
    let mut used = 0;
    for (at, c) in text.char_indices().rev() {
        if used + c.len_utf16() > max {
            let rest = &text[at + c.len_utf8()..];
            return if used < max {
                Cow::Owned(format!("\u{FFFD}{rest}"))
            } else {
                Cow::Borrowed(rest)
            };
        }
        used += c.len_utf16();
    }
    Cow::Borrowed(text)
}

/// The order the app sorts strings in: by UTF-16 unit.
pub(crate) fn utf16_cmp(a: &str, b: &str) -> Ordering {
    a.encode_utf16().cmp(b.encode_utf16())
}

/// The dot product of two vectors of one space, in single precision and in order.
fn dot(a: &[f32], b: &[f32]) -> f32 {
    let mut sum = 0f32;
    for (x, y) in a.iter().zip(b) {
        sum += x * y;
    }
    sum
}

/// How near a text is to one task, by the built-in embedder the app's routing uses; 0 for everything when the task is
/// blank.
struct Relevance {
    embedder: BuiltInTextEmbedder,
    task: Option<Vec<f32>>,
    scores: HashMap<String, f32>,
}

impl Relevance {
    /// Ranking against `task`.
    fn to(task: &str) -> Self {
        let embedder = BuiltInTextEmbedder::new(256);
        let task = (!blank(task)).then(|| embedder.embed_one(task));
        Self {
            embedder,
            task,
            scores: HashMap::new(),
        }
    }

    /// The similarity of `text` to the task.
    fn score(&mut self, text: &str) -> f32 {
        let Some(task) = &self.task else { return 0.0 };
        if blank(text) {
            return 0.0;
        }
        if let Some(score) = self.scores.get(text) {
            return *score;
        }
        let score = dot(task, &self.embedder.embed_one(text));
        self.scores.insert(text.to_owned(), score);
        score
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn cuts_count_utf16_units_and_mend_a_split_character() {
        assert_eq!(take("ab😀cd", 4), "ab😀");
        assert_eq!(take("ab😀cd", 3), "ab\u{FFFD}");
        assert_eq!(take("ab", 9), "ab");
        assert_eq!(take_last("ab😀cd", 4), "😀cd");
        assert_eq!(take_last("ab😀cd", 3), "\u{FFFD}cd");
        assert_eq!(take_last("abc", 0), "");
        assert_eq!(trim("\u{1C} a \u{85}"), "a \u{85}");
    }

    #[test]
    fn a_blank_task_ranks_nothing() {
        assert_eq!(Relevance::to("  ").score("database indexing"), 0.0);
        let mut relevance = Relevance::to("database indexing");
        assert!(relevance.score("database indexing") > relevance.score("garden flowers"));
    }
}
