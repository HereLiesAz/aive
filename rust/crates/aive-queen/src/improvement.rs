//! The improvement loop: reading a cycle's proposal lines, what the ledger forgets, what the other mechanisms'
//! proposals become in it, what adopting one would change, and what must stay true of the loop itself
//! (docs/architecture/SELF_IMPROVEMENT.md).
//!
//! The app keeps the ledger and its locks, saves roles and hives, and records what was decided.

use serde::{Deserialize, Serialize};

use crate::{read, unknown, write};

mod adoption;
mod apply;
mod ledger;
mod loop_rules;
mod mirrors;

pub(crate) fn call(op: &str, json: &str) -> Result<String, String> {
    match op {
        "limits" => write(&LIMITS),
        "parse" => write(&ledger::parse(&read(json)?)),
        "isMeta" => write(&ledger::meta(&read(json)?)),
        "isExamination" => write(&ledger::is_examination(
            read::<Option<String>>(json)?.as_deref(),
        )),
        "standing" => write(&ledger::standing(&read(json)?)),
        "retain" => write(&ledger::retain(&read(json)?)),
        "backfill" => write(&ledger::backfill(&read(json)?)),
        "roleHistory" => write(&mirrors::role_history(&read(json)?)),
        "habits" => write(&mirrors::habits(&read(json)?)),
        "plan" => write(&apply::plan(&read(json)?)),
        "canRevert" => write(&apply::can_revert(&read(json)?)),
        "adoptedChars" => write(&apply::adopted_chars(&read::<String>(json)?)),
        "adoptionViolations" => write(&loop_rules::adoption_violations(read(json)?)),
        "loopViolations" => write(&loop_rules::violations(&read(json)?)),
        "startRefusal" => write(&loop_rules::start_refusal(&read(json)?)),
        "loopText" => write(&loop_rules::text()),
        "describe" => write(&loop_rules::describe(&read(json)?)),
        "adoptRoute" => write(&adoption::route(&read(json)?)),
        "habitRemoval" => write(&adoption::habit_removal(&read(json)?)),
        "canRetire" => write(&adoption::can_retire(&read(json)?)),
        _ => Err(unknown(op)),
    }
}

/// The hive that is the loop.
const HIVE_ID: &str = "suite-self-improvement";

/// The schedule that starts it.
const SCHEDULE_ID: &str = "schedule-suite-self-improvement";

/// The step whose text is a cycle's proposals.
const FINAL_STEP: &str = "refine";

/// The Nanny's role id.
const NANNY_ROLE: &str = "hall-monitor";

/// How a field that needs a pipe of its own is written, so it cannot move the fields after it.
const ESCAPING: &str = "Fields are separated by space, pipe, space, and a line has exactly seven. If a field's own text needs a pipe, write it as \\| . The new text is at most 1200 characters; a line with a longer one is not read.";

/// The fewest UTF-16 units a `META-NO-CHANGE` reason has to carry to count as an examination of the loop.
const MIN_NO_CHANGE_CHARS: usize = 60;

/// The longest new text a proposal line may carry. A longer one is applied whole or not at all, so it is not read.
const MAX_NEW_TEXT: usize = 1_200;

/// The longest the loop may go without examining itself.
const MAX_GAP_MILLIS: i64 = 21 * 24 * 3_600_000;

/// The most proposals the ledger keeps, the queen's rows and the adopted ones aside.
const MAX_PROPOSALS: usize = 500;

/// The most of the queen's rows the ledger keeps.
const MAX_QUEEN_PROPOSALS: usize = 100;

/// The most finished cycles read back from history in one go.
const MAX_BACKFILL: usize = 10;

/// What an adopted addition to a role's instructions starts with.
const ADOPTED_MARK: &str = "Adopted improvement:";

/// The most UTF-16 units adopted improvements may add to one role's instructions in total.
const MAX_ADOPTED_CHARS: usize = 4_000;

/// The fixed numbers and marks the app also reads.
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct Limits {
    min_no_change_chars: usize,
    max_new_text: usize,
    max_gap_millis: i64,
    max_proposals: usize,
    max_queen_proposals: usize,
    max_backfill: usize,
    adopted_mark: &'static str,
    max_adopted_chars: usize,
    escaping: &'static str,
    /// The statuses a proposal may be adopted from: undecided, or turned down or put back before.
    adoptable: [&'static str; 3],
}

const LIMITS: Limits = Limits {
    min_no_change_chars: MIN_NO_CHANGE_CHARS,
    max_new_text: MAX_NEW_TEXT,
    max_gap_millis: MAX_GAP_MILLIS,
    max_proposals: MAX_PROPOSALS,
    max_queen_proposals: MAX_QUEEN_PROPOSALS,
    max_backfill: MAX_BACKFILL,
    adopted_mark: ADOPTED_MARK,
    max_adopted_chars: MAX_ADOPTED_CHARS,
    escaping: ESCAPING,
    adoptable: ["Proposed", "Dismissed", "Reverted"],
};

/// An id as the app writes it.
#[derive(Deserialize)]
struct Id {
    value: String,
}

/// A proposal newly made here, in the app's names; what it does not carry takes the app's default.
#[derive(Serialize, Debug, PartialEq)]
#[serde(rename_all = "camelCase")]
struct NewProposal {
    id: String,
    cycle_run_id: String,
    kind: &'static str,
    target: String,
    summary: String,
    new_text: String,
    expected_effect: String,
    undo: String,
    /// Whether it is about the loop itself.
    meta: bool,
    created_at_epoch_millis: i64,
    source: &'static str,
    source_ref: Option<String>,
    evidence: String,
}

/// The length of `text` as the app counts it.
fn units(text: &str) -> usize {
    text.encode_utf16().count()
}
