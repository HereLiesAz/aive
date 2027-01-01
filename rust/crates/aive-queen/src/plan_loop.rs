//! The loops that take a plan from its first draft to the user's decision (docs/Orchestration_layer.md, Plan review),
//! one step at a time: what was heard goes in with where the loop stood, and what to do next comes out. The app asks the
//! models and the user, keeps the plans and words the lines.
//!
//! `review` is the loop between the planner and the reviewer; `launch` is a launch around it: the draft, the plan raised
//! from parents, the review, the decision and the one request for the other size.

use serde::{Deserialize, Serialize};

use crate::nanny::take;
use crate::plan::{first_step, override_instruction, Verdict, MAX_VERDICT_CHARS};
use crate::{read, unknown, write};

/// How many times a plan is reviewed (and so at most one fewer reworked) before the user decides.
pub(crate) const MAX_REVIEW_ROUNDS: i64 = 3;

/// How many tries the queen gets at a revision of a running swarm's plan that the revision gate takes.
pub(crate) const MAX_REVISION_ROUNDS: i64 = 3;

/// What the planner is asked of a design the user drew, ahead of how a step says what it works from.
const ROUGH_DESIGN_INSTRUCTION: &str =
    "The user drew a rough design, in currentPlan (it may be empty). Decide exactly how best to carry out the objective: \
keep the steps that are sound, change, add or remove steps so the plan is executable, and keep every dependency valid. \
Return the whole plan.";

/// Added when the planner is given the scores of her earlier plans.
const SCORE_INSTRUCTION: &str =
    " scoreBreakdown says how your earlier plans and choices of worker scored, run by run and line by line.";

/// Added when the planner is given her earlier reviews.
const REVIEW_INSTRUCTION: &str =
    " swarmReviews are your own reviews of earlier swarms, each creature with its mark, and after each the keeper's judgment \
where one was given, which is separate from yours. Read them before you set up this one.";

pub(crate) fn call(op: &str, json: &str) -> Result<String, String> {
    match op {
        "limits" => write(&Limits {
            max_review_rounds: MAX_REVIEW_ROUNDS,
            max_revision_rounds: MAX_REVISION_ROUNDS,
        }),
        "review" => write(&review(read(json)?)),
        "launch" => write(&launch(read(json)?)?),
        "stage" => write(&stage(&read(json)?)),
        "roughDesign" => write(&rough_design(&read::<String>(json)?)),
        "earned" => write(&earned(&read(json)?)),
        "revisionFinding" => write(&revision_finding(&read(json)?)),
        _ => Err(unknown(op)),
    }
}

/// The numbers of these rules that the app reads too.
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct Limits {
    max_review_rounds: i64,
    max_revision_rounds: i64,
}

// ---- the review loop ------------------------------------------------------------------------------------------

/// Where a review stands.
#[derive(Serialize, Deserialize, Clone, Copy)]
#[serde(rename_all = "camelCase")]
struct Review {
    max_rounds: i64,
    /// The planning calls made so far: those before the first review, then each review and rework asked.
    calls: i64,
    /// The round under way, from 1. Every round before it left a verdict.
    round: i64,
}

/// What code made of one requirement, as far as the loop reads it.
#[derive(Deserialize)]
struct Checked {
    id: String,
    verdict: Verdict,
    evidence: String,
}

/// What the app heard since the last step of the review.
#[derive(Deserialize)]
#[serde(
    tag = "type",
    rename_all = "camelCase",
    rename_all_fields = "camelCase"
)]
enum ReviewHeard {
    /// The review begins.
    Start {
        max_rounds: i64,
        planning_calls: i64,
    },
    /// What code alone found of the plan; empty when nothing checks it.
    Checked { results: Vec<Checked> },
    /// Whether the reviewer may be asked.
    Gate { skipped: bool },
    /// The reviewer answered.
    Verdict { approve: bool },
    /// The reviewer could not be asked.
    ReviewFailed,
    /// The planner returned a reworked plan.
    Reworked,
    /// The planner could not rework the plan.
    ReworkFailed,
}

