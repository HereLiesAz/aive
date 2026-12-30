//! What she says in Messages about a dispute. Participant text is a bounded, control-stripped slot or quote, never part
//! of her sentence, and each note's id is stable for what it stands for.

use serde::{Deserialize, Serialize};

use super::ruling::MAX_MISSING_CHARS;
use super::{InvestigationKind, Outcome, Party, Persuaded, Reason, Resolution};
use crate::nanny::blank;
use crate::text::{line, note_id};

const MAX_APPROACH_QUOTE: i64 = 300;
const OBJECTION_QUOTE_MAX: i64 = 240;
/// A name or other short value inside a sentence.
const SLOT: i64 = 40;

/// A quoted line, under the label that says whose words it is.
#[derive(Debug, Serialize)]
pub(crate) struct Quote {
    label: &'static str,
    text: String,
}

/// One thing she says.
#[derive(Debug, Serialize)]
pub(crate) struct Note {
    id: String,
    voice: &'static str,
    args: Vec<String>,
    /// The run it links to.
    run: Option<String>,
    /// Whether it links to the Story.
    story: bool,
    quotes: Vec<Quote>,
}

fn quote(label: &'static str, raw: &str, max: i64) -> Quote {
    Quote {
        label,
        text: line(raw, max),
    }
}

/// How a dispute went: nothing for a ruling both agreed to (that is a ruling, not news); an agreed investigation; or,
/// for the keeper, her approach, each objection and what is missing.
pub(super) fn dispute(
    run_id: &str,
    dispute_key: &str,
    parties: &[Party],
    resolution: &Resolution,
    investigation_run_id: Option<&str>,
) -> Vec<Note> {
    let names: Vec<String> = parties.iter().map(|p| line(&p.name, SLOT)).collect();
    let args = vec![
        names.first().cloned().unwrap_or_default(),
        names.get(1).cloned().unwrap_or_default(),
    ];
    let note = |voice: &'static str, run: Option<String>, quotes: Vec<Quote>| Note {
        id: note_id(&[run_id, "dispute", dispute_key, voice]),
        voice,
        args: args.clone(),
        run,
        story: false,
        quotes,
    };
    match resolution {
        Resolution::Agreed {
            outcome: Outcome::Investigate { request },
            ..
        } => {
            let test = request.kind == InvestigationKind::Test;
            let voice = if test {
                "DisputeTesting"
            } else {
                "DisputeResearching"
            };
            vec![note(
                voice,
                investigation_run_id.filter(|_| test).map(str::to_owned),
                vec![quote(
                    "StillMissing",
                    &request.missing_fact,
                    MAX_MISSING_CHARS as i64,
                )],
            )]
        }
        Resolution::Agreed { .. } => Vec::new(),
        Resolution::Escalated { escalation } => {
            let voice = match escalation.reason {
                Reason::QueenUnavailable => "DisputeNeedsYouQueenAway",
                Reason::StillUnsure => "DisputeStillUnsure",
                Reason::CannotInvestigate => "DisputeCannotInvestigate",
                Reason::NotAgreed | Reason::NotTwoParties | Reason::NoApproach => "DisputeNeedsYou",
            };
            let mut quotes = Vec::new();
            if let Some(approach) = &escalation.approach {
                quotes.push(quote("QueenApproach", &approach.line, MAX_APPROACH_QUOTE));
            }
            for objection in &escalation.objections {
                let who = parties
                    .iter()
                    .find(|p| p.id == objection.disputant_id)
                    .map_or("", |p| p.name.as_str());
                let said = if blank(&objection.text) {
                    "No reason given."
                } else {
                    &objection.text
                };
                let cited = objection
                    .fact_id
                    .as_ref()
                    .map(|f| format!(" (fact {f})"))
                    .unwrap_or_default();
                quotes.push(quote(
                    "Objection",
                    &format!("{who}: {said}{cited}"),
                    OBJECTION_QUOTE_MAX,
                ));
            }
            if let Some(missing) = escalation.missing.as_deref().filter(|m| !blank(m)) {
                quotes.push(quote("StillMissing", missing, MAX_MISSING_CHARS as i64));
            }
            vec![note(voice, None, quotes)]
        }
    }
}

/// A note with slots alone.
fn said(id: String, voice: &'static str, args: Vec<String>) -> Note {
    Note {
        id,
        voice,
        args,
        run: None,
        story: false,
        quotes: Vec::new(),
    }
}

/// One note listing, in their own words, the participants who reported being persuaded; none when none did.
pub(super) fn persuaded(run_id: &str, case_key: &str, reports: &[Persuaded]) -> Option<Note> {
    if reports.is_empty() {
        return None;
    }
    let listed = reports[reports.len().saturating_sub(4)..]
        .iter()
        .map(|r| format!("{}: {}", line(&r.party_id, 24), line(&r.argument, 120)))
        .collect::<Vec<_>>()
        .join("; ");
    Some(said(
        note_id(&[run_id, "persuaded", case_key]),
        "DisputePersuaded",
        vec![listed],
    ))
}

