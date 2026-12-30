//! The macro maker's pure logic: an agent's own tool call as an action (`ActionRecord.kt`,
//! `ActionFrameText.kt`), its replayable body kept in the procedure sidecar and addressed by content
//! (`ActionBody.kt`), the habits made of such calls (`ActionHabits`), and the folded body whose differing
//! arguments are slots an event can fill (`SlottedActionBody.kt`).

use super::cues::{cue_words_of_args, matches as cues_match};
use super::formation::{FormedHabit, HabitStrength};
use super::invalid::Invalid;
use super::json::{quote, Jv};
use super::redact::{scrub, secret_name};
use super::replay::MIN_VERIFIED_USES;
use super::trace::*;
use super::{cap, hit};
use crate::text::{char_count, is_space, take_chars, words};
use sha2::{Digest, Sha256};
use std::collections::HashSet;

/// What the keeper's consent rule did for one action: a fact recorded with it, never a verdict on it.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub enum ActionGate {
    /// Nothing was asked: the action ran without a consent step.
    None,
    /// The server was already allowed for good, or the keeper allowed it for good at this call.
    McpConsentAlways,
    /// The keeper had allowed the server for this run, or allowed it for this run at this call.
    McpConsentRun,
    /// The tool looks destructive: the keeper approved this one call alone.
    McpConsentEach,
}

impl ActionGate {
    pub const ALL: [ActionGate; 4] = [
        Self::None,
        Self::McpConsentAlways,
        Self::McpConsentRun,
        Self::McpConsentEach,
    ];

    pub fn name(self) -> &'static str {
        match self {
            Self::None => "None",
            Self::McpConsentAlways => "McpConsentAlways",
            Self::McpConsentRun => "McpConsentRun",
            Self::McpConsentEach => "McpConsentEach",
        }
    }

    pub fn from_name(name: &str) -> Option<Self> {
        Self::ALL.into_iter().find(|g| g.name() == name)
    }
}

/// The size of the sidecar's procedure artifact (64 KiB).
pub const MAX_SOURCE_BYTES: usize = 65_536;
/// Counted in characters of the arguments' JSON.
pub const MAX_REPLAY_ARGS_CHARS: usize = 64 * 1024;
/// The script sandbox's own server id: `run_script` is not a call any server offers, so it never replays.
pub const SCRIPT_SANDBOX_SERVER_ID: &str = "aive-script-sandbox";

/// One thing an agent did, as the structured event the app saw.
#[derive(Debug, Clone, PartialEq)]
pub struct ActionRecord {
    /// `mcp:<server id>/<tool>`.
    pub operation: String,
    /// The arguments the model sent, exactly as sent.
    pub args: Jv,
    pub result_text: String,
    pub is_error: bool,
    pub gate: ActionGate,
    pub effect_hint: bool,
    pub started_at: i64,
    pub finished_at: i64,
}

fn sanitized(text: &str) -> String {
    let s: String = text
        .chars()
        .map(|c| {
            if c.is_ascii() && (c.is_ascii_alphanumeric() || "._:/-".contains(c)) {
                c
            } else {
                '_'
            }
        })
        .collect();
    if s.is_empty() {
        "_".into()
    } else {
        s
    }
}

/// The operation for `tool` on the MCP server `server_id`.
pub fn operation_of(server_id: &str, tool: &str) -> String {
    format!("mcp:{}/{}", sanitized(server_id), sanitized(tool))
}

/// The operation for `tool` of the CLI agent `agent_id`: its own tool, not one the app's MCP host carried out.
pub fn cli_operation_of(agent_id: &str, tool: &str) -> String {
    format!("cli:{}/{}", sanitized(agent_id), sanitized(tool))
}

/// True when the app's MCP host carried the action out, which is the only kind its executor can carry out again.
pub fn is_mcp(operation: &str) -> bool {
    operation.starts_with("mcp:")
}

