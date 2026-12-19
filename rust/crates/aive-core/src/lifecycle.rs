//! Node lifecycle. Every state change goes through [`transition`]; a `Pruned`
//! node can never return to `Active` from a late callback.

use serde::{Deserialize, Serialize};
use std::fmt;

/// Why a node was flagged.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub enum HygieneFlag {
    /// Nodes reinforcing each other in a closed loop.
    CircularReasoning,
    /// Trust has fallen below the acceptable floor.
    TrustDrift,
    /// Work started but did not progress.
    StalledExecution,
    /// A policy rule was broken.
    PolicyViolation,
}

impl HygieneFlag {
    /// Stable 2-bit-ish code used in the packed snapshot tag.
    pub const fn code(self) -> u8 {
        match self {
            Self::CircularReasoning => 0,
            Self::TrustDrift => 1,
            Self::StalledExecution => 2,
            Self::PolicyViolation => 3,
        }
    }
}

/// Lifecycle state of a node.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub enum NodeLifecycle {
    /// Just created, not yet doing work.
    Spawning,
    /// Healthy and working.
    Active,
    /// Under suspicion for `reason`.
    Flagged {
        /// Why.
        reason: HygieneFlag,
    },
    /// Being dissolved; `progress` is the 0..=255 erosion ramp.
    Culling {
        /// Erosion progress.
        progress: u8,
    },
    /// Gone. Terminal.
    Pruned,
}

impl NodeLifecycle {
    /// Packed one-byte tag for `RenderSnapshot::lifecycle`:
    /// `0` Spawning, `1` Active, `2..=5` Flagged (`2 + flag code`), `6` Culling,
    /// `7` Pruned.
    pub const fn tag(self) -> u8 {
        match self {
            Self::Spawning => 0,
            Self::Active => 1,
            Self::Flagged { reason } => 2 + reason.code(),
            Self::Culling { .. } => 6,
            Self::Pruned => 7,
        }
    }

    /// Erosion in `0.0..=1.0` (intact to dissolved). Pruned is fully dissolved.
    pub fn erosion(self) -> f32 {
        match self {
            Self::Culling { progress } => f32::from(progress) / 255.0,
            Self::Pruned => 1.0,
            _ => 0.0,
        }
    }
}

/// An event that asks the lifecycle to move.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub enum LifecycleTrigger {
    /// Spawning -> Active.
    Activate,
    /// Active -> Flagged (or re-flag with a different reason).
    Flag(HygieneFlag),
    /// Flagged -> Active (cleared by review).
    Clear,
    /// Flagged -> Culling { progress: 0 }.
    BeginCull,
    /// Culling advances by this many steps (saturating at 255).
    CullStep(u8),
    /// Culling at 255 -> Pruned.
    Prune,
}

/// A rejected transition.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct InvalidTransition {
    /// State the node was in.
    pub from: NodeLifecycle,
    /// What was attempted.
    pub trigger: LifecycleTrigger,
}

impl fmt::Display for InvalidTransition {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(
            f,
            "invalid transition {:?} from {:?}",
            self.trigger, self.from
        )
    }
}

impl std::error::Error for InvalidTransition {}

/// The single gate for lifecycle changes.
pub fn transition(
    current: NodeLifecycle,
    trigger: LifecycleTrigger,
) -> Result<NodeLifecycle, InvalidTransition> {
    use LifecycleTrigger as T;
    use NodeLifecycle as N;
    let next = match (current, trigger) {
        (N::Spawning, T::Activate) => N::Active,
        (N::Active, T::Flag(reason)) | (N::Flagged { .. }, T::Flag(reason)) => {
            N::Flagged { reason }
        }
        (N::Flagged { .. }, T::Clear) => N::Active,
        (N::Flagged { .. }, T::BeginCull) => N::Culling { progress: 0 },
        (N::Culling { progress }, T::CullStep(step)) => N::Culling {
            progress: progress.saturating_add(step),
        },
        (N::Culling { progress: 255 }, T::Prune) => N::Pruned,
        _ => {
            return Err(InvalidTransition {
                from: current,
                trigger,
            })
        }
    };
    Ok(next)
}

#[cfg(test)]
mod tests {
    use super::*;
    use LifecycleTrigger as T;
    use NodeLifecycle as N;

    const FLAG: HygieneFlag = HygieneFlag::CircularReasoning;

    #[test]
    fn happy_path_to_pruned() {
        let mut s = N::Spawning;
        for t in [
            T::Activate,
            T::Flag(FLAG),
            T::BeginCull,
            T::CullStep(200),
            T::CullStep(100),
            T::Prune,
        ] {
            s = transition(s, t).unwrap();
        }
        assert_eq!(s, N::Pruned);
    }

    #[test]
    fn cull_steps_saturate_and_prune_needs_full_erosion() {
        let c = transition(N::Culling { progress: 250 }, T::CullStep(11)).unwrap();
        assert_eq!(c, N::Culling { progress: 255 });
        assert!(transition(N::Culling { progress: 254 }, T::Prune).is_err());
    }

    #[test]
    fn pruned_is_terminal() {
        for t in [
            T::Activate,
            T::Flag(FLAG),
            T::Clear,
            T::BeginCull,
            T::CullStep(1),
            T::Prune,
        ] {
            assert_eq!(
                transition(N::Pruned, t),
                Err(InvalidTransition {
                    from: N::Pruned,
                    trigger: t
                })
            );
        }
    }

    #[test]
    fn illegal_moves_are_rejected() {
        assert!(transition(N::Spawning, T::Flag(FLAG)).is_err());
        assert!(
            transition(N::Active, T::BeginCull).is_err(),
            "must be flagged first"
        );
        assert!(transition(N::Active, T::Clear).is_err());
        assert!(transition(N::Culling { progress: 3 }, T::Clear).is_err());
        assert!(transition(N::Culling { progress: 3 }, T::Flag(FLAG)).is_err());
        assert!(transition(N::Active, T::Activate).is_err());
    }

    #[test]
    fn reflag_changes_reason_and_clear_returns_active() {
        let f = transition(
            N::Flagged { reason: FLAG },
            T::Flag(HygieneFlag::TrustDrift),
        )
        .unwrap();
        assert_eq!(
            f,
            N::Flagged {
                reason: HygieneFlag::TrustDrift
            }
        );
        assert_eq!(transition(f, T::Clear).unwrap(), N::Active);
    }

    #[test]
    fn tags_are_distinct_and_erosion_is_bounded() {
        let all = [
            N::Spawning,
            N::Active,
            N::Flagged {
                reason: HygieneFlag::CircularReasoning,
            },
            N::Flagged {
                reason: HygieneFlag::TrustDrift,
            },
            N::Flagged {
                reason: HygieneFlag::StalledExecution,
            },
            N::Flagged {
                reason: HygieneFlag::PolicyViolation,
            },
            N::Culling { progress: 9 },
            N::Pruned,
        ];
        let mut tags: Vec<u8> = all.iter().map(|s| s.tag()).collect();
        tags.sort_unstable();
        tags.dedup();
        assert_eq!(tags.len(), all.len());
        assert_eq!(N::Culling { progress: 255 }.erosion(), 1.0);
        assert_eq!(N::Active.erosion(), 0.0);
    }
}