/// The rotated facilitator had no model, so the queen's model spoke the proposal; one per case.
pub(super) fn fallback(run_id: &str, case_key: &str, facilitator: &str) -> Note {
    said(
        note_id(&[run_id, "facilitator-fallback", case_key]),
        "DisputeQueenSpoke",
        vec![line(facilitator, SLOT)],
    )
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct DisputeAsk {
    run_id: String,
    dispute_key: String,
    parties: Vec<Party>,
    resolution: Resolution,
    investigation_run_id: Option<String>,
}

pub(super) fn dispute_call(ask: &DisputeAsk) -> Vec<Note> {
    dispute(
        &ask.run_id,
        &ask.dispute_key,
        &ask.parties,
        &ask.resolution,
        ask.investigation_run_id.as_deref(),
    )
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct PersuadedAsk {
    run_id: String,
    case_key: String,
    reports: Vec<Persuaded>,
}

pub(super) fn persuaded_call(ask: &PersuadedAsk) -> Option<Note> {
    persuaded(&ask.run_id, &ask.case_key, &ask.reports)
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct FallbackAsk {
    run_id: String,
    case_key: String,
    facilitator: String,
}

pub(super) fn fallback_call(ask: &FallbackAsk) -> Note {
    fallback(&ask.run_id, &ask.case_key, &ask.facilitator)
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct MovedAsk {
    run_id: String,
    from: String,
    to: String,
    why: String,
}

/// The line in the Story that Automatic moved to another Source while settling a dispute; the id is stable per move.
pub(super) fn moved_call(ask: &MovedAsk) -> Note {
    Note {
        story: true,
        ..said(
            note_id(&[&ask.run_id, "dispute", "moved", &ask.from, &ask.to]),
            "DisputeMovedSource",
            [&ask.from, &ask.to, &ask.why]
                .map(|raw| line(raw, SLOT))
                .to_vec(),
        )
    }
}

#[cfg(test)]
mod tests {
    use super::super::ruling::tests::parties;
    use super::super::{Approach, ApproachKind, Escalation, Investigation, Objection, Ruled};
    use super::*;

    fn escalated(reason: Reason) -> Resolution {
        Resolution::keeper(reason)
    }

    fn voices(resolution: &Resolution) -> Vec<&'static str> {
        dispute("r", "q", &parties(), resolution, None)
            .iter()
            .map(|n| n.voice)
            .collect()
    }

    #[test]
    fn an_escalation_carries_her_approach_each_objection_and_what_is_missing() {
        let resolution = Resolution::Escalated {
            escalation: Escalation {
                reason: Reason::NotAgreed,
                approach: Some(Approach {
                    kind: ApproachKind::Research,
                    line: "I will research.".to_owned(),
                    fact_ids: Vec::new(),
                    missing: Some("the cost".to_owned()),
                }),
                objections: vec![
                    Objection {
                        disputant_id: "nanny".to_owned(),
                        text: "Too slow.".to_owned(),
                        fact_id: Some("f2".to_owned()),
                    },
                    Objection {
                        disputant_id: "antagonist".to_owned(),
                        text: String::new(),
                        fact_id: None,
                    },
                ],
                missing: Some("the cost".to_owned()),
            },
        };
        let said = dispute("run-1", "q", &parties(), &resolution, None);
        let labels: Vec<_> = said[0].quotes.iter().map(|q| q.label).collect();
        assert_eq!(
            labels,
            ["QueenApproach", "Objection", "Objection", "StillMissing"]
        );
        assert_eq!(said[0].args, ["Nanny", "Antagonist"]);
        assert!(said[0].quotes[1].text.contains("(fact f2)"));
        assert!(said[0].quotes[2].text.contains("No reason given"));
    }

    #[test]
    fn each_reason_has_its_own_words_and_a_test_links_to_its_run() {
        assert_eq!(
            voices(&escalated(Reason::QueenUnavailable)),
            ["DisputeNeedsYouQueenAway"]
        );
        assert_eq!(
            voices(&escalated(Reason::StillUnsure)),
            ["DisputeStillUnsure"]
        );
        assert_eq!(
            voices(&escalated(Reason::CannotInvestigate)),
            ["DisputeCannotInvestigate"]
        );
        assert_eq!(voices(&escalated(Reason::NoApproach)), ["DisputeNeedsYou"]);
        let approach = Approach {
            kind: ApproachKind::Test,
            line: "I will test".to_owned(),
            fact_ids: Vec::new(),
            missing: None,
        };
        let testing = Resolution::Agreed {
            outcome: Outcome::Investigate {
                request: Investigation {
                    kind: InvestigationKind::Test,
                    missing_fact: "which works".to_owned(),
                    option_ids: Vec::new(),
                },
            },
            approach: approach.clone(),
        };
        let said = dispute("r", "q", &parties(), &testing, Some("run-9"));
        assert_eq!(said[0].voice, "DisputeTesting");
        assert_eq!(said[0].run.as_deref(), Some("run-9"));
        let ruled = Resolution::Agreed {
            outcome: Outcome::Ruled(Ruled {
                option_id: "pass".to_owned(),
                reason: "x".to_owned(),
                by_model: true,
            }),
            approach,
        };
        assert!(voices(&ruled).is_empty());
    }

    #[test]
    fn persuasion_and_fallback_notes_are_one_per_case_and_bounded() {
        let report = |argument: &str| Persuaded {
            case_key: "case-1".to_owned(),
            party_id: "antagonist".to_owned(),
            argument: argument.to_owned(),
            round: 2,
        };
        let many = [report("The cost argument."), report(&"x".repeat(300))];
        let note = persuaded("r1", "case-1", &many).expect("a note");
        assert_eq!(
            note.id,
            persuaded("r1", "case-1", &many[..1]).expect("a note").id
        );
        assert!(note.args[0].contains("The cost argument."));
        assert!(note.args[0].len() < 400);
        assert!(persuaded("r1", "case-1", &[]).is_none());
        assert_ne!(
            fallback("r1", "case-1", "A").id,
            fallback("r1", "case-2", "A").id
        );
    }
}
