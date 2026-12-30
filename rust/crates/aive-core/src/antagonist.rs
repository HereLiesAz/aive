//! The Antagonists' rules: how many a swarm has, when they look, who may put a case for a takeover, and what a takeover brings.
//! The app's records and model calls stay with the caller; every decision here is made from the facts passed in.

use std::collections::BTreeSet;

/// A swarm has one Antagonist for this many creatures, or part of it (the owner, 2026-12-30).
pub const CREATURES_PER_ANTAGONIST: usize = 5;
/// The looks at a swarm while it is live.
pub const MAX_LIVE_LOOKS: usize = 3;
/// The looks in all: the live ones, and the one when it ends.
pub const MAX_LOOKS: usize = MAX_LIVE_LOOKS + 1;
/// How many times each Antagonist may put its case for a takeover. What is said back and forth within one hearing is part of it.
pub const MAX_TAKEOVER_CASES: u32 = 2;

/// The queen's role id.
pub const QUEEN_ROLE: &str = "orchestrator";
/// The Antagonists' role id.
pub const ANTAGONIST_ROLE: &str = "antagonist";

/// How many Antagonists a swarm with these roles at work has: the creatures are its distinct roles, never the queen or an
/// Antagonist. At least one.
pub fn count<'a>(roles: impl IntoIterator<Item = &'a str>) -> usize {
    let creatures: BTreeSet<&str> = roles
        .into_iter()
        .filter(|role| *role != QUEEN_ROLE && *role != ANTAGONIST_ROLE)
        .collect();
    creatures.len().div_ceil(CREATURES_PER_ANTAGONIST).max(1)
}

/// The most review records a swarm with `antagonists` seats keeps.
pub fn records_kept(antagonists: usize) -> usize {
    MAX_LOOKS * antagonists.max(1)
}

/// One review as the swarm recorded it.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Reviewed {
    /// How many tasks had ended when it looked.
    pub settled: u32,
    /// Whether it was the look at the ended swarm.
    pub last: bool,
}

/// Whether the Antagonists look now, unasked: when new work has ended since their last look, up to [`MAX_LIVE_LOOKS`] times
/// while the swarm is live, and once more when it ends (if anything has been done at all).
pub fn review_due(ended: bool, settled: u32, reviews: &[Reviewed]) -> bool {
    if settled == 0 {
        return false;
    }
    if let Some(latest) = reviews.last() {
        if latest.settled >= settled && (latest.last || !ended) {
            return false;
        }
    }
    if reviews.iter().any(|r| r.last) {
        return false;
    }
    if ended {
        return true;
    }
    // One look is every Antagonist's, so looks are counted by what they saw, not by how many reviews they left.
    let looks: BTreeSet<u32> = reviews.iter().map(|r| r.settled).collect();
    looks.len() < MAX_LIVE_LOOKS
}

/// What the swarm records of one Antagonist.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct Seat {
    /// The swarm has ended.
    pub ended: bool,
    /// It holds its takeover.
    pub taken: bool,
    /// A case of its own is still being decided.
    pub case_open: bool,
    /// The cases it has put.
    pub cases: u32,
}

/// What a case is made against.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Host {
    /// It is the Antagonist itself.
    pub antagonist: bool,
    /// It is the Nanny.
    pub nanny: bool,
    /// An agent fills it.
    pub agent: bool,
    /// It is switched on.
    pub enabled: bool,
    /// Another Antagonist has taken it, or is putting a case against it.
    pub spoken_for: bool,
    /// Some of its work has not started.
    pub unstarted_work: bool,
}

/// Why a case cannot be put, or a takeover granted.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Refusal {
    /// The swarm has ended.
    Ended,
    /// This Antagonist holds its takeover.
    Taken,
    /// A case of this Antagonist's is still being decided.
    CaseOpen,
    /// This Antagonist has put its cases.
    CasesPut,
    /// The swarm has no such role.
    NoSuchRole,
    /// The role is the Antagonist's own.
    Itself,
    /// The role is the Nanny's.
    Nanny,
    /// No agent fills the role.
    NotAnAgent,
    /// The role is switched off.
    SwitchedOff,
    /// Another Antagonist has the role.
    SpokenFor,
    /// None of the role's work is left to start.
    NothingLeft,
}

