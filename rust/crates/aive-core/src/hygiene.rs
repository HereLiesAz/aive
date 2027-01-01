//! Hygiene, trust (Echo and Resonance) and culling rules, ported from the
//! Kotlin app as pure functions. Every rule names its Kotlin source; see
//! `docs/RUST-HYGIENE-RULES.md` for the table and the ambiguities.
//!
//! Units follow Kotlin: Echo and Resonance are in hundredths of a point
//! (`i32`), kinship is `0..=100`. Where Kotlin behaviour is ambiguous it is kept
//! as is.
//!
//! Kotlin has no lifecycle of its own (it never flags or culls a node). The
//! functions under "Bridge" are this port's mapping onto
//! [`HygieneFlag`] / [`LifecycleTrigger`], not Kotlin behaviour.

use crate::lifecycle::{HygieneFlag, LifecycleTrigger};
use serde::{Deserialize, Serialize};
use std::collections::{BTreeMap, BTreeSet};

// ---------------------------------------------------------------- Echo

/// Fevered: stops responding to criticism. `EchoEffects.kt:29`.
pub const ECHO_FEVERED: i32 = 6_000;
/// Insane, so septic. `EchoEffects.kt:32`.
pub const ECHO_SEPTIC: i32 = 8_500;
/// Extra Echo a reader of a septic producer takes. `EchoEffects.kt:35`.
pub const ECHO_SEPTIC_CONTAGION: i32 = 300;
/// Echo balances are clamped to `0..=ECHO_MAX`. `CreatureNeeds.kt:337`.
pub const ECHO_MAX: i32 = 10_000;
/// Kinship at or above this is a near-clone. `CreatureNeeds.kt:219`.
pub const NEAR_CLONE_KINSHIP: i32 = 95;
/// Reading its own role's output or memory. `CreatureNeeds.kt:311`, `EchoEffects.kt:63`.
pub const ECHO_SELF_READ: i32 = 60;
/// Reading a near-clone's output. `CreatureNeeds.kt:312`.
pub const ECHO_NEAR_CLONE_READ: i32 = 40;

/// How unchallenged a role is. `CreatureNeeds.kt:73-80`.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub enum EchoState {
    /// Below 30.
    Grounded,
    /// 30 to 59.
    SelfAbsorbed,
    /// 60 to 84.
    Fevered,
    /// 85 and up.
    Insane,
}

/// State from whole Echo points (`hundredths / 100`). `CreatureNeeds.kt:75-80`.
pub fn echo_state_of(points: i32) -> EchoState {
    if points >= 85 {
        EchoState::Insane
    } else if points >= 60 {
        EchoState::Fevered
    } else if points >= 30 {
        EchoState::SelfAbsorbed
    } else {
        EchoState::Grounded
    }
}

/// The parts of an agent's configuration that kinship compares.
#[derive(Clone, Debug, PartialEq, Eq, Default)]
pub struct AgentConfig {
    /// False for a programmatic role (no kinship at all).
    pub is_agent: bool,
    /// Provider id, if known.
    pub provider: Option<String>,
    /// Reported model, if known.
    pub model: Option<String>,
    /// Instruction text.
    pub instructions: String,
    /// Keeper instruction text.
    pub keeper_instructions: String,
    /// Fingerprint of capabilities, authorities, tool ceiling (as a set) and surfaces.
    pub contract: u64,
}

fn known(s: &Option<String>) -> bool {
    s.as_deref().is_some_and(|v| !v.trim().is_empty())
}

/// Provisional overlap: provider 20, model 30, exact instructions 30, contract 20.
/// Missing provider or model evidence is unknown (`None`). `CreatureNeeds.kt:201-216`.
pub fn configuration_kinship(a: &AgentConfig, b: &AgentConfig) -> Option<i32> {
    if !a.is_agent
        || !b.is_agent
        || !known(&a.provider)
        || !known(&b.provider)
        || !known(&a.model)
        || !known(&b.model)
    {
        return None;
    }
    let provider = if a.provider == b.provider { 20 } else { 0 };
    let model = if a.model == b.model { 30 } else { 0 };
    let instructions =
        if a.instructions == b.instructions && a.keeper_instructions == b.keeper_instructions {
            30
        } else {
            0
        };
    let contract = if a.contract == b.contract { 20 } else { 0 };
    Some(provider + model + instructions + contract)
}

