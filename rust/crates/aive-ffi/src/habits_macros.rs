//! Decisions and the macro maker's pure pieces across the boundary, slice 6 of `docs/RUST-MEMORY-SWITCHOVER.md` (fourth step):
//! the `HABIT-DECISION` lines a model writes, the replayable body of an action and its sidecar address, the fold of several
//! calls into one slotted body an event can fill, and the cues that recall a body from an event.
//!
//! Every call is pure. **Executable bodies stay in the sidecar, and only the address is in memory**: this module never stores a body;
//! it parses, canonicalizes and addresses one (`sha256:` of its one canonical text), and Kotlin writes the artifact. A body crosses as
//! the JSON text of Kotlin's `ActionBody`. Text-only macros post to chat with no model call and need no approval, and an effect macro
//! needs approval through the existing gates: `needs_approval` only reports what the original call needed. Nothing is deleted.
//!
//! Not exported (stays Kotlin): the stateful event-cue matcher (`EventHabitCues`), the macro planner and the task builders
//! (`MacroSource`, `add_proposed_tasks`, `plan_launch`), which read the app's stores and build workflow tasks.
//!
//! Oracles: Kotlin `HabitDecisions.parse`, `ActionBody`, `SlottedActionBody` and `EventCues`; `NativeCoreParityTest` keeps them equal.

use crate::FfiError;
use aive_memory::habits::action::{
    ActionBody, ActionGate, ActionRecord, SlotKind, SlottedActionBody,
};
use aive_memory::habits::codex;
use aive_memory::habits::cues;
use aive_memory::habits::decisions;
use aive_memory::habits::json::Jv;
use aive_memory::habits::trace::ProcedureDeliberationOutcome;

fn invalid(reason: impl std::fmt::Display) -> FfiError {
    FfiError::ProcedureInvalid {
        reason: reason.to_string(),
    }
}

fn json_of(text: &str) -> Result<Jv, FfiError> {
    Jv::parse(text).ok_or_else(|| invalid("not JSON"))
}

/// One decision a model wrote about a habit (Kotlin `HabitDecisions.Decision`); `outcome` is the `ProcedureDeliberationOutcome` name.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct HabitDecisionRecord {
    pub operation: String,
    pub outcome: String,
    pub text: String,
    pub alternative: Option<String>,
    pub alternative_operation: Option<String>,
}

/// A finished tool call of a CLI agent, read from one line of its output (Kotlin `CliEvent.Action`): the tool, its input exactly as sent
/// (a JSON object), its answer cut at 20,000 characters, and whether it failed.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct CodexCallRecord {
    pub tool: String,
    pub args: String,
    pub result: String,
    pub is_error: bool,
}

/// The call one line of `codex exec --json` reports, or none (a line that is not a finished call, a call that only started or was declined, a
/// line that is not JSON): `aive_memory::habits::codex::call_of_line`. The item shape is Codex's documented event stream, an overrulable default
/// stated in that module; nothing here fails.
#[uniffi::export]
pub fn codex_call_of_line(line: String) -> Option<CodexCallRecord> {
    codex::call_of_line(&line).map(|c| CodexCallRecord {
        tool: c.tool,
        args: c.args.to_string(),
        result: c.result,
        is_error: c.is_error,
    })
}

/// The decisions in `text`, at most three; a line that does not parse is ignored, never guessed at: Kotlin `HabitDecisions.parse`.
#[uniffi::export]
pub fn habit_decisions_parse(text: String) -> Vec<HabitDecisionRecord> {
    decisions::parse(&text)
        .into_iter()
        .map(|d| HabitDecisionRecord {
            operation: d.operation,
            outcome: match d.outcome {
                ProcedureDeliberationOutcome::Stands => "Stands",
                ProcedureDeliberationOutcome::Superseded => "Superseded",
                ProcedureDeliberationOutcome::Overrides => "Overrides",
            }
            .into(),
            text: d.text,
            alternative: d.alternative,
            alternative_operation: d.alternative_operation,
        })
        .collect()
}

