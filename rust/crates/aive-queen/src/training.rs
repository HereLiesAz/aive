//! The training swarm: its limits and definition, the Nanny's ruling and the Antagonist's one challenge, the step from a
//! ruling to what happens next, the lessons with their provenance, when she suggests a training, and the gate on adopting
//! what comes of one. The app launches the swarm, asks the creatures and keeps what is decided.
//!
//! A sum of money crosses as the app writes it (its `Double.toString`), so that it is printed as the app prints it and a
//! value JSON has no number for still arrives.

use serde::{Deserialize, Serialize};

use crate::{read, unknown, write};

mod lessons;
mod limits;
pub(crate) mod ruling;
mod suggest;
mod swarm;

pub(crate) use limits::{MAX_ROUNDS, PRACTICE_TASKS};

pub(crate) fn call(op: &str, json: &str) -> Result<String, String> {
    match op {
        "defaultLimits" => write(&limits::defaults(read(json)?)),
        "tightenLimits" => write(&limits::tighten(read(json)?)),
        "limitLoosens" => write(&limits::loosens(&read(json)?)),
        "trainerLimit" => write(&limits::trainer_limit(&read::<String>(json)?)),
        "overSpend" => write(&limits::over_spend_asked(&read(json)?)),
        "practiceScores" => write(&ruling::practice_scores(&read::<String>(json)?)),
        "rulingFacts" => write(&ruling::facts_asked(&read(json)?)),
        "parseRuling" => write(&ruling::parse_asked(&read(json)?)),
        "rulingPrompt" => write(&ruling::prompt(&read(json)?)),
        "rulingByRules" => write(&ruling::by_rules_asked(&read(json)?)),
        "settleRuling" => write(&ruling::settle(&read(json)?)),
        "challengePrompt" => write(&ruling::challenge_prompt(&read(json)?)),
        "parseChallenge" => write(&ruling::parse_challenge(&read(json)?)),
        "parseChallengeAnswer" => write(&ruling::parse_answer(&read(json)?)),
        "rulingOutcome" => write(&ruling::outcome(&read(json)?)),
        "dispute" => write(&ruling::dispute(&read(json)?)),
        "next" => write(&ruling::next(read(json)?)),
        "nextAfterDispute" => write(&ruling::next_after_dispute(read(json)?)),
        "notes" => write(&ruling::notes(&read(json)?)),
        "lessons" => write(&lessons::parse(&read::<String>(json)?)),
        "lessonLine" => write(&lessons::lesson_line(&read(json)?)),
        "domainSlug" => write(&lessons::domain_slug(&read::<String>(json)?)),
        "adoption" => write(&lessons::adoption(&read(json)?)),
        "adoptionRefusal" => write(&lessons::refusal(&read(json)?)),
        "draftRole" => write(&swarm::draft_role(&read(json)?)),
        "runInfo" => write(&swarm::run_info(&read(json)?)),
        "definition" => write(&swarm::definition(&read(json)?)),
        "reviewerFindings" => write(&swarm::reviewer_findings(&read::<String>(json)?)),
        "approval" => write(&swarm::approval(&read::<String>(json)?)),
        "candidates" => write(&suggest::candidates(&read(json)?)),
        _ => Err(unknown(op)),
    }
}

/// The limits in force: rounds, practice tasks per round, and a spend cap in USD (none: only the keeper's own caps).
#[derive(Clone, PartialEq, Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Limits {
    rounds: i32,
    tasks: i32,
    spend_usd: Option<String>,
}

/// How many of `of` practice tasks were judged to meet the criteria.
#[derive(Clone, Copy, PartialEq, Debug, Deserialize, Serialize)]
pub(crate) struct Score {
    met: i32,
    of: i32,
}

/// The baseline (the generic role) and the draft specialist, on the same tasks, and what the round cost.
#[derive(Clone, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Results {
    generic: Score,
    specialist: Score,
    spent_usd: Option<String>,
    /// Some spend could not be priced, so the sum is a floor and a cap cannot trust it.
    unpriced: bool,
}

/// A sum the app wrote; one that cannot be read compares as no number.
fn number(text: &str) -> f64 {
    text.parse().unwrap_or(f64::NAN)
}

/// The characters the app trims off a reply's line before it reads the line's name.
fn marked(c: char) -> bool {
    matches!(c, '*' | '`' | '_' | '-' | ' ')
}

#[cfg(test)]
mod fixtures {
    use super::*;

    pub(super) fn limits(rounds: i32, tasks: i32, spend: Option<&str>) -> Limits {
        Limits {
            rounds,
            tasks,
            spend_usd: spend.map(str::to_owned),
        }
    }

    pub(super) fn results(generic: i32, specialist: i32, spent: &str, unpriced: bool) -> Results {
        Results {
            generic: Score {
                met: generic,
                of: 3,
            },
            specialist: Score {
                met: specialist,
                of: 3,
            },
            spent_usd: Some(spent.to_owned()),
            unpriced,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_call_crosses_as_json() {
        let ask = r#"{"base":{"rounds":3,"tasks":3,"spendUsd":"1.0"},"trainer":{"rounds":2,"tasks":9,"spendUsd":"Infinity"}}"#;
        assert_eq!(
            call("tightenLimits", ask),
            Ok(r#"{"rounds":2,"tasks":3,"spendUsd":"1.0"}"#.to_owned())
        );
        assert!(call("nothing", "null").is_err());
    }
}
