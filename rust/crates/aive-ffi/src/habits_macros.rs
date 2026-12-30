//! Decisions and the macro maker's pure pieces across the boundary:
//! the `HABIT-DECISION` lines a model writes, the replayable body of an action and its sidecar address, the fold of several
//! calls into one slotted body an event can fill, and the cues that recall a body from an event.
//!
//! Every call is pure. **Executable bodies stay in the sidecar, and only the address is in memory**: this module never stores a body;
//! it parses, canonicalizes and addresses one (`sha256:` of its one canonical text), and Kotlin writes the artifact. A body crosses as
//! the JSON text of Kotlin's `ActionBody`. Text-only macros post to chat with no model call and need no approval, and an effect macro
//! is asked about through the existing gates: `gated` and `sensitive` only report what the original call was. Nothing is deleted.
//!
//! The macro planner's recall, `habit_refs_for` (`aive_memory::habits::macros`), is exported too: a [`MacroSource`] over the receipts,
//! the sidecar bodies and the replay ledger Kotlin hands in, answering the references an event recalls (an exact call, a multi-step
//! chain, a slotted chain or fold filled from the event) and the filled calls, which Kotlin keeps in memory and writes to the
//! sidecar only when a task is made from one.
//!
//! Not exported (stays Kotlin): the stateful event-cue matcher (`EventHabitCues`), the task builders (`add_proposed_tasks`,
//! `plan_launch`), which read the app's stores and build workflow tasks.
//!
//! Oracles: Kotlin `HabitDecisions.parse`, `ActionBody`, `SlottedActionBody` and `EventCues`; `NativeCoreParityTest` keeps them equal.

use crate::habits_formation::settings_of;
use crate::habits_values::ledger_state;
use crate::FfiError;
use aive_memory::habits::action::{
    sensitive_text, ActionBody, ActionGate, ActionRecord, SlotKind, SlottedActionBody,
};
use aive_memory::habits::codex;
use aive_memory::habits::cues;
use aive_memory::habits::decisions;
use aive_memory::habits::formation::{executions, form, FormedHabit};
use aive_memory::habits::json::Jv;
use aive_memory::habits::macros::{habit_refs_for, MacroSource};
use aive_memory::habits::sequences::{self, FormedSequence, SlottedSequence};
use aive_memory::habits::store::ProcedureArtifact;
use aive_memory::habits::trace::ProcedureDeliberationOutcome;
use aive_memory::habits::trace::ProcedureTrace;
use std::collections::HashMap;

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