impl ActionRecord {
    #[allow(clippy::too_many_arguments)]
    pub fn new(
        operation: &str,
        args: Jv,
        result_text: &str,
        is_error: bool,
        gate: ActionGate,
        effect_hint: bool,
        started_at: i64,
        finished_at: i64,
    ) -> Result<Self, Invalid> {
        if operation.is_empty() || operation.chars().any(is_space) {
            return Err(Invalid::Value("An action's operation is one token"));
        }
        if finished_at < started_at {
            return Err(Invalid::Value("An action finishes after it starts"));
        }
        Ok(Self {
            operation: operation.into(),
            args,
            result_text: result_text.into(),
            is_error,
            gate,
            effect_hint,
            started_at,
            finished_at,
        })
    }

    /// True when the arguments are small enough to keep as a replayable body in the sidecar.
    pub fn replayable(&self) -> bool {
        char_count(&self.args.to_string()) <= MAX_REPLAY_ARGS_CHARS
    }
}

/// The one text an action is banked as, and the one way the memory layer reads it back.
pub mod frame_text {
    use super::*;

    pub const MARKER: &str = "ACTION";
    const RESULT_LINE: &str = "RESULT";

    /// An action read back from its banked text.
    #[derive(Debug, Clone, PartialEq)]
    pub struct Parsed {
        pub operation: String,
        pub is_error: bool,
        pub gate: ActionGate,
        pub effect_hint: bool,
        pub args: Jv,
        pub result_text: String,
    }

    fn bare_name(name: &str) -> bool {
        hit(full!("[A-Za-z_][A-Za-z0-9_.-]*"), name)
    }

    /// How an argument's name is written on its line (bare when it is a plain word).
    pub fn name_text(name: &str) -> String {
        if bare_name(name) {
            name.to_string()
        } else {
            quote(name)
        }
    }

    pub fn render(action: &ActionRecord) -> String {
        let mut out = format!(
            "{MARKER} {} {} gate={} effect={}",
            action.operation,
            if action.is_error { "error" } else { "ok" },
            action.gate.name(),
            action.effect_hint
        );
        if let Some(entries) = action.args.as_obj() {
            for (name, value) in entries {
                out.push_str("\n ");
                out.push_str(&name_text(name));
                out.push_str(" = ");
                out.push_str(&value.to_string());
            }
        }
        out.push('\n');
        out.push_str(RESULT_LINE);
        out.push('\n');
        out.push_str(&action.result_text);
        out
    }

    /// An argument line without its leading space, split into the name and the text of its value.
    pub fn split_argument(line: &str) -> Option<(String, String)> {
        let (name, name_end) = if line.starts_with('"') {
            let bytes = line.as_bytes();
            let mut i = 1;
            while i < bytes.len() && bytes[i] != b'"' {
                i += if bytes[i] == b'\\' { 2 } else { 1 };
            }
            if i >= bytes.len() {
                return None;
            }
            let end = i + 1;
            match Jv::parse(&line[..end])? {
                Jv::Str(s) => (s, end),
                _ => return None,
            }
        } else {
            let end = line.find(' ').filter(|&e| e > 0)?;
            let name = &line[..end];
            if !bare_name(name) {
                return None;
            }
            (name.to_string(), end)
        };
        line[name_end..]
            .starts_with(" = ")
            .then(|| (name, line[name_end + 3..].to_string()))
    }