/// Where a consumed input came from.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum ReadSource {
    /// An agent: its role, and the kinship of the two configurations (`None` if unknown).
    Agent {
        /// The producing role.
        role: u32,
        /// Kinship with the reader.
        kinship: Option<i32>,
    },
    /// A deterministic executor (test, script): kinship counts as 0.
    Reflex,
}

/// Echo change, in hundredths, for one delivered read; `None` when kinship is
/// unknown (the path is skipped). `CreatureNeeds.kt:305-315`.
///
/// Ambiguity kept from Kotlin: a reflex source scores 0 and so lowers Echo by 360.
pub fn read_delta(own_role: u32, source: ReadSource) -> Option<i32> {
    let (same_role, score) = match source {
        ReadSource::Agent { role, kinship } => (role == own_role, kinship?),
        ReadSource::Reflex => (false, 0),
    };
    Some(if same_role {
        ECHO_SELF_READ
    } else if score >= NEAR_CLONE_KINSHIP {
        ECHO_NEAR_CLONE_READ
    } else if score < 85 {
        -4 * (90 - score)
    } else {
        0
    })
}

/// Echo change for a returned criticism by a reviewer of the given kinship:
/// `-15 * max(0, 90 - kinship)`; zero means no step. `EchoEffects.kt:100`.
pub fn criticism_delta(kinship: i32) -> i32 {
    -15 * (90 - kinship).max(0)
}

/// Kind of Echo step; the order is the Kotlin enum order (the sort tie-break).
#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord, Serialize, Deserialize)]
pub enum EchoStepKind {
    /// A delivered input was read.
    Read,
    /// Memory the role wrote itself was carried.
    Memory,
    /// A review turned work back and reached the producer.
    Criticism,
}

/// One change to a role's Echo. `EchoEffects.kt:23-26`.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct EchoStep {
    /// Event time.
    pub time: u64,
    /// First tie-break key (consumer or task id).
    pub a: String,
    /// Second tie-break key.
    pub b: String,
    /// The role whose Echo changes.
    pub role: u32,
    /// Change in hundredths.
    pub delta: i32,
    /// Step kind.
    pub kind: EchoStepKind,
    /// The producing role of a read.
    pub source: Option<u32>,
}

/// Orders strings by UTF-16 code unit, as Kotlin's `String.compareTo` does. Rust's
/// own `str` order is by code point; the two differ only when a supplementary
/// character meets a character from U+E000 to U+FFFF.
pub(crate) fn utf16_cmp(x: &str, y: &str) -> std::cmp::Ordering {
    x.encode_utf16().cmp(y.encode_utf16())
}

/// The Echo, in hundredths, at which a creature is fevered and septic and what a
/// septic producer adds to its readers. An agent queen may set these
/// (`aive-queen`, `authority`); the defaults are the constants above.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct EchoLimits {
    /// From here a creature ignores criticism.
    pub fevered: i32,
    /// From here a producer's output carries contagion.
    pub septic: i32,
    /// What that contagion adds to a reader.
    pub contagion: i32,
}

impl Default for EchoLimits {
    fn default() -> Self {
        Self {
            fevered: ECHO_FEVERED,
            septic: ECHO_SEPTIC,
            contagion: ECHO_SEPTIC_CONTAGION,
        }
    }
}

/// [`advance_echo_with`] at the default limits.
pub fn advance_echo(balances: &mut BTreeMap<u32, i32>, steps: &[EchoStep]) {
    advance_echo_with(balances, steps, &EchoLimits::default());
}