/// The decisions in `text`; a line that does not parse is ignored, never guessed at: Kotlin `HabitDecisions.parse`.
#[uniffi::export]
pub fn habit_decisions_parse(text: String) -> Vec<HabitDecisionRecord> {
    decisions::parse(&text)
        .into_iter()
        .map(|d| HabitDecisionRecord {
            operation: d.operation,
            outcome: match d.outcome {
                ProcedureDeliberationOutcome::Stands => "Stands",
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
    /// Whether the call was not free to run: a consent was asked, or the tool declares an effect.
    pub gated: bool,
    /// Whether the call handled something that looks like a credential: in its arguments, or in the result it was given with.
    pub sensitive: bool,
    /// The words an approval shows: the tool and the exact arguments, bounded.
    pub description: String,
}

fn body_record(body: &ActionBody) -> ActionBodyRecord {
    ActionBodyRecord {
        source: body.source(),
        address: body.address(),
        gated: body.gated(),
        sensitive: body.sensitive(),
        description: body.describe(),
    }
}

fn gate_of(name: &str) -> Result<ActionGate, FfiError> {
    ActionGate::from_name(name).ok_or_else(|| invalid(format!("unknown action gate {name}")))
}

/// The body of the action `operation` with `args` (a JSON object), or none when it must not become one (a CLI tool call, the script
/// sandbox, or larger than one artifact): Kotlin `ActionBody.of`. `gate` is the `ActionGate` name. `result` is what the
/// call returned: it only decides `sensitive` and is kept nowhere.
#[uniffi::export]
pub fn action_body_of(
    operation: String,
    args: String,
    result: String,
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
    Ok(ActionBody::of(&record).as_ref().map(|body| {
        let mut said = body_record(body);
        said.sensitive |= sensitive_text(&result);
        said
    }))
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
    /// The body `event_text` fills the fold into (its canonical source), or none when the event does not recall it or a slot has no
    /// single candidate.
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

/// What `habit_refs_for` answers: the references an event recalls, and the calls it filled, each as the sidecar artifact (`digest`,
/// `source`) of the workflow's own sidecar. Kotlin writes one there only when a task is made from it: an event that only recalls a
/// habit stores nothing.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct HabitRefsRecord {
    pub refs: Vec<String>,
    pub filled_digests: Vec<String>,
    pub filled_sources: Vec<String>,
}

/// The macro maker's source over what Kotlin hands in: habits and sequences formed from the receipts, bodies keyed by their address.
struct SidecarSource {
    workflow: String,
    habits: Vec<FormedHabit>,
    sequences: Vec<FormedSequence>,
    slotted: Vec<SlottedSequence>,
    bodies: HashMap<String, ActionBody>,
    filled: Vec<ProcedureArtifact>,
}

impl MacroSource for SidecarSource {
    fn workflow_id(&self) -> String {
        self.workflow.clone()
    }
    fn habits(&self) -> Vec<FormedHabit> {
        self.habits.clone()
    }
    fn sequences(&self) -> Vec<FormedSequence> {
        self.sequences.clone()
    }
    fn slotted_sequences(&self) -> Vec<SlottedSequence> {
        self.slotted.clone()
    }
    fn body(&self, address: &str) -> Option<ActionBody> {
        self.bodies.get(address).cloned()
    }
    fn hold_body(&mut self, artifact: &ProcedureArtifact) {
        if self.filled.iter().any(|a| a.digest == artifact.digest) {
            return;
        }
        if let Some(b) = ActionBody::parse(&artifact.source) {
            self.bodies.insert(artifact.digest.clone(), b);
        }
        self.filled.push(artifact.clone());
    }
}

/// The references an event recalls for `workflow_id`: `aive_memory::habits::macros::habit_refs_for` over the receipts (`traces`, the
/// JSON bodies a procedure bank stores), the action bodies the sidecar holds (`bodies`, each body's JSON text; one whose text is not
/// its canonical form is read at its canonical address, so it never answers for another), and the replay ledger's state (`None`: replay is
/// off and nothing is answered; one that cannot be read is an error). Kotlin `MemoryLayerController.habitRefsFor` is the oracle for the single-step and exact-chain answers.
/// Rulings: nothing here runs a call; a habit replays with no approval unless it handled something that looks like a credential, and then
/// until the keeper approves its continued use (the gate that adds it, not this answer), and a decline restarts the count the ledger reads.
#[uniffi::export]
#[allow(clippy::too_many_arguments)]
pub fn habit_refs_recall(
    workflow_id: String,
    traces: Vec<String>,
    bodies: Vec<String>,
    offer_at_uses: i32,
    ledger: Option<String>,
    text: String,
    fill_text: String,
) -> Result<HabitRefsRecord, FfiError> {
    let settings = settings_of(offer_at_uses)?;
    let traces: Vec<ProcedureTrace> = traces
        .iter()
        .map(|b| serde_json::from_str(b).map_err(invalid))
        .collect::<Result<_, _>>()?;
    let mut by_address = HashMap::new();
    for source in &bodies {
        let body = ActionBody::parse(source).ok_or_else(|| invalid("not an action body"))?;
        if let Some(address) = body.address() {
            by_address.insert(address, body);
        }
    }
    let list = executions(&traces);
    let frame_of = |operation: &str| {
        aive_memory::habits::action::action_habits::address_of(operation)
            .and_then(|a| by_address.get(a))
            .map(aive_memory::habits::action::frame_of)
    };
    let mut src = SidecarSource {
        workflow: workflow_id,
        habits: form(&traces, settings),
        sequences: sequences::form_from(&list, settings),
        slotted: sequences::form_slotted(&list, &frame_of, settings),
        bodies: by_address.clone(),
        filled: Vec::new(),
    };
    let state = ledger.map(|t| ledger_state(Some(&t))).transpose()?;
    let refs = habit_refs_for(&mut src, state.as_ref(), &text, &fill_text);
    Ok(HabitRefsRecord {
        refs,
        filled_digests: src.filled.iter().map(|a| a.digest.clone()).collect(),
        filled_sources: src.filled.iter().map(|a| a.source.clone()).collect(),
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
            "".into(),
            "None".into(),
            false,
        )
        .unwrap()
        .unwrap()
        .source
    }

    #[test]
    fn decisions_read_the_two_outcomes_and_ignore_the_rest() {
        let text = "Done.\nHABIT-DECISION: github-action:ci.yml | stands | The runner image changed.\n\
                    * habit decision: github-action:ci.yml | overrides | It deploys wrong. | Use v2. | github-action:ci-v2.yml\n\
                    HABIT-DECISION: github-action:ci.yml | supersedes | It needs the integration job first.\n\
                    HABIT-DECISION: github-action:ci.yml | stands | x | extra\n\
                    HABIT-DECISION: not an op | stands | x\n\
                    HABIT-DECISION: github-action:ci.yml | overrides | only a reason\n\
                    HABIT-DECISION: github-action:ci.yml | stands | fourth";
        let found = habit_decisions_parse(text.into());
        assert_eq!(
            found.len(),
            3,
            "a line that replaces a habit is no decision"
        );
        assert_eq!(found[0].outcome, "Stands");
        assert_eq!(found[1].outcome, "Overrides");
        assert_eq!(
            found[1].alternative_operation.as_deref(),
            Some("github-action:ci-v2.yml")
        );
        assert_eq!(found[2].text, "fourth");
        assert!(habit_decisions_parse("no decisions here".into()).is_empty());
    }

    #[test]
    fn a_body_has_one_canonical_text_and_one_address() {
        let a = action_body_of(
            "mcp:github/create_issue".into(),
            r#"{"title":"Fix it","repo":"acme/app"}"#.into(),
            "".into(),
            "None".into(),
            false,
        )
        .unwrap()
        .unwrap();
        let b = action_body_of(
            "mcp:github/create_issue".into(),
            r#"{"repo":"acme/app","title":"Fix it"}"#.into(),
            "".into(),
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
        assert!(!a.gated && !a.sensitive);
        let each = action_body_of(
            "mcp:github/create_issue".into(),
            "{}".into(),
            "".into(),
            "McpConsentEach".into(),
            false,
        )
        .unwrap()
        .unwrap();
        assert!(each.gated, "an effect macro says it is one");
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
            action_body_of(op.into(), args.into(), "".into(), "None".into(), false)
                .unwrap()
                .is_none()
        };
        assert!(
            none("cli:claude/Bash", "{}"),
            "a CLI agent's own tool call is not carried out again"
        );
        assert!(none("mcp:aive-script-sandbox/run_script", "{}"));
        assert!(
            !none("mcp:github/create_issue", r#"{"api_key":"abc"}"#),
            "arguments that look like a secret are like any others"
        );
        assert!(matches!(
            action_body_of(
                "mcp:a/b".into(),
                "{}".into(),
                "".into(),
                "Nope".into(),
                false
            ),
            Err(FfiError::ProcedureInvalid { .. })
        ));
        assert!(matches!(
            action_body_of(
                "mcp:a/b".into(),
                "[]".into(),
                "".into(),
                "None".into(),
                false
            ),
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
    fn receipts(body_source: &str, uses: i64, from: i64) -> Vec<String> {
        let body = ActionBody::parse(body_source).unwrap();
        let address = body.address().unwrap();
        (0..uses)
            .map(|u| {
                let r = aive_memory::habits::action::action_habits::receipt(
                    "wf",
                    "p",
                    &format!("call-{from}-{u}"),
                    &address,
                    false,
                    from + u,
                    body.gated(),
                    body.sensitive(),
                )
                .unwrap();
                serde_json::to_string(&r).unwrap()
            })
            .collect()
    }

    #[test]
    fn an_event_recalls_an_exact_call_from_the_receipts_and_the_sidecar_bodies() {
        let a = call(r#"{"query":"flaky test","limit":5}"#);
        let found = habit_refs_recall(
            "wf".into(),
            receipts(&a, 3, 10),
            vec![a.clone()],
            3,
            Some("{}".into()),
            "CI says the flaky test is back".into(),
            "CI says the flaky test is back".into(),
        )
        .unwrap();
        let address = ActionBody::parse(&a).unwrap().address().unwrap();
        assert_eq!(found.refs.len(), 1, "{found:?}");
        assert!(found.refs[0].contains(&address));
        assert!(found.filled_digests.is_empty());
        // Replay off (no ledger), a body the sidecar lost, and an event that does not say the cue answer nothing.
        let off = |ledger: Option<String>, bodies: Vec<String>, text: &str| {
            habit_refs_recall(
                "wf".into(),
                receipts(&a, 3, 10),
                bodies,
                3,
                ledger,
                text.into(),
                text.into(),
            )
            .unwrap()
            .refs
        };
        assert!(off(None, vec![a.clone()], "the flaky test").is_empty());
        assert!(off(Some("{}".into()), vec![], "the flaky test").is_empty());
        assert!(off(Some("{}".into()), vec![a.clone()], "something else").is_empty());
        // A ledger that cannot be read recalls nothing and says so.
        assert!(habit_refs_recall(
            "wf".into(),
            receipts(&a, 3, 10),
            vec![a.clone()],
            3,
            Some("{".into()),
            "the flaky test".into(),
            "the flaky test".into(),
        )
        .is_err());
    }

    #[test]
    fn an_event_fills_a_slotted_fold_and_hands_back_the_call_for_the_sidecar() {
        let x = call(r#"{"issue":101,"repo":"acme/app"}"#);
        let y = call(r#"{"issue":202,"repo":"acme/app"}"#);
        let mut traces = receipts(&x, 3, 10);
        traces.extend(receipts(&y, 3, 100));
        let found = habit_refs_recall(
            "wf".into(),
            traces,
            vec![x, y],
            3,
            Some("{}".into()),
            "close issue 303".into(),
            "close issue 303 in acme/app".into(),
        )
        .unwrap();
        assert_eq!(found.filled_sources.len(), 1, "{found:?}");
        assert!(found.filled_sources[0].contains("303"));
        assert!(found
            .refs
            .iter()
            .any(|r| r.contains(&found.filled_digests[0])));
    }
}
