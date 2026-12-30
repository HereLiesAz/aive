//! Codex's JSONL as actions: what `codex exec --json` says about a tool call it finished, read as an
//! [`ActionRecord`] the way `CliAgentProvider.actionEvent` reads a Claude Code call.
//!
//! The item shape was never confirmed against a live Codex here, so this is the shape Codex's own
//! documentation gives for its event stream, stated as an overrulable default: one line is one event
//! `{"type":"item.completed","item":{...}}`, and a finished call is one `item` that carries its input and its
//! answer together (Codex does not split them into a call and a later result, as Claude Code does, so no
//! state is kept between lines):
//!
//! | `item.type`         | tool                | input (exactly as sent)        | answer                          | error when |
//! |---------------------|---------------------|--------------------------------|---------------------------------|------------|
//! | `command_execution` | `shell`             | `{"command": ...}`             | `aggregated_output`             | `exit_code` is not 0, or `status` is `failed` |
//! | `mcp_tool_call`     | `<server>__<tool>`  | `arguments`                    | the text blocks of `result`, else `error.message` | `error` is set, or `status` is `failed` |
//! | `web_search`        | `web_search`        | `{"query": ...}`               | none                            | never |
//! | `file_change`       | `file_change`       | `{"changes": [...]}`           | none                            | `status` is `failed` |
//!
//! Only an `item.completed` whose `status` is `completed` or `failed` (or absent) is an action: a call that
//! only started, or was declined, is not known to have happened. As for a Claude Code call, the app did not
//! carry it out, so its gate is `None`, it declares no effect, and its operation is `cli:<agent>/<tool>`,
//! which makes no replayable body: it is banked as memory, recalled and folded, never replayed. Anything that
//! is not one of these reads as no action, and nothing here fails.

use super::action::{cli_operation_of, ActionGate, ActionRecord};
use super::json::Jv;
use crate::text::take_chars;

/// The most of one call's answer that is kept (the same cut as a Claude Code call's).
pub const MAX_RESULT_CHARS: usize = 20_000;

/// The call a line reports before it is named for an agent: the tool, its input as sent, its answer (cut at
/// [`MAX_RESULT_CHARS`]) and whether it failed.
#[derive(Debug, Clone, PartialEq)]
pub struct CodexCall {
    pub tool: String,
    pub args: Jv,
    pub result: String,
    pub is_error: bool,
}

/// The action `line` (one line of `codex exec --json`) reports, as `agent_id` did it at `at_epoch_millis`
/// (the stream gives no clock, so that is both its start and its finish), or none.
pub fn action_of_line(line: &str, agent_id: &str, at_epoch_millis: i64) -> Option<ActionRecord> {
    let call = call_of_line(line)?;
    ActionRecord::new(
        &cli_operation_of(agent_id, &call.tool),
        call.args,
        &call.result,
        call.is_error,
        ActionGate::None,
        false,
        at_epoch_millis,
        at_epoch_millis,
    )
    .ok()
}

/// The finished call `line` reports, or none: what [`action_of_line`] reads, before it is named for an agent.
pub fn call_of_line(line: &str) -> Option<CodexCall> {
    let event = Jv::parse(line.trim())?;
    if str_of(event.get("type")?)? != "item.completed" {
        return None;
    }
    let item = event.get("item")?;
    let status = item.get("status").and_then(str_of);
    if !matches!(status, None | Some("completed" | "failed")) {
        return None;
    }
    let failed = status == Some("failed");
    let (tool, args, result, error) = match str_of(item.get("type")?)? {
        "command_execution" => {
            let command = item.get("command").and_then(str_of)?;
            let code_failed = item
                .get("exit_code")
                .is_some_and(|c| !matches!(c, Jv::Lit(n) if n == "0") && *c != Jv::Null);
            (
                "shell".to_string(),
                Jv::Obj(vec![("command".into(), Jv::str(command))]),
                item.get("aggregated_output")
                    .and_then(str_of)
                    .unwrap_or_default()
                    .to_string(),
                failed || code_failed,
            )
        }
        "mcp_tool_call" => {
            let server = item.get("server").and_then(str_of)?;
            let tool = item.get("tool").and_then(str_of)?;
            let args = match item.get("arguments") {
                Some(a @ Jv::Obj(_)) => a.clone(),
                Some(Jv::Null) | None => Jv::Obj(Vec::new()),
                Some(_) => return None,
            };
            let error = item.get("error").filter(|e| **e != Jv::Null);
            let text = match error {
                Some(e) => e
                    .get("message")
                    .and_then(str_of)
                    .or_else(|| str_of(e))
                    .unwrap_or_default()
                    .to_string(),
                None => item.get("result").map(result_text).unwrap_or_default(),
            };
            (
                format!("{server}__{tool}"),
                args,
                text,
                failed || error.is_some(),
            )
        }
        "web_search" => {
            let query = item.get("query").and_then(str_of)?;
            (
                "web_search".into(),
                Jv::Obj(vec![("query".into(), Jv::str(query))]),
                String::new(),
                false,
            )
        }
        "file_change" => {
            let changes = item.get("changes").filter(|c| matches!(c, Jv::Arr(_)))?;
            (
                "file_change".into(),
                Jv::Obj(vec![("changes".into(), changes.clone())]),
                String::new(),
                failed,
            )
        }
        _ => return None,
    };
    Some(CodexCall {
        tool,
        args,
        result: take_chars(&result, MAX_RESULT_CHARS).to_string(),
        is_error: error,
    })
}

/// Every action of a Codex JSONL stream, in order, each at `at_epoch_millis` (a line that is not an action
/// is skipped).
pub fn actions_of(stream: &str, agent_id: &str, at_epoch_millis: i64) -> Vec<ActionRecord> {
    stream
        .lines()
        .filter_map(|l| action_of_line(l, agent_id, at_epoch_millis))
        .collect()
}

fn str_of(value: &Jv) -> Option<&str> {
    match value {
        Jv::Str(s) => Some(s),
        _ => None,
    }
}

/// An MCP result's text: the text blocks of its `content`, one per line, or a bare string.
fn result_text(result: &Jv) -> String {
    match result {
        Jv::Str(s) => s.clone(),
        Jv::Obj(_) => match result.get("content") {
            Some(Jv::Arr(blocks)) => blocks
                .iter()
                .filter(|b| b.get("type").and_then(str_of) == Some("text"))
                .filter_map(|b| b.get("text").and_then(str_of))
                .collect::<Vec<_>>()
                .join("\n"),
            _ => String::new(),
        },
        _ => String::new(),
    }
}

#[cfg(test)]
mod tests;
