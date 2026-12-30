//! What planning leaves behind: what a skipped reviewer leaves missing, and the reviewer's ideas as rows kept for the
//! next run.

use std::collections::HashSet;

use serde::{Deserialize, Serialize};

use super::gate::GateReason;
use super::missing::{Missing, MissingFix, MissingKind};
use crate::text::{line, note_id};

/// Why the reviewer was not asked, if it was not, and how many Sources are linked.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct SkippedAsk {
    reason: Option<GateReason>,
    linked_sources: i64,
}

/// What is missing because the reviewer was not asked, with where to fix it (no model). With no room and only one Source,
/// a second Source is the fix. A reached call limit is not something to fix.
pub(crate) fn missing_for_skipped_reviewer(ask: &SkippedAsk) -> Option<Missing> {
    let (kind, fix) = match ask.reason? {
        GateReason::CallLimit => return None,
        GateReason::UnpricedUnderCap | GateReason::UnpricedUsage => {
            (MissingKind::ReviewerSkippedNoPrice, MissingFix::RaiseCap)
        }
        GateReason::OverHourlyCap => (MissingKind::ReviewerSkippedOverCap, MissingFix::RaiseCap),
        GateReason::NoRoom if ask.linked_sources <= 1 => (
            MissingKind::ReviewerSkippedNoSecondSource,
            MissingFix::ConnectSource,
        ),
        GateReason::NoRoom => (
            MissingKind::ReviewerSkippedNoRoom,
            MissingFix::ConnectSource,
        ),
    };
    Some(Missing::plain(kind, fix))
}

/// One idea beyond the requirements; `kind` is the app's name for it.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Idea {
    kind: String,
    text: String,
    why: String,
    step_id: Option<String>,
}

/// The reviewer's ideas, the ids already in the ledger, and whether the goal came from outside.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct RowsAsk {
    definition_id: String,
    suggestions: Vec<Idea>,
    existing_ids: Vec<String>,
    objective_outside: bool,
}

/// What one new row says; the app fills in the rest of it.
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Row {
    id: String,
    target: String,
    summary: String,
    expected_effect: String,
    evidence: String,
}

/// The ideas as rows for the improvement ledger, kept for the NEXT run. They are only records: nothing in a row changes
/// the running plan or any role, and none is applied without the keeper. The id comes from the swarm, the kind, the step
/// and the words, so the same idea is written once. A goal that came from outside keeps only ideas that lead somewhere
/// (no free-text kind).
pub(crate) fn suggestion_rows(ask: &RowsAsk) -> Vec<Row> {
    let existing: HashSet<&str> = ask.existing_ids.iter().map(String::as_str).collect();
    let mut seen = HashSet::new();
    ask.suggestions
        .iter()
        .filter(|idea| !ask.objective_outside || idea.kind != "Other")
        .map(|idea| Row {
            id: note_id(&[
                "plan-idea",
                &ask.definition_id,
                &idea.kind,
                idea.step_id.as_deref().unwrap_or_default(),
                &idea.text,
            ]),
            target: idea
                .step_id
                .as_deref()
                .map_or_else(|| idea.kind.clone(), |step| line(step, 60)),
            summary: line(
                &format!("The reviewer suggests ({}): {}", idea.kind, idea.text),
                240,
            ),
            expected_effect: line(&idea.why, 240),
            evidence: line(
                &format!(
                    "Offered while the plan was reviewed, before it started. For the next run, never applied to this one. {}",
                    idea.why
                ),
                300,
            ),
        })
        .filter(|row| seen.insert(row.id.clone()))
        .filter(|row| !existing.contains(row.id.as_str()))
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn skipped(reason: Option<GateReason>, linked_sources: i64) -> Option<MissingKind> {
        missing_for_skipped_reviewer(&SkippedAsk {
            reason,
            linked_sources,
        })
        .map(|m| m.kind)
    }

    #[test]
    fn a_skipped_reviewer_leaves_a_missing_thing_with_where_to_fix_it() {
        assert_eq!(skipped(None, 2), None);
        assert_eq!(skipped(Some(GateReason::CallLimit), 2), None);
        for (reason, sources, kind) in [
            (
                GateReason::UnpricedUnderCap,
                2,
                MissingKind::ReviewerSkippedNoPrice,
            ),
            (
                GateReason::UnpricedUsage,
                2,
                MissingKind::ReviewerSkippedNoPrice,
            ),
            (
                GateReason::OverHourlyCap,
                2,
                MissingKind::ReviewerSkippedOverCap,
            ),
            (GateReason::NoRoom, 2, MissingKind::ReviewerSkippedNoRoom),
            (
                GateReason::NoRoom,
                1,
                MissingKind::ReviewerSkippedNoSecondSource,
            ),
        ] {
            assert_eq!(skipped(Some(reason), sources), Some(kind));
        }
    }

    fn idea(kind: &str, text: &str, step: Option<&str>) -> Idea {
        Idea {
            kind: kind.to_owned(),
            text: text.to_owned(),
            why: "It catches a regression".to_owned(),
            step_id: step.map(str::to_owned),
        }
    }

    fn rows(suggestions: Vec<Idea>, existing_ids: Vec<String>, outside: bool) -> Vec<Row> {
        suggestion_rows(&RowsAsk {
            definition_id: "w".to_owned(),
            suggestions,
            existing_ids,
            objective_outside: outside,
        })
    }

    fn check() -> Idea {
        idea("AddCheck", "Add a test", Some("a"))
    }

    #[test]
    fn the_same_idea_is_written_once_and_not_again() {
        let twice = rows(vec![check(), check()], vec![], false);
        assert_eq!(twice.len(), 1);
        assert_eq!(twice[0].target, "a");
        assert_eq!(
            twice[0].summary,
            "The reviewer suggests (AddCheck): Add a test"
        );
        let kept: Vec<String> = twice.iter().map(|r| r.id.clone()).collect();
        assert!(rows(vec![check()], kept.clone(), false).is_empty());
        let split = idea("SplitStep", "Add a test", Some("a"));
        assert_eq!(rows(vec![split], kept, false).len(), 1);
    }

    #[test]
    fn a_goal_from_outside_keeps_no_free_text_idea() {
        let ideas = vec![
            idea("Other", "Do something", None),
            idea("ConnectSource", "Connect a Source", None),
        ];
        let kept = rows(ideas, vec![], true);
        assert_eq!(kept.len(), 1);
        assert_eq!(kept[0].target, "ConnectSource");
    }

    #[test]
    fn an_idea_with_markup_or_a_link_is_made_safe_before_it_is_kept() {
        let row = rows(
            vec![idea("AddCheck", "See https://example.com <b>now</b>", None)],
            vec![],
            false,
        )
        .remove(0);
        assert!(!row.summary.contains("http") && !row.summary.contains('<'));
        assert_eq!(row.target, "AddCheck");
    }
}
