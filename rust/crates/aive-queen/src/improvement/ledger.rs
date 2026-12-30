//! The ledger's rules: the proposal lines of a cycle's last step, what counts as the loop having examined itself,
//! what a full ledger forgets and which finished cycles are read back from history. No model.

use std::cmp::Reverse;
use std::collections::HashSet;
use std::sync::LazyLock;

use regex::Regex;
use serde::{Deserialize, Serialize};

use super::{
    units, NewProposal, HIVE_ID, MAX_BACKFILL, MAX_GAP_MILLIS, MAX_NEW_TEXT, MAX_QUEEN_PROPOSALS,
    MIN_NO_CHANGE_CHARS, NANNY_ROLE, SCHEDULE_ID,
};
use crate::nanny::{blank, lines, take, trim};

/// What a proposal line starts with.
pub(super) const LINE_PREFIX: &str = "IMPROVEMENT";

/// What the line that says the loop needs no change starts with.
pub(super) const NO_CHANGE_PREFIX: &str = "META-NO-CHANGE";

/// A proposal line has exactly this many fields: the word IMPROVEMENT, then the six of the loop's grammar.
const FIELDS: usize = 7;

const SUMMARY_CHARS: usize = 200;
const TEXT_CHARS: usize = 1_200;
const FIELD_CHARS: usize = 300;

/// The app's kinds of proposal, by name and by the label a proposal line writes.
const KINDS: [(&str, &str); 9] = [
    ("RoleInstruction", "role-instruction"),
    ("HiveStep", "hive-step"),
    ("Schedule", "schedule"),
    ("LoopDefinition", "loop-definition"),
    ("EvidenceRule", "evidence-rule"),
    ("HabitTask", "habit-task"),
    ("TaskTemplate", "task-template"),
    ("DecisionRule", "decision-rule"),
    ("Other", "other"),
];

/// The kind a line's label names; `Other` for one the app does not know.
fn kind_of(text: &str) -> &'static str {
    let label = trim(text).to_lowercase();
    KINDS
        .iter()
        .find(|(_, known)| *known == label)
        .map_or("Other", |(name, _)| name)
}

/// Whether `target` is one of the loop's own parts: its hive (or a step of it), its schedule or the Nanny's role.
fn own(target: &str) -> bool {
    let own = [HIVE_ID, SCHEDULE_ID, NANNY_ROLE];
    let head = target.split('/').next().unwrap_or(target);
    own.contains(&head) || own.contains(&target)
}

/// About the loop: by kind or by target, and never by how the proposal is worded.
pub(super) fn is_meta(kind: &str, target: &str) -> bool {
    kind == "LoopDefinition" || kind == "EvidenceRule" || own(target)
}

/// A kind and target asked about.
#[derive(Deserialize)]
pub(super) struct Aim {
    kind: String,
    target: String,
}

/// [`is_meta`], asked from the app.
pub(super) fn meta(aim: &Aim) -> bool {
    is_meta(&aim.kind, &aim.target)
}

/// A cycle's last step, to be read.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Text {
    text: String,
    cycle_run_id: String,
    now_epoch_millis: i64,
}

/// What was read.
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Parsed {
    proposals: Vec<NewProposal>,
    meta_no_change: Option<String>,
    malformed: usize,
}

/// Agent text is untrusted: bounded, with control characters dropped.
fn clean(text: &str, max: usize) -> String {
    let kept: String = text
        .chars()
        .filter(|&c| c == '\n' || c == '\t' || !c.is_control())
        .collect();
    take(trim(&kept), max)
}

/// The fields of a proposal line. They are separated by space, pipe, space; a pipe that belongs to a field's text is
/// written `\|` (as the loop's grammar tells the writer), so it cannot shift the fields after it. A line with more or
/// fewer separators than the grammar has comes back with the wrong number of fields and is counted as malformed,
/// never read with its fields moved.
fn fields(line: &str) -> Vec<String> {
    line.split(" | ")
        .map(|field| trim(&field.replace("\\|", "|")).to_owned())
        .collect()
}

