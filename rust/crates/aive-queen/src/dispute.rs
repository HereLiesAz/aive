//! Disputes between two creatures: the prompts and reply parsers, the rule that nothing starts until both agree, the
//! records kept of the deliberation, the small swarm that tries disputed options, and what she says about it all.
//!
//! The parts that talk with a model are step functions. A step takes where the dispute stood (`state`, which the app
//! carries back untouched) and what came of the last effect, and gives the next state and the effects to perform: a
//! model to call, a record to write, something to run. The app only performs them. Lengths are counted in UTF-16 units,
//! as the app counts them.

use indexmap::IndexMap;
use serde::{Deserialize, Serialize};

use crate::{read, unknown, write};

pub(crate) mod case;
mod notes;
mod records;
mod ruling;
mod settle;
mod testswarm;

/// One way a dispute can end. A safe option never relaxes a gate.
#[derive(Debug, Clone, Deserialize)]
pub(crate) struct Choice {
    id: String,
    summary: String,
    safe: bool,
}

/// A disagreement. The facts are the only things a ruling may cite, by id, in the order they were listed.
#[derive(Debug, Clone, Deserialize)]
pub(crate) struct Dispute {
    question: String,
    options: Vec<Choice>,
    facts: IndexMap<String, String>,
}

/// One of the two creatures in a dispute.
#[derive(Debug, Clone, Deserialize)]
pub(crate) struct Party {
    id: String,
    name: String,
}

/// What a bounded investigation is.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub(crate) enum InvestigationKind {
    Research,
    Test,
}

/// A bounded investigation she commissions: what she lacks, and the safe options a test would try.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Investigation {
    kind: InvestigationKind,
    missing_fact: String,
    option_ids: Vec<String>,
}

/// A ruling: the option, why, and whether a model made it.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Ruled {
    option_id: String,
    reason: String,
    by_model: bool,
}

/// How a dispute ended.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "type")]
pub(crate) enum Outcome {
    Ruled(Ruled),
    NeedsKeeper { why: String },
    Investigate { request: Investigation },
}

/// What her one-line approach is.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub(crate) enum ApproachKind {
    Rule,
    Research,
    Test,
}

/// Her approach in one line, and which listed fact, or missing fact, it rests on.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Approach {
    kind: ApproachKind,
    line: String,
    fact_ids: Vec<String>,
    missing: Option<String>,
}

/// A disputant's answer to her approach.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Answer {
    agrees: bool,
    fact_id: Option<String>,
    objection: String,
    persuaded_by: Option<String>,
}

/// One statement of her approach and what each disputant answered, in the order they were asked.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub(crate) struct Round {
    approach: Approach,
    answers: IndexMap<String, Answer>,
}

/// One disputant's objection to her approach.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Objection {
    disputant_id: String,
    text: String,
    fact_id: Option<String>,
}

/// Why she did not proceed and the keeper has it.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub(crate) enum Reason {
    NotAgreed,
    QueenUnavailable,
    NotTwoParties,
    NoApproach,
    StillUnsure,
    CannotInvestigate,
}

/// What the keeper is given.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub(crate) struct Escalation {
    reason: Reason,
    approach: Option<Approach>,
    objections: Vec<Objection>,
    missing: Option<String>,
}

/// How a dispute that needed agreement ended. Only `Agreed` gives something to carry out.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "type")]
pub(crate) enum Resolution {
    Agreed {
        outcome: Outcome,
        approach: Approach,
    },
    Escalated {
        escalation: Escalation,
    },
}

impl Resolution {
    /// The option she ruled for, when both agreed to a ruling: the only resolution that names one.
    pub(crate) fn ruled_option(&self) -> Option<&str> {
        match self {
            Resolution::Agreed {
                outcome: Outcome::Ruled(ruled),
                ..
            } => Some(&ruled.option_id),
            _ => None,
        }
    }

    /// The keeper has it, with no approach and nothing objected.
    fn keeper(reason: Reason) -> Self {
        Self::stated(reason, None, Vec::new())
    }

    /// The keeper has it, with her approach, the objections to it and what it says is missing.
    fn stated(reason: Reason, approach: Option<&Approach>, objections: Vec<Objection>) -> Self {
        Self::Escalated {
            escalation: Escalation {
                reason,
                approach: approach.cloned(),
                objections,
                missing: approach.and_then(|a| a.missing.clone()),
            },
        }
    }
}

/// Where a filed objection stands.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub(crate) enum DissentStatus {
    Open,
    Withdrawn,
    Resolved,
}

/// One entry of the dissent record.
#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Dissent {
    id: i64,
    party_id: String,
    objection: String,
    material: bool,
    status: DissentStatus,
}

