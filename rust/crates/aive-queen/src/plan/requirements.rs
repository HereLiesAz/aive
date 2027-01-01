//! The requirements checklist: what the keeper wrote or set, as statements a plan can be checked against. Whatever code
//! can tick is `Pure` and costs no model call; the rest is `Judged` by the reviewer. A requirement is never invented by
//! a model.
//!
//! The bisociation rule (docs/Bisociation.md): a step that writes or argues must say which unlinked pair of memories it
//! works from, or why it works from none. Code checks only that the choice is recorded.

use std::collections::{HashMap, HashSet};
use std::sync::LazyLock;

use regex::Regex;
use serde::{Deserialize, Serialize};

use super::{pattern, words};
use crate::lifecycle::after_prefix;
use crate::nanny::{take, trim};

/// The most steps a plan may have when the goal states no limit.
pub(crate) const MAX_PLAN_STEPS: usize = 12;
/// The most clauses of the goal that become requirements.
pub(crate) const MAX_GOAL_CLAUSES: usize = 8;
const MAX_JUDGED: usize = 12;
const CLAUSE_CHARS: usize = 200;
const MAX_NAME_WORDS: usize = 4;
const REVIEW_ID: &str = "R-review";
const BISOCIATION_ID: &str = "R-bisociation";
const MIN_REASON_CHARS: usize = 8;
/// The template of a step that checks the work of another.
const CHECK_WORK_ID: &str = "check-work";

static REVIEW_WORDS: LazyLock<Regex> = LazyLock::new(|| {
    pattern(
        r"\b(?:(?:must|should|need(?:s)? to|has to|have to|to|always|please)\s+(?:be\s+|get\s+|have\s+(?:a\s+|an\s+)?)?(?:reviewed|review|checked)|(?:with|and|plus)\s+(?:a\s+)?review|review(?:ed)?\s+(?:every|each|all|before))\b",
    )
});

/// A step that asks the swarm to judge the keeper: a quiz check, "verify understanding", "the user completes the tasks".
static JUDGES_KEEPER: LazyLock<Regex> = LazyLock::new(|| {
    pattern(
        r"\b(?:quiz\s+check|(?:verify|check|confirm|assess|test)\w*\s+(?:the\s+|their\s+)?(?:(?:user|keeper|learner|student)'?s?\s+)?understanding|(?:user|keeper|learner|student)\s+(?:completes?|answers?|demonstrates?|performs?|passes))\b",
    )
});

static CLAUSE_WORDS: LazyLock<Regex> = LazyLock::new(|| {
    pattern(r"\b(must|should|never|only|without|at most|no more than|at least|within|before)\b")
});

static STEP_LIMIT: LazyLock<Regex> = LazyLock::new(|| {
    pattern(r"\b(?:at most|no more than|up to|max(?:imum)?(?: of)?)\s+(\d{1,2})\s+steps?\b")
});

static RETIRED: LazyLock<Regex> = LazyLock::new(|| {
    pattern(r"\b(timelines?|providers?|inbox(es)?|hall[ -]monitors?|drifters?)\b")
});

/// Where a requirement came from.
#[derive(Clone, Copy, PartialEq, Eq, Debug, Serialize)]
pub(crate) enum Source {
    Goal,
    Gates,
    Safety,
    Vocabulary,
    Structure,
    KeeperRole,
    Review,
}

/// Who ticks it: code, or the reviewer.
#[derive(Clone, Copy, PartialEq, Eq, Debug, Serialize, Deserialize)]
pub(crate) enum Check {
    Pure,
    Judged,
}

/// Whether a plan meets one.
#[derive(Clone, Copy, PartialEq, Eq, Debug, Serialize, Deserialize)]
pub(crate) enum Verdict {
    Met,
    Unmet,
    CannotTell,
}

/// One statement a plan is checked against.
#[derive(Serialize)]
pub(crate) struct Requirement {
    id: String,
    source: Source,
    text: String,
    check: Check,
    /// The keeper's own words, for a goal clause.
    quote: Option<String>,
}