/// The proposal lines of a cycle's last step, read into records.
pub(super) fn parse(ask: &Text) -> Parsed {
    let mut proposals = Vec::new();
    let mut no_change = None;
    let mut malformed = 0;
    for raw in lines(&ask.text) {
        let line = trim(&raw);
        if line.starts_with(NO_CHANGE_PREFIX) {
            let reason = trim(line.split_once('|').map_or("", |(_, after)| after));
            if reason.is_empty() {
                malformed += 1;
            } else {
                no_change = Some(clean(reason, TEXT_CHARS));
            }
        } else if line.starts_with(LINE_PREFIX) {
            let parts = fields(line);
            if parts.len() != FIELDS || blank(&parts[3]) || blank(&parts[5]) {
                malformed += 1;
                continue;
            }
            // The new text replaces or extends what is there, so a cut one would be applied as if it were whole.
            let written = if parts[4] == "-" { "" } else { &parts[4] };
            let new_text = clean(written, usize::MAX);
            if units(&new_text) > MAX_NEW_TEXT {
                malformed += 1;
                continue;
            }
            let kind = kind_of(&parts[1]);
            let target = clean(&parts[2], FIELD_CHARS);
            let meta = is_meta(kind, &target);
            proposals.push(NewProposal {
                id: format!("{}-{}", ask.cycle_run_id, proposals.len() + 1),
                cycle_run_id: ask.cycle_run_id.clone(),
                kind,
                target,
                summary: clean(&parts[3], SUMMARY_CHARS),
                new_text,
                expected_effect: clean(&parts[5], FIELD_CHARS),
                undo: clean(&parts[6], FIELD_CHARS),
                meta,
                created_at_epoch_millis: ask.now_epoch_millis,
                source: "Loop",
                source_ref: None,
                evidence: String::new(),
            });
        }
    }
    Parsed {
        proposals,
        meta_no_change: no_change,
        malformed,
    }
}

/// One decimal digit of any script.
static DECIMAL: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"\p{Nd}").expect("the digit pattern is fixed and valid"));

/// Whether `c` is a digit as the app counts them: a decimal digit that fits one UTF-16 unit.
pub(super) fn decimal(c: char) -> bool {
    c <= '\u{FFFF}' && DECIMAL.is_match(c.encode_utf8(&mut [0; 4]))
}

/// What a `META-NO-CHANGE` line has to carry to count as the loop having examined itself (SELF_IMPROVEMENT.md §4,
/// point 2). The reason is a model's word, so the check is only that it is more than a gesture: a sentence's worth of
/// text that cites at least one number from the evidence it was given.
pub(crate) fn is_examination(reason: Option<&str>) -> bool {
    let text = trim(reason.unwrap_or_default());
    units(text) >= MIN_NO_CHANGE_CHARS && text.chars().any(decimal)
}

/// A finished cycle, as far as the obligation to examine the loop reads it.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Cycle {
    at_epoch_millis: i64,
    meta_proposals: i64,
    meta_no_change: Option<String>,
}

impl Cycle {
    /// A cycle examined the loop when it proposed a change to it or said, with evidence, that none was needed.
    fn examined(&self) -> bool {
        self.meta_proposals > 0 || is_examination(self.meta_no_change.as_deref())
    }
}

/// The cycles on record and the time.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Obligation {
    cycles: Vec<Cycle>,
    now: i64,
    max_gap_millis: Option<i64>,
}

/// Where the loop stands with its obligation to examine itself (SELF_IMPROVEMENT.md §4, point 2).
pub(super) fn standing(ask: &Obligation) -> &'static str {
    // The first of the latest, as the app picks one.
    let Some(last) = ask.cycles.iter().reduce(|best, cycle| {
        if cycle.at_epoch_millis > best.at_epoch_millis {
            cycle
        } else {
            best
        }
    }) else {
        return "NeverRan";
    };
    if !last.examined() {
        return "LastCycleSkippedItself";
    }
    let examined = ask
        .cycles
        .iter()
        .filter(|cycle| cycle.examined())
        .map(|cycle| cycle.at_epoch_millis)
        .max()
        .unwrap_or(last.at_epoch_millis);
    if ask.now.wrapping_sub(examined) > ask.max_gap_millis.unwrap_or(MAX_GAP_MILLIS) {
        "Overdue"
    } else {
        "Examined"
    }
}

/// One proposal, as far as retention reads it.
#[derive(Deserialize)]
pub(super) struct Held {
    source: String,
    status: String,
    /// The place of the first proposal equal to this one in every field: equal ones are forgotten together.
    same: usize,
}

/// The ledger's proposals, oldest first, and its cap for the sources other than the queen.
#[derive(Deserialize)]
pub(super) struct Retention {
    rows: Vec<Held>,
    max: i64,
}

/// The order in which statuses are forgotten; an adopted proposal is never in it.
const DROP_ORDER: [&str; 4] = ["Dismissed", "Superseded", "Reverted", "Proposed"];

