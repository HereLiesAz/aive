//! The workflow engine's pure kernel across the boundary: the graph validator (`aive_core::workflow::graph`, Kotlin
//! `WorkflowGraphValidator.validate`) and the dependency settling of `WorkflowRunFactory.refreshReadiness`
//! (`aive_core::workflow::readiness`) the run status derivation (`aive_core::workflow::status`) the tasks downstream of a failure (`aive_core::workflow::downstream`) what a cancelled run is (`aive_core::workflow::cancel`) how long a retry waits (`aive_core::workflow::backoff`) and the hash fold of an event journal (`aive_core::workflow::chain`). One call carries a whole definition or run in and every answer out.

use aive_core::workflow::backoff;
use aive_core::workflow::cancel;
use aive_core::workflow::chain;
use aive_core::workflow::downstream::{self, Node};
use aive_core::workflow::graph::{self, Condition, GraphError, InputBinding, TaskNode};
use aive_core::workflow::readiness::{
    self, Definition, RunState, RunStatus, RunTask, Settlement, Why,
};
use aive_core::workflow::status::{self, TaskFact, WorkflowStatus};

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

/// A conditional task always names its target; without one there is nothing to wait for.
fn condition_of(kind: ConditionKind, target: Option<String>) -> Condition {
    match (kind, target) {
        (ConditionKind::OnAnyOutcome, Some(target)) => Condition::OnAnyOutcome(target),
        (ConditionKind::OnFailure, Some(target)) => Condition::OnFailure(target),
        _ => Condition::Always,
    }
}

impl From<TaskFacts> for TaskNode {
    fn from(facts: TaskFacts) -> Self {
        let condition = condition_of(facts.condition, facts.condition_target);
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

/// Kotlin `TaskRunStatus`.
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum TaskRunStatusKind {
    /// `Created`.
    Created,
    /// `Blocked`.
    Blocked,
    /// `Ready`.
    Ready,
    /// `Planning`.
    Planning,
    /// `AwaitingApproval`.
    AwaitingApproval,
    /// `Running`.
    Running,
    /// `Verifying`.
    Verifying,
    /// `Retrying`.
    Retrying,
    /// `Completed`.
    Completed,
    /// `Failed`.
    Failed,
    /// `Escalated`.
    Escalated,
    /// `Cancelled`.
    Cancelled,
}

/// A task run's `blockingReason.code`, reduced to the codes the settling reads.
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum BlockedBy {
    /// No reason, or a code the settling does not read.
    Other,
    /// `EXECUTOR_INTEGRATION_UNAVAILABLE`, `ROLE_BUDGET_SPENT` or `SPEND_CAP_STOP`: only that breaker releases it.
    Held,
    /// `CONDITION_NOT_MET`.
    ConditionNotMet,
    /// `APPROVAL_NOT_GRANTED`.
    ApprovalNotGranted,
    /// `OPTIONAL_STEP_SKIPPED`.
    OptionalSkipped,
}

/// What the settling reads of a task's `TaskRun`.
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Record)]
pub struct RunStateFacts {
    /// `TaskRun.status`.
    pub status: TaskRunStatusKind,
    /// `TaskRun.blockingReason.code`, reduced.
    pub why: BlockedBy,
    /// The task is in `undecidedFailures`: just marked Failed, its failure policy not run yet.
    pub undecided_failure: bool,
}

/// What the settling reads of a `TaskDefinition`.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct DefinitionFacts {
    /// `TaskDefinition.dependsOn`.
    pub depends_on: Vec<String>,
    /// `TaskDefinition.condition`.
    pub condition: ConditionKind,
    /// The task a non-`Always` condition names.
    pub condition_target: Option<String>,
    /// `executor is TaskExecutor.HumanApproval`.
    pub human_approval: bool,
}

/// One task of a run: its `TaskRun` if the run has one, its definition if the workflow has one.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct RunTaskFacts {
    /// The task's id.
    pub id: String,
    /// The run's entry for it.
    pub run: Option<RunStateFacts>,
    /// The definition's entry for it.
    pub definition: Option<DefinitionFacts>,
}

