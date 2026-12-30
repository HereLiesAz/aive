//! Lessons and their provenance, the variant they make, and the gate she must pass to adopt it.

use std::sync::LazyLock;

use indexmap::IndexSet;
use regex::Regex;
use serde::{Deserialize, Serialize};

use super::marked;
use crate::lifecycle::after_prefix;
use crate::nanny::{blank, lines, trim};
use crate::planning::keeper::{needs_keeper, Situation};
use crate::text::line;

/// At most this many lessons are carried into a variant.
const MAX_LESSONS: usize = 8;

const TEXT_MAX: i64 = 300;
const SOURCE_MAX: i64 = 80;

/// A date as `yyyy-mm-dd`.
static DATE: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(r"^[0-9]{4}-[0-9]{2}-[0-9]{2}$").expect("the date pattern is fixed and valid")
});

/// One lesson or procedure drafted into the role's memory bank, with where it came from and when it was fetched.
#[derive(PartialEq, Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Lesson {
    text: String,
    source: String,
    fetched_on: String,
}

/// Where the last `label` in `body` starts, in any case, and what follows it.
fn last<'a>(body: &'a str, label: &str) -> Option<(usize, &'a str)> {
    body.char_indices()
        .rev()
        .find_map(|(at, _)| after_prefix(&body[at..], label).map(|rest| (at, rest)))
}

/// A field of a lesson line, without the bar that closes it.
fn part(raw: &str) -> &str {
    trim(raw).trim_end_matches(['|', ' '])
}

/// The lessons in the trainer's reply: lines `LESSON: <text> | SOURCE: <label> | FETCHED: <yyyy-mm-dd>`. A line with
/// no source or no date is dropped (no source, no lesson); repeats count once; each field cleaned and capped.
pub(crate) fn parse(reply: &str) -> Vec<Lesson> {
    let mut seen = IndexSet::new();
    let mut out = Vec::new();
    for raw in lines(reply) {
        let Some(body) = after_prefix(trim(&raw).trim_matches(marked), "LESSON:") else {
            continue;
        };
        let (Some((source_at, _)), Some((fetched_at, date))) =
            (last(body, "SOURCE:"), last(body, "FETCHED:"))
        else {
            continue;
        };
        if fetched_at < source_at {
            continue;
        }
        let Some(source) = after_prefix(&body[source_at..fetched_at], "SOURCE:") else {
            continue;
        };
        let text = line(part(&body[..source_at]), TEXT_MAX);
        let source = line(part(source), SOURCE_MAX);
        let date = trim(date).trim_matches(['.', ' ']);
        if text.is_empty() || source.is_empty() || !DATE.is_match(date) {
            continue;
        }
        if !seen.insert(text.to_lowercase()) {
            continue;
        }
        out.push(Lesson {
            text,
            source,
            fetched_on: date.to_owned(),
        });
        if out.len() >= MAX_LESSONS {
            break;
        }
    }
    out
}

/// A lesson as the one line the variant shows and carries: its text, then where it came from and when.
pub(crate) fn lesson_line(lesson: &Lesson) -> String {
    format!(
        "{} (source: {}, fetched {})",
        lesson.text, lesson.source, lesson.fetched_on
    )
}

/// A short id-safe word for a domain: lowercase letters and digits joined by hyphens, at most 30 characters.
pub(crate) fn domain_slug(domain: &str) -> String {
    let mut slug = String::new();
    for c in domain.to_lowercase().chars() {
        let c = if c.is_ascii_lowercase() || c.is_ascii_digit() {
            c
        } else {
            '-'
        };
        if c != '-' || !slug.ends_with('-') {
            slug.push(c);
        }
    }
    let cut: String = slug.trim_matches('-').chars().take(30).collect();
    cut.trim_matches('-').to_owned()
}

/// What a variant would be made of.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct AdoptionAsk {
    parent_role_id: String,
    domain: String,
    lessons: Vec<Lesson>,
}

/// A specialist role she would like to adopt: a variant of a generic role carrying the lessons it was derived from.
#[derive(PartialEq, Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Adoption {
    role_id: String,
    parent_role_id: String,
    lessons: Vec<String>,
}

/// A new role (the generic role is never edited, so the id differs). None with no domain word or no lesson.
pub(crate) fn adoption(ask: &AdoptionAsk) -> Option<Adoption> {
    let slug = domain_slug(&ask.domain);
    if blank(&ask.parent_role_id) || slug.is_empty() || ask.lessons.is_empty() {
        return None;
    }
    Some(Adoption {
        role_id: format!("{}-{slug}", ask.parent_role_id),
        parent_role_id: ask.parent_role_id.clone(),
        lessons: ask
            .lessons
            .iter()
            .take(MAX_LESSONS)
            .map(lesson_line)
            .collect(),
    })
}