/// An action's replayable body, canonical (Kotlin `ActionBody`).
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct ActionBodyRecord {
    /// The body's one canonical text (keys sorted at every level): what the sidecar artifact holds.
    pub source: String,
    /// The sidecar address (`sha256:` of `source`); none when the text is over one artifact.
    pub address: Option<String>,
    pub needs_approval: bool,
    /// The words an approval shows: the tool and the exact arguments, bounded.
    pub description: String,
}

fn body_record(body: &ActionBody) -> ActionBodyRecord {
    ActionBodyRecord {
        source: body.source(),
        address: body.address(),
        needs_approval: body.needs_approval(),
        description: body.describe(),
    }
}

fn gate_of(name: &str) -> Result<ActionGate, FfiError> {
    ActionGate::from_name(name).ok_or_else(|| invalid(format!("unknown action gate {name}")))
}

/// The body of the action `operation` with `args` (a JSON object), or none when it must not become one (a CLI tool call, the script
/// sandbox, secret-shaped arguments, or larger than one artifact): Kotlin `ActionBody.of`. `gate` is the `ActionGate` name.
#[uniffi::export]
pub fn action_body_of(
    operation: String,
    args: String,
    gate: String,
    effect_hint: bool,
) -> Result<Option<ActionBodyRecord>, FfiError> {
    let args = json_of(&args)?;
    if !matches!(args, Jv::Obj(_)) {
        return Err(invalid("an action's arguments are an object"));
    }
    let record = ActionRecord::new(
        &operation,
        args,
        "",
        false,
        gate_of(&gate)?,
        effect_hint,
        0,
        0,
    )
    .map_err(invalid)?;
    Ok(ActionBody::of(&record).as_ref().map(body_record))
}

/// The body stored as `source`, canonicalized, or none when it is not exactly one: Kotlin `ActionBody` read from the sidecar.
#[uniffi::export]
pub fn action_body_parse(source: String) -> Option<ActionBodyRecord> {
    ActionBody::parse(&source).as_ref().map(body_record)
}

/// What an event can fill into a slot of a fold: `Number` or `Identifier`.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct FoldSlotRecord {
    pub name: String,
    pub kind: String,
}

/// The fold of several calls of one frame, and what an event fills it into (Kotlin `SlottedActionBody`).
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct ActionFoldRecord {
    /// False when the bodies are not of one frame, are all the same call, or a differing argument is not one an event can fill.
    pub foldable: bool,
    pub operation: String,
    pub gate: String,
    pub effect_hint: bool,
    pub slots: Vec<FoldSlotRecord>,
    /// The body `event_text` fills the fold into (its canonical source), or none when the event does not recall it, a slot has no single
    /// candidate, or the filled call looks secret-bearing.
    pub filled: Option<String>,
}

/// Folds `bodies` (each a body's JSON text) into one slotted body and fills it from `event_text`: Kotlin `SlottedActionBody.derive` and
/// `fill`. The fold is derived from the exact bodies in the sidecar every time and never stored.
#[uniffi::export]
pub fn action_fold(bodies: Vec<String>, event_text: String) -> Result<ActionFoldRecord, FfiError> {
    let parsed: Vec<ActionBody> = bodies
        .iter()
        .map(|b| ActionBody::parse(b).ok_or_else(|| invalid("not an action body")))
        .collect::<Result<_, _>>()?;
    let Some(fold) = SlottedActionBody::derive(&parsed) else {
        return Ok(ActionFoldRecord {
            foldable: false,
            operation: String::new(),
            gate: ActionGate::None.name().into(),
            effect_hint: false,
            slots: Vec::new(),
            filled: None,
        });
    };
    Ok(ActionFoldRecord {
        foldable: true,
        operation: fold.operation.clone(),
        gate: fold.gate.name().into(),
        effect_hint: fold.effect_hint,
        slots: fold
            .slots
            .iter()
            .map(|s| FoldSlotRecord {
                name: s.name.clone(),
                kind: match s.kind {
                    SlotKind::Number => "Number",
                    SlotKind::Identifier => "Identifier",
                }
                .into(),
            })
            .collect(),
        filled: fold.fill(&event_text).map(|b| b.source()),
    })
}

fn sorted(set: impl IntoIterator<Item = String>) -> Vec<String> {
    let mut v: Vec<String> = set.into_iter().collect();
    v.sort();
    v
}