/// What the dependencies say about one blocked task.
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum SettlementKind {
    /// Still waiting.
    Waiting,
    /// It may run.
    Met,
    /// It can never run: skip it.
    Unreachable,
}

/// The settlement of one blocked task.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct TaskSettlement {
    /// The task.
    pub task: String,
    /// What its dependencies say.
    pub kind: SettlementKind,
    /// For [`SettlementKind::Met`]: a human-approval task upstream of it completed.
    pub granted_approval_ancestor: bool,
}

impl From<TaskRunStatusKind> for RunStatus {
    fn from(kind: TaskRunStatusKind) -> Self {
        match kind {
            TaskRunStatusKind::Created => Self::Created,
            TaskRunStatusKind::Blocked => Self::Blocked,
            TaskRunStatusKind::Ready => Self::Ready,
            TaskRunStatusKind::Planning => Self::Planning,
            TaskRunStatusKind::AwaitingApproval => Self::AwaitingApproval,
            TaskRunStatusKind::Running => Self::Running,
            TaskRunStatusKind::Verifying => Self::Verifying,
            TaskRunStatusKind::Retrying => Self::Retrying,
            TaskRunStatusKind::Completed => Self::Completed,
            TaskRunStatusKind::Failed => Self::Failed,
            TaskRunStatusKind::Escalated => Self::Escalated,
            TaskRunStatusKind::Cancelled => Self::Cancelled,
        }
    }
}

impl From<RunTaskFacts> for RunTask {
    fn from(facts: RunTaskFacts) -> Self {
        Self {
            id: facts.id,
            run: facts.run.map(|r| RunState {
                status: r.status.into(),
                why: match r.why {
                    BlockedBy::Other => Why::Other,
                    BlockedBy::Held => Why::Held,
                    BlockedBy::ConditionNotMet => Why::ConditionNotMet,
                    BlockedBy::ApprovalNotGranted => Why::ApprovalNotGranted,
                    BlockedBy::OptionalSkipped => Why::OptionalSkipped,
                },
                undecided_failure: r.undecided_failure,
            }),
            definition: facts.definition.map(|d| Definition {
                depends_on: d.depends_on,
                condition: condition_of(d.condition, d.condition_target),
                human_approval: d.human_approval,
            }),
        }
    }
}

/// Settles every blocked task of a run against its dependencies: may it run, will it never run, or is it still waiting.
/// One crossing per dispatch cycle, never per task. Pure. A task that is not blocked, is held by a spend breaker or an
/// unavailable executor, or has no definition is absent from the answer (Kotlin leaves it as it is); the answer is in
/// the order of `tasks`.
#[uniffi::export]
pub fn settle_task_readiness(tasks: Vec<RunTaskFacts>) -> Vec<TaskSettlement> {
    let tasks: Vec<RunTask> = tasks.into_iter().map(RunTask::from).collect();
    readiness::settle(&tasks)
        .into_iter()
        .map(|(at, settlement)| {
            let (kind, granted) = match settlement {
                Settlement::Waiting => (SettlementKind::Waiting, false),
                Settlement::Unreachable => (SettlementKind::Unreachable, false),
                Settlement::Met {
                    granted_approval_ancestor,
                } => (SettlementKind::Met, granted_approval_ancestor),
            };
            TaskSettlement {
                task: tasks[at].id.clone(),
                kind,
                granted_approval_ancestor: granted,
            }
        })
        .collect()
}

/// Kotlin `WorkflowRunStatus`.
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum WorkflowRunStatusKind {
    /// `Created`.
    Created,
    /// `Running`.
    Running,
    /// `AwaitingHuman`.
    AwaitingHuman,
    /// `Completed`.
    Completed,
    /// `Failed`.
    Failed,
    /// `Cancelled`.
    Cancelled,
}

/// What the status derivation reads of one task run.
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Record)]
pub struct TaskStatusFact {
    /// `TaskRun.status`.
    pub status: TaskRunStatusKind,
    /// `blockingReason.code == OPTIONAL_STEP_SKIPPED`.
    pub optional_skipped: bool,
}

