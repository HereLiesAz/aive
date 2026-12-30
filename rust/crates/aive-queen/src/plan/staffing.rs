//! The two creatures the queen creates first, a planner to break the hive into steps and a reviewer to judge the work,
//! the rules the pair must keep, and what is missing for her to plan and review.

use serde::{Deserialize, Serialize};

use super::review::{self, reviewer_role};
use crate::planning::missing::{for_planning, Missing, MissingFix, MissingKind, PlanningAsk};

/// What a role is and may do.
#[derive(Deserialize)]
pub(crate) struct Role {
    id: String,
    enabled: bool,
    authorities: Vec<String>,
    capabilities: Vec<String>,
}

impl Role {
    /// Whether it can do work or release it.
    fn writes(&self) -> bool {
        self.authorities.iter().any(|a| {
            matches!(
                a.as_str(),
                "Implement" | "AuthorTests" | "Verify" | "ApproveIntegration" | "ApproveRelease"
            )
        }) || self.capabilities.iter().any(|c| c == "RepositoryWrite")
    }

    fn for_review(&self) -> review::Role {
        review::Role::new(&self.id, self.enabled, &self.authorities)
    }
}

/// A pair, and the role that orchestrates.
#[derive(Deserialize)]
pub(crate) struct PairAsk {
    planner: Role,
    reviewer: Role,
    orchestrator: Role,
}

/// Why the pair breaks the rules, or nothing. Neither may do work, and neither may be the queen or the Nanny.
fn broken(planner: &Role, reviewer: &Role, orchestrator: &str) -> Vec<&'static str> {
    let either = |id: &str| planner.id == id || reviewer.id == id;
    [
        (
            planner.id == reviewer.id,
            "the planner and the reviewer are the same role",
        ),
        (
            either(orchestrator),
            "the queen cannot be her own planner or reviewer",
        ),
        (
            either("hall-monitor"),
            "the Nanny cannot be the planner or the reviewer",
        ),
        (planner.writes(), "the planner can write or release"),
        (reviewer.writes(), "the reviewer can write or release"),
    ]
    .into_iter()
    .filter_map(|(is, why)| is.then_some(why))
    .collect()
}

/// [`broken`] of a pair.
pub(crate) fn violations(ask: &PairAsk) -> Vec<&'static str> {
    broken(&ask.planner, &ask.reviewer, &ask.orchestrator.id)
}

/// The roles, and the built-in names of the two that may be missing.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct StaffAsk {
    roles: Vec<Role>,
    planner_name: String,
    reviewer_name: String,
}

/// The places of the two among the roles.
#[derive(Serialize)]
pub(crate) struct Staff {
    planner: usize,
    reviewer: usize,
}

/// The staff, or what is missing.
#[derive(Serialize)]
pub(crate) struct Staffing {
    staff: Option<Staff>,
    missing: Vec<Missing>,
}

/// The queen creates her planner and reviewer: the generic Planner when enabled, and the reviewer [`reviewer_role`]
/// picks. When one is missing or the pair breaks the rules, there is no staff and `missing` says what, and how to fix it.
pub(crate) fn staff(ask: &StaffAsk) -> Staffing {
    let planner = ask
        .roles
        .iter()
        .position(|r| r.enabled && r.id == "planner");
    let reviewers: Vec<review::Role> = ask.roles.iter().map(Role::for_review).collect();
    let reviewer = reviewer_role(&reviewers);
    let (Some(planner), Some(reviewer)) = (planner, reviewer) else {
        let missing = [
            (planner, MissingKind::NoPlanner, &ask.planner_name),
            (reviewer, MissingKind::NoReviewer, &ask.reviewer_name),
        ]
        .into_iter()
        .filter(|(found, _, _)| found.is_none())
        .map(|(_, kind, name)| Missing {
            kind,
            detail: Some(name.clone()),
            fix: MissingFix::EnableRole,
        })
        .collect();
        return Staffing {
            staff: None,
            missing,
        };
    };
    let broken = broken(&ask.roles[planner], &ask.roles[reviewer], "orchestrator");
    Staffing {
        staff: broken.is_empty().then_some(Staff { planner, reviewer }),
        missing: broken
            .into_iter()
            .map(|why| Missing {
                kind: MissingKind::PairBroken,
                detail: Some(why.to_owned()),
                fix: MissingFix::EditRole,
            })
            .collect(),
    }
}

