//! How a plan is shaped: how big it is for its goal, where it begins, and how one plan is raised from several drafts
//! (docs/Orchestration_layer.md, Sizing the plan and Plan parents). No model call; nothing here is random.

use std::collections::{BTreeSet, HashSet};

use serde::{Deserialize, Serialize};

use super::words;
use crate::nanny::trim;

/// A goal of fewer words than this is a small goal.
const SMALL_GOAL_WORDS: usize = 12;
/// The most creatures a small goal justifies; a plan with more is flagged, never silently started.
const SMALL_GOAL_MAX_CREATURES: usize = 3;

/// The planner's size rule, added once to the instruction for a new plan.
pub(crate) const SMALLEST_PLAN_INSTRUCTION: &str = " Prefer the smallest sufficient plan: use ONE creature (a single step) when the goal is one kind of work with no need for separate permissions, models, checks or parallelism. Use more creatures only when the steps differ in kind, need different permissions or checks between them, or can run in parallel.";

/// What each of the two planners is asked to be, besides a planner: the fewest steps, then the least usual shape.
pub(crate) const LENS_INSTRUCTIONS: [&str; 2] = [
    "Plan for the fewest steps that still meet every acceptance criterion: give one creature the work of two wherever one role can do both.",
    "Plan the least usual shape that is still sound: where the obvious plan is a straight chain, consider parallel branches, a different mix of roles, or review in a different place. Every step must still be needed.",
];

/// One step, as far as its shape goes.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Step {
    role_id: String,
    template_id: Option<String>,
    depends_on: Vec<String>,
    requires_human_approval: bool,
}

impl Step {
    /// The kind of work: its template, else its role.
    fn kind(&self) -> &str {
        self.template_id.as_deref().unwrap_or(&self.role_id)
    }
}

/// The words of a goal.
pub(crate) fn goal_words(objective: &str) -> usize {
    words(trim(objective)).count()
}

/// A goal, the creatures of its plan, and whether it is a goal to be taught the app.
#[derive(Deserialize)]
pub(crate) struct SizeAsk {
    objective: String,
    creatures: usize,
    tutorial: bool,
}

fn big(objective: &str, creatures: usize, tutorial: bool) -> bool {
    goal_words(objective) < SMALL_GOAL_WORDS && creatures > SMALL_GOAL_MAX_CREATURES && !tutorial
}

/// True when the plan has more creatures than a goal of this length justifies. A goal to be taught the app is short and
/// wide, so its length says nothing about its size and it is never flagged.
pub(crate) fn big_for_small_goal(ask: &SizeAsk) -> bool {
    big(&ask.objective, ask.creatures, ask.tutorial)
}

/// Why the steps are more than one creature: an approval between them, different kinds of work, steps that can run
/// together, else simply separate pieces of work.
pub(crate) fn reason_for(steps: &[Step]) -> &'static str {
    if steps.iter().any(|s| s.requires_human_approval) {
        return "NeedsApproval";
    }
    if steps.iter().map(Step::kind).collect::<HashSet<_>>().len() > 1 {
        return "DifferentKinds";
    }
    let waits: HashSet<BTreeSet<&str>> = steps
        .iter()
        .map(|s| s.depends_on.iter().map(String::as_str).collect())
        .collect();
    if waits.len() != steps.len() {
        "SideBySide"
    } else {
        "Separate"
    }
}

/// A goal and its plan.
#[derive(Deserialize)]
pub(crate) struct MeasureAsk {
    objective: String,
    tutorial: bool,
    steps: Vec<Step>,
}

/// How big a plan is, as the approval card says it.
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Size {
    creatures: usize,
    reason: Option<&'static str>,
    big_for_small_goal: bool,
}

/// The size of a plan for its goal; a single creature needs no reason.
pub(crate) fn measure(ask: &MeasureAsk) -> Size {
    let creatures = ask.steps.len();
    Size {
        creatures,
        reason: (creatures > 1).then(|| reason_for(&ask.steps)),
        big_for_small_goal: big(&ask.objective, creatures, ask.tutorial),
    }
}

/// The sentence added to the planner's packet when the keeper asks for the other size than the one proposed.
pub(crate) fn override_instruction(choice: &str) -> Result<&'static str, String> {
    match choice {
        "One" => Ok(" The user asked for ONE creature: return a plan with exactly one step that does all of the work."),
        "Swarm" => Ok(" The user asked for a swarm: return a plan of two or more steps, split where the work differs in kind, needs different permissions or checks, or can run in parallel."),
        _ => Err(format!("the queen knows no plan size {choice:?}")),
    }
}

/// The place of the step a plan begins with, given what each step waits on: the first with nothing before it, else the
/// first.
pub(crate) fn first_step(waits: &[Vec<String>]) -> Option<usize> {
    waits
        .iter()
        .position(Vec::is_empty)
        .or_else(|| (!waits.is_empty()).then_some(0))
}