/// The keeper's recorded answer, as far as the gate reads it.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Approval {
    /// It is of exactly the adoption asked about.
    for_this: bool,
    /// The kind of Messages entry it was answered in.
    entry_kind: String,
    approved: bool,
}

/// An adoption and the answer on record for it, if any.
#[derive(Deserialize)]
pub(crate) struct GateAsk {
    adoption: Adoption,
    approval: Option<Approval>,
}

/// The Messages entries a keeper answers in: questions and approvals.
fn answers(entry_kind: &str) -> bool {
    matches!(
        entry_kind,
        "Question" | "TaskApproval" | "PlanApproval" | "NestedApproval"
    )
}

/// None when she may adopt, else why not. She may only with a recorded keeper approval of exactly this request,
/// answered in a Messages question or approval, that says yes. The specialist must be a new role with a parent and
/// carry at least one lesson.
pub(crate) fn refusal(ask: &GateAsk) -> Option<&'static str> {
    let adoption = &ask.adoption;
    if blank(&adoption.role_id)
        || blank(&adoption.parent_role_id)
        || adoption.role_id == adoption.parent_role_id
    {
        return Some("WouldReplaceTheGeneric");
    }
    if adoption.lessons.iter().all(|l| blank(l)) {
        return Some("NothingToCarry");
    }
    let approved = ask
        .approval
        .as_ref()
        .is_some_and(|a| a.for_this && answers(&a.entry_kind) && a.approved);
    // Whether the keeper's yes is needed is asked of the one place that decides it; this only says which part is
    // missing.
    needs_keeper(&Situation::Adopts { approved })?;
    Some(match &ask.approval {
        None => "NoApproval",
        Some(a) if !a.for_this => "ApprovalIsForAnother",
        Some(a) if !answers(&a.entry_kind) => "NotAMessagesEntry",
        Some(_) => "NotApproved",
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn every_lesson_keeps_its_source_and_date() {
        let lessons = parse(concat!(
            "LESSON: Check units first | SOURCE: Style guide | FETCHED: 2026-11-13\n",
            "LESSON: No source here | FETCHED: 2026-11-13\n",
            "LESSON: No date | SOURCE: Somewhere | FETCHED: soon\n",
            "LESSON: check units first | SOURCE: Other | FETCHED: 2026-11-14",
        ));
        assert_eq!(
            lessons,
            [Lesson {
                text: "Check units first".to_owned(),
                source: "Style guide".to_owned(),
                fetched_on: "2026-11-13".to_owned(),
            }]
        );
        let mut ask = AdoptionAsk {
            parent_role_id: "reviewer".to_owned(),
            domain: "Tax law!".to_owned(),
            lessons,
        };
        assert_eq!(
            adoption(&ask),
            Some(Adoption {
                role_id: "reviewer-tax-law".to_owned(),
                parent_role_id: "reviewer".to_owned(),
                lessons: vec![
                    "Check units first (source: Style guide, fetched 2026-11-13)".to_owned()
                ],
            })
        );
        ask.domain = "!!!".to_owned();
        assert_eq!(adoption(&ask), None);
        ask.domain = "tax".to_owned();
        ask.lessons.clear();
        assert_eq!(adoption(&ask), None);
    }

    fn gate(
        role: &str,
        lesson: &str,
        approval: Option<(bool, &str, bool)>,
    ) -> Option<&'static str> {
        refusal(&GateAsk {
            adoption: Adoption {
                role_id: role.to_owned(),
                parent_role_id: "planner".to_owned(),
                lessons: vec![lesson.to_owned()],
            },
            approval: approval.map(|(for_this, kind, approved)| Approval {
                for_this,
                entry_kind: kind.to_owned(),
                approved,
            }),
        })
    }

    #[test]
    fn nothing_is_adopted_without_a_recorded_yes_for_exactly_this() {
        let new = "planner-writing";
        let lesson = "Keep steps under five.";
        let with = |approval| gate(new, lesson, approval);
        assert_eq!(with(None), Some("NoApproval"));
        assert_eq!(with(Some((true, "Question", false))), Some("NotApproved"));
        assert_eq!(
            with(Some((false, "Question", true))),
            Some("ApprovalIsForAnother")
        );
        assert_eq!(
            with(Some((true, "BudgetSpent", true))),
            Some("NotAMessagesEntry")
        );
        for kind in ["Question", "TaskApproval", "PlanApproval", "NestedApproval"] {
            assert_eq!(with(Some((true, kind, true))), None, "{kind}");
        }
        let yes = Some((true, "Question", true));
        assert_eq!(gate("planner", lesson, yes), Some("WouldReplaceTheGeneric"));
        assert_eq!(gate(new, " ", yes), Some("NothingToCarry"));
    }
}
