//! The Antagonists' rules: how many a swarm has, when they look, who may put a case for a takeover, and what a takeover brings.
//! The app's records and model calls stay with the caller; every decision here is made from the facts passed in.

use std::collections::BTreeSet;

/// The looks at a swarm while it is live.
pub const MAX_LIVE_LOOKS: usize = 3;
/// The looks in all: the live ones, and the one when it ends.
pub const MAX_LOOKS: usize = MAX_LIVE_LOOKS + 1;

/// One of the numbers the user may set: what it is unless they do, and what it may be set to.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Number {
    /// What it is when the user has set nothing.
    pub usual: u32,
    /// The least it may be set to.
    pub least: u32,
    /// The most it may be set to.
    pub most: u32,
}

impl Number {
    /// `chosen` held within the bounds, or the usual number.
    pub fn of(self, chosen: Option<u32>) -> u32 {
        chosen.map_or(self.usual, |n| n.clamp(self.least, self.most))
    }
}

/// A swarm has one Antagonist for this many creatures, or part of it (the owner, 2026-12-30).
pub const CREATURES_PER_ANTAGONIST: Number = Number {
    usual: 5,
    least: 1,
    most: 50,
};
/// How many roles each Antagonist may take over in a swarm. A takeover takes a case, and there is a look for each case
/// only while the swarm is live, so no more than [`MAX_LIVE_LOOKS`] could happen.
pub const TAKEOVERS_EACH: Number = Number {
    usual: 1,
    least: 1,
    most: MAX_LIVE_LOOKS as u32,
};
/// How many times each Antagonist may put its case for a takeover. What is said back and forth within one hearing is
/// part of it. One case a look, and a takeover is asked for only while the swarm is live ([`MAX_LIVE_LOOKS`]).
pub const CASES_EACH: Number = Number {
    usual: 2,
    least: 1,
    most: MAX_LIVE_LOOKS as u32,
};

/// The Antagonists' numbers in force. They are the user's to set and nobody else's: an agent queen is refused them.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Numbers {
    /// [`CREATURES_PER_ANTAGONIST`].
    pub creatures_per: u32,
    /// [`TAKEOVERS_EACH`].
    pub takeovers: u32,
    /// [`CASES_EACH`].
    pub cases: u32,
}

impl Numbers {
    /// What the user chose, each held within its bounds; the usual number where they chose nothing.
    pub fn chosen(
        creatures_per: Option<u32>,
        takeovers: Option<u32>,
        cases: Option<u32>,
    ) -> Numbers {
        Numbers {
            creatures_per: CREATURES_PER_ANTAGONIST.of(creatures_per),
            takeovers: TAKEOVERS_EACH.of(takeovers),
            cases: CASES_EACH.of(cases),
        }
    }
}

impl Default for Numbers {
    fn default() -> Numbers {
        Numbers::chosen(None, None, None)
    }
}

/// The queen's role id.
pub const QUEEN_ROLE: &str = "orchestrator";
/// The Antagonists' role id.
pub const ANTAGONIST_ROLE: &str = "antagonist";

/// How many Antagonists a swarm with these roles at work has: the creatures are its distinct roles, never the queen or an
/// Antagonist. At least one.
pub fn count<'a>(roles: impl IntoIterator<Item = &'a str>, numbers: Numbers) -> usize {
    let creatures: BTreeSet<&str> = roles
        .into_iter()
        .filter(|role| *role != QUEEN_ROLE && *role != ANTAGONIST_ROLE)
        .collect();
    creatures
        .len()
        .div_ceil(numbers.creatures_per.max(1) as usize)
        .max(1)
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
    /// The takeovers it holds.
    pub taken: u32,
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
    /// This Antagonist has taken it already.
    pub mine: bool,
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
    /// This Antagonist holds all its takeovers, this many.
    Taken(u32),
    /// A case of this Antagonist's is still being decided.
    CaseOpen,
    /// This Antagonist has put all its cases, this many.
    CasesPut(u32),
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
    /// This Antagonist has the role already.
    AlreadyYours,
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
            Refusal::Taken(1) => "You already have your one takeover.",
            Refusal::Taken(2) => "You already have your two takeovers.",
            Refusal::Taken(_) => "You already have your three takeovers.",
            Refusal::CaseOpen => "Your case is still before the user.",
            Refusal::CasesPut(1) => "You have put your case once.",
            Refusal::CasesPut(2) => "You have put your case twice.",
            Refusal::CasesPut(_) => "You have put your case three times.",
            Refusal::NoSuchRole => "That role is not in this run.",
            Refusal::Itself => "The Antagonist cannot take over itself.",
            Refusal::Nanny => "The Nanny's governance work cannot be taken over.",
            Refusal::NotAnAgent => "Only an agent role can be taken over.",
            Refusal::SwitchedOff => "That role is switched off.",
            Refusal::AlreadyYours => "You already have that role.",
            Refusal::SpokenFor => "Another Antagonist has that role.",
            Refusal::NothingLeft => "That role has no work left that has not started.",
        }
    }
}