/// The cue text of an event of `type_name` whose serialised form is `element` (JSON): Kotlin `EventCues.cueTextOf(typeName, element)`.
#[uniffi::export]
pub fn event_cue_text(type_name: Option<String>, element: String) -> Result<String, FfiError> {
    Ok(cues::cue_text_of(type_name.as_deref(), &json_of(&element)?))
}

/// The distinct lowercase content words of `text`, sorted: Kotlin `EventCues.wordsOf`.
#[uniffi::export]
pub fn event_words(text: String) -> Vec<String> {
    sorted(cues::words_of(&text))
}

/// The words an action's arguments (a JSON object) can be recalled by, sorted: Kotlin `EventCues.cueWordsOf`.
#[uniffi::export]
pub fn event_cue_words(args: String) -> Result<Vec<String>, FfiError> {
    Ok(sorted(cues::cue_words_of_args(&json_of(&args)?)))
}

/// True when every cue word is in `event_text`: Kotlin `EventCues.matches`.
#[uniffi::export]
pub fn event_cue_matches(event_text: String, cue_words: Vec<String>) -> bool {
    cues::matches(&event_text, &cue_words.into_iter().collect())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn call(args: &str) -> String {
        action_body_of(
            "mcp:github/create_issue".into(),
            args.into(),
            "None".into(),
            false,
        )
        .unwrap()
        .unwrap()
        .source
    }

    #[test]
    fn decisions_read_the_three_outcomes_and_ignore_the_rest() {
        let text = "Done.\nHABIT-DECISION: github-action:ci.yml | stands | The runner image changed.\n\
                    * habit decision: github-action:ci.yml | overrides | It deploys wrong. | Use v2. | github-action:ci-v2.yml\n\
                    HABIT-DECISION: github-action:ci.yml | supersedes | It needs the integration job first.\n\
                    HABIT-DECISION: github-action:ci.yml | stands | x | extra\n\
                    HABIT-DECISION: not an op | stands | x\n\
                    HABIT-DECISION: github-action:ci.yml | overrides | only a reason\n\
                    HABIT-DECISION: github-action:ci.yml | stands | fourth";
        let found = habit_decisions_parse(text.into());
        assert_eq!(found.len(), 3, "at most three are read");
        assert_eq!(found[0].outcome, "Stands");
        assert_eq!(found[1].outcome, "Overrides");
        assert_eq!(
            found[1].alternative_operation.as_deref(),
            Some("github-action:ci-v2.yml")
        );
        assert_eq!(found[2].outcome, "Superseded");
        assert!(habit_decisions_parse("no decisions here".into()).is_empty());
    }

    #[test]
    fn a_body_has_one_canonical_text_and_one_address() {
        let a = action_body_of(
            "mcp:github/create_issue".into(),
            r#"{"title":"Fix it","repo":"acme/app"}"#.into(),
            "None".into(),
            false,
        )
        .unwrap()
        .unwrap();
        let b = action_body_of(
            "mcp:github/create_issue".into(),
            r#"{"repo":"acme/app","title":"Fix it"}"#.into(),
            "None".into(),
            false,
        )
        .unwrap()
        .unwrap();
        assert_eq!(
            (&a.source, &a.address),
            (&b.source, &b.address),
            "key order does not change the address"
        );
        assert!(a.address.as_deref().unwrap().starts_with("sha256:"));
        assert!(!a.needs_approval);
        let each = action_body_of(
            "mcp:github/create_issue".into(),
            "{}".into(),
            "McpConsentEach".into(),
            false,
        )
        .unwrap()
        .unwrap();
        assert!(
            each.needs_approval,
            "an effect macro asks through the existing gates"
        );
        let parsed = action_body_parse(a.source.clone()).unwrap();
        assert_eq!(
            (parsed.source, parsed.address),
            (a.source.clone(), a.address.clone())
        );
        assert!(action_body_parse("{}".into()).is_none());
    }

    #[test]
    fn a_call_that_must_not_become_a_body_makes_none() {
        let none = |op: &str, args: &str| {
            action_body_of(op.into(), args.into(), "None".into(), false)
                .unwrap()
                .is_none()
        };
        assert!(
            none("cli:claude/Bash", "{}"),
            "a CLI agent's own tool call is not carried out again"
        );
        assert!(none("mcp:aive-script-sandbox/run_script", "{}"));
        assert!(
            none("mcp:github/create_issue", r#"{"api_key":"abc"}"#),
            "secret-shaped arguments"
        );
        assert!(matches!(
            action_body_of("mcp:a/b".into(), "{}".into(), "Nope".into(), false),
            Err(FfiError::ProcedureInvalid { .. })
        ));
        assert!(matches!(
            action_body_of("mcp:a/b".into(), "[]".into(), "None".into(), false),
            Err(FfiError::ProcedureInvalid { .. })
        ));
    }

    #[test]
    fn calls_of_one_frame_fold_into_a_slotted_body_an_event_fills() {
        let bodies = vec![
            call(r#"{"repo":"acme/app","title":"Fix login","count":3}"#),
            call(r#"{"repo":"acme/app","title":"Fix login","count":7}"#),
        ];
        let fold = action_fold(
            bodies.clone(),
            "please fix login on acme/app for 12 users".into(),
        )
        .unwrap();
        assert!(fold.foldable, "{fold:?}");
        assert_eq!(
            fold.slots,
            vec![FoldSlotRecord {
                name: "count".into(),
                kind: "Number".into()
            }]
        );
        let filled = fold
            .filled
            .expect("the event states every constant word and one number");
        assert!(filled.contains("12") && filled.contains("Fix login"));
        // An event that lacks a constant's words recalls nothing; two numbers are ambiguous.
        assert!(action_fold(bodies.clone(), "paint a fence 12".into())
            .unwrap()
            .filled
            .is_none());
        assert!(action_fold(bodies.clone(), "fix login 12 or 13".into())
            .unwrap()
            .filled
            .is_none());
        // One call is not a fold; a different frame is not a fold.
        assert!(
            !action_fold(vec![bodies[0].clone()], "x".into())
                .unwrap()
                .foldable
        );
        let other = call(r#"{"repo":"acme/app"}"#);
        assert!(
            !action_fold(vec![bodies[0].clone(), other], "x".into())
                .unwrap()
                .foldable
        );
        assert!(matches!(
            action_fold(vec!["nope".into()], "x".into()),
            Err(FfiError::ProcedureInvalid { .. })
        ));
    }

    #[test]
    fn cues_are_the_words_a_call_was_about() {
        assert_eq!(
            event_words("Fix the Login bug, fix it!".into()),
            vec!["bug", "fix", "login", "the"]
        );
        let words = event_cue_words(r#"{"title":"Fix login","n":3}"#.into()).unwrap();
        assert_eq!(words, vec!["fix", "login"]);
        assert!(event_cue_matches(
            "we should fix the login page".into(),
            words.clone()
        ));
        assert!(!event_cue_matches("fix it".into(), words));
        assert!(
            !event_cue_matches("anything".into(), vec![]),
            "no cue words is never recalled"
        );
        let text = event_cue_text(
            Some("ChatMessage".into()),
            r#"{"text":"hello there","n":1}"#.into(),
        )
        .unwrap();
        assert_eq!(text, "chat message\nhello there");
        assert_eq!(event_cue_text(None, r#"{"n":1}"#.into()).unwrap(), "");
    }

    #[test]
    fn a_finished_codex_call_is_read_and_anything_else_is_none() {
        let shell = r#"{"type":"item.completed","item":{"type":"command_execution","command":"ls -la","aggregated_output":"a\nb","exit_code":0,"status":"completed"}}"#;
        let call = codex_call_of_line(shell.into()).unwrap();
        assert_eq!(call.tool, "shell");
        assert_eq!(call.args, r#"{"command":"ls -la"}"#);
        assert_eq!(call.result, "a\nb");
        assert!(!call.is_error);
        let failed = shell.replace("\"exit_code\":0", "\"exit_code\":2");
        assert!(codex_call_of_line(failed).unwrap().is_error);
        let started = shell.replace("item.completed", "item.started");
        assert_eq!(codex_call_of_line(started), None);
        assert_eq!(codex_call_of_line("not json".into()), None);
        assert_eq!(codex_call_of_line(String::new()), None);
    }
}