    /// Reads `text` as an action, or none when it is not exactly the canonical form. Never guesses.
    pub fn parse(text: &str) -> Option<Parsed> {
        let header_end = text.find('\n').unwrap_or(text.len());
        let caps = full!(r"ACTION (\S+) (ok|error) gate=([A-Za-z0-9_]+) effect=(true|false)")
            .captures(&text[..header_end])?;
        let gate = ActionGate::from_name(cap(&caps, 3))?;
        let mut args: Vec<(String, Jv)> = Vec::new();
        let mut cursor = header_end;
        loop {
            // Each following line is an argument (starts with a space) or the RESULT line that ends them.
            if cursor >= text.len() {
                return None;
            }
            let line_start = cursor + 1;
            let line_end = text[line_start..]
                .find('\n')
                .map_or(text.len(), |i| line_start + i);
            let line = &text[line_start..line_end];
            if line == RESULT_LINE {
                let result = if line_end >= text.len() {
                    ""
                } else {
                    &text[line_end + 1..]
                };
                return Some(Parsed {
                    operation: cap(&caps, 1).to_string(),
                    is_error: cap(&caps, 2) == "error",
                    gate,
                    effect_hint: cap(&caps, 4) == "true",
                    args: Jv::Obj(args),
                    result_text: result.to_string(),
                });
            }
            let rest = line.strip_prefix(' ')?;
            let (name, value) = split_argument(rest)?;
            let value = Jv::parse(&value)?;
            if args.iter().any(|(k, _)| *k == name) {
                return None;
            }
            args.push((name, value));
            cursor = line_end;
        }
    }
}

/// `sha256:` and the lower-case hex of the digest of `source`; none when `source` is over one artifact.
pub fn fingerprint(source: &str) -> Option<String> {
    if source.len() > MAX_SOURCE_BYTES {
        return None;
    }
    let digest = Sha256::digest(source.as_bytes());
    Some(format!(
        "sha256:{}",
        digest
            .iter()
            .map(|b| format!("{b:02x}"))
            .collect::<String>()
    ))
}

/// Whether `element` holds something that looks like a credential: text under a name that says so, or a string (at any
/// depth) in the shape of a key. A number or a flag under such a name (`max_tokens: 100`) is not one. It decides only
/// whether a replay asks first: such a call is kept, folded and replayed like any other.
pub fn sensitive(element: &Jv) -> bool {
    fn holds_text(value: &Jv) -> bool {
        match value {
            Jv::Str(s) => !s.trim().is_empty(),
            Jv::Arr(items) => items.iter().any(holds_text),
            Jv::Obj(entries) => entries.iter().any(|(_, v)| holds_text(v)),
            _ => false,
        }
    }
    match element {
        Jv::Obj(entries) => entries
            .iter()
            .any(|(name, value)| (secret_name(name) && holds_text(value)) || sensitive(value)),
        Jv::Arr(items) => items.iter().any(sensitive),
        Jv::Str(s) => sensitive_text(s),
        _ => false,
    }
}

/// Whether `text` holds something in the shape of a key, or names a secret the keeper holds (`{{secret:NAME}}`,
/// Kotlin `KeptSecrets`): the call that carries the name sends the value.
pub fn sensitive_text(text: &str) -> bool {
    text.contains("{{secret:") || scrub(text) != text
}

/// The replayable body of an action: the exact call an agent made, kept in the procedure sidecar as a
/// content-addressed artifact and never in a memory node. Memory holds only the address.
#[derive(Debug, Clone, PartialEq)]
pub struct ActionBody {
    pub operation: String,
    pub args: Jv,
    /// Whether the original call needed the keeper's consent, and which kind.
    pub gate: ActionGate,
    /// The tool's declared effect (it looks destructive).
    pub effect_hint: bool,
}

const MAX_DESCRIBED_CHARS: usize = 600;

impl ActionBody {
    /// True when the original call was not free to run: a consent was asked, or the tool declares an effect.
    pub fn gated(&self) -> bool {
        self.gate != ActionGate::None || self.effect_hint
    }

    /// Whether the arguments hold something that looks like a credential ([`sensitive`]).
    pub fn sensitive(&self) -> bool {
        sensitive(&self.args)
    }

    /// What the call is, in the words an approval shows: the tool and the exact arguments (bounded).
    pub fn describe(&self) -> String {
        format!(
            "Call {} with {}",
            self.operation,
            take_chars(&self.args.to_string(), MAX_DESCRIBED_CHARS)
        )
    }

