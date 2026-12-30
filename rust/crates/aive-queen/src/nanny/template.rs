//! Template findings (docs/Step-Templates.md). The Nanny names a template as a finding's subject,
//! `template:<kind>:<id>@<version>` (kind is step or role), and offers a Rewrite solution (a quick change) or a
//! Restructure solution (a new generation) whose target is the proposed wording. Her words are model text and
//! untrusted; the numbers, the aim and the thresholds here come from the run's own record, counted here, never read from
//! her text.

use std::collections::HashMap;

use serde::{Deserialize, Serialize};

use super::findings::{Numbered, Report};
use super::{blank, lines, take, trim, Run, Step};
use crate::text::line;

/// The most of a solution's target that is taken as proposed wording.
const WORDING_CHARS: usize = 4_000;

/// The line a solution's target may start with to propose a tool ceiling for a role: `TOOLS: read_file, search`.
const TOOLS_MARK: &str = "TOOLS:";

/// The template a finding is about.
#[derive(Deserialize)]
pub(crate) struct Target {
    /// `Step` or `Role`.
    kind: String,
    id: String,
    pub(super) key: String,
}

/// Plain counts of one template's steps (or one role's) in one run.
#[derive(Serialize, Deserialize, Debug, Default, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Tally {
    steps: i64,
    completed: i64,
    failed: i64,
    rejected_outputs: i64,
    retried: i64,
    tokens: i64,
}

/// What a tally is asked with.
#[derive(Deserialize)]
pub(crate) struct Count {
    kind: String,
    id: String,
    steps: Vec<Step>,
    run: Run,
}

/// The tally for one template: steps made from it (any version), or steps a role was assigned.
fn tally(kind: &str, id: &str, steps: &[Step], run: &Run) -> Tally {
    let mut counts = Tally::default();
    for step in steps {
        let Some(task) = run.task_runs.iter().find(|t| t.task_id == step.id) else {
            continue;
        };
        let made_from = match kind {
            "Step" => step.template_id.as_deref(),
            _ => task.role.as_deref().or(step.role_id.as_deref()),
        };
        if made_from != Some(id) {
            continue;
        }
        counts.steps += 1;
        counts.completed += i64::from(task.status == "Completed");
        counts.failed += i64::from(matches!(task.status.as_str(), "Failed" | "Escalated"));
        counts.rejected_outputs +=
            i64::from(task.blocking_code.as_deref() == Some("OUTPUT_CONTRACT_VIOLATION"));
        counts.retried += i64::from(task.attempt > 1);
        counts.tokens = counts.tokens.wrapping_add(task.tokens);
    }
    counts
}

pub(crate) fn tally_of(count: &Count) -> Tally {
    tally(&count.kind, &count.id, &count.steps, &count.run)
}

/// The aim the evidence points at, decided by the counts: rejected outputs first, then retries, then cost.
pub(crate) fn aim(tally: &Tally) -> &'static str {
    if tally.rejected_outputs > 0 {
        "FewerRejectedOutputs"
    } else if tally.retried > 0 {
        "FewerRetries"
    } else {
        "LowerCost"
    }
}

/// For each subject, the template it names as text still to be parsed; null when it names none.
pub(crate) fn subjects(subjects: &[String]) -> Vec<Option<&str>> {
    subjects
        .iter()
        .map(|subject| subject.strip_prefix("template:").map(trim))
        .collect()
}

/// What a template suggestion is about: the finding within its own report, since two reports may both number a finding
/// "f1".
pub(crate) fn subject(finding: &Numbered) -> String {
    let (report, id) = finding.parts();
    format!("{report}:{id}")
}

/// What a split is asked with.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Split {
    target: String,
    max_tools: usize,
}

/// A proposed tool ceiling and the wording that remains.
#[derive(Serialize, Debug, PartialEq, Eq)]
pub(crate) struct Ceiling {
    tools: Vec<String>,
    wording: Option<String>,
}