/// One parent's plan, written out.
#[derive(Deserialize)]
pub(crate) struct Draft {
    origin: String,
    plan: String,
}

/// What the queen is told when she writes the child: the drafts, and that each step must say which of them it comes from.
pub(crate) fn merge_instruction(drafts: &[Draft]) -> String {
    let origins: Vec<String> = drafts.iter().map(|d| format!("\"{}\"", d.origin)).collect();
    let mut out = format!(
        "\n\nMERGE: {} drafts of this plan follow, each by a different planner. Write ONE plan that takes the best steps from them. ",
        drafts.len()
    );
    out.push_str("Do not copy the first draft; where drafts disagree, keep the steps that best meet the acceptance criteria and drop any step that is not needed. ");
    out.push_str(
        "Give every step a \"parents\" array naming the drafts it comes from (one or more of ",
    );
    out.push_str(&origins.join(", "));
    out.push_str("). Every step must still use only roles from availableAgents.");
    for draft in drafts {
        out.push_str(&format!("\nDraft {}: {}", draft.origin, draft.plan));
    }
    out
}

/// The drafts' names and the parents each step of the child claims.
#[derive(Deserialize)]
pub(crate) struct ParentsAsk {
    origins: Vec<String>,
    parents: Vec<Vec<String>>,
}

/// Each step's parents that name a draft, none twice.
pub(crate) fn kept_parents(ask: &ParentsAsk) -> Vec<Vec<String>> {
    ask.parents
        .iter()
        .map(|claimed| {
            let mut kept: Vec<String> = Vec::new();
            for origin in claimed {
                if ask.origins.contains(origin) && !kept.contains(origin) {
                    kept.push(origin.clone());
                }
            }
            kept
        })
        .collect()
}

/// What a step is, for comparing plans: its kind, and how many steps it waits on.
fn shape(steps: &[Step]) -> HashSet<(&str, usize)> {
    steps
        .iter()
        .map(|s| (s.kind(), s.depends_on.len()))
        .collect()
}

/// How unlike two plans are: 0 for the same shape, 1 for nothing in common.
fn distance(a: &[Step], b: &[Step]) -> f64 {
    let (x, y) = (shape(a), shape(b));
    let union = x.union(&y).count();
    if union == 0 {
        0.0
    } else {
        1.0 - x.intersection(&y).count() as f64 / union as f64
    }
}

/// Two plans.
#[derive(Deserialize)]
pub(crate) struct Pair {
    a: Vec<Step>,
    b: Vec<Step>,
}

/// [`distance`] of a pair.
pub(crate) fn distance_between(pair: &Pair) -> f64 {
    distance(&pair.a, &pair.b)
}

/// One draft and how many of the rules code can tick it fails.
#[derive(Deserialize)]
pub(crate) struct Judged {
    steps: Vec<Step>,
    unmet: usize,
}

/// The child's failures, when there is a child, and the drafts.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct ChooseAsk {
    child_unmet: Option<usize>,
    drafts: Vec<Judged>,
}

/// How unlike the other drafts a draft is, on average.
fn unusualness(at: usize, drafts: &[Judged]) -> f64 {
    let others: Vec<f64> = drafts
        .iter()
        .enumerate()
        .filter(|(i, _)| *i != at)
        .map(|(_, other)| distance(&drafts[at].steps, &other.steps))
        .collect();
    if others.is_empty() {
        0.0
    } else {
        others.iter().sum::<f64>() / others.len() as f64
    }
}

