//! The score ledger (docs/architecture/REWARD_LEARNING.md): what goes into it and how the queen is shown it
//! (`lines`, `run`), what each outcome is worth and how that is tuned (`values`), the ledger's own rules (`ledger`)
//! and the app's record of which choices worked (`choices`).
//!
//! Every line comes from something an agent cannot write itself: the keeper's taps, the engine's own record of a step,
//! a test or CI step, and reported spend. Lines are only appended; one later proved wrong gets another that names it
//! (`correctsId`), so the score a swarm is given when it ends is its first and not its last. The queen is scored for
//! runs she planned; the app's choice records cover every run. Nothing here ranks, gates or hides anything.
//!
//! The app keeps the ledger and its lock. Lengths are counted in UTF-16 units.

pub(crate) mod choices;
mod ledger;
mod lines;
mod run;
mod values;

pub(crate) use choices::role_in;
pub(crate) use lines::{judged_poor, verdict_on, word, Verdict};

use serde::{Deserialize, Serialize};

use crate::unknown;

/// Where a score line came from.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
pub(crate) enum Area {
    Plan,
    WorkerChoice,
    AntagonistPlea,
    Suggestion,
    RunEnd,
}

/// The signal a score line was read from.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub(crate) enum Signal {
    PlanDecision,
    TaskOutcome,
    AntagonistRulingOutcome,
    SuggestionDecision,
    KeeperVerdict,
    RunOutcome,
    Correction,
}

/// One append-only score line: every field the app keeps of it, so a line made here is whole.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Entry {
    pub(crate) id: String,
    pub(crate) run_id: String,
    pub(crate) area: Area,
    pub(crate) signal: Signal,
    /// Signed points; negative values penalise.
    pub(crate) points: i64,
    pub(crate) at_epoch_millis: i64,
    /// The choice this score belongs to.
    pub(crate) choice_ref: String,
    pub(crate) reason: String,
    /// The earlier line this one adjusts.
    #[serde(default)]
    pub(crate) corrects_id: Option<String>,
    #[serde(default)]
    pub(crate) worker_ref: Option<String>,
    /// What makes this line one of a kind.
    #[serde(default)]
    pub(crate) key: Option<String>,
    #[serde(default)]
    pub(crate) values_version: i64,
    #[serde(default)]
    pub(crate) finished: Option<bool>,
    #[serde(default)]
    pub(crate) retries: Option<i64>,
    /// On the keeper's verdict line: whether they approved the result.
    #[serde(default)]
    pub(crate) approved: Option<bool>,
}

impl Entry {
    /// A line with no id yet and nothing beyond what every line says.
    pub(crate) fn new(
        run_id: &str,
        area: Area,
        signal: Signal,
        points: i64,
        at_epoch_millis: i64,
        choice_ref: &str,
        reason: String,
    ) -> Self {
        Self {
            id: String::new(),
            run_id: run_id.to_owned(),
            area,
            signal,
            points,
            at_epoch_millis,
            choice_ref: choice_ref.to_owned(),
            reason,
            corrects_id: None,
            worker_ref: None,
            key: None,
            values_version: 0,
            finished: None,
            retries: None,
            approved: None,
        }
    }
}

/// One choice's outcome, for the app's side of reward learning.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Choice {
    pub(crate) choice_key: String,
    pub(crate) run_id: String,
    pub(crate) task_id: String,
    pub(crate) succeeded: bool,
    #[serde(default)]
    pub(crate) retries: i64,
    #[serde(default)]
    pub(crate) cost_usd: Option<f64>,
    pub(crate) at_epoch_millis: i64,
    /// This step's earlier successes in the run no longer stand.
    #[serde(default)]
    pub(crate) withdraws: bool,
    /// False for a finish only the agent reports.
    #[serde(default = "yes")]
    pub(crate) checked: bool,
}

fn yes() -> bool {
    true
}

/// What the rules read of the app's stored ledger.
#[derive(Debug, Clone, Default, Deserialize)]
pub(crate) struct State {
    #[serde(default)]
    pub(crate) scores: Vec<Entry>,
    #[serde(default)]
    pub(crate) choices: Vec<Choice>,
    #[serde(default)]
    pub(crate) epochs: Vec<values::Epoch>,
}

/// What one look adds; the app's store gives the lines their ids.
#[derive(Debug, Clone, Default, Serialize)]
pub(crate) struct Batch {
    pub(crate) scores: Vec<Entry>,
    pub(crate) choices: Vec<Choice>,
    pub(crate) epoch: Option<values::Epoch>,
}

/// The first `max` UTF-16 units of `text`; half of a character the cut would split becomes the replacement character.
pub(crate) fn cut(text: &str, max: usize) -> String {
    let mut used = 0;
    let mut out = String::new();
    for c in text.chars() {
        if used + c.len_utf16() > max {
            if used < max {
                out.push('\u{FFFD}');
            }
            break;
        }
        used += c.len_utf16();
        out.push(c);
    }
    out
}

pub(crate) fn call(op: &str, json: &str) -> Result<String, String> {
    values::call(op, json)
        .or_else(|| lines::call(op, json))
        .or_else(|| run::call(op, json))
        .or_else(|| ledger::call(op, json))
        .or_else(|| choices::call(op, json))
        .unwrap_or_else(|| Err(unknown(op)))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_cut_counts_utf16_units_and_replaces_half_a_character() {
        assert_eq!(cut("abc", 2), "ab");
        assert_eq!(cut("abc", 5), "abc");
        assert_eq!(cut("a😀b", 2), "a\u{FFFD}");
        assert_eq!(cut("a😀b", 3), "a😀");
    }

    #[test]
    fn an_unknown_scoring_operation_is_refused_by_name() {
        assert!(call("nothing", "null").is_err());
    }
}