/// A role solution's target split into a proposed tool ceiling (the names after [`TOOLS_MARK`], at most `max_tools`) and
/// the wording that remains (null when only a ceiling was proposed). A target without the line is all wording. Text
/// only: the rules check the names, and only a keeper's selection applies them.
fn split_tool_ceiling(target: &str, max_tools: usize) -> Ceiling {
    let marked = |text: &String| {
        text.trim_start_matches(super::space)
            .starts_with(TOOLS_MARK)
    };
    let mut all = lines(target);
    let Some(at) = all.iter().position(marked) else {
        return Ceiling {
            tools: Vec::new(),
            wording: (!blank(target)).then(|| target.to_owned()),
        };
    };
    let listed = all.remove(at);
    let listed = listed.trim_start_matches(super::space);
    let listed = listed.strip_prefix(TOOLS_MARK).unwrap_or(listed);
    let mut tools: Vec<String> = Vec::new();
    for name in listed.split(',').map(trim).filter(|name| !name.is_empty()) {
        if !tools.iter().any(|held| held == name) {
            tools.push(name.to_owned());
        }
    }
    tools.truncate(max_tools);
    let rest = all.join("\n");
    let rest = trim(&rest);
    Ceiling {
        tools,
        wording: (!rest.is_empty()).then(|| rest.to_owned()),
    }
}

pub(crate) fn split(ask: &Split) -> Ceiling {
    split_tool_ceiling(&ask.target, ask.max_tools)
}

/// Why a revision exists and how it will be judged, as the app keeps it.
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct Intent {
    aim: &'static str,
    sentence: String,
    hypothesis: String,
    measure: String,
    directed_by: &'static str,
}

/// The change asked for, as the app's revision draft.
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Draft {
    target: String,
    wording: Option<String>,
    allowed_tools: Option<Vec<String>>,
    mode: &'static str,
    intent: Intent,
    evidence_steps: i64,
}

/// A template revision ready for the ledger.
#[derive(Serialize)]
pub(crate) struct Proposal {
    pub(super) draft: Draft,
    pub(super) summary: String,
    pub(super) evidence: String,
}

/// What a proposal is made from.
pub(crate) struct Proposing<'a> {
    pub(super) target: &'a Target,
    pub(super) finding_id: &'a str,
    pub(super) observation: &'a str,
    pub(super) report: &'a Report,
    pub(super) steps: &'a [Step],
    pub(super) run: &'a Run,
    /// The words of each aim, by name.
    pub(super) aim_labels: &'a HashMap<String, String>,
    pub(super) max_tools: usize,
}

/// The revision for a template finding, or nothing when the finding offers no Rewrite or Restructure solution. The draft
/// is checked again, on the data, when the keeper adopts it.
pub(crate) fn proposal(from: &Proposing<'_>) -> Option<Proposal> {
    let finding = from
        .report
        .findings
        .iter()
        .find(|f| f.id == from.finding_id)?;
    let solution = finding
        .solutions
        .iter()
        .find(|s| matches!(s.action.as_str(), "Rewrite" | "Restructure"))?;
    // A role may be given a tool ceiling by a new generation only: it stays a candidate until the keeper selects it.
    let ceiling = if from.target.kind == "Role" {
        split_tool_ceiling(&solution.target, from.max_tools)
    } else {
        Ceiling {
            tools: Vec::new(),
            wording: Some(solution.target.clone()),
        }
    };
    let genetic = solution.action == "Restructure" || !ceiling.tools.is_empty();
    let counts = tally(&from.target.kind, &from.target.id, from.steps, from.run);
    let aim = aim(&counts);
    let label = from.aim_labels.get(aim).map_or(aim, String::as_str);
    let intent = Intent {
        aim,
        sentence: line(from.observation, 200),
        hypothesis: format!(
            "Over {} steps: {} rejected outputs, {} retried, {} failed.",
            counts.steps, counts.rejected_outputs, counts.retried, counts.failed
        ),
        measure: format!(
            "{label}, judged over the next {} steps of this template.",
            if genetic { 10 } else { 3 }
        ),
        directed_by: "Nanny",
    };
    Some(Proposal {
        draft: Draft {
            target: from.target.key.clone(),
            wording: ceiling.wording.map(|w| take(&w, WORDING_CHARS)),
            allowed_tools: Some(ceiling.tools).filter(|tools| !tools.is_empty()),
            mode: if genetic { "Genetic" } else { "Memetic" },
            intent,
            evidence_steps: counts.steps,
        },
        summary: line(&format!("Nanny: {}", from.observation), 200),
        evidence: line(
            &format!(
                "{} steps, {} completed, {} failed, {} rejected outputs, {} retried, {} tokens.",
                counts.steps,
                counts.completed,
                counts.failed,
                counts.rejected_outputs,
                counts.retried,
                counts.tokens
            ),
            600,
        ),
    })
}