/// How a review ended.
#[derive(Serialize, Clone, Copy, PartialEq, Eq, Debug)]
#[serde(rename_all = "camelCase")]
enum Ending {
    Approved,
    NotApproved,
    /// The reviewer was not asked.
    Skipped,
    /// The reviewer could not be reached.
    Unreachable,
    /// The plan could not be reworked.
    NotReworked,
}

/// What the app does next, in order. The last is what it is heard from next, or the end.
#[derive(Serialize, PartialEq, Eq, Debug)]
#[serde(
    tag = "type",
    rename_all = "camelCase",
    rename_all_fields = "camelCase"
)]
enum ReviewEffect {
    /// Keep the round with the reviewer's own verdict.
    Record,
    /// Keep the round as turned back by code, for these reasons. No review call is made.
    Reject { reasons: String },
    /// Keep the round as approved on the checklist alone.
    Checklist,
    /// A round begins: check the plan with what code can tick.
    Check { round: i64, max_rounds: i64 },
    /// Ask whether the reviewer may be asked, with the planning calls made so far.
    Gate { calls_so_far: i64 },
    /// Ask the reviewer.
    Review,
    /// Send the plan back to the planner with the last objections, as the failure of this round.
    Rework { round: i64 },
    /// The review is over, after so many planning calls.
    End { how: Ending, calls: i64 },
}

#[derive(Deserialize)]
struct ReviewAsk {
    state: Option<Review>,
    heard: ReviewHeard,
}

#[derive(Serialize)]
struct ReviewStep {
    state: Review,
    effects: Vec<ReviewEffect>,
}

fn check(state: Review) -> ReviewEffect {
    ReviewEffect::Check {
        round: state.round,
        max_rounds: state.max_rounds,
    }
}

/// A plan turned back: reworked, unless this was the last round, when the user decides.
fn turned_back(state: Review) -> ReviewEffect {
    if state.round >= state.max_rounds {
        ReviewEffect::End {
            how: Ending::NotApproved,
            calls: state.calls,
        }
    } else {
        ReviewEffect::Rework { round: state.round }
    }
}

/// One step of the review. A reviewer or planner that fails stops it with the plan so far; it never stops the launch.
fn review(ask: ReviewAsk) -> ReviewStep {
    let mut state = ask.state.unwrap_or(Review {
        max_rounds: MAX_REVIEW_ROUNDS,
        calls: 1,
        round: 1,
    });
    let effects = match ask.heard {
        ReviewHeard::Start {
            max_rounds,
            planning_calls,
        } => {
            state = Review {
                max_rounds,
                calls: planning_calls,
                round: 1,
            };
            vec![check(state)]
        }
        ReviewHeard::Checked { results } => {
            let unmet: Vec<String> = results
                .iter()
                .filter(|r| r.verdict == Verdict::Unmet)
                .map(|r| format!("{}: {}", r.id, r.evidence))
                .collect();
            if unmet.is_empty() {
                vec![ReviewEffect::Gate {
                    calls_so_far: state.calls,
                }]
            } else {
                vec![
                    ReviewEffect::Reject {
                        reasons: take(&unmet.join("\n"), MAX_VERDICT_CHARS),
                    },
                    turned_back(state),
                ]
            }
        }
        ReviewHeard::Gate { skipped: false } => {
            state.calls = state.calls.saturating_add(1);
            vec![ReviewEffect::Review]
        }
        ReviewHeard::Gate { skipped: true } => {
            // Nothing code can tick failed. With no review yet, that is the whole review; after a rejection the
            // reworked plan is not approved unseen.
            let mut effects = Vec::new();
            if state.round == 1 {
                effects.push(ReviewEffect::Checklist);
            }
            effects.push(ReviewEffect::End {
                how: Ending::Skipped,
                calls: state.calls,
            });
            effects
        }
        ReviewHeard::Verdict { approve } => vec![
            ReviewEffect::Record,
            if approve {
                ReviewEffect::End {
                    how: Ending::Approved,
                    calls: state.calls,
                }
            } else {
                turned_back(state)
            },
        ],
        ReviewHeard::ReviewFailed => vec![ReviewEffect::End {
            how: Ending::Unreachable,
            calls: state.calls,
        }],
        ReviewHeard::Reworked => {
            state.calls = state.calls.saturating_add(1);
            state.round = state.round.saturating_add(1);
            vec![check(state)]
        }
        ReviewHeard::ReworkFailed => {
            state.calls = state.calls.saturating_add(1);
            vec![ReviewEffect::End {
                how: Ending::NotReworked,
                calls: state.calls,
            }]
        }
    };
    ReviewStep { state, effects }
}