impl From<WorkflowRunStatusKind> for WorkflowStatus {
    fn from(kind: WorkflowRunStatusKind) -> Self {
        match kind {
            WorkflowRunStatusKind::Created => Self::Created,
            WorkflowRunStatusKind::Running => Self::Running,
            WorkflowRunStatusKind::AwaitingHuman => Self::AwaitingHuman,
            WorkflowRunStatusKind::Completed => Self::Completed,
            WorkflowRunStatusKind::Failed => Self::Failed,
            WorkflowRunStatusKind::Cancelled => Self::Cancelled,
        }
    }
}

impl From<WorkflowStatus> for WorkflowRunStatusKind {
    fn from(status: WorkflowStatus) -> Self {
        match status {
            WorkflowStatus::Created => Self::Created,
            WorkflowStatus::Running => Self::Running,
            WorkflowStatus::AwaitingHuman => Self::AwaitingHuman,
            WorkflowStatus::Completed => Self::Completed,
            WorkflowStatus::Failed => Self::Failed,
            WorkflowStatus::Cancelled => Self::Cancelled,
        }
    }
}

/// What a run is, given what its tasks are (Kotlin `WorkflowEngine.deriveWorkflowStatus`): a run that ended stays as it
/// is; an optional creature set aside for good counts as cancelled; otherwise all-cancelled, all-settled, anyone waiting
/// on a person, any failure, else running. Pure.
#[uniffi::export]
pub fn derive_workflow_status(
    current: WorkflowRunStatusKind,
    tasks: Vec<TaskStatusFact>,
) -> WorkflowRunStatusKind {
    let facts: Vec<TaskFact> = tasks
        .into_iter()
        .map(|t| TaskFact {
            status: t.status.into(),
            optional_skipped: t.optional_skipped,
        })
        .collect();
    status::derive(current.into(), &facts).into()
}

/// One task of a definition, for the downstream question.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct DownstreamTask {
    /// `TaskDefinition.id`.
    pub id: String,
    /// `TaskDefinition.dependsOn`.
    pub depends_on: Vec<String>,
}

/// Every task that depends on `failed`, directly or through other tasks (Kotlin `downstreamOf`), in the order Kotlin finds
/// them: wave by wave outwards, and within a wave in the definition's order. Pure.
#[uniffi::export]
pub fn tasks_downstream_of(tasks: Vec<DownstreamTask>, failed: String) -> Vec<String> {
    let nodes: Vec<Node> = tasks
        .into_iter()
        .map(|t| Node {
            id: t.id,
            depends_on: t.depends_on,
        })
        .collect();
    downstream::downstream_of(&nodes, &failed)
}

/// Which tasks of a run become Cancelled when the run is cancelled (Kotlin `cancelledRunView`): one flag per task, in the
/// order given, or `None` when the run already ended and is left as it is. A task that completed or failed keeps its
/// status; every other task is Cancelled. Pure.
#[uniffi::export]
pub fn cancelled_task_flags(
    run: WorkflowRunStatusKind,
    tasks: Vec<TaskRunStatusKind>,
) -> Option<Vec<bool>> {
    let statuses: Vec<RunStatus> = tasks.into_iter().map(RunStatus::from).collect();
    cancel::cancelled_flags(run.into(), &statuses)
}

/// How long a creature waits before retrying a provider failure on `attempt` (Kotlin `retryBackoffMillis`): 5 s doubling to
/// 60 s, with up to 20% jitter from `seed` and the attempt; the same every time it is asked. Pure.
#[uniffi::export]
pub fn retry_backoff_millis(attempt: i32, seed: String) -> i64 {
    backoff::retry_backoff_millis(attempt, &seed)
}

/// How many events a journal's chain covers and its last link (Kotlin `ChainTip`).
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct EventChainTip {
    /// The number of events folded.
    pub count: u32,
    /// The last link, lower-case hex SHA-256.
    pub tip: String,
}