/// What one draft is asked with.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Drafting {
    target: Target,
    finding_id: String,
    observation: String,
    report: Report,
    steps: Vec<Step>,
    run: Run,
    aim_labels: HashMap<String, String>,
    max_tools: usize,
}

pub(crate) fn draft_of(ask: &Drafting) -> Option<Proposal> {
    proposal(&Proposing {
        target: &ask.target,
        finding_id: &ask.finding_id,
        observation: &ask.observation,
        report: &ask.report,
        steps: &ask.steps,
        run: &ask.run,
        aim_labels: &ask.aim_labels,
        max_tools: ask.max_tools,
    })
}

/// A drafted change as the app's revision rules judged it against the built-in version.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Checked {
    finding: Numbered,
    target_id: String,
    target_version: i64,
    /// The version the catalog has at the target; null when it has none.
    base_version: Option<i64>,
    accepted: bool,
    loosens: Vec<String>,
    evidence_steps: i64,
}

/// A template change to put before the keeper.
#[derive(Serialize, Debug, PartialEq, Eq)]
pub(crate) struct Offer {
    subject: String,
    action: &'static str,
    voice: &'static str,
    args: Vec<String>,
}

/// The queen puts a finding about a template before the keeper mid-run only when the change would be accepted as it
/// stands: the thresholds are met, no locked field is touched and no limit is loosened. Anything else is not offered now
/// and is carried to the next swarm.
pub(crate) fn offer(checked: &Checked) -> Option<Offer> {
    if checked.base_version != Some(checked.target_version)
        || !checked.accepted
        || !checked.loosens.is_empty()
    {
        return None;
    }
    Some(Offer {
        subject: subject(&checked.finding),
        action: "TemplateChange",
        voice: "SuggestNannyTemplate",
        args: vec![
            line(&checked.target_id, 40),
            checked.evidence_steps.to_string(),
        ],
    })
}

#[cfg(test)]
mod tests {
    use super::super::findings::tests::{finding, report};
    use super::super::fixtures::*;
    use super::*;

    fn steps(count: usize) -> (Vec<Step>, Run) {
        let mut scene = scene(None);
        scene.steps.clear();
        scene.run.task_runs.clear();
        for i in 1..=count {
            let mut step = step(&format!("doc{i}"), "worker");
            step.template_id = Some("write-document".to_owned());
            scene
                .run
                .task_runs
                .push(task_run(&step.id, "Completed", "worker"));
            scene.steps.push(step);
        }
        (scene.steps, scene.run)
    }

    fn drafted(kind: &str, action: &str, wording: &str) -> Option<Proposal> {
        let (steps, run) = steps(3);
        let id = if kind == "Role" {
            "worker"
        } else {
            "write-document"
        };
        let target = Target {
            kind: kind.to_owned(),
            id: id.to_owned(),
            key: format!("{}:{id}@1", kind.to_lowercase()),
        };
        let mut about = finding("f1", &format!("template:{}", target.key), &[action]);
        about.solutions[0].target = wording.to_owned();
        proposal(&Proposing {
            target: &target,
            finding_id: "f1",
            observation: "Documents came back without headings.",
            report: &report(vec![about]),
            steps: &steps,
            run: &run,
            aim_labels: &HashMap::from([("LowerCost".to_owned(), "lower cost".to_owned())]),
            max_tools: 50,
        })
    }