// ---- the launch -----------------------------------------------------------------------------------------------

/// Where the planning of a launch stands.
#[derive(Serialize, Deserialize, Clone, Default)]
#[serde(rename_all = "camelCase")]
struct Launch {
    /// A reviewer reads the plan and the user decides.
    reviewed: bool,
    /// The size the user asked for instead, once asked.
    override_to: Option<String>,
    /// How many steps the first plan had.
    proposed: Option<usize>,
    /// The planning calls of the plans already put to the user.
    #[serde(default)]
    calls: i64,
}

/// What the app heard since the last step of a launch.
#[derive(Deserialize)]
#[serde(
    tag = "type",
    rename_all = "camelCase",
    rename_all_fields = "camelCase"
)]
enum LaunchHeard {
    /// Planning begins.
    Start { reviewed: bool },
    /// The planner returned a plan of so many steps; `companions` when other planners can draft too.
    Drafted { companions: bool, steps: usize },
    /// Whether the extra planning calls may be made.
    ParentGate { allowed: bool },
    /// The plan was raised from parents with so many planning calls.
    Raised { calls: i64, steps: usize },
    /// The user answered the card. `single` is whether the plan shown was one creature.
    Decided {
        start: bool,
        resize_requested: bool,
        single: bool,
        /// The planning calls made by the time the card was shown.
        #[serde(default)]
        calls: i64,
    },
    /// The user answered a card brought back after a restart; `resized` when its plan was the other size asked for.
    Resumed { start: bool, resized: bool },
}