/// Which plan goes to review: nothing when the queen's merge passes every rule, else the place of the draft to keep, the
/// most unusual of those that pass (the first wins a tie), else the one that fails least.
pub(crate) fn choose_parent(ask: &ChooseAsk) -> Option<usize> {
    if ask.child_unmet == Some(0) {
        return None;
    }
    let mut best: Option<(usize, f64)> = None;
    for (i, draft) in ask.drafts.iter().enumerate() {
        if draft.unmet != 0 {
            continue;
        }
        let unusual = unusualness(i, &ask.drafts);
        if best.is_none_or(|(_, most)| most < unusual) {
            best = Some((i, unusual));
        }
    }
    Some(best.map(|(i, _)| i).unwrap_or_else(|| {
        ask.drafts
            .iter()
            .enumerate()
            .min_by_key(|(_, d)| d.unmet)
            .map_or(0, |(i, _)| i)
    }))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn step(role: &str, after: &[&str]) -> Step {
        Step {
            role_id: role.to_owned(),
            template_id: None,
            depends_on: after.iter().map(|a| (*a).to_owned()).collect(),
            requires_human_approval: false,
        }
    }

    fn size(objective: &str, steps: Vec<Step>) -> Size {
        measure(&MeasureAsk {
            objective: objective.to_owned(),
            tutorial: false,
            steps,
        })
    }

    #[test]
    fn one_step_is_one_creature_with_no_reason() {
        let one = size("Fix the typo in the readme", vec![step("writer", &[])]);
        assert_eq!(
            (one.creatures, one.reason, one.big_for_small_goal),
            (1, None, false)
        );
    }

    #[test]
    fn reasons_follow_the_preferred_order() {
        let mut gated = step("x", &["a"]);
        gated.requires_human_approval = true;
        assert_eq!(reason_for(&[step("w", &[]), gated]), "NeedsApproval");
        assert_eq!(
            reason_for(&[step("w", &[]), step("r", &["a"])]),
            "DifferentKinds"
        );
        assert_eq!(reason_for(&[step("w", &[]), step("w", &[])]), "SideBySide");
        assert_eq!(reason_for(&[step("w", &[]), step("w", &["a"])]), "Separate");
    }

    #[test]
    fn a_small_goal_with_more_than_three_creatures_is_flagged() {
        let ask = |objective: String, tutorial: bool| SizeAsk {
            objective,
            creatures: 4,
            tutorial,
        };
        assert!(big_for_small_goal(&ask(["w"; 11].join(" "), false)));
        assert!(!big_for_small_goal(&ask(["w"; 12].join(" "), false)));
        assert!(!big_for_small_goal(&ask("Teach me".to_owned(), true)));
        assert_eq!(goal_words("   "), 0);
    }

    #[test]
    fn the_other_size_is_asked_for_in_words() {
        assert!(override_instruction("One").is_ok_and(|t| t.contains("ONE creature")));
        assert!(override_instruction("Swarm").is_ok_and(|t| t.contains("swarm")));
        assert!(override_instruction("Huge").is_err());
    }

    #[test]
    fn a_plan_begins_with_the_first_step_that_waits_on_nothing() {
        let waits = vec![vec!["b".to_owned()], Vec::new()];
        assert_eq!(first_step(&waits), Some(1));
        assert_eq!(first_step(&waits[..1]), Some(0));
        assert_eq!(first_step(&[]), None);
    }

    #[test]
    fn parent_tags_are_kept_only_when_they_name_a_draft() {
        let kept = kept_parents(&ParentsAsk {
            origins: vec!["queen".to_owned(), "planner-unusual".to_owned()],
            parents: vec![vec![
                "queen".to_owned(),
                "nobody".to_owned(),
                "queen".to_owned(),
            ]],
        });
        assert_eq!(kept, [["queen"]]);
    }

    #[test]
    fn the_merge_is_given_every_draft() {
        let draft = |origin: &str| Draft {
            origin: origin.to_owned(),
            plan: "{}".to_owned(),
        };
        let text = merge_instruction(&[draft("queen"), draft("planner-fewest")]);
        assert!(text.contains("MERGE: 2 drafts"));
        assert!(text.contains("(one or more of \"queen\", \"planner-fewest\")"));
        assert!(text.ends_with("\nDraft planner-fewest: {}"));
    }

    fn chain() -> Vec<Step> {
        vec![step("eng", &[]), step("eng", &["a"]), step("qa", &["b"])]
    }

    fn small() -> Vec<Step> {
        vec![step("eng", &[]), step("qa", &["a"])]
    }

    fn wide() -> Vec<Step> {
        vec![step("eng", &[]), step("qa", &[]), step("eng", &["a", "b"])]
    }

    fn choose(child_unmet: Option<usize>, drafts: Vec<(Vec<Step>, usize)>) -> Option<usize> {
        choose_parent(&ChooseAsk {
            child_unmet,
            drafts: drafts
                .into_iter()
                .map(|(steps, unmet)| Judged { steps, unmet })
                .collect(),
        })
    }

    #[test]
    fn a_failing_merge_leaves_the_most_unusual_draft_that_passes() {
        let three = || vec![(chain(), 0), (small(), 0), (wide(), 0)];
        assert_eq!(choose(Some(0), three()), None);
        assert_eq!(choose(Some(1), three()), Some(2));
        // With two drafts each is as unusual as the other, and the queen's comes first.
        assert_eq!(choose(None, vec![(chain(), 0), (small(), 0)]), Some(0));
        assert_eq!(choose(None, vec![(chain(), 2), (small(), 1)]), Some(1));
    }

    #[test]
    fn identical_shapes_are_not_unusual_and_nothing_in_common_is_as_unusual_as_can_be() {
        assert_eq!(distance(&chain(), &chain()), 0.0);
        assert_eq!(distance(&[step("eng", &[])], &[step("qa", &["x"])]), 1.0);
    }
}