/// Applies steps in `(time, a, b, kind)` order exactly as `EchoHistory.advance`
/// does (`CreatureNeeds.kt:329-338`): a fevered role ignores criticism, a read of
/// a septic producer adds contagion, and balances clamp to `0..=ECHO_MAX`.
pub fn advance_echo_with(
    balances: &mut BTreeMap<u32, i32>,
    steps: &[EchoStep],
    limits: &EchoLimits,
) {
    let mut order: Vec<&EchoStep> = steps.iter().collect();
    order.sort_by(|x, y| {
        x.time
            .cmp(&y.time)
            .then_with(|| utf16_cmp(&x.a, &y.a))
            .then_with(|| utf16_cmp(&x.b, &y.b))
            .then_with(|| x.kind.cmp(&y.kind))
    });
    for step in order {
        let current = balances.get(&step.role).copied().unwrap_or(0);
        let delta = if step.kind == EchoStepKind::Criticism
            && step.delta < 0
            && current >= limits.fevered
        {
            0
        } else {
            step.delta
        };
        let mut value = current + delta;
        if step.kind == EchoStepKind::Read {
            if let Some(src) = step.source {
                if src != step.role && balances.get(&src).copied().unwrap_or(0) >= limits.septic {
                    value += limits.contagion;
                }
            }
        }
        balances.insert(step.role, value.clamp(0, ECHO_MAX));
    }
}

/// Above this match between its parents a child is inbred. `INBREEDING_KINSHIP`.
pub const INBREEDING_KINSHIP: i32 = 60;

/// Echo a child gets from its parents being alike: none up to 60, then 1.5
/// points for each point of match. `inbreedingEcho` in `CreatureNeeds.kt`.
pub fn inbreeding_echo(kinship: i32) -> i32 {
    (kinship - INBREEDING_KINSHIP).clamp(0, 100 - INBREEDING_KINSHIP) * 150
}

/// Settlement evidence for a hatched lineage. `CreatureNeeds.kt:222-245`.
#[derive(Clone, Debug, PartialEq, Eq, Default)]
pub struct EchoBirthSeed {
    /// Roles that contributed to the hatch.
    pub contributors: BTreeSet<u32>,
    /// Their Echo at hatching.
    pub balances: BTreeMap<u32, i32>,
    /// Pairwise kinship, keyed by the pair with the smaller id first.
    pub kinships: BTreeMap<(u32, u32), i32>,
}

impl EchoBirthSeed {
    /// Echo a child inherits: a solo child copies its parent; a near-clone pair
    /// sums (capped); any other hybrid takes a quarter of the contributors' mean.
    /// A pair adds its [`inbreeding_echo`]. `None` wherever evidence is missing. Later parents beyond the first two
    /// add nothing.
    pub fn inherited(&self, parents: &[u32]) -> Option<i32> {
        let unique: BTreeSet<u32> = parents.iter().copied().collect();
        if parents.len() != unique.len() || !unique.is_subset(&self.contributors) {
            return None;
        }
        if parents.len() == 1 {
            return if self.contributors.len() == 1 {
                self.balances.get(&parents[0]).copied()
            } else {
                None
            };
        }
        if parents.len() < 2 {
            return None;
        }
        let (x, y) = (parents[0].min(parents[1]), parents[0].max(parents[1]));
        let kinship = *self.kinships.get(&(x, y))?;
        if kinship >= NEAR_CLONE_KINSHIP {
            let a = *self.balances.get(&parents[0])?;
            let b = *self.balances.get(&parents[1])?;
            return Some((a + b + inbreeding_echo(kinship)).min(ECHO_MAX));
        }
        let mut sum = 0;
        for c in &self.contributors {
            sum += *self.balances.get(c)?;
        }
        let mean = sum / (self.contributors.len() as i32 * 4);
        Some((mean + inbreeding_echo(kinship)).min(ECHO_MAX))
    }
}

/// Share of delivered voices that are near-clones, as a percentage; `0` when
/// there are none. `CreatureNeeds.kt:405`.
pub fn echo_exposure_percent(kinships: &[i32]) -> i32 {
    if kinships.is_empty() {
        0
    } else {
        kinships
            .iter()
            .filter(|&&k| k >= NEAR_CLONE_KINSHIP)
            .count() as i32
            * 100
            / kinships.len() as i32
    }
}

/// Integrity `0..=100`: retries cost 15 each, failure 40, each septic input 2,
/// each synapse beyond capacity 2. `CreatureNeeds.kt:420`.
pub fn integrity(attempt: i32, failed: bool, septic_inputs: i32, synapse_excess: i32) -> i32 {
    (100 - 15 * (attempt - 1)
        - if failed { 40 } else { 0 }
        - 2 * septic_inputs
        - 2 * synapse_excess)
        .clamp(0, 100)
}

// ------------------------------------------------------------- Resonance

