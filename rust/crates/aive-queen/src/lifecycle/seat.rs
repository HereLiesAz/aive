//! Every swarm has a queen (keeper decision D16): the built-in Orchestrator, one creature of the swarm.

use std::collections::HashSet;

use serde::Deserialize;

/// A creature of the swarm: its id, its role and the role its executor names.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Creature {
    id: String,
    role_id: Option<String>,
    agent_role_id: Option<String>,
}

/// A swarm's creatures and the queen's role.
#[derive(Deserialize)]
pub(super) struct Seat {
    orchestrator: String,
    tasks: Vec<Creature>,
}

/// The id she is added under, or none when the swarm has her already (named by a creature's role or its executor).
pub(super) fn seat(ask: Seat) -> Option<String> {
    let role = ask.orchestrator.as_str();
    if ask
        .tasks
        .iter()
        .any(|t| t.role_id.as_deref() == Some(role) || t.agent_role_id.as_deref() == Some(role))
    {
        return None;
    }
    let taken: HashSet<&str> = ask.tasks.iter().map(|t| t.id.as_str()).collect();
    if !taken.contains(role) {
        return Some(role.to_owned());
    }
    (2..)
        .map(|n| format!("{role}-{n}"))
        .find(|id| !taken.contains(id.as_str()))
}

/// A role as the keeper has it.
#[derive(Deserialize)]
pub(super) struct Role {
    id: String,
    /// A model runs it.
    agent: bool,
}

/// The roles a swarm runs under and what the built-in Orchestrator is run by.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Roles {
    orchestrator: String,
    roles: Vec<Role>,
    built_in_agent: bool,
}

/// Whether a model runs the queen: the keeper's own Orchestrator, else the built-in one.
pub(super) fn runs_on_model(ask: Roles) -> bool {
    ask.roles
        .iter()
        .find(|r| r.id == ask.orchestrator)
        .map_or(ask.built_in_agent, |r| r.agent)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn ask(tasks: &[(&str, &str)]) -> Option<String> {
        seat(Seat {
            orchestrator: "orchestrator".to_owned(),
            tasks: tasks
                .iter()
                .map(|(id, role)| Creature {
                    id: (*id).to_owned(),
                    role_id: Some((*role).to_owned()),
                    agent_role_id: None,
                })
                .collect(),
        })
    }

    #[test]
    fn a_swarm_without_a_queen_gets_one_and_a_swarm_with_her_does_not() {
        assert_eq!(ask(&[]).as_deref(), Some("orchestrator"));
        assert_eq!(ask(&[("queen", "orchestrator")]), None);
        assert_eq!(
            ask(&[("orchestrator", "architect")]).as_deref(),
            Some("orchestrator-2")
        );
    }

    #[test]
    fn the_lesson_needs_a_queen_a_model_runs() {
        let runs = |roles: Vec<Role>| {
            runs_on_model(Roles {
                orchestrator: "orchestrator".to_owned(),
                roles,
                built_in_agent: true,
            })
        };
        assert!(runs(Vec::new()));
        assert!(!runs(vec![Role {
            id: "orchestrator".to_owned(),
            agent: false
        }]));
    }
}
