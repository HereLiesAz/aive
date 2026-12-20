//! What a receipt is allowed to keep of an executor (`ProcedureTraceRedactor.kt`): only allowlisted
//! executor identity, the configured target by name, and a few typed values it was configured with (a
//! number, a flag, a short token). Command or script source, free-text input, result output, artifact
//! content and URIs, error messages and transport credentials are deliberately never accessed or kept.
//! Success is a reported outcome, not independently verified success.

use super::hit;
use super::redact::scrub;
use super::trace::*;
use std::collections::BTreeMap;

/// The executors a step can name (the part of the task model a receipt reads).
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum TaskExecutor {
    RoleAgent {
        role_id: String,
    },
    GitHubAction {
        workflow: String,
        git_ref: Option<String>,
        context_input: Option<String>,
        inputs: BTreeMap<String, String>,
    },
    Script {
        language: String,
    },
    TestRunner,
    Deployment {
        environment: String,
    },
    RepositoryOperation {
        operation: String,
    },
    HumanApproval,
    ExternalService {
        service: String,
        operation: Option<String>,
    },
    NestedWorkflow {
        workflow_definition_id: String,
    },
    /// Placement on another compute node: it changes where, never what.
    Distributed {
        delegate: Box<TaskExecutor>,
    },
}

/// The repository as `owner/name`, or none when there is none or it is not a plain name.
pub fn environment_of(repository: Option<(&str, &str)>) -> Option<String> {
    let (owner, name) = repository?;
    let text = format!("{owner}/{name}");
    is_environment(&text).then_some(text)
}

/// The executor's kind as a receipt names it.
pub fn kind_of(executor: &TaskExecutor) -> String {
    match executor {
        TaskExecutor::Script { language } => format!("Script-{language}"),
        TaskExecutor::TestRunner => "TestRunner".into(),
        TaskExecutor::GitHubAction { .. } => "GitHubAction".into(),
        TaskExecutor::Deployment { .. } => "Deployment".into(),
        TaskExecutor::RepositoryOperation { .. } => "RepositoryOperation".into(),
        TaskExecutor::ExternalService { .. } => "ExternalService".into(),
        TaskExecutor::NestedWorkflow { .. } => "NestedWorkflow".into(),
        TaskExecutor::Distributed { .. } => "Distributed".into(),
        TaskExecutor::RoleAgent { .. } => "RoleAgent".into(),
        TaskExecutor::HumanApproval => "HumanApproval".into(),
    }
}

/// The executor wrapped by a placement choice; placement is not what the task does.
fn semantic(executor: &TaskExecutor) -> &TaskExecutor {
    match executor {
        TaskExecutor::Distributed { delegate } => delegate,
        other => other,
    }
}

/// The configured target by name, only when it is a plain name. A script or a test command has no name:
/// its text is never read, so it has no operation until a host names it.
pub fn operation_of(executor: &TaskExecutor) -> Option<String> {
    let candidate = match semantic(executor) {
        TaskExecutor::GitHubAction { workflow, .. } => format!("github-action:{workflow}"),
        TaskExecutor::Deployment { environment } => format!("deployment:{environment}"),
        TaskExecutor::RepositoryOperation { operation } => format!("repository:{operation}"),
        TaskExecutor::ExternalService { service, operation } => {
            format!(
                "service:{service}{}",
                operation
                    .as_ref()
                    .map(|o| format!(":{o}"))
                    .unwrap_or_default()
            )
        }
        TaskExecutor::NestedWorkflow {
            workflow_definition_id,
        } => format!("nested-workflow:{workflow_definition_id}"),
        _ => return None,
    };
    (is_operation(&candidate) && scrub(&candidate) == candidate).then_some(candidate)
}

const MAX_SLASH_VALUE_CHARS: usize = 40;