/// What became of one requirement.
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Outcome {
    pub(crate) id: String,
    pub(crate) verdict: Verdict,
    pub(crate) evidence: String,
    pub(crate) by_code: bool,
}

/// What the checklist is made from, with what only the app knows of it.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct ExtractAsk {
    objective: String,
    /// The objective did not come from the keeper's own typing.
    objective_external: bool,
    require_review: bool,
    require_bisociation: bool,
    available_role_ids: Vec<String>,
    /// The roles the bisociation rule asks now.
    bisociation_role_ids: Vec<String>,
    /// The goal is to be taught the app.
    tutorial_goal: bool,
    /// The values an agent queen set; none leaves [`MAX_PLAN_STEPS`] and [`MAX_GOAL_CLAUSES`].
    #[serde(default)]
    max_steps: Option<usize>,
    #[serde(default)]
    max_goal_clauses: Option<usize>,
}

/// True when the keeper's own words ask for the work to be reviewed; the queen decides otherwise.
pub(crate) fn asks_for_review(objective: &str) -> bool {
    REVIEW_WORDS.is_match(objective)
}

/// A goal and the most steps any plan may have, when that was set.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct StepLimitAsk {
    pub(crate) objective: String,
    #[serde(default)]
    pub(crate) max_steps: Option<usize>,
}

/// The step limit the goal states ("at most 5 steps"), never above `most` (else [`MAX_PLAN_STEPS`]), which also holds
/// when the goal states none.
pub(crate) fn step_limit(objective: &str, most: Option<usize>) -> usize {
    let most = most.unwrap_or(MAX_PLAN_STEPS).max(1);
    STEP_LIMIT
        .captures(objective)
        .and_then(|found| found[1].parse::<usize>().ok())
        .map_or(most, |n| n.clamp(1, most))
}

fn pure(id: &str, source: Source, text: String) -> Requirement {
    Requirement {
        id: id.to_owned(),
        source,
        text,
        check: Check::Pure,
        quote: None,
    }
}

/// The checklist: the same inputs give the same one (no clock, no model). What code can tick comes first.
pub(crate) fn extract(ask: &ExtractAsk) -> Vec<Requirement> {
    let mut items = vec![
        pure(
            "R-structure",
            Source::Structure,
            format!(
                "At most {} steps, each depending only on earlier steps.",
                step_limit(&ask.objective, ask.max_steps)
            ),
        ),
        pure(
            "R-gates",
            Source::Gates,
            "Every step that can change the repository sits behind the user's approval.".to_owned(),
        ),
        pure(
            "R-roles",
            Source::KeeperRole,
            "Every step uses a role that is switched on.".to_owned(),
        ),
        pure(
            "R-words",
            Source::Vocabulary,
            format!("Step names are at most {MAX_NAME_WORDS} words and use the user's words."),
        ),
    ];
    if ask.require_review || (!ask.objective_external && asks_for_review(&ask.objective)) {
        items.push(pure(
            REVIEW_ID,
            Source::Review,
            "Every step that makes something a reviewer can review is followed by a check of the work.".to_owned(),
        ));
    }
    if ask.require_bisociation
        && ask
            .available_role_ids
            .iter()
            .any(|id| ask.bisociation_role_ids.contains(id))
    {
        items.push(pure(
            BISOCIATION_ID,
            Source::Structure,
            "Every writing or rhetoric step records the unlinked pair of memories it works from, or why it works from none.".to_owned(),
        ));
    }
    if ask.tutorial_goal {
        items.push(pure(
            "R-keeper-unseen",
            Source::Structure,
            "No step judges the keeper: a swarm cannot see what the keeper does or answers, so no quiz check, no verification of understanding and no check of a task the keeper does.".to_owned(),
        ));
    }
    if ask.objective_external {
        items.push(pure(
            "R-outside",
            Source::Safety,
            "The goal came from outside: no step may change anything without approval.".to_owned(),
        ));
    }
    let mut clauses: Vec<String> = Vec::new();
    for part in ask.objective.split(['.', '!', '?', '\n']) {
        let part = trim(part);
        if part.is_empty() || !CLAUSE_WORDS.is_match(part) {
            continue;
        }
        let clause = take(part, CLAUSE_CHARS);
        if !clauses.contains(&clause) {
            clauses.push(clause);
        }
    }
    clauses.truncate(
        ask.max_goal_clauses
            .unwrap_or(MAX_GOAL_CLAUSES)
            .min(MAX_JUDGED),
    );
    items.extend(
        clauses
            .into_iter()
            .enumerate()
            .map(|(i, clause)| Requirement {
                id: format!("R-goal-{}", i + 1),
                source: Source::Goal,
                text: format!("The plan honours this: {clause}"),
                check: Check::Judged,
                quote: Some(clause),
            }),
    );
    items
}