/// Why this Antagonist has no takeover left to ask for, whatever the role.
pub fn spent(seat: Seat, numbers: Numbers) -> Option<Refusal> {
    if seat.ended {
        Some(Refusal::Ended)
    } else if holds_all(seat.taken, numbers) {
        Some(Refusal::Taken(numbers.takeovers))
    } else if seat.case_open {
        Some(Refusal::CaseOpen)
    } else if seat.cases >= numbers.cases {
        Some(Refusal::CasesPut(numbers.cases))
    } else {
        None
    }
}

/// Whether an Antagonist holding `taken` takeovers may have no more.
pub fn holds_all(taken: u32, numbers: Numbers) -> bool {
    taken >= numbers.takeovers
}

/// Why this Antagonist cannot put a case against `host` now.
pub fn case_refusal(seat: Seat, host: Option<Host>, numbers: Numbers) -> Option<Refusal> {
    spent(seat, numbers).or_else(|| grant_refusal(seat, host, numbers))
}

/// Why `host` cannot be granted to this Antagonist. Its cases are not asked about: the one that won is among them.
pub fn grant_refusal(seat: Seat, host: Option<Host>, numbers: Numbers) -> Option<Refusal> {
    if seat.ended {
        return Some(Refusal::Ended);
    }
    if holds_all(seat.taken, numbers) {
        return Some(Refusal::Taken(numbers.takeovers));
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
    } else if host.mine {
        Some(Refusal::AlreadyYours)
    } else if host.spoken_for {
        Some(Refusal::SpokenFor)
    } else if !host.unstarted_work {
        Some(Refusal::NothingLeft)
    } else {
        None
    }
}

/// What one takeover brings: the Antagonist's own token budget and what is left of the role's, never a fresh allowance for
/// the role. None when either has no budget. An Antagonist brings its own budget once: a further takeover of its own
/// (`again`) brings only what is left of the role's.
pub fn ceiling(
    host_budget: Option<u64>,
    host_spent: u64,
    own_budget: Option<u64>,
    again: bool,
) -> Option<u64> {
    let own = own_budget?;
    let own = if again { 0 } else { own };
    Some(own.saturating_add(host_budget?.saturating_sub(host_spent)))
}

/// One takeover, as far as the Antagonists' tokens are concerned.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Brought {
    /// Which Antagonist holds it.
    pub seat: u32,
    /// Its [`ceiling`].
    pub ceiling: Option<u64>,
    /// What the role's own work has spent by now.
    pub host_spent: u64,
    /// What it had spent when it was taken over.
    pub host_spent_at_grant: u64,
}