/// What the app does next in a launch, in order.
#[derive(Serialize, PartialEq, Eq, Debug)]
#[serde(
    tag = "type",
    rename_all = "camelCase",
    rename_all_fields = "camelCase"
)]
enum LaunchEffect {
    /// Say the planner is being asked for a swarm.
    Asking,
    /// Show the planning field: the planner drafting.
    Planning,
    /// Say the planner is being asked again, for this size.
    AskingAgain { choice: String },
    /// Ask the planner, adding this to the instruction.
    Draft { append: Option<&'static str> },
    /// The draft goes ahead as it is: nobody reviews it.
    Unreviewed,
    /// Ask whether the extra planning calls may be made.
    ParentGate { calls_so_far: i64 },
    /// Raise the plan from the draft and other planners' drafts.
    Raise,
    /// Review the plan and put it to the user.
    Review {
        planning_calls: i64,
        /// The steps the queen first proposed.
        proposed: usize,
        /// The size asked for instead, when the plan was made again.
        override_to: Option<String>,
        /// The card may offer the other size: once.
        offer_resize: bool,
    },
    /// The user said no: nothing is run.
    Declined,
    /// The user said yes; `edited` when the plan is the other size asked for.
    Start { edited: bool },
}

#[derive(Deserialize)]
struct LaunchAsk {
    state: Option<Launch>,
    heard: LaunchHeard,
}

#[derive(Serialize)]
struct LaunchStep {
    state: Launch,
    effects: Vec<LaunchEffect>,
}

/// The steps of the first plan are what the queen proposed; a plan made again for the other size is not.
fn propose(state: &mut Launch, steps: usize) {
    if state.override_to.is_none() {
        state.proposed = Some(steps);
    }
}

fn reviewing(state: &Launch, calls: i64) -> LaunchEffect {
    LaunchEffect::Review {
        planning_calls: calls,
        proposed: state.proposed.unwrap_or_default(),
        override_to: state.override_to.clone(),
        offer_resize: state.override_to.is_none(),
    }
}

/// One step of a launch's planning.
fn launch(ask: LaunchAsk) -> Result<LaunchStep, String> {
    let mut state = ask.state.unwrap_or_default();
    let effects = match ask.heard {
        LaunchHeard::Start { reviewed } => {
            state = Launch {
                reviewed,
                ..Launch::default()
            };
            let mut effects = vec![LaunchEffect::Asking];
            if reviewed {
                effects.push(LaunchEffect::Planning);
            }
            effects.push(LaunchEffect::Draft { append: None });
            effects
        }
        LaunchHeard::Drafted { companions, steps } => {
            propose(&mut state, steps);
            if !state.reviewed {
                vec![LaunchEffect::Unreviewed]
            } else if companions {
                vec![LaunchEffect::ParentGate {
                    calls_so_far: state.calls.saturating_add(1),
                }]
            } else {
                vec![reviewing(&state, state.calls.saturating_add(1))]
            }
        }
        LaunchHeard::ParentGate { allowed: true } => vec![LaunchEffect::Raise],
        LaunchHeard::ParentGate { allowed: false } => {
            vec![reviewing(&state, state.calls.saturating_add(1))]
        }
        LaunchHeard::Raised { calls, steps } => {
            propose(&mut state, steps);
            vec![reviewing(&state, state.calls.saturating_add(calls))]
        }
        LaunchHeard::Decided {
            start,
            resize_requested,
            single,
            calls,
        } => {
            // A plan made again adds to the calls already made, never starts the count over.
            state.calls = state.calls.max(calls);
            if !start && resize_requested && state.override_to.is_none() {
                let choice = if single { "Swarm" } else { "One" };
                state.override_to = Some(choice.to_owned());
                vec![
                    LaunchEffect::AskingAgain {
                        choice: choice.to_owned(),
                    },
                    LaunchEffect::Planning,
                    LaunchEffect::Draft {
                        append: Some(override_instruction(choice)?),
                    },
                ]
            } else if start {
                vec![LaunchEffect::Start {
                    edited: state.override_to.is_some(),
                }]
            } else {
                vec![LaunchEffect::Declined]
            }
        }
        LaunchHeard::Resumed { start, resized } => vec![if start {
            LaunchEffect::Start { edited: resized }
        } else {
            LaunchEffect::Declined
        }],
    };
    Ok(LaunchStep { state, effects })
}

// ---- the planning field ---------------------------------------------------------------------------------------

/// A step of the plan, as the planning field reads it.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct StageStep {
    role_id: String,
    depends_on: Vec<String>,
}

/// How a review ended, as the app holds it.
#[derive(Deserialize)]
struct Ended {
    /// The loop stopped early.
    problem: bool,
    approved: bool,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct StageAsk {
    /// The queen staffed a planner.
    staffed: bool,
    /// The ids of the launch's roles.
    role_ids: Vec<String>,
    /// Empty while there is no plan.
    steps: Vec<StageStep>,
    /// Set once the review is over.
    ended: Option<Ended>,
}

/// What the field draws of where planning has got to; places are in the lists asked about.
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct Stage {
    /// The launch role that plans, when the queen staffed none and the launch holds the built-in planner.
    planner: Option<usize>,
    first_step: Option<usize>,
    first_step_role: Option<usize>,
    verdict: Option<&'static str>,
}

/// How the review ended, by the app's name for it.
fn ending_of(ended: &Ended) -> &'static str {
    if ended.problem {
        "Unreachable"
    } else if ended.approved {
        "Approved"
    } else {
        "NotApproved"
    }
}

fn stage(ask: &StageAsk) -> Stage {
    let role = |id: &str| ask.role_ids.iter().position(|r| r == id);
    let waits: Vec<Vec<String>> = ask.steps.iter().map(|s| s.depends_on.clone()).collect();
    let first = first_step(&waits);
    Stage {
        planner: (!ask.staffed).then(|| role("planner")).flatten(),
        first_step: first,
        first_step_role: first.and_then(|i| role(&ask.steps[i].role_id)),
        verdict: ask.ended.as_ref().map(ending_of),
    }
}

// ---- what the planner is told ---------------------------------------------------------------------------------

/// How a packet made from a drawn design starts.
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct RoughDesign {
    current_state: &'static str,
    instruction: String,
}