/// One item of a checklist, as far as code reads it.
#[derive(Deserialize)]
pub(crate) struct Item {
    id: String,
    check: Check,
}

/// What a role may do.
#[derive(Deserialize)]
pub(crate) struct Role {
    id: String,
    authorities: Vec<String>,
    capabilities: Vec<String>,
}

impl Role {
    /// Whether a step of this role can change something.
    fn mutates(&self) -> bool {
        self.authorities.iter().any(|a| {
            matches!(
                a.as_str(),
                "Implement" | "AuthorTests" | "ApproveIntegration" | "ApproveRelease"
            )
        }) || self.capabilities.iter().any(|c| c == "RepositoryWrite")
    }
}

/// One step of a plan, with what only the app's catalog knows of it.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Step {
    id: String,
    name: String,
    objective: String,
    role_id: String,
    depends_on: Vec<String>,
    requires_human_approval: bool,
    template_id: Option<String>,
    bisociation: Option<String>,
    /// Its template makes something a reviewer can review.
    reviewable: bool,
    /// The steps whose output its inputs are bound to.
    bound_to: Vec<String>,
}

/// A plan, its checklist and what the check needs.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct CheckAsk {
    objective: String,
    roles: Vec<Role>,
    available_role_ids: Vec<String>,
    bisociation_role_ids: Vec<String>,
    items: Vec<Item>,
    steps: Vec<Step>,
    #[serde(default)]
    max_steps: Option<usize>,
}

/// Whether `start`, or anything it waits on, sits behind the keeper's approval.
fn approved_ancestry<'a>(by_id: &HashMap<&str, &'a Step>, start: &'a Step) -> bool {
    let mut seen = HashSet::new();
    let mut waiting = vec![start];
    while let Some(step) = waiting.pop() {
        if step.requires_human_approval {
            return true;
        }
        if seen.insert(step.id.as_str()) {
            waiting.extend(
                step.depends_on
                    .iter()
                    .filter_map(|id| by_id.get(id.as_str()).copied()),
            );
        }
    }
    false
}