    /// The body's one canonical text: keys sorted at every level, so the same call is always the same address.
    pub fn source(&self) -> String {
        Jv::Obj(vec![
            ("operation".into(), Jv::Str(self.operation.clone())),
            ("args".into(), self.args.canonical()),
            ("gate".into(), Jv::Str(self.gate.name().into())),
            ("effectHint".into(), Jv::Lit(self.effect_hint.to_string())),
        ])
        .to_string()
    }

    /// The sidecar address, or none when the text is too large to keep as one artifact.
    pub fn address(&self) -> Option<String> {
        fingerprint(&self.source())
    }

    /// The body of `action`, or none when it must not become one (a CLI agent's own call, the script
    /// sandbox, or larger than one artifact). Arguments that look like a secret make a body like any others: the owner's
    /// ruling (docs/architecture/HABITS_AS_MEMORY.md).
    pub fn of(action: &ActionRecord) -> Option<ActionBody> {
        if action
            .operation
            .starts_with(&format!("mcp:{SCRIPT_SANDBOX_SERVER_ID}/"))
        {
            return None;
        }
        // A CLI agent's own tool call is banked as memory like any action, but the app's executor can only
        // carry out an MCP call again.
        if !is_mcp(&action.operation) {
            return None;
        }
        if !action.replayable() {
            return None;
        }
        let body = ActionBody {
            operation: action.operation.clone(),
            args: action.args.clone(),
            gate: action.gate,
            effect_hint: action.effect_hint,
        };
        (body.source().len() <= MAX_SOURCE_BYTES).then_some(body)
    }

    /// The body stored as `source`, or none when it is not exactly one.
    pub fn parse(source: &str) -> Option<ActionBody> {
        let v = Jv::parse(source)?;
        let operation = match v.get("operation")? {
            Jv::Str(s) => s.clone(),
            _ => return None,
        };
        let args = v.get("args").filter(|a| matches!(a, Jv::Obj(_)))?.clone();
        let gate = match v.get("gate")? {
            Jv::Str(s) => ActionGate::from_name(s)?,
            _ => return None,
        };
        let effect_hint = match v.get("effectHint")? {
            Jv::Lit(s) if s == "true" => true,
            Jv::Lit(s) if s == "false" => false,
            _ => return None,
        };
        Some(ActionBody {
            operation,
            args,
            gate,
            effect_hint,
        })
    }
}

/// Habits made of an agent's own tool calls. A habit's operation is `service:mcp-action:<address>`: the
/// sidecar address of its body. That is the name the executor receipt of a replay carries too, so the
/// agent's own uses and the app's replays are uses of one habit.
pub mod action_habits {
    use super::*;

    /// The external service name the replay executor answers to.
    pub const SERVICE: &str = "mcp-action";
    /// The executor kind of the receipt an agent's own call leaves.
    pub const EXECUTOR_KIND: &str = "McpAction";
    /// The receipt slot that says whether an agent's own call was gated (a consent was asked, or an effect declared).
    pub const GATED_SLOT: &str = "gated";
    /// The receipt slot that says whether an agent's own call handled something that looks like a credential.
    pub const SENSITIVE_SLOT: &str = "sensitive";
    /// The first replay is offered like any habit: at three completed uses since the last decline.
    pub const MIN_USES: usize = MIN_VERIFIED_USES;
    const PREFIX: &str = "service:mcp-action:";

    pub fn operation_of(address: &str) -> String {
        format!("{PREFIX}{address}")
    }

    pub fn is_action(operation: &str) -> bool {
        address_of(operation).is_some()
    }

    /// The body address a habit operation names, or none when it is not an action habit.
    pub fn address_of(operation: &str) -> Option<&str> {
        let rest = operation.strip_prefix(PREFIX)?;
        hit(full!("sha256:[0-9a-f]{64}"), rest).then_some(rest)
    }

