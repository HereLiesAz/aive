//! The replay of an action habit (`McpActionExecutorIntegration.kt`): one MCP tool call, with the
//! arguments of its sidecar body, and no model call. It is an ordinary executor step, so approval tasks,
//! the taint gate and procedure tracing all apply, and the call goes through the MCP host's own consent.
//!
//! What it checks, deterministically: the body is in the sidecar and matches its address; the named server
//! and tool are still offered. A refusal, an absent server or a failed call is a failed step with the
//! reason, never a completed one. A step is never retried by itself, and **an interrupted attempt is
//! uncertain, never resent**: the attempt is journaled before the server is contacted, so a restart in the
//! middle reports the step as running (the engine then reconciles it as failed-uncertain) and sends nothing.

use super::action::{action_habits, operation_of, ActionBody};
use super::json::Jv;
use super::kotlin::take_utf16;
use super::store::AttemptJournal;

/// A tool the connected MCP servers offer.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ToolOffer {
    pub server_id: String,
    pub tool_name: String,
    /// The name the toolbox calls it by.
    pub name: String,
}

/// What a tool call returned.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct CallOutcome {
    pub is_error: bool,
    pub text: String,
}

/// The connected MCP servers' tools, through the host's own consent gate.
pub trait Toolbox: std::fmt::Debug {
    fn offers(&self) -> Vec<ToolOffer>;
    fn call(&mut self, name: &str, args: &Jv) -> Result<CallOutcome, String>;
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum StepStatus {
    Running,
    Completed,
    Failed,
}

/// The text of the artifact a completed replay leaves: the server's text, fenced as external content by
/// the host (data for whoever reads it next, not instructions).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ReplayArtifact {
    pub id: String,
    pub label: String,
    pub text: String,
    pub source: String,
    pub operation: String,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct StepExecution {
    pub status: StepStatus,
    pub external_run_id: Option<String>,
    pub progress_message: Option<String>,
    pub artifacts: Vec<ReplayArtifact>,
}

const MAX_REASON_CHARS: usize = 400;

fn failed(why: impl Into<String>) -> StepExecution {
    StepExecution {
        status: StepStatus::Failed,
        external_run_id: None,
        progress_message: Some(why.into()),
        artifacts: Vec::new(),
    }
}

/// Everything one dispatch reads.
#[derive(Debug)]
pub struct DispatchContext<'a> {
    /// The executor's operation: the body address, or none.
    pub address: Option<&'a str>,
    /// The body at the address, read from the sidecar and checked against it; none when there is none.
    pub body: Option<ActionBody>,
    /// The connected toolbox; none when no MCP server is connected.
    pub toolbox: Option<&'a mut (dyn Toolbox + 'a)>,
    pub task_run_id: &'a str,
    pub task_attempt: i32,
}

pub fn dispatch(ctx: DispatchContext<'_>, journal: &mut dyn AttemptJournal) -> StepExecution {
    let Some(address) = ctx.address else {
        return failed("This step names no recorded action.");
    };
    let Some(action) = ctx.body else {
        return failed(format!("The recorded action {address} is not in this workflow's memory, so it cannot be replayed."));
    };
    let Some(toolbox) = ctx.toolbox else {
        return failed(format!(
            "No MCP server is connected, so {} cannot be replayed.",
            action.operation
        ));
    };
    let Some(offer) = toolbox
        .offers()
        .into_iter()
        .find(|o| operation_of(&o.server_id, &o.tool_name) == action.operation)
    else {
        return failed(format!(
            "The server or tool for {} is not available now.",
            action.operation
        ));
    };
    let attempt = format!("{}#{}", ctx.task_run_id, ctx.task_attempt);
    if !journal.begin(&attempt) {
        // Interrupted attempt: reported as running so the engine reconciles it, which fails it as uncertain.
        // Nothing is sent.
        return StepExecution {
            status: StepStatus::Running,
            external_run_id: Some(attempt),
            progress_message: Some(
                "An earlier attempt of this call was interrupted; it may have run.".into(),
            ),
            artifacts: Vec::new(),
        };
    }
    let outcome = match toolbox.call(&offer.name, &action.args) {
        Ok(o) => o,
        Err(why) => return failed(format!("The call failed: {why}")),
    };
    if outcome.is_error {
        return failed(take_utf16(&outcome.text, MAX_REASON_CHARS));
    }
    StepExecution {
        status: StepStatus::Completed,
        external_run_id: None,
        progress_message: None,
        artifacts: vec![ReplayArtifact {
            id: format!("{}:mcp-action:{}", ctx.task_run_id, ctx.task_attempt),
            label: format!("Replayed {}", action.operation),
            text: outcome.text,
            source: action_habits::SERVICE.into(),
            operation: action.operation,
        }],
    }
}

/// A restart in the middle is reported, not repeated.
pub fn reconcile() -> StepExecution {
    failed("The app restarted before this step finished, so the call may or may not have run. It is not sent again by itself.")
}

#[cfg(test)]
mod tests;