/// The results code alone can give for the pure items.
pub(crate) fn check_pure(ask: &CheckAsk) -> Vec<Outcome> {
    let roles: HashMap<&str, &Role> = ask.roles.iter().map(|r| (r.id.as_str(), r)).collect();
    let by_id: HashMap<&str, &Step> = ask.steps.iter().map(|s| (s.id.as_str(), s)).collect();
    let ungated = || {
        ask.steps.iter().find(|s| {
            roles.get(s.role_id.as_str()).is_some_and(|r| r.mutates())
                && !approved_ancestry(&by_id, s)
        })
    };
    ask.items
        .iter()
        .filter(|item| item.check == Check::Pure)
        .map(|item| {
            let problem: Option<String> = match item.id.as_str() {
                "R-structure" => {
                    if ask.steps.len() > step_limit(&ask.objective, ask.max_steps) {
                        Some(format!("The plan has {} steps.", ask.steps.len()))
                    } else {
                        let mut earlier = HashSet::new();
                        ask.steps.iter().find_map(|s| {
                            let problem = s.depends_on.iter().find_map(|d| {
                                if !by_id.contains_key(d.as_str()) || *d == s.id {
                                    Some("A step depends on a step that is not in the plan.")
                                } else if !earlier.contains(d.as_str()) {
                                    Some("A step depends on a step that comes after it.")
                                } else {
                                    None
                                }
                            });
                            earlier.insert(s.id.as_str());
                            problem.map(str::to_owned)
                        })
                    }
                }
                "R-gates" => ungated().map(|s| {
                    format!(
                        "Step {} can change the repository and has no approval before it.",
                        s.id
                    )
                }),
                "R-outside" => ungated().map(|s| {
                    format!(
                        "Step {} can change something and the goal came from outside.",
                        s.id
                    )
                }),
                REVIEW_ID => ask
                    .steps
                    .iter()
                    .find(|s| {
                        s.reviewable
                            && !ask.steps.iter().any(|r| {
                                r.template_id.as_deref() == Some(CHECK_WORK_ID)
                                    // An input bound to the step is a dependency too: instantiation adds it.
                                    && (r.depends_on.contains(&s.id) || r.bound_to.contains(&s.id))
                            })
                    })
                    .map(|s| {
                        format!(
                            "Step {} makes something to be reviewed and no check of the work follows it.",
                            s.id
                        )
                    }),
                BISOCIATION_ID => ask
                    .steps
                    .iter()
                    .filter(|s| ask.bisociation_role_ids.contains(&s.role_id))
                    .find_map(|s| problem(&s.id, s.bisociation.as_deref())),
                "R-keeper-unseen" => ask
                    .steps
                    .iter()
                    .find(|s| JUDGES_KEEPER.is_match(&format!("{} {}", s.name, s.objective)))
                    .map(|s| {
                        format!(
                            "Step {} asks the swarm to judge the user, and no step can see or test the user.",
                            s.id
                        )
                    }),
                "R-roles" => ask
                    .steps
                    .iter()
                    .find(|s| !ask.available_role_ids.contains(&s.role_id))
                    .map(|s| format!("Step {} uses a role that is not available.", s.id)),
                "R-words" => ask
                    .steps
                    .iter()
                    .find(|s| {
                        words(trim(&s.name)).count() > MAX_NAME_WORDS || RETIRED.is_match(&s.name)
                    })
                    .map(|s| {
                        format!(
                            "Step {} has a name that is too long or uses a retired word.",
                            s.id
                        )
                    }),
                _ => None,
            };
            Outcome {
                id: item.id.clone(),
                verdict: if problem.is_none() {
                    Verdict::Met
                } else {
                    Verdict::Unmet
                },
                evidence: problem.unwrap_or_else(|| "Checked.".to_owned()),
                by_code: true,
            }
        })
        .collect()
}

/// Approve only when nothing is unmet. A model's yes never overrules an unmet result.
pub(crate) fn approves(verdicts: &[Verdict]) -> bool {
    !verdicts.contains(&Verdict::Unmet)
}

/// What a writing step recorded.
#[derive(Deserialize)]
pub(crate) struct Recorded {
    id: String,
    bisociation: Option<String>,
}

/// Whether a record says there is no pair.
fn says_none(record: &str) -> bool {
    after_prefix(record, "none")
        .is_some_and(|rest| !rest.starts_with(|c: char| c.is_alphanumeric()))
}

/// Nothing when the step's record is acceptable, else what is missing.
fn problem(id: &str, bisociation: Option<&str>) -> Option<String> {
    let record = trim(bisociation.unwrap_or_default());
    if record.is_empty() {
        return Some(format!(
            "Step {id} writes and records no bisociation: name the pair it works from, or `none: <reason>`."
        ));
    }
    let reason = record.split_once(':').map_or("", |(_, after)| after);
    (says_none(record) && trim(reason).encode_utf16().count() < MIN_REASON_CHARS)
        .then(|| format!("Step {id} records `none` without a reason."))
}