    /// The receipt of one call an agent made: one use of the habit, completed or failed. `gated` is
    /// [`ActionBody::gated`]; `sensitive` says its arguments or its result held something that looks like a credential.
    #[allow(clippy::too_many_arguments)]
    pub fn receipt(
        workflow_id: &str,
        project_id: &str,
        task_run_id: &str,
        address: &str,
        failed: bool,
        at_epoch_millis: i64,
        gated: bool,
        sensitive: bool,
    ) -> Result<ProcedureTrace, Invalid> {
        let mut t = ProcedureTrace::new(
            workflow_id,
            project_id,
            task_run_id,
            "agent-action",
            ProcedureTracePhase::Reconcile,
            EXECUTOR_KIND,
            if failed {
                ProcedureTraceOutcome::Failed
            } else {
                ProcedureTraceOutcome::Completed
            },
            at_epoch_millis,
        );
        t.operation = Some(operation_of(address));
        let flag = |name: &str, on: bool| {
            ProcedureTraceSlot::new(name, ProcedureParameterType::Boolean, &on.to_string())
        };
        t.slots = vec![flag(GATED_SLOT, gated)?, flag(SENSITIVE_SLOT, sensitive)?];
        t.validate()?;
        Ok(t)
    }

    /// True when any use of `habit` handled something that looks like a credential, or none says it did not. Only such a
    /// habit asks before it replays, until the keeper approves its continued use (the owner's ruling,
    /// docs/architecture/HABITS_AS_MEMORY.md). A decline restarts the count, never this.
    pub fn needs_approval(habit: &FormedHabit) -> bool {
        !never(habit, SENSITIVE_SLOT)
    }

    /// True when no use of `habit` was gated: it only reads.
    pub fn only_reads(habit: &FormedHabit) -> bool {
        never(habit, GATED_SLOT)
    }

    /// Whether every use of `habit` said `false` in `slot`.
    fn never(habit: &FormedHabit, slot: &str) -> bool {
        habit
            .slots
            .iter()
            .find(|s| s.name == slot)
            .is_some_and(|s| !s.values.is_empty() && s.values.iter().all(|v| v.value == "false"))
    }

    /// The habit that stands for a slotted fold: `members` (each an exact call of one frame) added up,
    /// under `operation`. Uses, failures and contrasts are summed and an override on any member stands.
    pub fn aggregate(members: &[FormedHabit], operation: &str) -> FormedHabit {
        let uses_since_decline: usize = members.iter().map(|m| m.uses_since_decline).sum();
        FormedHabit {
            executor_kind: EXECUTOR_KIND.into(),
            operation: operation.into(),
            uses: members.iter().map(|m| m.uses).sum(),
            completed_uses: members.iter().map(|m| m.completed_uses).sum(),
            failed_uses: members.iter().map(|m| m.failed_uses).sum(),
            verified_uses: members.iter().map(|m| m.verified_uses).sum(),
            rejected_uses: members.iter().map(|m| m.rejected_uses).sum(),
            slots: Vec::new(),
            first_used_at_epoch_millis: members
                .iter()
                .map(|m| m.first_used_at_epoch_millis)
                .min()
                .unwrap_or(0),
            last_used_at_epoch_millis: members
                .iter()
                .map(|m| m.last_used_at_epoch_millis)
                .max()
                .unwrap_or(0),
            strength: if uses_since_decline >= MIN_USES {
                HabitStrength::Low
            } else {
                HabitStrength::Forming
            },
            recent_uses: members.iter().map(|m| m.recent_uses).sum(),
            recent_failed_uses: members.iter().map(|m| m.recent_failed_uses).sum(),
            flags: Default::default(),
            open_contrasts: members
                .iter()
                .flat_map(|m| m.open_contrasts.clone())
                .collect(),
            contrasts_before_decline: Vec::new(),
            last_deliberation: None,
            habit_override: members.iter().find_map(|m| m.habit_override.clone()),
            environments: Vec::new(),
            verified_uses_before_decline: 0,
            last_decline_at_epoch_millis: members
                .iter()
                .filter_map(|m| m.last_decline_at_epoch_millis)
                .max(),
            keeper_declines: members.iter().map(|m| m.keeper_declines).sum(),
            uses_since_decline,
        }
    }
}

