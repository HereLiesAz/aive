//! The Antagonists' rules (`aive_core::antagonist`) as the app calls them: facts in, a decision out.

use aive_core::antagonist::{self, Brought, Host, Number, Numbers, Reviewed, Seat};

/// What the user set; nothing is the usual number.
#[derive(Debug, uniffi::Record)]
pub struct AntagonistChoice {
    /// Creatures for each Antagonist.
    pub creatures_per: Option<u32>,
    /// Takeovers each may have.
    pub takeovers: Option<u32>,
    /// Cases each may put.
    pub cases: Option<u32>,
}

/// One number as it stands and what it may be set to.
#[derive(Debug, uniffi::Record)]
pub struct AntagonistNumber {
    /// In force.
    pub value: u32,
    /// When the user has set nothing.
    pub usual: u32,
    /// The least it may be set to.
    pub least: u32,
    /// The most it may be set to.
    pub most: u32,
}

/// The three numbers the user may set.
#[derive(Debug, uniffi::Record)]
pub struct AntagonistNumbers {
    /// Creatures for each Antagonist.
    pub creatures_per: AntagonistNumber,
    /// Takeovers each may have.
    pub takeovers: AntagonistNumber,
    /// Cases each may put.
    pub cases: AntagonistNumber,
}

impl From<AntagonistChoice> for Numbers {
    fn from(c: AntagonistChoice) -> Numbers {
        Numbers::chosen(c.creatures_per, c.takeovers, c.cases)
    }
}

fn number(value: u32, of: Number) -> AntagonistNumber {
    AntagonistNumber {
        value,
        usual: of.usual,
        least: of.least,
        most: of.most,
    }
}

/// One recorded review.
#[derive(Debug, uniffi::Record)]
pub struct AntagonistLook {
    /// How many tasks had ended when it looked.
    pub settled: u32,
    /// Whether it was the look at the ended swarm.
    pub last: bool,
}

/// What the swarm records of one Antagonist.
#[derive(Debug, uniffi::Record)]
pub struct AntagonistSeat {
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
#[derive(Debug, uniffi::Record)]
pub struct AntagonistHost {
    /// It is the Antagonist itself.
    pub antagonist: bool,
    /// It is the Nanny.
    pub nanny: bool,
    /// An agent fills it.
    pub agent: bool,
    /// It is switched on.
    pub enabled: bool,
    /// This Antagonist has it already.
    pub mine: bool,
    /// Another Antagonist has it or is arguing against it.
    pub spoken_for: bool,
    /// Some of its work has not started.
    pub unstarted_work: bool,
}

/// One takeover, as far as tokens are concerned.
#[derive(Debug, uniffi::Record)]
pub struct AntagonistBrought {
    /// Which Antagonist holds it.
    pub seat: u32,
    /// Its ceiling.
    pub ceiling: Option<u64>,
    /// What the role's own work has spent by now.
    pub host_spent: u64,
    /// What it had spent when it was taken over.
    pub host_spent_at_grant: u64,
}

impl From<AntagonistSeat> for Seat {
    fn from(s: AntagonistSeat) -> Seat {
        Seat {
            ended: s.ended,
            taken: s.taken,
            case_open: s.case_open,
            cases: s.cases,
        }
    }
}

impl From<AntagonistHost> for Host {
    fn from(h: AntagonistHost) -> Host {
        Host {
            antagonist: h.antagonist,
            nanny: h.nanny,
            agent: h.agent,
            enabled: h.enabled,
            mine: h.mine,
            spoken_for: h.spoken_for,
            unstarted_work: h.unstarted_work,
        }
    }
}

/// The Antagonists' numbers with what the user chose, and what each may be set to.
#[uniffi::export]
pub fn antagonist_numbers(chosen: AntagonistChoice) -> AntagonistNumbers {
    let now = Numbers::from(chosen);
    AntagonistNumbers {
        creatures_per: number(now.creatures_per, antagonist::CREATURES_PER_ANTAGONIST),
        takeovers: number(now.takeovers, antagonist::TAKEOVERS_EACH),
        cases: number(now.cases, antagonist::CASES_EACH),
    }
}

/// How many Antagonists a swarm with these roles at work has.
#[uniffi::export]
pub fn antagonist_count(roles: Vec<String>, chosen: AntagonistChoice) -> u32 {
    antagonist::count(roles.iter().map(String::as_str), chosen.into()) as u32
}

/// Whether an Antagonist holding `taken` takeovers may have no more.
#[uniffi::export]
pub fn antagonist_holds_all(taken: u32, chosen: AntagonistChoice) -> bool {
    antagonist::holds_all(taken, chosen.into())
}

/// The most review records a swarm with this many Antagonists keeps.
#[uniffi::export]
pub fn antagonist_records_kept(antagonists: u32) -> u32 {
    antagonist::records_kept(antagonists as usize) as u32
}

/// Whether the Antagonists look now.
#[uniffi::export]
pub fn antagonist_review_due(ended: bool, settled: u32, reviews: Vec<AntagonistLook>) -> bool {
    let reviews: Vec<Reviewed> = reviews
        .iter()
        .map(|r| Reviewed {
            settled: r.settled,
            last: r.last,
        })
        .collect();
    antagonist::review_due(ended, settled, &reviews)
}

/// Why this Antagonist has no takeover left to ask for.
#[uniffi::export]
pub fn antagonist_spent(seat: AntagonistSeat, chosen: AntagonistChoice) -> Option<String> {
    antagonist::spent(seat.into(), chosen.into()).map(|r| r.reason().to_owned())
}

/// Why this Antagonist cannot put a case against `host`.
#[uniffi::export]
pub fn antagonist_case_refusal(
    seat: AntagonistSeat,
    host: Option<AntagonistHost>,
    chosen: AntagonistChoice,
) -> Option<String> {
    antagonist::case_refusal(seat.into(), host.map(Into::into), chosen.into())
        .map(|r| r.reason().to_owned())
}

/// Why `host` cannot be granted to this Antagonist.
#[uniffi::export]
pub fn antagonist_grant_refusal(
    seat: AntagonistSeat,
    host: Option<AntagonistHost>,
    chosen: AntagonistChoice,
) -> Option<String> {
    antagonist::grant_refusal(seat.into(), host.map(Into::into), chosen.into())
        .map(|r| r.reason().to_owned())
}

/// What one takeover brings in tokens.
#[uniffi::export]
pub fn antagonist_ceiling(
    host_budget: Option<u64>,
    host_spent: u64,
    own_budget: Option<u64>,
    again: bool,
) -> Option<u64> {
    antagonist::ceiling(host_budget, host_spent, own_budget, again)
}

/// The one total the Antagonists spend from.
#[uniffi::export]
pub fn antagonist_token_budget(own: Option<u64>, takeovers: Vec<AntagonistBrought>) -> Option<u64> {
    let takeovers: Vec<Brought> = takeovers
        .iter()
        .map(|t| Brought {
            seat: t.seat,
            ceiling: t.ceiling,
            host_spent: t.host_spent,
            host_spent_at_grant: t.host_spent_at_grant,
        })
        .collect();
    antagonist::token_budget(own, &takeovers)
}