/// Resonance a role is first observed with. `Resonance.kt:166`.
pub const RESONANCE_START: i32 = 5_000;
/// Resonance cap. `Resonance.kt:167`.
pub const RESONANCE_MAX: i32 = 10_000;
/// Credit for an accepted read. `Resonance.kt:170`.
pub const RESONANCE_READ: i32 = 400;
/// Credit for a reviewer's approval. `Resonance.kt:173`.
pub const RESONANCE_APPROVAL: i32 = 800;
/// Loss per barren run. `Resonance.kt:180`.
pub const RESONANCE_BARREN_RUN: i32 = 1_000;
/// Resonant at or above. `Resonance.kt:182`.
pub const RESONANCE_RESONANT: i32 = 5_000;
/// Faint at or above. `Resonance.kt:183`.
pub const RESONANCE_FAINT: i32 = 2_000;

/// Where a Resonance stands. `Resonance.kt:156-163`.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum ResonanceState {
    /// At least 5000.
    Resonant,
    /// 2000 to 4999.
    Faint,
    /// 1 to 1999.
    Fading,
    /// Zero.
    Silent,
}

/// State of a Resonance in hundredths.
pub fn resonance_state_of(hundredths: i32) -> ResonanceState {
    if hundredths >= RESONANCE_RESONANT {
        ResonanceState::Resonant
    } else if hundredths >= RESONANCE_FAINT {
        ResonanceState::Faint
    } else if hundredths > 0 {
        ResonanceState::Fading
    } else {
        ResonanceState::Silent
    }
}

/// What one producer-to-consumer path shows. `Resonance.kt:23-41`.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum ResonanceOutcome {
    /// No evidence either way.
    Unknown,
    /// The finished consumer reported its inputs and the artifact was not among them.
    Ignored,
    /// Reached the consumer, which did not complete.
    Delivered,
    /// Completed with it, reviewer verdict missing.
    Consumed,
    /// A worker completed with it, or a reviewer approved.
    Accepted,
    /// A reviewer turned it back.
    Rejected,
}

/// Consumer progress.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum ConsumerStatus {
    /// Finished successfully.
    Completed,
    /// Failed or escalated.
    Failed,
    /// Anything not finished.
    Pending,
}

/// A reviewer's stated verdict.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Verdict {
    /// Approve.
    Approve,
    /// Revise.
    Revise,
    /// Reject.
    Reject,
}

/// Judges one path. `delivered` is `None` when delivery is unreported (or the
/// consumer never ran). `Resonance.kt:49-76`.
pub fn resonance_outcome(
    delivered: Option<bool>,
    status: ConsumerStatus,
    reviewer: bool,
    verdict: Option<Verdict>,
) -> ResonanceOutcome {
    let Some(delivered) = delivered else {
        return ResonanceOutcome::Unknown;
    };
    if !delivered {
        return if status == ConsumerStatus::Pending {
            ResonanceOutcome::Unknown
        } else {
            ResonanceOutcome::Ignored
        };
    }
    if reviewer {
        if let Some(v) = verdict {
            return if v == Verdict::Approve {
                ResonanceOutcome::Accepted
            } else {
                ResonanceOutcome::Rejected
            };
        }
    }
    match status {
        ConsumerStatus::Completed if reviewer => ResonanceOutcome::Consumed,
        ConsumerStatus::Completed => ResonanceOutcome::Accepted,
        _ => ResonanceOutcome::Delivered,
    }
}

/// One judged path of a settled run. `Resonance.kt:94-99`.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct ResonancePath {
    /// The producing role.
    pub role: u32,
    /// The consuming task.
    pub consumer: u32,
    /// Outcome.
    pub outcome: ResonanceOutcome,
    /// True when the accepting consumer is a reviewer.
    pub reviewer: bool,
}

/// What a role's outputs earned in one run. `Resonance.kt:79-91`.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct ResonanceRunEvidence {
    /// Accepted worker reads.
    pub reads: i32,
    /// Accepted reviewer approvals.
    pub approvals: i32,
    /// Every downstream path known and none accepted.
    pub barren: bool,
    /// Hundredths earned after sharing a consumer's supply.
    pub credit: i32,
}