/// What an event can fill into a slot of a folded body.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum SlotKind {
    Number,
    Identifier,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct BodySlot {
    pub name: String,
    pub kind: SlotKind,
}

/// The replayable body of a slotted fold: calls of one frame (the same tool and the same argument names)
/// that differ in some arguments. The arguments that are the same in every call are constants; the ones
/// that differ are slots, filled at replay from the event that recalled the macro. It is derived from the
/// exact bodies in the sidecar, never stored.
///
/// What an event can fill, deterministically and no more: a number (every value is an integer, filled from
/// the one whole number the event states) or an identifier (every value is one identifier-like token,
/// filled from the one such token the event states). Anything else makes the fold unreplayable. At most
/// one slot of each kind; the event must state every word of the constant text arguments; exactly one
/// candidate per slot.
#[derive(Debug, Clone, PartialEq)]
pub struct SlottedActionBody {
    pub operation: String,
    pub gate: ActionGate,
    pub effect_hint: bool,
    constants: Jv,
    pub slots: Vec<BodySlot>,
    cue_words: HashSet<String>,
}

const EDGE: &str = ".,;:!?()[]{}<>\"'`*#";

fn is_whole_number(text: &str) -> bool {
    hit(full!("-?[0-9]{1,15}"), text)
}

pub fn looks_like_identifier(value: &str) -> bool {
    hit(full!("[A-Za-z0-9][A-Za-z0-9_./#-]{0,63}"), value)
        && !is_whole_number(value)
        && (value.chars().any(|c| c.is_ascii_digit())
            || value.chars().skip(1).any(|c| "_./#-".contains(c))
            || hit(find!("[a-z][A-Z]"), value))
}

pub fn tokens_of(text: &str) -> Vec<String> {
    words(text)
        .map(|t| t.trim_matches(|c| EDGE.contains(c)).to_string())
        .filter(|t| !t.is_empty())
        .collect()
}

fn candidate(kind: SlotKind, token: &str) -> bool {
    match kind {
        SlotKind::Number => is_whole_number(token) && token.parse::<i64>().is_ok(),
        SlotKind::Identifier => looks_like_identifier(token),
    }
}

fn kind_of(values: &[&Jv]) -> Option<SlotKind> {
    // A JSON null is a primitive whose content is "null": neither a number nor a string.
    let content = |v: &Jv| -> Option<(bool, String)> {
        match v {
            Jv::Str(s) => Some((true, s.clone())),
            Jv::Lit(s) => Some((false, s.clone())),
            Jv::Null => Some((false, "null".into())),
            _ => None,
        }
    };
    let prims: Option<Vec<(bool, String)>> = values.iter().map(|v| content(v)).collect();
    let prims = prims?;
    if prims
        .iter()
        .all(|(is_str, c)| !is_str && is_whole_number(c))
    {
        Some(SlotKind::Number)
    } else if prims
        .iter()
        .all(|(is_str, c)| *is_str && looks_like_identifier(c))
    {
        Some(SlotKind::Identifier)
    } else {
        None
    }
}

/// What a body is a call of: the tool and the argument names. Bodies of one frame can be folded.
pub fn frame_of(body: &ActionBody) -> String {
    let mut names: Vec<&str> = body
        .args
        .as_obj()
        .map(|e| e.iter().map(|(k, _)| k.as_str()).collect())
        .unwrap_or_default();
    names.sort();
    format!("{}\u{1f}{}", body.operation, names.join("\u{1e}"))
}