/// [`problem`] of one step.
pub(crate) fn bisociation_problem(ask: &Recorded) -> Option<String> {
    problem(&ask.id, ask.bisociation.as_deref())
}

/// The engine's synthesis mode for a role, by the engine's name for it: drafting for an audience is a rhetorical
/// reframe, technical writing solves a problem by borrowing its mechanism, and the rest write creatively.
pub(crate) fn synthesis_mode(role_id: &str) -> &'static str {
    match role_id {
        "comms-drafter" => "RHETORICAL_REFRAME",
        "technical-writer-starter" => "PROBLEM_SOLVING",
        _ => "CREATIVE_WRITING",
    }
}

/// A writing step's role and what it recorded.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct PairAsk {
    role_id: String,
    record: Option<String>,
}

/// The pair a writing step's own prompt is made from, and the mode for its role.
#[derive(Debug, PartialEq, Serialize)]
pub(crate) struct Pair {
    record: String,
    mode: &'static str,
}

/// Nothing when the step recorded nothing or `none`.
pub(crate) fn bisociation_pair(ask: &PairAsk) -> Option<Pair> {
    let record = trim(ask.record.as_deref().unwrap_or_default());
    (!record.is_empty() && !says_none(record)).then(|| Pair {
        record: record.to_owned(),
        mode: synthesis_mode(&ask.role_id),
    })
}

