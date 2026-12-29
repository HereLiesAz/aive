//! How a model writes a decision about a habit in its own output (`HabitDecisions.kt`): one line per
//! decision, in the spirit of the `VERDICT:` line of a gate. The parser reads text and nothing else; a
//! line that does not parse is ignored, never guessed at.

use super::hit;
use super::kotlin::lines;
use super::kotlin::KotlinStr;
use super::trace::{is_operation, ProcedureDeliberationOutcome};

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Decision {
    pub operation: String,
    pub outcome: ProcedureDeliberationOutcome,
    pub text: String,
    pub alternative: Option<String>,
    pub alternative_operation: Option<String>,
}

/// The instruction a task's objective may carry so its agent states a decision in a form this reads.
pub const INSTRUCTION: &str = "To record a decision about a habit, write one line: `HABIT-DECISION: <operation> | stands|overrides | <your reason>`; for overrides add ` | <what to do instead>` and, if it is a named operation, ` | <that operation>`.";

pub fn parse(text: &str) -> Vec<Decision> {
    let re = find!(r"(?i)^[^A-Za-z0-9_]*habit[-_ ]?decision\s*:\s*(.+)$");
    lines(text)
        .into_iter()
        .filter_map(|raw| {
            let caps = re.captures(raw.ktrim())?;
            decision_of(caps.get(1)?.as_str())
        })
        .collect()
}

fn decision_of(body: &str) -> Option<Decision> {
    let fields: Vec<&str> = body.split('|').map(str::trim).collect();
    if fields.len() < 3 {
        return None;
    }
    let operation = fields[0];
    if !is_operation(operation) {
        return None;
    }
    let outcome = match fields[1].to_lowercase().as_str() {
        "stands" | "stand" => ProcedureDeliberationOutcome::Stands,
        "overrides" | "override" | "overridden" => ProcedureDeliberationOutcome::Overrides,
        _ => return None,
    };
    let reason = fields[2].to_string();
    if reason.kblank() {
        return None;
    }
    if outcome != ProcedureDeliberationOutcome::Overrides {
        return (fields.len() == 3).then(|| Decision {
            operation: operation.into(),
            outcome,
            text: reason,
            alternative: None,
            alternative_operation: None,
        });
    }
    let instead = fields.get(3)?.to_string();
    if instead.kblank() {
        return None;
    }
    let named = fields.get(4).copied().filter(|n| !n.kblank());
    if fields.len() > 5 {
        return None;
    }
    if let Some(n) = named {
        if !hit(full!("[a-z][a-z-]*:[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}"), n) {
            return None;
        }
    }
    Some(Decision {
        operation: operation.into(),
        outcome,
        text: reason,
        alternative: Some(instead),
        alternative_operation: named.map(Into::into),
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reads_both_outcomes_and_ignores_what_does_not_parse() {
        let text = "Done.\nHABIT-DECISION: github-action:ci.yml | stands | The runner image changed.\n\
                    * habit decision: github-action:ci.yml | overrides | It deploys wrong. | Use v2. | github-action:ci-v2.yml\n\
                    HABIT-DECISION: github-action:ci.yml | stands | x | extra\n\
                    HABIT-DECISION: not an op | stands | x\n\
                    HABIT-DECISION: github-action:ci.yml | supersedes | A replacement word is no decision.\n\
                    HABIT-DECISION: github-action:ci.yml | overrides | only a reason";
        let found = parse(text);
        assert_eq!(found.len(), 2);
        assert_eq!(found[0].outcome, ProcedureDeliberationOutcome::Stands);
        assert_eq!(found[1].alternative.as_deref(), Some("Use v2."));
        assert_eq!(
            found[1].alternative_operation.as_deref(),
            Some("github-action:ci-v2.yml")
        );
    }

    #[test]
    fn every_decision_in_a_text_is_read() {
        let text = (1..=9)
            .map(|i| format!("HABIT-DECISION: github-action:job{i}.yml | stands | reason {i}"))
            .collect::<Vec<_>>()
            .join("\n");
        assert_eq!(parse(&text).len(), 9);
    }
}
