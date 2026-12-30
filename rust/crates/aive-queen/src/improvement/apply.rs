//! What adopting a proposal would change, worked out so the keeper can see the exact text before approving it. It
//! takes no account of whether the proposal is about the loop: the loop's own hive, role and schedule go through the
//! same rules as everything else (the amendment clause, SELF_IMPROVEMENT.md §4).

use serde::{Deserialize, Serialize};

use super::{ledger, units, Id, ADOPTED_MARK, MAX_ADOPTED_CHARS};
use crate::nanny::{blank, space, trim};

#[derive(Deserialize)]
struct Role {
    id: String,
    instructions: String,
}

#[derive(Deserialize)]
struct Task {
    id: Id,
}

#[derive(Deserialize)]
struct Hive {
    id: Id,
    tasks: Vec<Task>,
}

/// The decision rule a proposal may name, and the value in force.
#[derive(Deserialize)]
struct Rule {
    name: String,
    /// None when the app has no rules at hand.
    current: Option<i32>,
    min: i32,
    max: i32,
}

/// What the app's template rules found for a proposed template change.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Template {
    /// Whether the proposal's text reads as a change to a template.
    readable: bool,
    /// The `kind:id@version` it names, when it names one.
    target_key: Option<String>,
    kind_label: String,
    template_id: String,
    target_version: i32,
    /// The version the catalog resolves it to, when the template is installed.
    base_version: Option<i32>,
    /// Why the template rules refuse it, when they do.
    refused: Option<Vec<String>>,
    /// The limits it would loosen.
    loosens: Vec<String>,
    has_intent: bool,
    /// Whether it is a new generation rather than a quick change.
    genetic: bool,
    parent_generation: i32,
    next_version: i32,
}

/// A proposal and what it would be applied to.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Ask {
    kind: String,
    target: String,
    new_text: String,
    roles: Vec<Role>,
    hives: Vec<Hive>,
    rule: Rule,
    template: Option<Template>,
}

/// What adopting it would do.
#[derive(Serialize, Debug, PartialEq)]
#[serde(tag = "plan", rename_all_fields = "camelCase")]
pub(super) enum Plan {
    /// Replace a role's instructions.
    RoleInstructions { role_id: String, after: String },
    /// Replace one creature's objective in a hive with the proposal's text.
    HiveStepObjective { hive_id: String, task_id: String },
    /// Adopt a revision: a new version in the template's lineage. `stale` when the template moved on since the
    /// proposal was drafted.
    TemplateRevision {
        version: i32,
        parent_version: i32,
        generation: i32,
        candidate: bool,
        stale: bool,
    },
    /// Change one number in how the swarm decides.
    DecisionRule { value: i32 },
    /// Nothing the app can do by itself.
    Manual { why: String },
    /// It cannot be applied as written.
    Cannot { why: String },
}

fn cannot(why: impl Into<String>) -> Plan {
    Plan::Cannot { why: why.into() }
}

fn manual(why: &str) -> Plan {
    Plan::Manual {
        why: why.to_owned(),
    }
}

/// The UTF-16 units adopted improvements have added to `instructions` so far: everything from the first mark on.
pub(super) fn adopted_chars(instructions: &str) -> usize {
    instructions
        .find(&format!("\n\n{ADOPTED_MARK}"))
        .map_or(0, |at| units(&instructions[at..]))
}

/// What adopting the proposal would change.
pub(super) fn plan(ask: &Ask) -> Plan {
    match ask.kind.as_str() {
        "TaskTemplate" => ask.template.as_ref().map_or_else(
            || cannot("The proposal is not a readable change to a template."),
            |found| template(found, &ask.target),
        ),
        "RoleInstruction" => role_instruction(ask),
        "HiveStep" | "LoopDefinition" => hive_step(ask),
        // It names no hive: the keeper chooses one, and the step is added there.
        "HabitTask" => cannot("Choose the hive to add it to."),
        "DecisionRule" => decision_rule(ask),
        _ => manual(
            "The app does not apply this kind by itself; it is recorded as noted, and you change it by hand.",
        ),
    }
}