/// One participant's own report that an argument changed its mind.
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Persuaded {
    case_key: String,
    party_id: String,
    argument: String,
    round: usize,
}

/// A fact an investigation added, under the id she can cite it by.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub(crate) struct Finding {
    id: String,
    text: String,
}

/// What became of a claim when it was checked again.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
pub(crate) enum Replicated {
    Confirmed,
    Failed,
    Inconclusive,
}

/// One replication to record.
#[derive(Debug, Serialize)]
pub(crate) struct ReplicationEntry {
    result: Replicated,
    note: String,
}

/// Something the app performs for a step. `Ask`, `Launch`, `Findings` and `ReadTest` are answered in the next step;
/// `Done` ends the conversation.
#[derive(Debug, Serialize)]
#[serde(tag = "type", rename_all_fields = "camelCase")]
pub(crate) enum Effect {
    /// Call a model: the queen's when `by` is none, else that disputant's.
    Ask {
        by: Option<String>,
        prompt: String,
    },
    Log {
        line: String,
    },
    /// Who the rotation chose.
    Facilitator {
        party: String,
        reason: String,
    },
    /// The chosen facilitator had no model, so the queen's spoke.
    FacilitatorFallback {
        party: String,
    },
    /// The option a party named before it heard anything else.
    Assessment {
        party: String,
        option: String,
    },
    Persuasion {
        party: String,
        argument: String,
        round: usize,
    },
    /// File a material objection.
    FileDissent {
        party: String,
        objection: String,
    },
    /// The dissenting party accepted: its entry is resolved.
    ResolveDissent {
        id: i64,
    },
    RecordFacilitation {
        party: String,
    },
    SaveDissent,
    /// Start the investigation; the next step is told the id it got, or none.
    Launch {
        request: Investigation,
    },
    Notes {
        notes: Vec<notes::Note>,
    },
    /// Fetch what a research left under `id`.
    Findings {
        id: String,
    },
    Replicate {
        claim_id: String,
        by: String,
        entries: Vec<ReplicationEntry>,
    },
    /// Wait for the test run's report and read it back.
    ReadTest {
        id: String,
    },
    NoteEnding {
        resolution: Box<Resolution>,
    },
    RecordPersuasion {
        reports: Vec<Persuaded>,
    },
    /// Say how far the cited facts are anchored; `facts` are those listed beside the dispute's own.
    Anchor {
        facts: Vec<Finding>,
        resolution: Box<Resolution>,
    },
    Done {
        resolution: Box<Resolution>,
    },
}

/// Runs one dispute operation on `json`.
pub(crate) fn call(op: &str, json: &str) -> Result<String, String> {
    match op {
        "prompt" => write(&ruling::prompt(&read(json)?)),
        "ruling" => write(&ruling::accept_call(read(json)?)),
        "byRules" => write(&ruling::by_rules(&read(json)?)),
        "outcome" => write(&ruling::outcome(read(json)?)),
        "gate" => write(&ruling::gate_call(read(json)?)),
        "answer" => write(&ruling::answer_call(read(json)?)),
        "assessed" => write(&ruling::assessed_call(read(json)?)),
        "findings" => write(&ruling::findings(&read::<Vec<String>>(json)?)),
        "settle" => write(&settle::call(read(json)?)),
        "case" => write(&case::call(read(json)?)),
        "ledgerRecord" => write(&records::ledger_record(&read(json)?)),
        "ledgerReveal" => write(&records::ledger_reveal(&read(json)?)),
        "ledgerMissing" => write(&records::ledger_missing(read(json)?)),
        "dissentChange" => write(&records::dissent_change(&read(json)?)),
        "unresolved" => write(&records::unresolved(&read::<Vec<_>>(json)?)),
        "facilitator" => write(&records::facilitator(&read(json)?)),
        "pacing" => write(&records::pacing(read(json)?)),
        "replicationOf" => write(&records::replication_call(&read(json)?)),
        "reruns" => write(&records::reruns(&read(json)?)),
        "testSwarm" => write(&testswarm::swarm(&read(json)?)),
        "testReport" => write(&testswarm::report_facts(&read(json)?)),
        "testObjective" => write(&testswarm::objective(&read::<String>(json)?)),
        "notes" => write(&notes::dispute_call(&read(json)?)),
        "persuaded" => write(&notes::persuaded_call(&read(json)?)),
        "fallbackNote" => write(&notes::fallback_call(&read(json)?)),
        "movedNote" => write(&notes::moved_call(&read(json)?)),
        _ => Err(unknown(op)),
    }
}
