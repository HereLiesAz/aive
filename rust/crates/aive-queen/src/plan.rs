//! The plan before it runs: the requirements it is checked against (`requirements`), what a reviewer is asked and how
//! the reply is read (`review`), how big it is and how it is raised from several drafts (`shape`), the two creatures that
//! plan and review (`staffing`), what the planner is told of a new objective (`instruction`), the facts she reads out of
//! a lookup (`research`) and the steps she proposes to add to a running swarm (`proposer`).
//!
//! The app keeps the plans and roles, redacts and cleans text from outside, and asks the models. Lengths are counted in
//! UTF-16 units.

use std::sync::LazyLock;

use regex::Regex;
use serde::Serialize;

use crate::{read, unknown, write};

pub(crate) use requirements::{Verdict, MAX_GOAL_CLAUSES, MAX_PLAN_STEPS};
pub(crate) use research::MAX_RESEARCH_FACTS;
pub(crate) use review::MAX_VERDICT_CHARS;
pub(crate) use shape::{first_step, override_instruction};

mod instruction;
mod proposer;
mod requirements;
mod research;
mod review;
mod shape;
mod staffing;

/// The numbers of these rules that the app reads too. The first, second and last are where the values an agent queen may
/// set start; a call that uses one takes hers.
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct Limits {
    max_plan_steps: usize,
    max_goal_clauses: usize,
    max_verdict_chars: usize,
    max_research_facts: usize,
}

const LIMITS: Limits = Limits {
    max_plan_steps: requirements::MAX_PLAN_STEPS,
    max_goal_clauses: requirements::MAX_GOAL_CLAUSES,
    max_verdict_chars: review::MAX_VERDICT_CHARS,
    max_research_facts: research::MAX_RESEARCH_FACTS,
};

/// A pattern written as the app writes it: `\s`, `\d`, `\w` and `\b` mean ASCII, and case is not told apart.
fn pattern(written: &str) -> Regex {
    let ascii = written
        .replace(r"\s", r"[ \t\n\x0B\x0C\r]")
        .replace(r"\d", "[0-9]")
        .replace(r"\w", "(?-i:[0-9A-Za-z_])")
        .replace(r"\b", r"(?-u:\b)");
    Regex::new(&format!("(?i){ascii}")).expect("the pattern is fixed and valid")
}

/// The words of `text`, broken at runs of ASCII white space.
fn words(text: &str) -> impl Iterator<Item = &str> {
    text.split([' ', '\t', '\n', '\u{B}', '\u{C}', '\r'])
        .filter(|word| !word.is_empty())
}

/// The pattern of a step's id in her proposals.
static STEP_ID: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(r"\A[a-z0-9][a-z0-9-]{0,39}\z").expect("the pattern is fixed and valid")
});

pub(crate) fn call(op: &str, json: &str) -> Result<String, String> {
    match op {
        "limits" => write(&LIMITS),
        "asksForReview" => write(&requirements::asks_for_review(&read::<String>(json)?)),
        "stepLimit" => {
            let ask: requirements::StepLimitAsk = read(json)?;
            write(&requirements::step_limit(&ask.objective, ask.max_steps))
        }
        "requirements" => write(&requirements::extract(&read(json)?)),
        "checkPure" => write(&requirements::check_pure(&read(json)?)),
        "approves" => write(&requirements::approves(&read::<Vec<_>>(json)?)),
        "bisociationProblem" => write(&requirements::bisociation_problem(&read(json)?)),
        "bisociationPair" => write(&requirements::bisociation_pair(&read(json)?)),
        "bisociationInstruction" => write(&requirements::planner_instruction(read(json)?)),
        "synthesisMode" => write(requirements::synthesis_mode(&read::<String>(json)?)),
        "replyLines" => write(&review::reply(&read(json)?)),
        "verdict" => write(&review::verdict(&read::<String>(json)?)),
        "reviewPrompt" => write(&review::prompt(&read(json)?)),
        "reviewerRole" => write(&review::reviewer_role(&read::<Vec<_>>(json)?)),
        "keptSuggestions" => write(&review::kept_suggestions(&read::<Vec<_>>(json)?)),
        "rework" => write(&review::rework(&read::<String>(json)?)),
        "goalWords" => write(&shape::goal_words(&read::<String>(json)?)),
        "bigForSmallGoal" => write(&shape::big_for_small_goal(&read(json)?)),
        "sizeReason" => write(shape::reason_for(&read::<Vec<_>>(json)?)),
        "measure" => write(&shape::measure(&read(json)?)),
        "smallestPlanInstruction" => write(shape::SMALLEST_PLAN_INSTRUCTION),
        "overrideInstruction" => write(shape::override_instruction(&read::<String>(json)?)?),
        "firstStep" => write(&shape::first_step(&read::<Vec<_>>(json)?)),
        "lensInstructions" => write(&shape::LENS_INSTRUCTIONS),
        "mergeInstruction" => write(&shape::merge_instruction(&read::<Vec<_>>(json)?)),
        "keptParents" => write(&shape::kept_parents(&read(json)?)),
        "chooseParent" => write(&shape::choose_parent(&read(json)?)),
        "distance" => write(&shape::distance_between(&read(json)?)),
        "violations" => write(&staffing::violations(&read(json)?)),
        "staff" => write(&staffing::staff(&read(json)?)),
        "staffingMissing" => write(&staffing::staffing_missing(read(json)?)),
        "newWorkflowInstruction" => write(&instruction::new_workflow(&read(json)?)),
        "researchPrompt" => write(&research::prompt(&read(json)?)),
        "researchCandidates" => write(&research::candidates(&read(json)?)),
        "researchKept" => write(&research::kept(&read(json)?)),
        "researchReference" => write(&research::reference(&read(json)?)),
        "revisionPrompt" => write(&proposer::prompt(&read(json)?)),
        "revisionSteps" => write(&proposer::parse(&read(json)?)),
        _ => Err(unknown(op)),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_pattern_keeps_its_classes_ascii() {
        assert!(pattern(r"\bmust\b").is_match("It MUST hold"));
        assert!(!pattern(r"\bmust\b").is_match("mustard"));
        assert!(pattern(r"\bmust\b").is_match("émust"));
        assert!(!pattern(r"a\sb").is_match("a\u{A0}b"));
        assert!(!pattern(r"\d").is_match("\u{663}"));
    }

    #[test]
    fn a_call_crosses_as_json() {
        assert_eq!(call("goalWords", r#""a  b""#), Ok("2".to_owned()));
        assert!(call("nothing", "null").is_err());
    }
}