/// The count and tip of a run's stored event texts folded in order from the genesis link (Kotlin `EventChain.fold`): each
/// link is SHA-256 of the link before it, a newline and the event's text. One crossing carries the whole journal, however
/// long. Pure.
#[uniffi::export]
pub fn fold_event_chain(payloads: Vec<String>) -> EventChainTip {
    let tip = chain::fold(&payloads);
    EventChainTip {
        // A journal of more than u32::MAX events does not fit in memory on any device this runs on.
        count: u32::try_from(tip.count).unwrap_or(u32::MAX),
        tip: tip.tip,
    }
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

    fn run_task(id: &str, status: TaskRunStatusKind, deps: &[&str]) -> RunTaskFacts {
        RunTaskFacts {
            id: id.into(),
            run: Some(RunStateFacts {
                status,
                why: BlockedBy::Other,
                undecided_failure: false,
            }),
            definition: Some(DefinitionFacts {
                depends_on: deps.iter().map(|d| (*d).to_owned()).collect(),
                condition: ConditionKind::Always,
                condition_target: None,
                human_approval: false,
            }),
        }
    }

    #[test]
    fn a_blocked_task_after_a_completed_one_is_met_and_the_rest_are_left_out() {
        let found = settle_task_readiness(vec![
            run_task("a", TaskRunStatusKind::Completed, &[]),
            run_task("b", TaskRunStatusKind::Blocked, &["a"]),
            run_task("c", TaskRunStatusKind::Blocked, &["nope"]),
        ]);
        assert_eq!(found.len(), 2);
        assert_eq!(found[0].task, "b");
        assert_eq!(found[0].kind, SettlementKind::Met);
        assert!(!found[0].granted_approval_ancestor);
        assert_eq!(found[1].kind, SettlementKind::Waiting);
    }

    #[test]
    fn a_run_of_settled_tasks_completes_and_a_person_outranks_a_failure() {
        let fact = |status| TaskStatusFact {
            status,
            optional_skipped: false,
        };
        assert_eq!(
            derive_workflow_status(
                WorkflowRunStatusKind::Running,
                vec![
                    fact(TaskRunStatusKind::Completed),
                    fact(TaskRunStatusKind::Cancelled)
                ]
            ),
            WorkflowRunStatusKind::Completed
        );
        assert_eq!(
            derive_workflow_status(
                WorkflowRunStatusKind::Running,
                vec![
                    fact(TaskRunStatusKind::Failed),
                    fact(TaskRunStatusKind::Escalated)
                ]
            ),
            WorkflowRunStatusKind::AwaitingHuman
        );
        assert_eq!(
            derive_workflow_status(
                WorkflowRunStatusKind::Failed,
                vec![fact(TaskRunStatusKind::Completed)]
            ),
            WorkflowRunStatusKind::Failed
        );
    }

    #[test]
    fn what_waits_on_a_failure_comes_back_in_waves() {
        let task = |id: &str, deps: &[&str]| DownstreamTask {
            id: id.into(),
            depends_on: deps.iter().map(|d| (*d).to_owned()).collect(),
        };
        let tasks = vec![task("c", &["b"]), task("b", &["a"]), task("a", &[])];
        assert_eq!(tasks_downstream_of(tasks, "a".into()), ["b", "c"]);
    }

    #[test]
    fn cancelling_keeps_finished_work_and_leaves_an_ended_run_alone() {
        let tasks = vec![
            TaskRunStatusKind::Completed,
            TaskRunStatusKind::Running,
            TaskRunStatusKind::Failed,
        ];
        assert_eq!(
            cancelled_task_flags(WorkflowRunStatusKind::Running, tasks.clone()),
            Some(vec![false, true, false])
        );
        assert_eq!(
            cancelled_task_flags(WorkflowRunStatusKind::Failed, tasks),
            None
        );
    }

    #[test]
    fn a_retry_waits_about_five_seconds_first() {
        let first = retry_backoff_millis(1, "t".into());
        assert!((4_000..=6_000).contains(&first), "{first}");
        assert_eq!(first, retry_backoff_millis(1, "t".into()));
    }

    #[test]
    fn an_empty_journal_folds_to_the_genesis_link_and_each_event_moves_the_tip() {
        let none = fold_event_chain(Vec::new());
        assert_eq!((none.count, none.tip.as_str()), (0, chain::GENESIS));
        let one = fold_event_chain(vec!["one".into()]);
        assert_eq!(one.count, 1);
        assert_eq!(one.tip, chain::next(chain::GENESIS, "one"));
        assert_ne!(
            fold_event_chain(vec!["one".into(), "two".into()]).tip,
            one.tip
        );
    }
}
