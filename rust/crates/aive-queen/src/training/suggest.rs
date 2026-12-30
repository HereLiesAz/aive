//! When she suggests training a specialist, from the roles' recorded uses alone: no model.

use std::cmp::Reverse;

use indexmap::{IndexMap, IndexSet};
use serde::{Deserialize, Serialize};

use crate::text::line;

/// One finished use of a role in a run; the domain is the project the run belonged to.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct RoleUse {
    role_id: String,
    run_id: String,
    domain: String,
}

/// A role, as far as this rule reads it.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Role {
    id: String,
    enabled: bool,
    parents: Vec<String>,
    hatched: bool,
    /// The name the keeper reads.
    keeper_name: String,
}

/// The uses, the roles and how many uses over how many runs show a habit.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Ask {
    uses: Vec<RoleUse>,
    roles: Vec<Role>,
    min_uses: usize,
    min_runs: usize,
    /// The id suffix of a draft specialist.
    draft_suffix: String,
}

/// A role worth training a specialist for.
#[derive(PartialEq, Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Candidate {
    role_id: String,
    args: Vec<String>,
}

/// A role qualifies when it is a generic enabled role (no parents, not hatched, not a draft) that has no enabled
/// specialist yet, and one domain holds enough uses over enough runs. Most used first.
pub(crate) fn candidates(ask: &Ask) -> Vec<Candidate> {
    let by_id: IndexMap<&str, &Role> = ask.roles.iter().map(|r| (r.id.as_str(), r)).collect();
    let mut uses: IndexMap<&str, IndexMap<&str, Vec<&str>>> = IndexMap::new();
    for one in &ask.uses {
        uses.entry(&one.role_id)
            .or_default()
            .entry(&one.domain)
            .or_default()
            .push(&one.run_id);
    }
    // A hatchling from a run is disabled until the keeper adopts it, so only an enabled child counts as a specialist.
    let specialised: IndexSet<&str> = ask
        .roles
        .iter()
        .filter(|r| r.enabled)
        .flat_map(|r| r.parents.iter().map(String::as_str))
        .collect();
    let mut found: Vec<(usize, &str, &Role)> = uses
        .iter()
        .filter_map(|(&role_id, domains)| {
            let role = *by_id.get(role_id)?;
            let generic = role.enabled
                && role.parents.is_empty()
                && !role.hatched
                && !role_id.ends_with(&ask.draft_suffix);
            if !generic || specialised.contains(role_id) {
                return None;
            }
            let best = domains
                .values()
                .filter(|runs| {
                    runs.len() >= ask.min_uses
                        && runs.iter().collect::<IndexSet<_>>().len() >= ask.min_runs
                })
                .map(Vec::len)
                .max()?;
            Some((best, role_id, role))
        })
        .collect();
    // Ids are ordered as the app orders strings, by UTF-16 units.
    found.sort_by(|a, b| {
        Reverse(a.0)
            .cmp(&Reverse(b.0))
            .then_with(|| a.1.encode_utf16().cmp(b.1.encode_utf16()))
    });
    found
        .into_iter()
        .map(|(best, role_id, role)| Candidate {
            role_id: role_id.to_owned(),
            args: vec![line(&role.keeper_name, 40), best.to_string()],
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn role(id: &str, parents: &[&str], enabled: bool, hatched: bool) -> Role {
        Role {
            id: id.to_owned(),
            enabled,
            parents: parents.iter().map(|&p| p.to_owned()).collect(),
            hatched,
            keeper_name: id.to_owned(),
        }
    }

    fn generic(id: &str) -> Role {
        role(id, &[], true, false)
    }

    fn uses(role_id: &str, domain: &str, count: usize, runs: usize) -> Vec<RoleUse> {
        (0..count)
            .map(|i| RoleUse {
                role_id: role_id.to_owned(),
                run_id: format!("run-{}", i % runs),
                domain: domain.to_owned(),
            })
            .collect()
    }

    fn found(uses: Vec<RoleUse>, roles: Vec<Role>) -> Vec<Candidate> {
        candidates(&Ask {
            uses,
            roles,
            min_uses: 3,
            min_runs: 2,
            draft_suffix: "-draft".to_owned(),
        })
    }

    #[test]
    fn repeated_use_in_one_domain_suggests_training() {
        assert_eq!(
            found(uses("qa", "p1", 3, 2), vec![generic("qa")]),
            [Candidate {
                role_id: "qa".to_owned(),
                args: vec!["qa".to_owned(), "3".to_owned()],
            }]
        );
        let spread: Vec<_> = uses("qa", "p1", 2, 2)
            .into_iter()
            .chain(uses("qa", "p2", 2, 2))
            .collect();
        for few in [
            spread,
            uses("qa", "p1", 6, 1),
            uses("qa", "p1", 2, 2),
            Vec::new(),
        ] {
            assert!(found(few, vec![generic("qa")]).is_empty());
        }
    }

    #[test]
    fn only_a_generic_role_without_an_adopted_specialist_qualifies() {
        let spec = || role("qa-web", &["qa"], true, true);
        assert!(found(uses("qa", "p1", 6, 4), vec![generic("qa"), spec()]).is_empty());
        assert!(found(uses("qa-web", "p1", 6, 4), vec![generic("qa"), spec()]).is_empty());
        let off = role("qa", &[], false, false);
        assert!(found(uses("qa", "p1", 6, 4), vec![off]).is_empty());
        assert!(found(uses("gone", "p1", 6, 4), vec![generic("qa")]).is_empty());
        assert!(found(uses("qa-draft", "p1", 6, 4), vec![generic("qa-draft")]).is_empty());
        let hatchling = role("qa-web", &["qa"], false, true);
        assert_eq!(
            found(uses("qa", "p1", 3, 2), vec![generic("qa"), hatchling]).len(),
            1
        );
    }

    #[test]
    fn the_most_used_role_comes_first() {
        let both: Vec<_> = uses("a", "p", 3, 2)
            .into_iter()
            .chain(uses("b", "p", 9, 3))
            .collect();
        let order: Vec<_> = found(both, vec![generic("a"), generic("b")])
            .into_iter()
            .map(|c| c.role_id)
            .collect();
        assert_eq!(order, ["b", "a"]);
    }
}
