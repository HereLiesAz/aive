//! The workflow graph validator across the boundary (`aive_core::workflow::graph`, Kotlin
//! `WorkflowGraphValidator.validate`). One call carries a whole definition in and every finding out.

use aive_core::workflow::graph::{self, Condition, GraphError, InputBinding, TaskNode};

/// What a task's condition waits on besides its dependencies (Kotlin `TaskCondition`).
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum ConditionKind {
    /// `TaskCondition.Always`.
    Always,
    /// `TaskCondition.OnAnyOutcome`.
    OnAnyOutcome,
    /// `TaskCondition.OnFailure`.
    OnFailure,
}

/// What a task's executor is once its placement is unwrapped, for the approval rules.
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum PlacedWork {
    /// Anything the approval rules do not name (including a read-only repository operation).
    Other,
    /// A repository operation that mutates.
    RepositoryMutation,
    /// "Post to my chat".
    ChatPost,
}

/// One input a step takes: its port and the task it is bound to, or none for a literal.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct InputBindingRecord {
    /// The input's name.
    pub port: String,
    /// The task whose output it takes (`StepInstantiation.boundTask`).
    pub from_task: Option<String>,
}

/// The facts about one task the validator reads (see `aive_core::workflow::graph::TaskNode`).
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct TaskFacts {
    /// `TaskDefinition.id`.
    pub id: String,
    /// `TaskDefinition.dependsOn`, in order.
    pub depends_on: Vec<String>,
    /// `TaskDefinition.condition`.
    pub condition: ConditionKind,
    /// The task a non-`Always` condition names.
    pub condition_target: Option<String>,
    /// `executor != null || roleId != null`.
    pub has_executor_or_role: bool,
    /// `executor is TaskExecutor.HumanApproval`.
    pub human_approval: bool,
    /// `isEffectfulStep()`.
    pub effectful: bool,
    /// `hasPlanGate()`.
    pub plan_gate: bool,
    /// What the executor is once unwrapped.
    pub placed: PlacedWork,
    /// `contract.inputs`, in order.
    pub inputs: Vec<InputBindingRecord>,
}

/// Which problem a [`GraphFinding`] is (Kotlin `WorkflowValidationError`).
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum GraphFindingKind {
    /// `DuplicateTaskId`.
    DuplicateTaskId,
    /// `MissingDependency`: `other` is the missing id.
    MissingDependency,
    /// `MissingConditionTarget`: `other` is the missing id.
    MissingConditionTarget,
    /// `MissingExecutor`.
    MissingExecutor,
    /// `MissingRepositoryMutationApproval`.
    MissingRepositoryMutationApproval,
    /// `MissingStepApproval`.
    MissingStepApproval,
    /// `UnboundContractInput`: `other` is the port.
    UnboundContractInput,
    /// `SelfDependency`.
    SelfDependency,
    /// `Cycle`: `cycle` is the tasks.
    Cycle,
}

/// One problem found in a definition.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct GraphFinding {
    /// Which problem.
    pub kind: GraphFindingKind,
    /// The task it is about (empty for a cycle).
    pub task: String,
    /// The missing id or the port, where the kind has one.
    pub other: String,
    /// The tasks of a cycle, in the order they were found; empty otherwise.
    pub cycle: Vec<String>,
}

impl From<TaskFacts> for TaskNode {
    fn from(facts: TaskFacts) -> Self {
        let condition = match (facts.condition, facts.condition_target) {
            (ConditionKind::OnAnyOutcome, Some(target)) => Condition::OnAnyOutcome(target),
            (ConditionKind::OnFailure, Some(target)) => Condition::OnFailure(target),
            // A conditional task always names its target; without one there is nothing to wait for.
            _ => Condition::Always,
        };
        Self {
            id: facts.id,
            depends_on: facts.depends_on,
            condition,
            has_executor_or_role: facts.has_executor_or_role,
            human_approval: facts.human_approval,
            effectful: facts.effectful,
            plan_gate: facts.plan_gate,
            placed: match facts.placed {
                PlacedWork::Other => graph::PlacedWork::Other,
                PlacedWork::RepositoryMutation => graph::PlacedWork::RepositoryMutation,
                PlacedWork::ChatPost => graph::PlacedWork::ChatPost,
            },
            inputs: facts
                .inputs
                .into_iter()
                .map(|i| InputBinding {
                    port: i.port,
                    from_task: i.from_task,
                })
                .collect(),
        }
    }
}