impl Refusal {
    /// The words the Antagonist is given.
    pub fn reason(self) -> &'static str {
        match self {
            Refusal::Ended => "This run has ended.",
            Refusal::Taken => "You already have your one takeover.",
            Refusal::CaseOpen => "Your case is still before the user.",
            Refusal::CasesPut => "You have put your case twice.",
            Refusal::NoSuchRole => "That role is not in this run.",
            Refusal::Itself => "The Antagonist cannot take over itself.",
            Refusal::Nanny => "The Nanny's governance work cannot be taken over.",
            Refusal::NotAnAgent => "Only an agent role can be taken over.",
            Refusal::SwitchedOff => "That role is switched off.",
            Refusal::SpokenFor => "Another Antagonist has that role.",
            Refusal::NothingLeft => "That role has no work left that has not started.",
        }
    }
}

/// Why this Antagonist has no takeover left to ask for, whatever the role.
pub fn spent(seat: Seat) -> Option<Refusal> {
    if seat.ended {
        Some(Refusal::Ended)
    } else if seat.taken {
        Some(Refusal::Taken)
    } else if seat.case_open {
        Some(Refusal::CaseOpen)
    } else if seat.cases >= MAX_TAKEOVER_CASES {
        Some(Refusal::CasesPut)
    } else {
        None
    }
}

/// Why this Antagonist cannot put a case against `host` now.
pub fn case_refusal(seat: Seat, host: Option<Host>) -> Option<Refusal> {
    spent(seat).or_else(|| grant_refusal(seat, host))
}

/// Why `host` cannot be granted to this Antagonist. Its cases are not asked about: the one that won is among them.
pub fn grant_refusal(seat: Seat, host: Option<Host>) -> Option<Refusal> {
    if seat.ended {
        return Some(Refusal::Ended);
    }
    if seat.taken {
        return Some(Refusal::Taken);
    }
    let Some(host) = host else {
        return Some(Refusal::NoSuchRole);
    };
    if host.antagonist {
        Some(Refusal::Itself)
    } else if host.nanny {
        Some(Refusal::Nanny)
    } else if !host.agent {
        Some(Refusal::NotAnAgent)
    } else if !host.enabled {
        Some(Refusal::SwitchedOff)
    } else if host.spoken_for {
        Some(Refusal::SpokenFor)
    } else if !host.unstarted_work {
        Some(Refusal::NothingLeft)
    } else {
        None
    }
}

/// What one takeover brings: the Antagonist's own token budget and what is left of the role's, never a fresh allowance for
/// the role. None when either has no budget.
pub fn ceiling(host_budget: Option<u64>, host_spent: u64, own_budget: Option<u64>) -> Option<u64> {
    Some(own_budget?.saturating_add(host_budget?.saturating_sub(host_spent)))
}

/// One takeover, as far as the Antagonists' tokens are concerned.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Brought {
    /// Its [`ceiling`].
    pub ceiling: Option<u64>,
    /// What the role's own work has spent by now.
    pub host_spent: u64,
    /// What it had spent when it was taken over.
    pub host_spent_at_grant: u64,
}

