//! The choices made while a proposal is adopted or put back: which way an adoption goes, which of a hive's steps a
//! habit's revert takes out, and whether a template revision may still be retired.

use std::collections::HashSet;

use serde::Deserialize;

use super::Id;

/// A role-instruction proposal in the ledger that made this one.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Draft {
    id: String,
    created_at_epoch_millis: i64,
}

/// The proposal about to be adopted.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Route {
    status: String,
    source: String,
    source_ref: Option<String>,
    created_at_epoch_millis: i64,
    /// The mechanism's own proposals; only sent for one that came from it.
    drafts: Vec<Draft>,
}

/// `Plan` to work out what it changes, `RoleHistory` to decide it in the mechanism that made it, or `Redrafted` when
/// that mechanism drafted it again since the keeper read it, so they read the new text first.
pub(super) fn route(ask: &Route) -> &'static str {
    // The mechanism that made it has closed its own copy once decided, so a second adoption is applied from here.
    match &ask.source_ref {
        Some(made) if ask.status == "Proposed" && ask.source == "RoleHistory" => {
            let redrafted = ask.drafts.iter().any(|draft| {
                &draft.id == made && draft.created_at_epoch_millis != ask.created_at_epoch_millis
            });
            if redrafted {
                "Redrafted"
            } else {
                "RoleHistory"
            }
        }
        _ => "Plan",
    }
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Step {
    id: Id,
    depends_on: Vec<Id>,
}

/// The step a habit added and the hive's steps now.
#[derive(Deserialize)]
pub(super) struct Removal {
    step: String,
    tasks: Vec<Step>,
}

/// The steps to take out: the one added, and the approval put in front of it when the habit asked for one. None when
/// the step is gone or something that stays waits on what would go.
pub(super) fn habit_removal(ask: &Removal) -> Option<Vec<String>> {
    let approval = format!("{}-approval", ask.step);
    let (out, kept): (Vec<&Step>, Vec<&Step>) = ask
        .tasks
        .iter()
        .partition(|task| task.id.value == ask.step || task.id.value == approval);
    let gone: HashSet<&str> = out.iter().map(|task| task.id.value.as_str()).collect();
    if !gone.contains(ask.step.as_str())
        || kept.iter().any(|task| {
            task.depends_on
                .iter()
                .any(|on| gone.contains(on.value.as_str()))
        })
    {
        return None;
    }
    Some(out.iter().map(|task| task.id.value.clone()).collect())
}

/// A revision and the version its template now resolves to.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Retirement {
    candidate: bool,
    current_version: Option<i32>,
    version: i32,
}

/// Retiring archives the branch; only the newest line, or a candidate still beside its parent, can be put back.
pub(super) fn can_retire(ask: &Retirement) -> bool {
    ask.candidate || ask.current_version == Some(ask.version)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn asked(status: &str, source: &str, drafted_at: i64) -> Route {
        Route {
            status: status.to_owned(),
            source: source.to_owned(),
            source_ref: Some("rip-1".to_owned()),
            created_at_epoch_millis: 100,
            drafts: vec![Draft {
                id: "rip-1".to_owned(),
                created_at_epoch_millis: drafted_at,
            }],
        }
    }

    #[test]
    fn a_run_history_proposal_is_decided_where_it_was_made_once() {
        assert_eq!(route(&asked("Proposed", "RoleHistory", 100)), "RoleHistory");
        assert_eq!(route(&asked("Proposed", "RoleHistory", 200)), "Redrafted");
        assert_eq!(route(&asked("Dismissed", "RoleHistory", 200)), "Plan");
        assert_eq!(route(&asked("Proposed", "Loop", 200)), "Plan");
    }

    fn step(id: &str, on: &[&str]) -> Step {
        Step {
            id: Id {
                value: id.to_owned(),
            },
            depends_on: on
                .iter()
                .map(|on| Id {
                    value: (*on).to_owned(),
                })
                .collect(),
        }
    }

    #[test]
    fn a_habits_step_goes_with_its_approval_unless_something_waits_on_it() {
        let removal = |tasks| {
            habit_removal(&Removal {
                step: "h".to_owned(),
                tasks,
            })
        };
        let both = vec![
            step("a", &[]),
            step("h-approval", &["a"]),
            step("h", &["h-approval"]),
        ];
        assert_eq!(
            removal(both),
            Some(vec!["h-approval".to_owned(), "h".to_owned()])
        );
        assert_eq!(removal(vec![step("h", &[]), step("b", &["h"])]), None);
        assert_eq!(removal(vec![step("h-approval", &[])]), None);
    }

    #[test]
    fn only_the_current_line_or_a_candidate_is_retired() {
        let retire = |candidate, current_version| {
            can_retire(&Retirement {
                candidate,
                current_version,
                version: 2,
            })
        };
        assert!(retire(true, Some(1)));
        assert!(retire(false, Some(2)));
        assert!(!retire(false, Some(3)));
    }
}
