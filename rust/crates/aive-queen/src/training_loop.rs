//! The training round driver: after a round's review is in, the Nanny rules, the Antagonist challenges once, the Nanny
//! answers once and, on a remaining disagreement, the queen settles the dispute; then the next round is launched, the
//! loop stops, or the keeper is offered the specialist. Both loops are step functions (`exchange` for the ruling, `round`
//! for the round around it): a step takes where the loop stood (`state`, which the app carries back untouched) and what
//! came of the last effect, and gives the next state and what to do. The app asks the creatures, reads and writes its
//! stores and words what is said. The rules of a ruling itself are in `training`.

use serde::{Deserialize, Serialize};

use crate::nanny::{blank, take, trim};
use crate::text::{line, note_id};
use crate::{read, unknown, write};

mod exchange;
mod round;

/// The most rows one round carries to the next swarm.
const CARRY_MAX: usize = 4;
const CARRY_TEXT_MAX: i64 = 200;
const CARRY_TARGET_MAX: i64 = 60;

pub(crate) fn call(op: &str, json: &str) -> Result<String, String> {
    match op {
        "exchange" => write(&exchange::step(read(json)?)?),
        "round" => write(&round::step(read(json)?)?),
        "answerPrompt" => write(&exchange::answer_prompt(&read(json)?)),
        "satisfiedPrompt" => write(&exchange::satisfied_prompt(&read(json)?)),
        "satisfied" => write(&exchange::parse_satisfied(&read::<String>(json)?)),
        "carryForward" => write(&carry_forward(&read(json)?)),
        "adoptedNote" => write(&adopted_note(&read(json)?)),
        "launch" => write(&launch(&read(json)?)),
        "variantName" => write(&variant_name(&read(json)?)),
        _ => Err(unknown(op)),
    }
}

/// What a finished round found, and the ids already in the ledger.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct CarryAsk {
    run_id: String,
    domain: String,
    ruling_reason: Option<String>,
    findings: Vec<String>,
    existing: Vec<String>,
}

/// One row for the improvement ledger, as far as these rules word it.
#[derive(PartialEq, Debug, Serialize)]
struct Carried {
    id: String,
    target: String,
    summary: String,
    evidence: String,
}

/// The ruling's reason and the reviewer's findings as rows the next swarm's planning reads. Each row is carried once: the
/// same run and place give the same id.
fn carry_forward(ask: &CarryAsk) -> Vec<Carried> {
    let report = ask
        .ruling_reason
        .iter()
        .filter(|r| !blank(r))
        .map(|r| format!("Training report: {r}"));
    let findings = ask.findings.iter().filter(|f| !blank(f)).cloned();
    report
        .chain(findings)
        .take(CARRY_MAX)
        .enumerate()
        .filter_map(|(index, found)| {
            let id = format!("nanny:training:{}:{index}", ask.run_id);
            if ask.existing.contains(&id) {
                return None;
            }
            Some(Carried {
                id,
                target: line(&ask.domain, CARRY_TARGET_MAX),
                summary: line(&format!("Training: {found}"), CARRY_TEXT_MAX),
                evidence: line(
                    "Found while training a specialist for the domain above; carried to the next swarm.",
                    CARRY_TEXT_MAX,
                ),
            })
        })
        .collect()
}

/// A round's run and what it trained for.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct AdoptedAsk {
    run_id: String,
    domain: String,
}

/// What she says once a specialist is adopted: the app adds where it leads.
#[derive(Serialize)]
struct Adopted {
    id: String,
    voice: &'static str,
    args: Vec<String>,
}

/// Her note when the keeper approved and she adopted the specialist.
fn adopted_note(ask: &AdoptedAsk) -> Adopted {
    let voice = "TrainingAdopted";
    Adopted {
        id: note_id(&[&ask.run_id, "training", voice]),
        voice,
        args: vec![line(&ask.domain, 40)],
    }
}

/// A round about to be launched.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct LaunchAsk {
    parent_name: String,
    domain: String,
    round: i32,
}

/// What the round's run is for, and whether it is put on show.
#[derive(PartialEq, Debug, Serialize)]
struct Launch {
    objective: String,
    /// The first round is what the keeper asked to see; a later one goes on wherever the keeper is looking.
    show: bool,
}

fn launch(ask: &LaunchAsk) -> Launch {
    let domain = ask.domain.replace('\n', " ");
    Launch {
        objective: format!(
            "Train a specialist {} for {}",
            ask.parent_name,
            take(trim(&domain), 80)
        ),
        show: ask.round == 1,
    }
}

/// The generic role's name and the domain a variant of it was trained for.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct VariantAsk {
    parent_name: String,
    domain: String,
}

/// What an adopted specialist is called.
fn variant_name(ask: &VariantAsk) -> String {
    format!("{} · {}", ask.parent_name, take(trim(&ask.domain), 40))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn carry(existing: &[&str], findings: &[&str]) -> Vec<Carried> {
        carry_forward(&CarryAsk {
            run_id: "r1".to_owned(),
            domain: "tax law".to_owned(),
            ruling_reason: Some("Won on f2".to_owned()),
            findings: findings.iter().map(|f| (*f).to_owned()).collect(),
            existing: existing.iter().map(|f| (*f).to_owned()).collect(),
        })
    }

    #[test]
    fn the_ruling_and_findings_are_carried_once() {
        let rows = carry(&[], &["Missed edge cases", " "]);
        assert_eq!(rows.len(), 2);
        assert_eq!(rows[0].id, "nanny:training:r1:0");
        assert_eq!(rows[0].summary, "Training: Training report: Won on f2");
        assert_eq!(rows[1].summary, "Training: Missed edge cases");
        let ids: Vec<&str> = rows.iter().map(|r| r.id.as_str()).collect();
        assert!(carry(&ids, &["Missed edge cases"]).is_empty());
        assert_eq!(carry(&[], &["a", "b", "c", "d"]).len(), CARRY_MAX);
    }

    #[test]
    fn only_the_first_round_is_shown_and_names_are_capped() {
        let ask = |round| LaunchAsk {
            parent_name: "Reviewer".to_owned(),
            domain: " tax\nlaw ".to_owned(),
            round,
        };
        assert_eq!(
            launch(&ask(1)),
            Launch {
                objective: "Train a specialist Reviewer for tax law".to_owned(),
                show: true,
            }
        );
        assert!(!launch(&ask(2)).show);
        let long = VariantAsk {
            parent_name: "Reviewer".to_owned(),
            domain: "x".repeat(50),
        };
        assert_eq!(
            variant_name(&long),
            format!("Reviewer · {}", "x".repeat(40))
        );
    }

    #[test]
    fn the_adopted_note_has_a_stable_id() {
        let note = adopted_note(&AdoptedAsk {
            run_id: "r1".to_owned(),
            domain: "tax law".to_owned(),
        });
        assert_eq!(note.voice, "TrainingAdopted");
        assert_eq!(note.id, note_id(&["r1", "training", "TrainingAdopted"]));
    }
}
