//! The governance Orchestrator's review of a Nanny report that passed the Antagonist.

use serde::{Deserialize, Serialize};

use super::{lines, trim};

/// What the Orchestrator is asked to do.
const ORCHESTRATOR_OBJECTIVE: &str = "\
Review the attached Nanny report after its Antagonist pass. Judge whether
the evidence and counter-evidence justify escalating its recommendations for user
consideration. Do not implement any recommendation. Your FIRST nonblank line must
be exactly `VERDICT: APPROVE` or `VERDICT: REJECT`. Then provide concise reasons,
unresolved counterpoints, and the specific evidence that determined the verdict.";

/// The instructions the review is asked under.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Instructions {
    swarm_instructions: String,
    role_instructions: String,
}

/// A labelled block of context.
#[derive(Serialize)]
pub(crate) struct Block {
    label: &'static str,
    content: String,
}

/// The Orchestrator's review as it is asked.
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Asked {
    objective: &'static str,
    role_instructions: String,
    acceptance_criteria: [&'static str; 3],
    stable_prefix: [Block; 2],
    /// The label of the report's text.
    report_label: &'static str,
    /// The label of the Antagonist's review.
    review_label: &'static str,
}

pub(crate) fn orchestrator_review(under: &Instructions) -> Asked {
    Asked {
        objective: ORCHESTRATOR_OBJECTIVE,
        role_instructions: format!(
            "{}\n\n{}",
            under.swarm_instructions, under.role_instructions
        ),
        acceptance_criteria: [
            "The first nonblank line is VERDICT: APPROVE or VERDICT: REJECT.",
            "The review addresses both evidence and counter-evidence.",
            "No model, role, workflow, or memory mutation is performed.",
        ],
        stable_prefix: [
            Block {
                label: "Governance",
                content: "Ordinary workflow execution is globally paused.".to_owned(),
            },
            Block {
                label: "Role",
                content: under.role_instructions.clone(),
            },
        ],
        report_label: "Nanny report",
        review_label: "Antagonist review",
    }
}

/// `APPROVE` or `REJECT` when the first non-blank line is `VERDICT:` and that word, in either case; nothing otherwise,
/// so a line that only mentions a verdict gives none.
pub(crate) fn orchestrator_verdict(review: &str) -> Option<String> {
    let all = lines(review);
    let first = all.iter().map(|l| trim(l)).find(|l| !l.is_empty())?;
    let (label, value) = first.split_once(':')?;
    label
        .eq_ignore_ascii_case("VERDICT")
        .then(|| trim(value).to_uppercase())
        .filter(|v| v == "APPROVE" || v == "REJECT")
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_orchestrator_verdict_is_read_from_the_first_line() {
        let verdict = |text| orchestrator_verdict(text);
        assert_eq!(
            verdict("\n  VERDICT: approve \nwhy").as_deref(),
            Some("APPROVE")
        );
        assert_eq!(verdict("VERDICT: REJECT").as_deref(), Some("REJECT"));
        assert_eq!(verdict("Orchestrator review.\nVERDICT: APPROVE"), None);
        assert_eq!(verdict("I cannot say VERDICT: APPROVE"), None);
        assert_eq!(verdict("verdict: reject").as_deref(), Some("REJECT"));
        assert_eq!(verdict("VERDICT: MAYBE"), None);
        assert_eq!(verdict(""), None);
    }

    #[test]
    fn the_review_is_asked_under_both_instructions() {
        let asked = orchestrator_review(&Instructions {
            swarm_instructions: "swarm".to_owned(),
            role_instructions: "role".to_owned(),
        });
        assert_eq!(asked.role_instructions, "swarm\n\nrole");
        assert_eq!(asked.objective.lines().count(), 5);
        assert_eq!(asked.stable_prefix[1].content, "role");
    }
}
