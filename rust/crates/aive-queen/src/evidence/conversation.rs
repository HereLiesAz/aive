//! What a later turn is told of a conversation, what of its transcript may be banked, and when an unattended
//! reconsideration is due. Excerpts are untrusted: not verified facts and not a record of resolved disagreement.

use std::collections::HashSet;

use serde::{Deserialize, Serialize};

use super::{blank, take, take_last, trim, units};

/// The spacing of unattended retries; failed and cancelled attempts consume it too.
const BACKGROUND_EVIDENCE_RETRY_MILLIS: i64 = 10 * 60_000;
/// How much of a conversation a later turn is told.
const CONTEXT_UNITS: usize = 1800;

/// One specialist's returned assessment.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Assessment {
    role: String,
    text: String,
    source_id: Option<String>,
    model_id: Option<String>,
    specialist_id: Option<String>,
    cross_examination: bool,
    responds_to: Option<i64>,
    persuaded_by: Option<i64>,
    observation_ids: Vec<String>,
}

/// One completed advisory turn.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Turn {
    question: String,
    answer: Option<String>,
    assessments: Vec<Assessment>,
    automatic_reconsideration: bool,
    asked_by: Option<String>,
}

/// Recent dialogue and a separately bounded sample of each specialist's latest actual assessment, not merely the
/// facilitator's reading of them. A failed turn cannot erase them.
pub(super) fn context(turns: Vec<Turn>) -> String {
    let dialogue = turns
        .iter()
        .map(|t| {
            let author = if t.automatic_reconsideration {
                "Host reconsideration of earlier question".to_owned()
            } else if let Some(program) = &t.asked_by {
                format!("Another program ({program})")
            } else {
                "Keeper".to_owned()
            };
            format!(
                "{author}: {}\nAive: {}",
                t.question,
                t.answer.as_deref().unwrap_or_default()
            )
        })
        .collect::<Vec<_>>()
        .join("\n");
    let Some(assessments) = turns
        .iter()
        .rev()
        .find(|t| !t.assessments.is_empty())
        .map(|t| &t.assessments)
    else {
        return take_last(&dialogue, CONTEXT_UNITS).into_owned();
    };
    let mut roles = HashSet::new();
    let mut latest: Vec<&Assessment> = assessments
        .iter()
        .rev()
        .filter(|a| roles.insert(a.role.as_str()))
        .collect();
    latest.reverse();
    let sample = &latest[latest.len().saturating_sub(4)..];
    let mut notes = sample
        .iter()
        .map(|a| {
            let persuasion = a
                .persuaded_by
                .and_then(|n| usize::try_from(n - 1).ok())
                .and_then(|i| assessments.get(i))
                .map(|previous| {
                    format!(
                        " (reports persuaded by {}: {})",
                        take(&previous.role, 40),
                        take(&previous.text, 100)
                    )
                })
                .unwrap_or_default();
            format!("{}{persuasion}: {}", take(&a.role, 40), take(&a.text, 225))
        })
        .collect::<Vec<_>>()
        .join("\n");
    if latest.len() > sample.len() {
        notes.push_str("\nAdditional participants' positions omitted.");
    }
    let reference = format!(
        "\nLatest available specialist assessment excerpts (unverified; may be from an earlier turn):\n{notes}"
    );
    let reference = take(&reference, CONTEXT_UNITS);
    let room = CONTEXT_UNITS.saturating_sub(units(&reference));
    format!("{}{reference}", take_last(&dialogue, room))
}

/// A retained transcript to be banked.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct History {
    turns: Vec<Turn>,
    /// The most turns a conversation keeps.
    max_turns: usize,
    /// How a joined program's question is labelled, so it is never taken for the keeper's own words.
    program_label: String,
    facilitator_role: String,
}

/// One piece of retained transcript to bank.
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Utterance {
    slot: String,
    text: String,
    label: String,
    source_kind: &'static str,
    role_id: Option<String>,
}