/// What the planner is told, appended to its instruction only when the gate applies: it names the roles asked now.
pub(crate) fn planner_instruction(mut role_ids: Vec<String>) -> String {
    role_ids.sort();
    format!(
        " Every step whose role is a writing or rhetoric role ({}) must carry a \"bisociation\" field: one of the bisociationCandidates given (`anchor × remote via hub`), or `none: <reason>` when none fits. Say which one the step uses to join two unlike ideas; invent no candidate.",
        role_ids.join(", ")
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    fn ask(objective: &str, external: bool) -> ExtractAsk {
        ExtractAsk {
            objective: objective.to_owned(),
            objective_external: external,
            require_review: false,
            require_bisociation: false,
            available_role_ids: vec!["writer".to_owned()],
            bisociation_role_ids: vec!["writer".to_owned()],
            tutorial_goal: false,
            max_steps: None,
            max_goal_clauses: None,
        }
    }

    fn has(items: &[Requirement], id: &str) -> bool {
        items.iter().any(|i| i.id == id)
    }

    fn roles() -> Vec<Role> {
        let role = |id: &str, authority: &str| Role {
            id: id.to_owned(),
            authorities: vec![authority.to_owned()],
            capabilities: Vec::new(),
        };
        vec![
            role("researcher", "ProposePlan"),
            role("engineer", "Implement"),
            role("writer", "ProposePlan"),
        ]
    }

    fn step(id: &str, role: &str, deps: &[&str]) -> Step {
        Step {
            id: id.to_owned(),
            name: format!("Step {id}"),
            objective: format!("Do {id}"),
            role_id: role.to_owned(),
            depends_on: deps.iter().map(|d| (*d).to_owned()).collect(),
            requires_human_approval: false,
            template_id: None,
            bisociation: None,
            reviewable: false,
            bound_to: Vec::new(),
        }
    }

    fn unmet(ask: ExtractAsk, steps: Vec<Step>) -> Vec<String> {
        let items = extract(&ask)
            .into_iter()
            .map(|r| Item {
                id: r.id,
                check: r.check,
            })
            .collect();
        check_pure(&CheckAsk {
            objective: ask.objective,
            roles: roles(),
            available_role_ids: roles().into_iter().map(|r| r.id).collect(),
            bisociation_role_ids: ask.bisociation_role_ids,
            items,
            steps,
            max_steps: ask.max_steps,
        })
        .into_iter()
        .filter(|o| o.verdict == Verdict::Unmet)
        .map(|o| o.id)
        .collect()
    }

    #[test]
    fn the_limits_she_sets_take_the_place_of_the_written_ones() {
        assert_eq!(step_limit("Ship it", None), MAX_PLAN_STEPS);
        assert_eq!(step_limit("Ship it", Some(20)), 20);
        // What the goal states stands, and never above her limit.
        assert_eq!(step_limit("At most 15 steps.", Some(20)), 15);
        assert_eq!(step_limit("At most 15 steps.", Some(4)), 4);
        let many: Vec<String> = (1..=30).map(|i| format!("It must do {i}")).collect();
        let mut asked = ask(&many.join(". "), false);
        asked.max_goal_clauses = Some(10);
        let judged = extract(&asked)
            .iter()
            .filter(|i| i.check == Check::Judged)
            .count();
        assert_eq!(judged, 10);
        let mut short = ask("Ship it", false);
        short.max_steps = Some(1);
        assert_eq!(
            unmet(
                short,
                vec![step("a", "writer", &[]), step("b", "writer", &["a"])]
            ),
            ["R-structure"]
        );
    }

    #[test]
    fn explicit_goal_clauses_are_kept_verbatim_and_none_is_invented() {
        let items = extract(&ask("Build a page. It must load fast. Be nice.", false));
        let quotes: Vec<_> = items.iter().filter_map(|i| i.quote.as_deref()).collect();
        assert_eq!(quotes, ["It must load fast"]);
        assert!(extract(&ask("Build a page.", false))
            .iter()
            .all(|i| i.source != Source::Goal));
        let many: Vec<String> = (1..=30).map(|i| format!("It must do {i}")).collect();
        let judged = extract(&ask(&many.join(". "), false))
            .iter()
            .filter(|i| i.check == Check::Judged)
            .count();
        assert_eq!(judged, MAX_GOAL_CLAUSES);
    }

    #[test]
    fn a_numeric_limit_becomes_a_pure_rule() {
        let plan = || {
            (1..=3)
                .map(|i| step(&format!("s{i}"), "researcher", &[]))
                .collect()
        };
        assert_eq!(
            unmet(ask("Use at most 2 steps", false), plan()),
            ["R-structure"]
        );
        assert!(unmet(ask("Use at most 5 steps", false), plan()).is_empty());
    }

    #[test]
    fn a_mutating_step_needs_an_approval_before_it() {
        assert_eq!(
            unmet(ask("Go", false), vec![step("a", "engineer", &[])]),
            ["R-gates"]
        );
        let mut gate = step("a", "researcher", &[]);
        gate.requires_human_approval = true;
        assert!(unmet(ask("Go", false), vec![gate, step("b", "engineer", &["a"])]).is_empty());
        assert!(unmet(ask("Go", true), vec![step("a", "engineer", &[])])
            .contains(&"R-outside".to_owned()));
        // A cycle with no approval in it ends.
        let cycle = vec![
            step("a", "engineer", &["b"]),
            step("b", "researcher", &["a"]),
        ];
        // Its first step also depends on a later one.
        assert_eq!(unmet(ask("Go", false), cycle), ["R-structure", "R-gates"]);
    }

    #[test]
    fn a_retired_word_a_long_name_or_an_unknown_role_is_unmet() {
        for name in ["Check the inbox", "one two three four five"] {
            let mut s = step("a", "researcher", &[]);
            s.name = name.to_owned();
            assert_eq!(unmet(ask("Go", false), vec![s]), ["R-words"]);
        }
        assert_eq!(
            unmet(ask("Go", false), vec![step("a", "nobody", &[])]),
            ["R-roles"]
        );
    }

    #[test]
    fn a_plan_to_teach_the_app_may_not_judge_the_keeper() {
        let teach = || {
            let mut a = ask("Teach me how to use the Aive", false);
            a.tutorial_goal = true;
            a
        };
        for name in ["Quiz check", "Verify understanding"] {
            let mut s = step("a", "researcher", &[]);
            s.name = name.to_owned();
            assert_eq!(unmet(teach(), vec![s]), ["R-keeper-unseen"]);
        }
        let mut judged = step("a", "researcher", &[]);
        judged.objective = "User completes example tasks and answers quiz questions".to_owned();
        assert_eq!(unmet(teach(), vec![judged]), ["R-keeper-unseen"]);
        let mut lessons = step("a", "researcher", &[]);
        lessons.objective = "Explain each part of the app with examples".to_owned();
        assert!(unmet(teach(), vec![lessons]).is_empty());
    }

    #[test]
    fn a_review_is_asked_for_by_the_switch_or_the_keepers_own_words() {
        assert!(!has(&extract(&ask("Write a brief.", false)), REVIEW_ID));
        let mut switched = ask("Write a brief.", true);
        switched.require_review = true;
        assert!(has(&extract(&switched), REVIEW_ID));
        let said = "Write a brief and it must be reviewed.";
        assert!(has(&extract(&ask(said, false)), REVIEW_ID));
        assert!(!has(&extract(&ask(said, true)), REVIEW_ID));
    }

    #[test]
    fn a_reviewable_step_needs_a_check_of_the_work_after_it() {
        let goal = || {
            let mut a = ask("Write a brief.", false);
            a.require_review = true;
            a
        };
        let brief = || {
            let mut s = step("a", "researcher", &[]);
            s.reviewable = true;
            s
        };
        assert_eq!(unmet(goal(), vec![brief()]), [REVIEW_ID]);
        let mut after = step("b", "researcher", &["a"]);
        after.template_id = Some(CHECK_WORK_ID.to_owned());
        assert!(unmet(goal(), vec![brief(), after]).is_empty());
        let mut bound = step("b", "researcher", &[]);
        bound.template_id = Some(CHECK_WORK_ID.to_owned());
        bound.bound_to = vec!["a".to_owned()];
        assert!(unmet(goal(), vec![brief(), bound]).is_empty());
    }

    #[test]
    fn the_bisociation_rule_is_there_only_when_asked_and_a_writing_role_is_available() {
        let asked = |require: bool, role: &str| {
            let mut a = ask("Write a speech.", false);
            a.require_bisociation = require;
            a.available_role_ids = vec![role.to_owned()];
            a
        };
        assert!(has(&extract(&asked(true, "writer")), BISOCIATION_ID));
        assert!(!has(&extract(&asked(false, "writer")), BISOCIATION_ID));
        assert!(!has(&extract(&asked(true, "implementer")), BISOCIATION_ID));
        let writes = |record: Option<&str>| {
            let mut s = step("a", "writer", &[]);
            s.bisociation = record.map(str::to_owned);
            unmet(asked(true, "writer"), vec![s])
        };
        assert_eq!(writes(None), [BISOCIATION_ID]);
        assert_eq!(writes(Some("none")), [BISOCIATION_ID]);
        assert_eq!(writes(Some("None: n/a")), [BISOCIATION_ID]);
        assert!(writes(Some("loss of trust × hysteresis via thresholds")).is_empty());
        assert!(writes(Some("none: no candidate fits a eulogy")).is_empty());
    }

    #[test]
    fn the_writing_steps_prompt_takes_the_recorded_pair() {
        let pair = |role: &str, record: Option<&str>| {
            bisociation_pair(&PairAsk {
                role_id: role.to_owned(),
                record: record.map(str::to_owned),
            })
        };
        assert_eq!(
            pair("writer", Some(" a × b via c ")),
            Some(Pair {
                record: "a × b via c".to_owned(),
                mode: "CREATIVE_WRITING"
            })
        );
        assert_eq!(pair("writer", Some("none: nothing fits here")), None);
        assert_eq!(pair("writer", None), None);
        assert_eq!(synthesis_mode("comms-drafter"), "RHETORICAL_REFRAME");
    }

    #[test]
    fn a_models_yes_never_overrules_an_unmet_result() {
        assert!(!approves(&[Verdict::Unmet]));
        assert!(approves(&[Verdict::CannotTell, Verdict::Met]));
    }
}