/// The one total the Antagonists spend from: what each takeover brought (its ceiling, else their own budget), less what those
/// roles' own work has spent since. Their own budget when no takeover has a ceiling.
pub fn token_budget(own: Option<u64>, takeovers: &[Brought]) -> Option<u64> {
    if takeovers.iter().all(|t| t.ceiling.is_none()) {
        return own;
    }
    let mut total = 0u64;
    let mut since = 0u64;
    for t in takeovers {
        total = total.saturating_add(t.ceiling.or(own)?);
        // A takeover with no ceiling brought none of its role's budget, so that role's own spending takes nothing back.
        if t.ceiling.is_some() {
            since = since.saturating_add(t.host_spent.saturating_sub(t.host_spent_at_grant));
        }
    }
    Some(total.saturating_sub(since))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn open_host() -> Host {
        Host {
            antagonist: false,
            nanny: false,
            agent: true,
            enabled: true,
            spoken_for: false,
            unstarted_work: true,
        }
    }

    #[test]
    fn one_antagonist_for_every_five_creatures_rounded_up() {
        assert_eq!(count([]), 1);
        assert_eq!(count(["a", "b", "c", "d", "e"]), 1);
        assert_eq!(count(["a", "b", "c", "d", "e", "f"]), 2);
        let ten = ["a", "b", "c", "d", "e", "f", "g", "h", "i", "j"];
        assert_eq!(count(ten), 2);
        // A role counts once, and neither the queen nor an Antagonist is a creature.
        assert_eq!(
            count(["a", "a", "b", "c", "d", "e", QUEEN_ROLE, ANTAGONIST_ROLE]),
            1
        );
    }

    #[test]
    fn a_look_is_counted_once_however_many_antagonists_took_it() {
        let live = |settled| Reviewed {
            settled,
            last: false,
        };
        assert!(review_due(false, 3, &[live(1), live(1), live(2), live(2)]));
        assert!(!review_due(false, 4, &[live(1), live(2), live(3), live(3)]));
        assert!(review_due(true, 3, &[live(1), live(2), live(3)]));
        assert!(!review_due(true, 0, &[]));
    }

    #[test]
    fn each_may_put_two_cases_and_holds_one_takeover() {
        let seat = Seat {
            ended: false,
            taken: false,
            case_open: false,
            cases: 1,
        };
        assert_eq!(case_refusal(seat, Some(open_host())), None);
        let spent_cases = Seat { cases: 2, ..seat };
        assert_eq!(
            case_refusal(spent_cases, Some(open_host())),
            Some(Refusal::CasesPut)
        );
        // The second case can still win.
        assert_eq!(grant_refusal(spent_cases, Some(open_host())), None);
        let taken = Seat {
            taken: true,
            ..seat
        };
        assert_eq!(spent(taken), Some(Refusal::Taken));
        let other = Host {
            spoken_for: true,
            ..open_host()
        };
        assert_eq!(case_refusal(seat, Some(other)), Some(Refusal::SpokenFor));
    }

    #[test]
    fn takeovers_spend_one_total() {
        assert_eq!(ceiling(Some(100), 40, Some(10)), Some(70));
        assert_eq!(ceiling(None, 40, Some(10)), None);
        let brought = |ceiling, host_spent| Brought {
            ceiling,
            host_spent,
            host_spent_at_grant: 100,
        };
        assert_eq!(token_budget(Some(10), &[]), Some(10));
        assert_eq!(token_budget(Some(10), &[brought(Some(50), 120)]), Some(30));
        assert_eq!(
            token_budget(Some(10), &[brought(Some(50), 100), brought(Some(30), 105)]),
            Some(75)
        );
    }

    #[test]
    fn a_case_still_being_decided_is_the_only_one() {
        let open = Seat {
            case_open: true,
            cases: 1,
            ..Seat::default()
        };
        assert_eq!(
            case_refusal(open, Some(open_host())),
            Some(Refusal::CaseOpen)
        );
        assert_eq!(spent(open), Some(Refusal::CaseOpen));
        // It is that case which may be granted.
        assert_eq!(grant_refusal(open, Some(open_host())), None);
    }

    #[test]
    fn a_takeover_without_a_ceiling_loses_nothing_to_its_roles_own_spending() {
        let brought = |ceiling, host_spent| Brought {
            ceiling,
            host_spent,
            host_spent_at_grant: 0,
        };
        assert_eq!(
            token_budget(Some(100), &[brought(Some(500), 50), brought(None, 70)]),
            Some(550)
        );
    }
}