/// The configured values that are safe to keep: a git ref and the workflow inputs of a GitHub Action,
/// except its context blob. A value is kept only as an integer, a flag, or one short token that does not
/// look like a key, under a name that does not suggest something sensitive. Anything else is dropped
/// whole, never trimmed.
pub fn slots_of(executor: &TaskExecutor) -> Vec<ProcedureTraceSlot> {
    let TaskExecutor::GitHubAction {
        git_ref,
        context_input,
        inputs,
        ..
    } = semantic(executor)
    else {
        return Vec::new();
    };
    let mut raw: Vec<(String, String)> = Vec::new();
    if let Some(r) = git_ref {
        raw.push(("ref".into(), r.clone()));
    }
    for (name, value) in inputs {
        if context_input.as_deref() != Some(name.as_str()) {
            raw.push((name.clone(), value.clone()));
        }
    }
    let mut slots: Vec<ProcedureTraceSlot> = Vec::new();
    for (name, value) in raw {
        if let Some(slot) = slot_of(&name, &value) {
            if !slots.iter().any(|s| s.name == slot.name) {
                slots.push(slot);
            }
        }
    }
    slots.sort_by(|a, b| a.name.encode_utf16().cmp(b.name.encode_utf16()));
    slots.truncate(MAX_SLOTS);
    slots
}

fn slot_of(raw_name: &str, value: &str) -> Option<ProcedureTraceSlot> {
    let name = raw_name.to_lowercase().replace('-', "_");
    let sensitive =
        find!(r"(?i)(token|secret|password|passwd|credential|auth|bearer|key|private|cert)");
    if !hit(full!("[a-z][a-z0-9_]{0,63}"), &name) || hit(sensitive, &name) {
        return None;
    }
    if scrub(value) != value {
        return None;
    }
    // A long value with path separators is a path or a URL, whatever the input is called.
    if value.contains('/') && value.encode_utf16().count() > MAX_SLASH_VALUE_CHARS {
        return None;
    }
    let kind = if hit(full!("-?[0-9]{1,18}"), value) {
        ProcedureParameterType::Integer
    } else if value == "true" || value == "false" {
        ProcedureParameterType::Boolean
    } else if hit(full!("[A-Za-z0-9][A-Za-z0-9._/-]{0,39}"), value) && !looks_like_key(value) {
        ProcedureParameterType::Identifier
    } else {
        return None;
    };
    ProcedureTraceSlot::new(&name, kind, value).ok()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn action(inputs: &[(&str, &str)], git_ref: Option<&str>) -> TaskExecutor {
        TaskExecutor::GitHubAction {
            workflow: "ci.yml".into(),
            git_ref: git_ref.map(Into::into),
            context_input: Some("aive_context".into()),
            inputs: inputs
                .iter()
                .map(|(k, v)| (k.to_string(), v.to_string()))
                .collect(),
        }
    }

    #[test]
    fn a_target_is_kept_by_name_and_placement_is_not_what_a_task_does() {
        let a = action(&[], None);
        assert_eq!(operation_of(&a).as_deref(), Some("github-action:ci.yml"));
        assert_eq!(kind_of(&a), "GitHubAction");
        let d = TaskExecutor::Distributed {
            delegate: Box::new(a),
        };
        assert_eq!(operation_of(&d).as_deref(), Some("github-action:ci.yml"));
        assert_eq!(kind_of(&d), "Distributed");
        assert_eq!(operation_of(&TaskExecutor::TestRunner), None);
        assert_eq!(
            operation_of(&TaskExecutor::ExternalService {
                service: "mcp-action".into(),
                operation: Some("sha256:ab".into())
            })
            .as_deref(),
            Some("service:mcp-action:sha256:ab")
        );
        assert_eq!(
            operation_of(&TaskExecutor::Deployment {
                environment: "has space".into()
            }),
            None
        );
    }

    #[test]
    fn only_safe_typed_values_become_slots_and_the_rest_are_dropped_whole() {
        let a = action(
            &[
                ("retries", "3"),
                ("Dry-Run", "true"),
                ("api_token", "x"),
                ("note", "free text here"),
                ("aive_context", "blob"),
                ("target", "staging"),
            ],
            Some("main"),
        );
        let names: Vec<(String, String)> = slots_of(&a)
            .into_iter()
            .map(|s| (s.name, s.value))
            .collect();
        assert_eq!(
            names,
            vec![
                ("dry_run".to_string(), "true".to_string()),
                ("ref".to_string(), "main".to_string()),
                ("retries".to_string(), "3".to_string()),
                ("target".to_string(), "staging".to_string()),
            ]
        );
        assert!(slots_of(&action(
            &[(
                "path",
                "a/very/long/path/that/goes/past/forty/characters/for/sure"
            )],
            None
        ))
        .is_empty());
        assert_eq!(
            environment_of(Some(("owner", "name"))).as_deref(),
            Some("owner/name")
        );
        assert_eq!(environment_of(Some(("ow ner", "name"))), None);
    }
}