/// The places of the proposals a full ledger keeps. An adopted proposal is never forgotten: it holds the text it
/// replaced, which is all that lets the keeper revert it. Settled and dismissed ones go first, oldest first, then
/// ones still waiting; so the cap may be exceeded by adopted ones, never by anything else. The queen's rows keep their
/// own budget, oldest first, and never count against the cap.
pub(super) fn retain(ask: &Retention) -> Vec<usize> {
    let queen = |row: &Held| row.source == "Queen";
    let mut surplus = ask
        .rows
        .iter()
        .filter(|row| queen(row))
        .count()
        .saturating_sub(MAX_QUEEN_PROPOSALS);
    let mut kept = Vec::with_capacity(ask.rows.len());
    for (place, row) in ask.rows.iter().enumerate() {
        if queen(row) && surplus > 0 {
            surplus -= 1;
        } else {
            kept.push(place);
        }
    }
    let others: Vec<&Held> = kept
        .iter()
        .map(|&place| &ask.rows[place])
        .filter(|row| !queen(row))
        .collect();
    let mut excess = others.len() as i64 - ask.max;
    if excess <= 0 {
        return kept;
    }
    let mut dropped = HashSet::new();
    for status in DROP_ORDER {
        for row in &others {
            if excess <= 0 {
                break;
            }
            if row.status == status && dropped.insert(row.same) {
                excess -= 1;
            }
        }
    }
    kept.retain(|&place| !dropped.contains(&ask.rows[place].same));
    kept
}

/// One run of the history, as far as reading cycles back needs it.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct PastRun {
    /// The hive it ran.
    hive: String,
    status: String,
    at_epoch_millis: i64,
    /// Whether its last step left stored text.
    written: bool,
    /// Whether the ledger has read it.
    ingested: bool,
}

/// The history.
#[derive(Deserialize)]
pub(super) struct History {
    runs: Vec<PastRun>,
}

/// The places of the finished cycles to read back, oldest first: the newest few the ledger has not seen. One whose last
/// step left no stored text is skipped, not recorded as a cycle that proposed nothing.
pub(super) fn backfill(ask: &History) -> Vec<usize> {
    let mut found: Vec<usize> = (0..ask.runs.len())
        .filter(|&i| {
            let run = &ask.runs[i];
            run.hive == HIVE_ID && run.status == "Completed" && !run.ingested && run.written
        })
        .collect();
    found.sort_by_key(|&i| Reverse(ask.runs[i].at_epoch_millis));
    found.truncate(MAX_BACKFILL);
    found.sort_by_key(|&i| ask.runs[i].at_epoch_millis);
    found
}

#[cfg(test)]
mod tests {
    use super::*;

    fn read_text(text: &str) -> Parsed {
        parse(&Text {
            text: text.to_owned(),
            cycle_run_id: "run-1".to_owned(),
            now_epoch_millis: 100,
        })
    }

    fn line(parts: &[&str]) -> String {
        format!("IMPROVEMENT | {}", parts.join(" | "))
    }

    #[test]
    fn lines_become_bounded_proposals_and_a_malformed_one_is_counted() {
        let parsed = read_text(
            "some chatter that is ignored\n\
             IMPROVEMENT | role-instruction | qa-engineer | Ask | Quote it. | Fewer retries | Remove the line\r\n\
             IMPROVEMENT | loop-definition | suite-self-improvement/examine-loop | S | Start. | E | Restore\n\
             IMPROVEMENT | role-instruction | broken line with too few parts\n\
             META-NO-CHANGE | not used here",
        );
        let ids: Vec<&str> = parsed.proposals.iter().map(|p| p.id.as_str()).collect();
        assert_eq!(ids, ["run-1-1", "run-1-2"]);
        assert_eq!(parsed.proposals[0].kind, "RoleInstruction");
        assert!(!parsed.proposals[0].meta);
        assert!(parsed.proposals[1].meta);
        assert_eq!(parsed.malformed, 1);
        assert_eq!(parsed.meta_no_change.as_deref(), Some("not used here"));
    }

    #[test]
    fn text_is_bounded_and_a_new_text_too_long_is_not_cut() {
        let long = "x".repeat(5_000);
        let parsed = read_text(&format!(
            "IMPROVEMENT | other | t | {long}\u{7} | text | e | u"
        ));
        assert_eq!(parsed.proposals[0].summary.len(), 200);
        let over = "x".repeat(MAX_NEW_TEXT + 1);
        let parsed = read_text(&line(&["hive-step", "h/t", "s", &over, "e", "u"]));
        assert!(parsed.proposals.is_empty());
        assert_eq!(parsed.malformed, 1);
    }