/// Per-role evidence: a consumer releases one read's (or approval's) worth,
/// split among the producers it accepted, rounded down. A role with no accepted
/// path that is not barren is absent. `Resonance.kt:131-145`.
pub fn resonance_evidence(paths: &[ResonancePath]) -> BTreeMap<u32, ResonanceRunEvidence> {
    let mut sharing: BTreeMap<u32, i32> = BTreeMap::new();
    for p in paths
        .iter()
        .filter(|p| p.outcome == ResonanceOutcome::Accepted)
    {
        *sharing.entry(p.consumer).or_insert(0) += 1;
    }
    let mut credit: BTreeMap<u32, i32> = BTreeMap::new();
    for p in paths
        .iter()
        .filter(|p| p.outcome == ResonanceOutcome::Accepted)
    {
        let pot = if p.reviewer {
            RESONANCE_APPROVAL
        } else {
            RESONANCE_READ
        };
        *credit.entry(p.role).or_insert(0) += pot / sharing[&p.consumer];
    }
    let mut by_role: BTreeMap<u32, Vec<&ResonancePath>> = BTreeMap::new();
    for p in paths {
        by_role.entry(p.role).or_default().push(p);
    }
    let mut out = BTreeMap::new();
    for (role, own) in by_role {
        let accepted = |rev: bool| {
            own.iter()
                .filter(|p| p.outcome == ResonanceOutcome::Accepted && p.reviewer == rev)
                .count() as i32
        };
        let (reads, approvals) = (accepted(false), accepted(true));
        let barren = reads + approvals == 0
            && own.iter().all(|p| {
                matches!(
                    p.outcome,
                    ResonanceOutcome::Ignored | ResonanceOutcome::Rejected
                )
            });
        if reads + approvals == 0 && !barren {
            continue;
        }
        out.insert(
            role,
            ResonanceRunEvidence {
                reads,
                approvals,
                barren,
                credit: credit.get(&role).copied().unwrap_or(0),
            },
        );
    }
    out
}

/// Applies one settled run's evidence to the Resonance. A role with no evidence
/// is untouched. `Resonance.kt:193-203`.
pub fn advance_resonance(
    balances: &mut BTreeMap<u32, i32>,
    evidence: &BTreeMap<u32, ResonanceRunEvidence>,
) {
    for (role, e) in evidence {
        let before = balances.get(role).copied().unwrap_or(RESONANCE_START);
        let after = if e.barren {
            before - RESONANCE_BARREN_RUN
        } else {
            before + e.credit
        };
        balances.insert(*role, after.clamp(0, RESONANCE_MAX));
    }
}

/// A role as the retirement rule sees it.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct RoleInfo {
    /// Role id.
    pub id: u32,
    /// Enabled.
    pub enabled: bool,
    /// An agent (not programmatic).
    pub is_agent: bool,
    /// The Antagonist never falls silent.
    pub is_antagonist: bool,
    /// Hatched from a run (founders are never retired).
    pub hatched: bool,
}

/// Roles that may be retired: enabled, hatched, non-antagonist agents whose
/// Resonance is exactly zero, in id order. `Resonance.kt:211-215`.
///
/// Ambiguity kept from Kotlin: Kotlin sorts by the id's string; ids here are
/// numbers, so the order is numeric.
pub fn silent_roles(roles: &[RoleInfo], balances: &BTreeMap<u32, i32>) -> Vec<u32> {
    let mut ids: Vec<u32> = roles
        .iter()
        .filter(|r| {
            r.enabled
                && r.is_agent
                && !r.is_antagonist
                && r.hatched
                && balances.get(&r.id) == Some(&0)
        })
        .map(|r| r.id)
        .collect();
    ids.sort_unstable();
    ids
}

// -------------------------------------------------------------- Bridge

/// Mapping (not Kotlin): an Insane (septic) Echo is flagged `CircularReasoning`.
pub fn flag_for_echo(echo_hundredths: i32) -> Option<HygieneFlag> {
    (echo_state_of(echo_hundredths / 100) == EchoState::Insane)
        .then_some(HygieneFlag::CircularReasoning)
}

/// Mapping (not Kotlin): spent Resonance begins culling a flagged node.
pub fn cull_trigger_for_resonance(resonance_hundredths: i32) -> Option<LifecycleTrigger> {
    (resonance_state_of(resonance_hundredths) == ResonanceState::Silent)
        .then_some(LifecycleTrigger::BeginCull)
}