    #[test]
    fn a_rewrite_is_a_quick_change_counted_from_the_run() {
        let made = drafted("Step", "Rewrite", "Write it with headings.").expect("a draft");
        assert_eq!(made.draft.mode, "Memetic");
        assert_eq!(made.draft.evidence_steps, 3);
        assert_eq!(
            made.draft.wording.as_deref(),
            Some("Write it with headings.")
        );
        assert_eq!(made.draft.allowed_tools, None);
        assert_eq!(
            made.draft.intent.hypothesis,
            "Over 3 steps: 0 rejected outputs, 0 retried, 0 failed."
        );
        assert_eq!(
            made.draft.intent.measure,
            "lower cost, judged over the next 3 steps of this template."
        );
        assert_eq!(
            made.evidence,
            "3 steps, 3 completed, 0 failed, 0 rejected outputs, 0 retried, 0 tokens."
        );
    }

    #[test]
    fn a_role_ceiling_is_a_new_generation_and_other_actions_make_nothing() {
        let made = drafted("Role", "Rewrite", "TOOLS: read_file").expect("a draft");
        assert_eq!(made.draft.mode, "Genetic");
        assert_eq!(made.draft.wording, None);
        assert_eq!(made.draft.allowed_tools, Some(vec!["read_file".to_owned()]));
        assert!(drafted("Step", "Retain", "keep").is_none());
    }

    #[test]
    fn the_nanny_can_name_a_ceiling_in_a_role_solution() {
        let both = split_tool_ceiling(
            "TOOLS: read_file, search, read_file\nWrite shorter notes.",
            50,
        );
        assert_eq!(both.tools, ["read_file", "search"]);
        assert_eq!(both.wording.as_deref(), Some("Write shorter notes."));
        assert_eq!(split_tool_ceiling("TOOLS: read_file", 50).wording, None);
        let none = split_tool_ceiling("Write shorter notes.", 50);
        assert!(none.tools.is_empty());
        assert_eq!(none.wording.as_deref(), Some("Write shorter notes."));
    }

    #[test]
    fn rejected_outputs_come_first_then_retries_then_cost() {
        let mut counts = Tally::default();
        assert_eq!(aim(&counts), "LowerCost");
        counts.retried = 1;
        assert_eq!(aim(&counts), "FewerRetries");
        counts.rejected_outputs = 1;
        assert_eq!(aim(&counts), "FewerRejectedOutputs");
    }

    #[test]
    fn only_a_change_accepted_as_it_stands_is_offered() {
        let checked = |base: Option<i64>, accepted: bool, loosens: &[&str]| Checked {
            finding: serde_json::from_str(r#"{"reportId":"rep","id":"f1"}"#).expect("a finding"),
            target_id: "write-document".to_owned(),
            target_version: 1,
            base_version: base,
            accepted,
            loosens: loosens.iter().map(|&l| l.to_owned()).collect(),
            evidence_steps: 3,
        };
        let made = offer(&checked(Some(1), true, &[])).expect("an offer");
        assert_eq!(made.subject, "rep:f1");
        assert_eq!(made.args, ["write-document", "3"]);
        assert_eq!(offer(&checked(Some(2), true, &[])), None);
        assert_eq!(offer(&checked(None, true, &[])), None);
        assert_eq!(offer(&checked(Some(1), false, &[])), None);
        assert_eq!(offer(&checked(Some(1), true, &["the allowance"])), None);
        assert_eq!(
            subjects(&["template: step:a@1 ".to_owned(), "doc1".to_owned()]),
            [Some("step:a@1"), None]
        );
    }
}