fn role_instruction(ask: &Ask) -> Plan {
    if blank(&ask.new_text) {
        return cannot("The proposal has no text to add.");
    }
    let Some(role) = ask.roles.iter().find(|role| role.id == ask.target) else {
        return cannot(format!("No role '{}' is installed.", ask.target));
    };
    let after = format!(
        "{}\n\n{ADOPTED_MARK} {}",
        role.instructions.trim_end_matches(space),
        ask.new_text
    );
    if adopted_chars(&after) > MAX_ADOPTED_CHARS {
        return cannot(format!(
            "Adopted improvements already add {} characters to '{}'; this would take it past {MAX_ADOPTED_CHARS}. Remove some of what was added first.",
            adopted_chars(&role.instructions),
            role.id
        ));
    }
    Plan::RoleInstructions {
        role_id: role.id.clone(),
        after,
    }
}

fn hive_step(ask: &Ask) -> Plan {
    let (hive_id, task_id) = ask.target.split_once('/').unwrap_or((&ask.target, ""));
    let hive = ask.hives.iter().find(|hive| hive.id.value == hive_id);
    let found = hive.is_some_and(|hive| hive.tasks.iter().any(|task| task.id.value == task_id));
    if blank(&ask.new_text) {
        cannot("The proposal has no text.")
    } else if task_id.is_empty() {
        manual("It names a hive, not one of its steps (<hive id>/<task id>); change it by hand.")
    } else if hive.is_none() {
        cannot(format!("No hive '{hive_id}' is on this device."))
    } else if !found {
        cannot(format!("Hive '{hive_id}' has no step '{task_id}'."))
    } else {
        Plan::HiveStepObjective {
            hive_id: hive_id.to_owned(),
            task_id: task_id.to_owned(),
        }
    }
}

/// A whole number as the app reads one: an optional sign and decimal digits of any script, within 32 bits.
fn whole_number(text: &str) -> Option<i32> {
    let (sign, digits) = match text.strip_prefix('-') {
        Some(rest) => ("-", rest),
        None => ("", text.strip_prefix('+').unwrap_or(text)),
    };
    let ascii: Option<String> = digits
        .chars()
        .map(|c| {
            if !ledger::decimal(c) {
                return None;
            }
            // Each script's ten digits stand together, zero first.
            let before = (1..10u32)
                .map_while(|back| {
                    char::from_u32(u32::from(c) - back).filter(|&d| ledger::decimal(d))
                })
                .count();
            char::from_digit(before as u32, 10)
        })
        .collect();
    format!("{sign}{}", ascii?).parse().ok()
}

fn decision_rule(ask: &Ask) -> Plan {
    let rule = &ask.rule;
    if ask.target != rule.name {
        return cannot(format!("There is no decision rule '{}'.", ask.target));
    }
    let Some(current) = rule.current else {
        return cannot("The decision rules are not available.");
    };
    match whole_number(trim(&ask.new_text)) {
        Some(next) if (rule.min..=rule.max).contains(&next) => {
            if next == current {
                cannot(format!("It is already {next}."))
            } else {
                Plan::DecisionRule { value: next }
            }
        }
        _ => cannot(format!(
            "The value must be a number from {} to {}.",
            rule.min, rule.max
        )),
    }
}

/// The revision a template proposal asks for, judged on what the template rules found. Anything refused says why and
/// applies nothing.
fn template(found: &Template, row_target: &str) -> Plan {
    if !found.readable {
        return cannot("The proposal is not a readable change to a template.");
    }
    let Some(key) = &found.target_key else {
        return cannot("The proposal does not name a template version.");
    };
    if key != row_target {
        return cannot("The proposal names a different template than its row.");
    }
    let Some(base) = found.base_version else {
        return cannot(format!(
            "No {} template '{}' is installed.",
            found.kind_label, found.template_id
        ));
    };
    if let Some(reasons) = &found.refused {
        return cannot(reasons.join(" "));
    }
    if !found.loosens.is_empty() {
        return cannot(format!(
            "It would loosen {}, which needs a confirmation this version cannot ask for.",
            found.loosens.join(", ")
        ));
    }
    if !found.has_intent {
        return cannot("A revision must say what it aims to improve.");
    }
    Plan::TemplateRevision {
        version: found.next_version,
        parent_version: found.target_version,
        generation: found.parent_generation + i32::from(found.genetic),
        candidate: found.genetic,
        // Siblings coexist: a version that is still valid is not stale because a sibling was adopted beside it.
        stale: base != found.target_version,
    }
}

/// An adopted proposal and the text it would be put back over.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Revert {
    status: String,
    applied_after: Option<String>,
    current_text: Option<String>,
}

/// Whether the text is still as it was when adopted, so a revert will not undo a later edit.
pub(super) fn can_revert(ask: &Revert) -> bool {
    ask.status == "Adopted" && ask.applied_after.is_some() && ask.current_text == ask.applied_after
}