impl SlottedActionBody {
    /// The fold of `bodies` (all of one frame, at least two different calls), or none when they are not of
    /// one frame, are all the same call, or a differing argument is not one an event can fill.
    pub fn derive(bodies: &[ActionBody]) -> Option<SlottedActionBody> {
        let first = bodies.first()?;
        let frame = frame_of(first);
        if bodies.iter().any(|b| frame_of(b) != frame) {
            return None;
        }
        let mut distinct_args: Vec<&Jv> = Vec::new();
        for b in bodies {
            if !distinct_args.contains(&&b.args) {
                distinct_args.push(&b.args);
            }
        }
        if distinct_args.len() < 2 {
            return None;
        }
        let mut constants: Vec<(String, Jv)> = Vec::new();
        let mut slots: Vec<BodySlot> = Vec::new();
        let mut names: Vec<&str> = first
            .args
            .as_obj()?
            .iter()
            .map(|(k, _)| k.as_str())
            .collect();
        names.sort();
        for name in names {
            let values: Vec<&Jv> = bodies
                .iter()
                .map(|b| b.args.get(name).expect("one frame"))
                .collect();
            let mut distinct: Vec<&Jv> = Vec::new();
            for v in &values {
                if !distinct.contains(v) {
                    distinct.push(v);
                }
            }
            if distinct.len() == 1 {
                constants.push((name.to_string(), values[0].clone()));
            } else {
                slots.push(BodySlot {
                    name: name.to_string(),
                    kind: kind_of(&distinct)?,
                });
            }
        }
        let kinds: HashSet<SlotKind> = slots.iter().map(|s| s.kind).collect();
        if kinds.len() != slots.len() {
            return None;
        }
        let constants = Jv::Obj(constants);
        Some(SlottedActionBody {
            operation: first.operation.clone(),
            gate: bodies.iter().map(|b| b.gate).max().expect("a body"),
            effect_hint: bodies.iter().any(|b| b.effect_hint),
            cue_words: cue_words_of_args(&constants),
            constants,
            slots,
        })
    }

    /// The call `event_text` fills this fold into, or none when it does not recall the fold (it lacks a
    /// constant's words) or a slot has no single candidate.
    pub fn fill(&self, event_text: &str) -> Option<ActionBody> {
        self.fill_with(event_text, true)
    }

    /// A call that has no slot: the fold of one call, which a later step of a slotted chain can be.
    pub fn constant(body: &ActionBody) -> SlottedActionBody {
        SlottedActionBody {
            operation: body.operation.clone(),
            gate: body.gate,
            effect_hint: body.effect_hint,
            cue_words: cue_words_of_args(&body.args),
            constants: body.args.clone(),
            slots: Vec::new(),
        }
    }

    /// [`Self::fill`], with the constant words of the fold required of the event (`require_cues`) or not. A
    /// chain asks for them of its first step only, as an exact chain does.
    pub fn fill_with(&self, event_text: &str, require_cues: bool) -> Option<ActionBody> {
        if require_cues && !cues_match(event_text, &self.cue_words) {
            return None;
        }
        let tokens = tokens_of(event_text);
        let mut args: Vec<(String, Jv)> = self
            .constants
            .as_obj()
            .map(<[_]>::to_vec)
            .unwrap_or_default();
        for slot in &self.slots {
            let mut candidates: Vec<&String> = Vec::new();
            for t in tokens.iter().filter(|t| candidate(slot.kind, t)) {
                if !candidates.contains(&t) {
                    candidates.push(t);
                }
            }
            let [only] = candidates.as_slice() else {
                return None;
            };
            let value = match slot.kind {
                SlotKind::Number => Jv::Lit(only.parse::<i64>().ok()?.to_string()),
                SlotKind::Identifier => Jv::Str((*only).clone()),
            };
            match args.iter_mut().find(|(k, _)| *k == slot.name) {
                Some(entry) => entry.1 = value,
                None => args.push((slot.name.clone(), value)),
            }
        }
        Some(ActionBody {
            operation: self.operation.clone(),
            args: Jv::Obj(args),
            gate: self.gate,
            effect_hint: self.effect_hint,
        })
    }
}

#[cfg(test)]
mod tests;