/// The state and instruction of a plan made from a design the user drew.
fn rough_design(resources_instruction: &str) -> RoughDesign {
    RoughDesign {
        current_state: "rough-design",
        instruction: format!("{ROUGH_DESIGN_INSTRUCTION}{resources_instruction}"),
    }
}

/// What the planner is given of her record.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Earned {
    scores: bool,
    reviews: bool,
}

/// What is added to the instruction for the scores and reviews the packet carries.
fn earned(ask: &Earned) -> String {
    let mut out = String::new();
    if ask.scores {
        out.push_str(SCORE_INSTRUCTION);
    }
    if ask.reviews {
        out.push_str(REVIEW_INSTRUCTION);
    }
    out
}

// ---- a revision of a reviewed plan ----------------------------------------------------------------------------

/// What the revision gate made of a proposal.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
enum Gated {
    Accept,
    NeedsKeeper,
    Reject,
}

#[derive(Deserialize)]
struct Finding {
    author: String,
    gated: Gated,
    /// The findings' lines, or why it was rejected.
    notes: Vec<String>,
}

/// The line kept for the user of a revision proposed to a reviewed plan. Nothing is applied.
fn revision_finding(ask: &Finding) -> String {
    let author = &ask.author;
    match ask.gated {
        Gated::Accept => {
            format!("Proposed revision by {author}: no gate or capability changes.")
        }
        Gated::NeedsKeeper => format!(
            "Proposed revision by {author} needs the keeper: {}",
            ask.notes.join(" ")
        ),
        Gated::Reject => format!(
            "Proposed revision by {author} is rejected: {}",
            ask.notes.join(" ")
        ),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn heard(state: Option<Review>, heard: ReviewHeard) -> ReviewStep {
        review(ReviewAsk { state, heard })
    }

    fn begun(max_rounds: i64) -> ReviewStep {
        heard(
            None,
            ReviewHeard::Start {
                max_rounds,
                planning_calls: 1,
            },
        )
    }

    fn unchecked() -> ReviewHeard {
        ReviewHeard::Checked {
            results: Vec::new(),
        }
    }

    fn end(how: Ending, calls: i64) -> ReviewEffect {
        ReviewEffect::End { how, calls }
    }

    #[test]
    fn a_plan_the_reviewer_approves_is_not_reworked() {
        let start = begun(3);
        assert_eq!(
            start.effects,
            [ReviewEffect::Check {
                round: 1,
                max_rounds: 3
            }]
        );
        let checked = heard(Some(start.state), unchecked());
        assert_eq!(checked.effects, [ReviewEffect::Gate { calls_so_far: 1 }]);
        let asked = heard(Some(checked.state), ReviewHeard::Gate { skipped: false });
        assert_eq!(asked.effects, [ReviewEffect::Review]);
        let ruled = heard(Some(asked.state), ReviewHeard::Verdict { approve: true });
        assert_eq!(
            ruled.effects,
            [ReviewEffect::Record, end(Ending::Approved, 2)]
        );
    }

    #[test]
    fn a_rejected_plan_is_reworked_until_the_cap() {
        let mut state = begun(3).state;
        for round in 1..=3 {
            let ruled = heard(Some(state), ReviewHeard::Verdict { approve: false });
            if round == 3 {
                assert_eq!(
                    ruled.effects,
                    [ReviewEffect::Record, end(Ending::NotApproved, 3)]
                );
                return;
            }
            assert_eq!(
                ruled.effects,
                [ReviewEffect::Record, ReviewEffect::Rework { round }]
            );
            let reworked = heard(Some(ruled.state), ReviewHeard::Reworked);
            assert_eq!(
                reworked.effects,
                [ReviewEffect::Check {
                    round: round + 1,
                    max_rounds: 3
                }]
            );
            state = reworked.state;
        }
    }

    #[test]
    fn a_failing_reviewer_or_planner_ends_the_loop() {
        let state = begun(3).state;
        assert_eq!(
            heard(Some(state), ReviewHeard::ReviewFailed).effects,
            [end(Ending::Unreachable, 1)]
        );
        assert_eq!(
            heard(Some(state), ReviewHeard::ReworkFailed).effects,
            [end(Ending::NotReworked, 2)]
        );
    }

    #[test]
    fn a_plan_code_turns_back_costs_no_review_call() {
        let results = |verdict| {
            vec![Checked {
                id: "R-1".to_owned(),
                verdict,
                evidence: "x".repeat(MAX_VERDICT_CHARS),
            }]
        };
        let turned = heard(
            Some(begun(3).state),
            ReviewHeard::Checked {
                results: results(Verdict::Unmet),
            },
        );
        match &turned.effects[..] {
            [ReviewEffect::Reject { reasons }, ReviewEffect::Rework { round: 1 }] => {
                assert!(reasons.starts_with("R-1: xx"));
                assert_eq!(reasons.len(), MAX_VERDICT_CHARS);
            }
            other => panic!("{other:?}"),
        }
        let told = heard(
            Some(begun(3).state),
            ReviewHeard::Checked {
                results: results(Verdict::CannotTell),
            },
        );
        assert_eq!(told.effects, [ReviewEffect::Gate { calls_so_far: 1 }]);
    }

    #[test]
    fn a_skipped_reviewer_leaves_the_checklist_only_before_any_review() {
        let start = begun(3).state;
        assert_eq!(
            heard(Some(start), ReviewHeard::Gate { skipped: true }).effects,
            [ReviewEffect::Checklist, end(Ending::Skipped, 1)]
        );
        let second = heard(Some(start), ReviewHeard::Reworked).state;
        // A round code turned back asked no reviewer, so it adds only its rework.
        assert_eq!(
            heard(Some(second), unchecked()).effects,
            [ReviewEffect::Gate { calls_so_far: 2 }]
        );
        assert_eq!(
            heard(Some(second), ReviewHeard::Gate { skipped: true }).effects,
            [end(Ending::Skipped, 2)]
        );
    }

    fn planned(state: Option<Launch>, heard: LaunchHeard) -> LaunchStep {
        launch(LaunchAsk { state, heard }).expect("a step")
    }

    fn card(planning_calls: i64, proposed: usize, override_to: Option<&str>) -> LaunchEffect {
        LaunchEffect::Review {
            planning_calls,
            proposed,
            override_to: override_to.map(str::to_owned),
            offer_resize: override_to.is_none(),
        }
    }

    #[test]
    fn with_no_review_the_draft_goes_ahead() {
        let start = planned(None, LaunchHeard::Start { reviewed: false });
        assert_eq!(
            start.effects,
            [LaunchEffect::Asking, LaunchEffect::Draft { append: None }]
        );
        let drafted = planned(
            Some(start.state),
            LaunchHeard::Drafted {
                companions: true,
                steps: 2,
            },
        );
        assert_eq!(drafted.effects, [LaunchEffect::Unreviewed]);
    }

    #[test]
    fn a_reviewed_plan_is_raised_when_allowed_and_resized_once() {
        let start = planned(None, LaunchHeard::Start { reviewed: true });
        assert_eq!(start.effects[1], LaunchEffect::Planning);
        let drafted = |state, companions, steps| {
            planned(Some(state), LaunchHeard::Drafted { companions, steps })
        };
        let first = drafted(start.state, true, 2);
        assert_eq!(
            first.effects,
            [LaunchEffect::ParentGate { calls_so_far: 1 }]
        );
        let refused = planned(
            Some(first.state.clone()),
            LaunchHeard::ParentGate { allowed: false },
        );
        assert_eq!(refused.effects, [card(1, 2, None)]);
        let raised = planned(
            Some(first.state),
            LaunchHeard::Raised { calls: 4, steps: 3 },
        );
        assert_eq!(raised.effects, [card(4, 3, None)]);

        let no = |state, resize_requested| {
            planned(
                Some(state),
                LaunchHeard::Decided {
                    start: false,
                    resize_requested,
                    single: false,
                    calls: 6,
                },
            )
        };
        assert_eq!(
            no(raised.state.clone(), false).effects,
            [LaunchEffect::Declined]
        );
        let again = no(raised.state, true);
        assert_eq!(
            again.effects,
            [
                LaunchEffect::AskingAgain {
                    choice: "One".to_owned()
                },
                LaunchEffect::Planning,
                LaunchEffect::Draft {
                    append: Some(override_instruction("One").expect("a size"))
                },
            ]
        );
        // The size first proposed is still what the queen proposed, and the other size is not offered again.
        let second = drafted(again.state, false, 1);
        assert_eq!(second.effects, [card(7, 3, Some("One"))]);
        assert_eq!(
            no(second.state.clone(), true).effects,
            [LaunchEffect::Declined]
        );
        let yes = planned(
            Some(second.state),
            LaunchHeard::Decided {
                start: true,
                resize_requested: false,
                single: true,
                calls: 7,
            },
        );
        assert_eq!(yes.effects, [LaunchEffect::Start { edited: true }]);
    }

    #[test]
    fn a_resumed_card_is_started_or_declined() {
        let answer =
            |start, resized| planned(None, LaunchHeard::Resumed { start, resized }).effects;
        assert_eq!(answer(true, false), [LaunchEffect::Start { edited: false }]);
        assert_eq!(answer(true, true), [LaunchEffect::Start { edited: true }]);
        assert_eq!(answer(false, true), [LaunchEffect::Declined]);
    }

    #[test]
    fn the_field_is_told_who_plans_where_the_plan_begins_and_how_the_review_ended() {
        let ask = |staffed, ended| StageAsk {
            staffed,
            role_ids: vec!["engineer".to_owned(), "planner".to_owned()],
            steps: vec![
                StageStep {
                    role_id: "planner".to_owned(),
                    depends_on: vec!["b".to_owned()],
                },
                StageStep {
                    role_id: "engineer".to_owned(),
                    depends_on: Vec::new(),
                },
            ],
            ended,
        };
        let found = stage(&ask(false, None));
        assert_eq!(
            (found.planner, found.first_step, found.first_step_role),
            (Some(1), Some(1), Some(0))
        );
        assert_eq!(found.verdict, None);
        assert_eq!(stage(&ask(true, None)).planner, None);
        for (problem, approved, verdict) in [
            (true, false, "Unreachable"),
            (false, true, "Approved"),
            (false, false, "NotApproved"),
        ] {
            let ended = Some(Ended { problem, approved });
            assert_eq!(stage(&ask(true, ended)).verdict, Some(verdict));
        }
    }

    #[test]
    fn the_planner_is_told_of_a_drawn_design_and_of_her_record() {
        let rough = rough_design(" RESOURCES");
        assert_eq!(rough.current_state, "rough-design");
        assert!(rough
            .instruction
            .ends_with("Return the whole plan. RESOURCES"));
        let told = |scores, reviews| earned(&Earned { scores, reviews });
        assert_eq!(told(false, false), "");
        assert_eq!(
            told(true, true),
            format!("{SCORE_INSTRUCTION}{REVIEW_INSTRUCTION}")
        );
    }

    #[test]
    fn a_revision_is_reported_by_what_the_gate_made_of_it() {
        let line = |gated| {
            revision_finding(&Finding {
                author: "queen".to_owned(),
                gated,
                notes: vec!["A.".to_owned(), "B.".to_owned()],
            })
        };
        assert_eq!(
            line(Gated::Accept),
            "Proposed revision by queen: no gate or capability changes."
        );
        assert_eq!(
            line(Gated::NeedsKeeper),
            "Proposed revision by queen needs the keeper: A. B."
        );
        assert_eq!(
            line(Gated::Reject),
            "Proposed revision by queen is rejected: A. B."
        );
    }

    #[test]
    fn a_call_crosses_as_json() {
        assert_eq!(
            call(
                "review",
                r#"{"state":null,"heard":{"type":"start","maxRounds":2,"planningCalls":1}}"#
            ),
            Ok(r#"{"state":{"maxRounds":2,"calls":1,"round":1},"effects":[{"type":"check","round":1,"maxRounds":2}]}"#.to_owned())
        );
        assert_eq!(
            call("limits", "[]"),
            Ok(r#"{"maxReviewRounds":3,"maxRevisionRounds":3}"#.to_owned())
        );
        assert!(call("nothing", "null").is_err());
    }
}