    #[test]
    fn a_pipe_cannot_shift_the_fields_after_it() {
        let shifted = read_text(&line(&[
            "role-instruction",
            "qa-engineer",
            "s",
            "grep x | sort",
            "e",
            "u",
        ]));
        assert!(shifted.proposals.is_empty());
        assert_eq!(shifted.malformed, 1);
        let escaped = read_text(&line(&[
            "role-instruction",
            "qa-engineer",
            "s",
            "grep x \\| sort",
            "e",
            "u",
        ]));
        assert_eq!(escaped.proposals[0].new_text, "grep x | sort");
        assert_eq!(escaped.proposals[0].undo, "u");
    }

    #[test]
    fn a_proposal_is_about_the_loop_by_target_and_kind() {
        assert!(is_meta("RoleInstruction", NANNY_ROLE));
        assert!(is_meta("HiveStep", "suite-self-improvement/observe"));
        assert!(is_meta("Schedule", SCHEDULE_ID));
        assert!(is_meta("LoopDefinition", "anything"));
        assert!(is_meta("EvidenceRule", "anything"));
        assert!(!is_meta("RoleInstruction", "qa-engineer"));
    }

    #[test]
    fn a_no_change_reason_needs_length_and_a_figure() {
        assert!(!is_examination(Some("x")));
        assert!(!is_examination(Some("the evidence shows no retries")));
        assert!(!is_examination(Some(
            "The loop seems fine to me and I see nothing about it that ought to be changed."
        )));
        assert!(!is_examination(Some("3 fine")));
        assert!(is_examination(Some(
            "Failures fell from 9 to 2 and no step was retried, so the loop needs no change."
        )));
        assert!(!is_examination(None));
    }

    fn cycle(at: i64, meta: i64) -> Cycle {
        Cycle {
            at_epoch_millis: at,
            meta_proposals: meta,
            meta_no_change: None,
        }
    }

    #[test]
    fn the_loop_owes_an_examination_of_itself() {
        let day = 86_400_000;
        let ask = |cycles, now| {
            standing(&Obligation {
                cycles,
                now,
                max_gap_millis: None,
            })
        };
        assert_eq!(ask(vec![], 0), "NeverRan");
        assert_eq!(ask(vec![cycle(10 * day, 1)], 15 * day), "Examined");
        assert_eq!(ask(vec![cycle(10 * day, 1)], 40 * day), "Overdue");
        assert_eq!(
            ask(vec![cycle(10 * day, 1), cycle(12 * day, 0)], 13 * day),
            "LastCycleSkippedItself"
        );
    }

    fn held(source: &str, status: &str, same: usize) -> Held {
        Held {
            source: source.to_owned(),
            status: status.to_owned(),
            same,
        }
    }

    #[test]
    fn a_full_ledger_keeps_adopted_ones_and_drops_dismissed_first() {
        let rows = vec![
            held("Loop", "Adopted", 0),
            held("Loop", "Proposed", 1),
            held("Loop", "Dismissed", 2),
            held("Loop", "Dismissed", 3),
        ];
        assert_eq!(retain(&Retention { rows, max: 3 }), [0, 1, 3]);
    }

    #[test]
    fn the_queens_rows_keep_their_own_budget() {
        let rows: Vec<Held> = (0..130).map(|i| held("Queen", "Proposed", i)).collect();
        let kept = retain(&Retention { rows, max: 500 });
        assert_eq!(kept.len(), MAX_QUEEN_PROPOSALS);
        assert_eq!(kept[0], 30);
    }

    #[test]
    fn only_the_newest_finished_cycles_are_read_back_oldest_first() {
        let run = |hive: &str, status: &str, at, written| PastRun {
            hive: hive.to_owned(),
            status: status.to_owned(),
            at_epoch_millis: at,
            written,
            ingested: false,
        };
        let mut runs: Vec<PastRun> = (1..=25)
            .map(|i| run(HIVE_ID, "Completed", i * 1_000, true))
            .collect();
        runs.push(run(HIVE_ID, "Failed", 30_000, true));
        runs.push(run("suite-bug-fix", "Completed", 31_000, true));
        runs.push(run(HIVE_ID, "Completed", 32_000, false));
        assert_eq!(
            backfill(&History { runs }),
            (15..25).collect::<Vec<usize>>()
        );
    }
}