/// The one total the Antagonists spend from: what each takeover brought (its ceiling, else their own budget for the
/// first of each Antagonist's), less what those roles' own work has spent since. Their own budget when no takeover has a
/// ceiling.
pub fn token_budget(own: Option<u64>, takeovers: &[Brought]) -> Option<u64> {
    if takeovers.iter().all(|t| t.ceiling.is_none()) {
        return own;
    }
    let mut total = 0u64;
    let mut since = 0u64;
    let mut seats = BTreeSet::new();
    for t in takeovers {
        let again = !seats.insert(t.seat);
        total = total.saturating_add(match t.ceiling {
            Some(ceiling) => ceiling,
            None if again => 0,
            None => own?,
        });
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
            mine: false,
            spoken_for: false,
            unstarted_work: true,
        }
    }

    #[test]
    fn one_antagonist_for_every_five_creatures_rounded_up() {
        let usual = Numbers::default();
        assert_eq!(count([], usual), 1);
        assert_eq!(count(["a", "b", "c", "d", "e"], usual), 1);
        assert_eq!(count(["a", "b", "c", "d", "e", "f"], usual), 2);
        let ten = ["a", "b", "c", "d", "e", "f", "g", "h", "i", "j"];
        assert_eq!(count(ten, usual), 2);
        // A role counts once, and neither the queen nor an Antagonist is a creature.
        assert_eq!(
            count(
                ["a", "a", "b", "c", "d", "e", QUEEN_ROLE, ANTAGONIST_ROLE],
                usual
            ),
            1
        );
        assert_eq!(count(ten, Numbers::chosen(Some(3), None, None)), 4);
        assert_eq!(count(ten, Numbers::chosen(Some(1), None, None)), 10);
        assert_eq!(count([], Numbers::chosen(Some(1), None, None)), 1);
    }

    #[test]
    fn the_numbers_are_the_usual_ones_until_set_and_stay_in_their_bounds() {
        assert_eq!(
            Numbers::default(),
            Numbers {
                creatures_per: 5,
                takeovers: 1,
                cases: 2
            }
        );
        assert_eq!(
            Numbers::chosen(Some(0), Some(0), Some(0)),
            Numbers {
                creatures_per: 1,
                takeovers: 1,
                cases: 1
            }
        );
        assert_eq!(
            Numbers::chosen(Some(999), Some(9), Some(9)),
            Numbers {
                creatures_per: 50,
                takeovers: 3,
                cases: 3
            }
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
        let usual = Numbers::default();
        let seat = Seat {
            ended: false,
            taken: 0,
            case_open: false,
            cases: 1,
        };
        assert_eq!(case_refusal(seat, Some(open_host()), usual), None);
        let spent_cases = Seat { cases: 2, ..seat };
        assert_eq!(
            case_refusal(spent_cases, Some(open_host()), usual),
            Some(Refusal::CasesPut(2))
        );
        // The second case can still win.
        assert_eq!(grant_refusal(spent_cases, Some(open_host()), usual), None);
        let taken = Seat { taken: 1, ..seat };
        assert_eq!(spent(taken, usual), Some(Refusal::Taken(1)));
        assert_eq!(
            Refusal::Taken(1).reason(),
            "You already have your one takeover."
        );
        assert_eq!(
            Refusal::CasesPut(2).reason(),
            "You have put your case twice."
        );
        let other = Host {
            spoken_for: true,
            ..open_host()
        };
        assert_eq!(
            case_refusal(seat, Some(other), usual),
            Some(Refusal::SpokenFor)
        );
    }

    #[test]
    fn the_numbers_the_user_set_are_the_ones_held_to() {
        let more = Numbers::chosen(None, Some(2), Some(3));
        let seat = Seat {
            ended: false,
            taken: 1,
            case_open: false,
            cases: 2,
        };
        assert_eq!(case_refusal(seat, Some(open_host()), more), None);
        let mine = Host {
            mine: true,
            ..open_host()
        };
        assert_eq!(
            case_refusal(seat, Some(mine), more),
            Some(Refusal::AlreadyYours)
        );
        let full = Seat { taken: 2, ..seat };
        assert_eq!(
            grant_refusal(full, Some(open_host()), more),
            Some(Refusal::Taken(2))
        );
        let one_case = Numbers::chosen(None, None, Some(1));
        let put = Seat {
            taken: 0,
            cases: 1,
            ..seat
        };
        assert_eq!(spent(put, one_case), Some(Refusal::CasesPut(1)));
    }

    #[test]
    fn takeovers_spend_one_total() {
        assert_eq!(ceiling(Some(100), 40, Some(10), false), Some(70));
        assert_eq!(ceiling(None, 40, Some(10), false), None);
        let brought = |ceiling, host_spent| Brought {
            seat: 0,
            ceiling,
            host_spent,
            host_spent_at_grant: 100,
        };
        assert_eq!(token_budget(Some(10), &[]), Some(10));
        assert_eq!(token_budget(Some(10), &[brought(Some(50), 120)]), Some(30));
        assert_eq!(
            token_budget(
                Some(10),
                &[
                    brought(Some(50), 100),
                    Brought {
                        seat: 1,
                        ..brought(Some(30), 105)
                    }
                ]
            ),
            Some(75)
        );
    }

    #[test]
    fn an_antagonists_own_budget_is_brought_once_however_many_it_takes() {
        assert_eq!(ceiling(Some(100), 40, Some(10), true), Some(60));
        assert_eq!(ceiling(Some(100), 40, None, true), None);
        let brought = |ceiling| Brought {
            seat: 0,
            ceiling,
            host_spent: 0,
            host_spent_at_grant: 0,
        };
        // A further takeover with no ceiling brings nothing; another Antagonist's first brings its own budget.
        assert_eq!(
            token_budget(Some(100), &[brought(Some(500)), brought(None)]),
            Some(500)
        );
        assert_eq!(
            token_budget(
                Some(100),
                &[
                    brought(Some(500)),
                    Brought {
                        seat: 1,
                        ..brought(None)
                    }
                ]
            ),
            Some(600)
        );
    }

    #[test]
    fn a_case_still_being_decided_is_the_only_one() {
        let usual = Numbers::default();
        let open = Seat {
            case_open: true,
            cases: 1,
            ..Seat::default()
        };
        assert_eq!(
            case_refusal(open, Some(open_host()), usual),
            Some(Refusal::CaseOpen)
        );
        assert_eq!(spent(open, usual), Some(Refusal::CaseOpen));
        // It is that case which may be granted.
        assert_eq!(grant_refusal(open, Some(open_host()), usual), None);
    }

    #[test]
    fn a_takeover_without_a_ceiling_loses_nothing_to_its_roles_own_spending() {
        let brought = |seat, ceiling, host_spent| Brought {
            seat,
            ceiling,
            host_spent,
            host_spent_at_grant: 0,
        };
        assert_eq!(
            token_budget(
                Some(100),
                &[brought(0, Some(500), 50), brought(1, None, 70)]
            ),
            Some(550)
        );
    }
}