/// Her staffing, the Sources that can answer, and the staff's own pins.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct MissingAsk {
    staffed: bool,
    missing: Vec<Missing>,
    linked_source_ids: Vec<String>,
    planner_pin: Option<String>,
    reviewer_pin: Option<String>,
}

/// What is missing for her to plan and review: no Source first, then a disabled or broken planner or reviewer, then both
/// on one Source. Nothing here blocks a launch.
pub(crate) fn staffing_missing(ask: MissingAsk) -> Vec<Missing> {
    let from_sources = for_planning(&PlanningAsk {
        linked_source_ids: ask.linked_source_ids,
        planner_pin: ask.planner_pin,
        reviewer_pin: ask.reviewer_pin,
    });
    let (mut out, rest): (Vec<Missing>, Vec<Missing>) = from_sources
        .into_iter()
        .filter(|m| ask.staffed || m.kind == MissingKind::NoSource)
        .partition(|m| m.kind == MissingKind::NoSource);
    out.extend(ask.missing);
    out.extend(rest);
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    fn role(id: &str, authority: &str) -> Role {
        Role {
            id: id.to_owned(),
            enabled: true,
            authorities: vec![authority.to_owned()],
            capabilities: Vec::new(),
        }
    }

    fn roles(planner: &str) -> Vec<Role> {
        vec![role("planner", planner), role("reviewer", "ReviewCode")]
    }

    fn staffed(roles: Vec<Role>) -> Staffing {
        staff(&StaffAsk {
            roles,
            planner_name: "Planner".to_owned(),
            reviewer_name: "Reviewer".to_owned(),
        })
    }

    #[test]
    fn she_staffs_a_planner_and_a_reviewer() {
        let staffing = staffed(roles("ProposePlan"));
        assert!(staffing
            .staff
            .is_some_and(|s| s.planner == 0 && s.reviewer == 1));
        assert!(staffing.missing.is_empty());
    }

    #[test]
    fn a_disabled_planner_is_missing_with_how_to_fix_it() {
        let mut off = roles("ProposePlan");
        off[0].enabled = false;
        let staffing = staffed(off);
        assert!(staffing.staff.is_none());
        assert_eq!(
            staffing.missing,
            [Missing {
                kind: MissingKind::NoPlanner,
                detail: Some("Planner".to_owned()),
                fix: MissingFix::EnableRole,
            }]
        );
    }

    #[test]
    fn a_planner_that_can_write_or_a_queen_reviewing_breaks_the_rules() {
        let staffing = staffed(roles("Implement"));
        assert!(staffing.staff.is_none());
        assert_eq!(staffing.missing.len(), 1);
        assert_eq!(staffing.missing[0].kind, MissingKind::PairBroken);
        let queen = broken(
            &role("planner", "ProposePlan"),
            &role("orchestrator", "ProposePlan"),
            "orchestrator",
        );
        assert_eq!(queen, ["the queen cannot be her own planner or reviewer"]);
    }

    #[test]
    fn no_source_comes_first_and_same_source_needs_staff() {
        let kinds = |staffed: bool, missing: Vec<Missing>, linked: &[&str]| -> Vec<MissingKind> {
            staffing_missing(MissingAsk {
                staffed,
                missing,
                linked_source_ids: linked.iter().map(|s| (*s).to_owned()).collect(),
                planner_pin: None,
                reviewer_pin: None,
            })
            .into_iter()
            .map(|m| m.kind)
            .collect()
        };
        let no_planner = || {
            vec![Missing::plain(
                MissingKind::NoPlanner,
                MissingFix::EnableRole,
            )]
        };
        assert_eq!(kinds(true, vec![], &[]), [MissingKind::NoSource]);
        assert_eq!(kinds(true, vec![], &["a"]), [MissingKind::SameSource]);
        assert!(kinds(true, vec![], &["a", "b"]).is_empty());
        assert_eq!(kinds(false, no_planner(), &["a"]), [MissingKind::NoPlanner]);
        assert_eq!(
            kinds(false, no_planner(), &[]),
            [MissingKind::NoSource, MissingKind::NoPlanner]
        );
    }
}