#[cfg(test)]
mod tests {
    use super::*;

    fn ask(kind: &str, target: &str, new_text: &str) -> Ask {
        Ask {
            kind: kind.to_owned(),
            target: target.to_owned(),
            new_text: new_text.to_owned(),
            roles: vec![Role {
                id: "qa-engineer".to_owned(),
                instructions: "Verify. \n".to_owned(),
            }],
            hives: vec![Hive {
                id: Id {
                    value: "suite-bug-fix".to_owned(),
                },
                tasks: vec![Task {
                    id: Id {
                        value: "diagnose".to_owned(),
                    },
                }],
            }],
            rule: Rule {
                name: "dispute-rounds".to_owned(),
                current: Some(2),
                min: 2,
                max: 4,
            },
            template: None,
        }
    }

    fn why(plan: Plan) -> String {
        match plan {
            Plan::Cannot { why } | Plan::Manual { why } => why,
            other => panic!("{other:?}"),
        }
    }

    #[test]
    fn a_role_gets_the_lesson_appended_within_the_cap() {
        assert_eq!(
            plan(&ask("RoleInstruction", "qa-engineer", "Quote it.")),
            Plan::RoleInstructions {
                role_id: "qa-engineer".to_owned(),
                after: "Verify.\n\nAdopted improvement: Quote it.".to_owned(),
            }
        );
        let long = "z".repeat(MAX_ADOPTED_CHARS);
        assert!(why(plan(&ask("RoleInstruction", "qa-engineer", &long))).contains("past 4000"));
        assert_eq!(adopted_chars("Verify."), 0);
    }

    #[test]
    fn a_hive_step_needs_a_text_a_hive_and_a_step() {
        assert_eq!(
            plan(&ask("HiveStep", "suite-bug-fix/diagnose", "New.")),
            Plan::HiveStepObjective {
                hive_id: "suite-bug-fix".to_owned(),
                task_id: "diagnose".to_owned(),
            }
        );
        assert!(why(plan(&ask("HiveStep", "suite-bug-fix", "New."))).contains("by hand"));
        assert!(why(plan(&ask("HiveStep", "suite-bug-fix/nope", "New."))).contains("no step"));
        assert!(why(plan(&ask("Other", "x", "t"))).contains("by hand"));
    }

    #[test]
    fn a_decision_rule_takes_a_number_in_range_that_changes_it() {
        assert_eq!(
            plan(&ask("DecisionRule", "dispute-rounds", " 3 ")),
            Plan::DecisionRule { value: 3 }
        );
        assert_eq!(whole_number("\u{FF13}"), Some(3));
        assert!(why(plan(&ask("DecisionRule", "dispute-rounds", "9"))).contains("from 2 to 4"));
        assert!(why(plan(&ask("DecisionRule", "dispute-rounds", "2"))).contains("already 2"));
        assert!(why(plan(&ask("DecisionRule", "who-is-right", "3"))).contains("no decision rule"));
    }

    fn found() -> Template {
        Template {
            readable: true,
            target_key: Some("step:write-document@1".to_owned()),
            kind_label: "step".to_owned(),
            template_id: "write-document".to_owned(),
            target_version: 1,
            base_version: Some(1),
            refused: None,
            loosens: vec![],
            has_intent: true,
            genetic: true,
            parent_generation: 1,
            next_version: 2,
        }
    }

    #[test]
    fn a_template_change_is_a_new_version_unless_something_refuses_it() {
        assert_eq!(
            template(&found(), "step:write-document@1"),
            Plan::TemplateRevision {
                version: 2,
                parent_version: 1,
                generation: 2,
                candidate: true,
                stale: false,
            }
        );
        assert!(why(template(&found(), "step:other@1")).contains("different template"));
        let loose = Template {
            loosens: vec!["the allowance".to_owned()],
            ..found()
        };
        assert!(why(template(&loose, "step:write-document@1")).contains("the allowance"));
    }

    #[test]
    fn only_the_adopted_text_is_put_back() {
        let revert = |status: &str, current: &str| {
            can_revert(&Revert {
                status: status.to_owned(),
                applied_after: Some("after".to_owned()),
                current_text: Some(current.to_owned()),
            })
        };
        assert!(revert("Adopted", "after"));
        assert!(!revert("Adopted", "after, then edited"));
        assert!(!revert("Proposed", "after"));
    }
}