/// The retained transcript as separate deposits. Times and the facilitator's route were not recorded and are not
/// invented, and nothing says the excerpts are complete.
pub(super) fn history(ask: History) -> Vec<Utterance> {
    let mut out = Vec::new();
    let turns = &ask.turns[ask.turns.len().saturating_sub(ask.max_turns)..];
    for (index, turn) in turns.iter().enumerate() {
        let mut add =
            |slot: &str, text: &str, role: Option<&str>, label: &str, source_kind: &'static str| {
                let text = trim(text);
                if blank(text) {
                    return;
                }
                out.push(Utterance {
                    slot: format!("{index}:{slot}"),
                    text: text.to_owned(),
                    label: take(label, 512).into_owned(),
                    source_kind,
                    role_id: role.map(str::to_owned),
                });
            };
        if turn.asked_by.is_some() {
            let label = format!("{} (retained transcript)", ask.program_label);
            add("program", &turn.question, None, &label, "Message");
        } else if !turn.automatic_reconsideration {
            add(
                "keeper",
                &turn.question,
                None,
                "Keeper question (retained transcript)",
                "UserPrompt",
            );
        }
        for (slot, a) in turn.assessments.iter().enumerate() {
            if blank(&a.role) {
                continue;
            }
            let number = |n: Option<i64>, or: &str| n.map_or(or.to_owned(), |n| n.to_string());
            let label = format!(
                "Historical agent advisory excerpt (unverified); role={}; instance={}; configured Source={}; model={}; \
                 phase={}; utterance={}; respondsTo={}; persuadedBy={}; promptObservations={}",
                a.role,
                a.specialist_id.as_deref().unwrap_or("unknown"),
                a.source_id.as_deref().unwrap_or("unknown"),
                a.model_id.as_deref().unwrap_or("unknown"),
                if a.cross_examination {
                    "cross-examination"
                } else {
                    "initial"
                },
                slot + 1,
                number(a.responds_to, "not recorded"),
                number(a.persuaded_by, "not reported"),
                a.observation_ids.join(", ")
            );
            add(
                &format!("assessment:{slot}"),
                &a.text,
                Some(&a.role),
                &label,
                "AgentNote",
            );
        }
        if let Some(answer) = &turn.answer {
            add(
                "facilitator",
                answer,
                Some(&ask.facilitator_role),
                "Historical facilitator advisory excerpt (unverified); instance, Source and model unknown",
                "AgentNote",
            );
        }
    }
    out
}

/// The keeper's two permissions and the last attempt.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Permission {
    automatic_evidence: bool,
    background_evidence: bool,
    last_attempt: Option<i64>,
    now: i64,
}

/// Whether an unattended reconsideration may be tried now: both permissions, and the retry spacing since the last
/// attempt. A clock rolled back fails closed. This is a retry interval, not an argument quota.
pub(super) fn due(ask: Permission) -> bool {
    ask.automatic_evidence
        && ask.background_evidence
        && ask.last_attempt.is_none_or(|at| {
            ask.now >= at && ask.now.wrapping_sub(at) >= BACKGROUND_EVIDENCE_RETRY_MILLIS
        })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn said(role: &str, text: &str, persuaded_by: Option<i64>) -> Assessment {
        Assessment {
            role: role.to_owned(),
            text: text.to_owned(),
            source_id: None,
            model_id: None,
            specialist_id: None,
            cross_examination: false,
            responds_to: None,
            persuaded_by,
            observation_ids: vec!["x".to_owned(), "y".to_owned()],
        }
    }

    fn turn(question: &str, answer: Option<&str>, assessments: Vec<Assessment>) -> Turn {
        Turn {
            question: question.to_owned(),
            answer: answer.map(str::to_owned),
            assessments,
            automatic_reconsideration: false,
            asked_by: None,
        }
    }

    #[test]
    fn opposing_assessments_survive_a_failed_follow_up_within_the_bound() {
        let turns = vec![
            turn(
                "Which option?",
                Some("Choose X"),
                vec![
                    said(
                        "reviewer",
                        &format!("Support X. {}", "a".repeat(1100)),
                        None,
                    ),
                    said(
                        "skeptic",
                        &format!("Reject X. {}", "b".repeat(1100)),
                        Some(1),
                    ),
                ],
            ),
            turn(&"c".repeat(1400), None, Vec::new()),
        ];
        let history = context(turns);
        assert!(history.contains("Support X."));
        assert!(history.contains("Reject X."));
        assert!(history.contains("reports persuaded by reviewer"));
        assert!(history.contains("unverified; may be from an earlier turn"));
        assert_eq!(units(&history), CONTEXT_UNITS);
    }

    #[test]
    fn history_skips_reconsiderations_and_blank_text() {
        let mut reconsidered = turn(
            "Earlier question",
            Some("Actual facilitator reply"),
            vec![
                said("reviewer", "Changed my mind.", None),
                said(" ", "x", None),
            ],
        );
        reconsidered.automatic_reconsideration = true;
        let mut asked = turn("From outside", Some("  "), Vec::new());
        asked.asked_by = Some("tool".to_owned());
        let out = history(History {
            turns: vec![reconsidered, asked],
            max_turns: 16,
            program_label: "Program".to_owned(),
            facilitator_role: "orchestrator".to_owned(),
        });
        let texts: Vec<&str> = out.iter().map(|u| u.text.as_str()).collect();
        assert_eq!(
            texts,
            [
                "Changed my mind.",
                "Actual facilitator reply",
                "From outside"
            ]
        );
        assert!(out[0].label.ends_with("promptObservations=x, y"));
        assert_eq!(out[2].label, "Program (retained transcript)");
        assert_eq!(out[2].slot, "1:program");
    }

    #[test]
    fn attempts_are_spaced_and_need_both_permissions() {
        let run = |background, last_attempt, now| {
            due(Permission {
                automatic_evidence: true,
                background_evidence: background,
                last_attempt,
                now,
            })
        };
        assert!(run(true, None, 100));
        assert!(!run(false, None, 100));
        assert!(!run(true, Some(100), 600_099));
        assert!(run(true, Some(100), 600_100));
        assert!(!run(true, Some(100), 99));
    }
}
