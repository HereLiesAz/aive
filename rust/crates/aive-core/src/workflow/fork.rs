//! Fork: a child run that starts from one tick of a parent run's journal with changed constraints.
//!
//! Nothing here touches the parent. A fork is recorded in the child's own journal as the parent run, the tick it branched at
//! and the constraints it changed; this module only says whether such a request is well formed. Which tasks the child keeps is
//! read from the parent's replay at the tick ([`super::timeline`]): what had completed by then.

use std::collections::BTreeMap;
use std::fmt;

/// What a fork changes about the run it branches from. Every field is optional; a fork that changes nothing is refused.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct ForkConstraints {
    /// A new token budget per role id (replaces the role's own for the child).
    pub role_budgets: BTreeMap<String, u64>,
    /// A token allowance for each step of the child, in tokens.
    pub step_allowance: Option<u64>,
    /// The objective the child works to, in place of the parent's.
    pub objective: Option<String>,
}

/// Why a fork request is refused.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum ForkError {
    /// The tick is past the end of the parent's journal.
    TickPastEnd {
        /// The tick asked for.
        tick: u64,
        /// How many run events the parent has.
        len: u64,
    },
    /// A budget or an allowance of 0.
    ZeroLimit(String),
    /// A role id that is empty.
    EmptyRole,
    /// An objective with no text.
    EmptyObjective,
    /// Nothing is changed, so the child would be a copy.
    NoChange,
}

impl fmt::Display for ForkError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::TickPastEnd { tick, len } => {
                write!(
                    f,
                    "tick {tick} is past the end of the run's journal ({len} events)"
                )
            }
            Self::ZeroLimit(what) => write!(f, "{what} must be more than 0 tokens"),
            Self::EmptyRole => f.write_str("a role budget names no role"),
            Self::EmptyObjective => f.write_str("the objective can't be empty"),
            Self::NoChange => {
                f.write_str("a fork has to change a budget, the step allowance or the objective")
            }
        }
    }
}

impl std::error::Error for ForkError {}

/// Checks a fork of a parent whose journal has `journal_len` run events, branching at `tick`.
pub fn check(constraints: &ForkConstraints, tick: u64, journal_len: u64) -> Result<(), ForkError> {
    if tick > journal_len {
        return Err(ForkError::TickPastEnd {
            tick,
            len: journal_len,
        });
    }
    for (role, budget) in &constraints.role_budgets {
        if role.is_empty() {
            return Err(ForkError::EmptyRole);
        }
        if *budget == 0 {
            return Err(ForkError::ZeroLimit(format!("the budget of role {role}")));
        }
    }
    if constraints.step_allowance == Some(0) {
        return Err(ForkError::ZeroLimit("the step allowance".into()));
    }
    if let Some(objective) = &constraints.objective {
        if objective.trim().is_empty() {
            return Err(ForkError::EmptyObjective);
        }
    }
    if constraints.role_budgets.is_empty()
        && constraints.step_allowance.is_none()
        && constraints.objective.is_none()
    {
        return Err(ForkError::NoChange);
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn with_objective(text: &str) -> ForkConstraints {
        ForkConstraints {
            objective: Some(text.into()),
            ..ForkConstraints::default()
        }
    }

    #[test]
    fn a_fork_changing_something_at_a_real_tick_is_accepted() {
        assert_eq!(check(&with_objective("ship it"), 3, 5), Ok(()));
        assert_eq!(check(&with_objective("ship it"), 5, 5), Ok(()));
        let mut c = ForkConstraints::default();
        c.role_budgets.insert("coder".into(), 4000);
        assert_eq!(check(&c, 0, 0), Ok(()));
    }

    #[test]
    fn bad_forks_are_refused_with_the_reason() {
        assert_eq!(
            check(&with_objective("x"), 6, 5),
            Err(ForkError::TickPastEnd { tick: 6, len: 5 })
        );
        assert_eq!(
            check(&with_objective("  "), 1, 5),
            Err(ForkError::EmptyObjective)
        );
        assert_eq!(
            check(&ForkConstraints::default(), 1, 5),
            Err(ForkError::NoChange)
        );
        let c = ForkConstraints {
            step_allowance: Some(0),
            ..ForkConstraints::default()
        };
        assert!(matches!(check(&c, 1, 5), Err(ForkError::ZeroLimit(_))));
        let mut c = ForkConstraints::default();
        c.role_budgets.insert(String::new(), 10);
        assert_eq!(check(&c, 1, 5), Err(ForkError::EmptyRole));
        let mut c = ForkConstraints::default();
        c.role_budgets.insert("r".into(), 0);
        assert!(matches!(check(&c, 1, 5), Err(ForkError::ZeroLimit(_))));
    }
}