impl From<GraphError> for GraphFinding {
    fn from(error: GraphError) -> Self {
        let plain = |kind, task: String| Self {
            kind,
            task,
            other: String::new(),
            cycle: Vec::new(),
        };
        match error {
            GraphError::DuplicateTaskId(t) => plain(GraphFindingKind::DuplicateTaskId, t),
            GraphError::MissingDependency { task, missing } => Self {
                other: missing,
                ..plain(GraphFindingKind::MissingDependency, task)
            },
            GraphError::MissingConditionTarget { task, missing } => Self {
                other: missing,
                ..plain(GraphFindingKind::MissingConditionTarget, task)
            },
            GraphError::MissingExecutor(t) => plain(GraphFindingKind::MissingExecutor, t),
            GraphError::MissingRepositoryMutationApproval(t) => {
                plain(GraphFindingKind::MissingRepositoryMutationApproval, t)
            }
            GraphError::MissingStepApproval(t) => plain(GraphFindingKind::MissingStepApproval, t),
            GraphError::UnboundContractInput { task, port } => Self {
                other: port,
                ..plain(GraphFindingKind::UnboundContractInput, task)
            },
            GraphError::SelfDependency(t) => plain(GraphFindingKind::SelfDependency, t),
            GraphError::Cycle(tasks) => Self {
                cycle: tasks,
                ..plain(GraphFindingKind::Cycle, String::new())
            },
        }
    }
}

/// Validates a workflow definition's graph: every problem, in the order Kotlin's validator reports them.
/// One crossing per definition, never per task. Pure; refuses nothing (an empty list is a valid graph).
#[uniffi::export]
pub fn validate_workflow_graph(tasks: Vec<TaskFacts>) -> Vec<GraphFinding> {
    let nodes: Vec<TaskNode> = tasks.into_iter().map(TaskNode::from).collect();
    graph::validate(&nodes)
        .into_iter()
        .map(GraphFinding::from)
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn task(id: &str, deps: &[&str]) -> TaskFacts {
        TaskFacts {
            id: id.into(),
            depends_on: deps.iter().map(|d| (*d).to_owned()).collect(),
            condition: ConditionKind::Always,
            condition_target: None,
            has_executor_or_role: true,
            human_approval: false,
            effectful: false,
            plan_gate: false,
            placed: PlacedWork::Other,
            inputs: Vec::new(),
        }
    }

    #[test]
    fn a_valid_chain_has_no_findings() {
        assert!(validate_workflow_graph(vec![task("a", &[]), task("b", &["a"])]).is_empty());
    }

    #[test]
    fn a_cycle_and_a_missing_dependency_come_back_as_findings() {
        let found = validate_workflow_graph(vec![task("a", &["b"]), task("b", &["a", "zz"])]);
        assert_eq!(found.len(), 2);
        assert_eq!(found[0].kind, GraphFindingKind::MissingDependency);
        assert_eq!(
            (found[0].task.as_str(), found[0].other.as_str()),
            ("b", "zz")
        );
        assert_eq!(found[1].kind, GraphFindingKind::Cycle);
        assert_eq!(found[1].cycle, vec!["a", "b"]);
    }

    #[test]
    fn a_repository_mutation_needs_an_unconditional_approval_before_it() {
        let mut approve = task("ok", &[]);
        approve.human_approval = true;
        let mut push = task("push", &["ok"]);
        push.placed = PlacedWork::RepositoryMutation;
        assert!(validate_workflow_graph(vec![approve, push.clone()]).is_empty());
        push.depends_on.clear();
        let found = validate_workflow_graph(vec![push]);
        assert_eq!(
            found[0].kind,
            GraphFindingKind::MissingRepositoryMutationApproval
        );
    }
}
