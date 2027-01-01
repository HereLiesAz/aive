//! The workflow engine's pure kernel across the boundary: the graph validator (`aive_core::workflow::graph`, Kotlin
//! `WorkflowGraphValidator.validate`) and the dependency settling of `WorkflowRunFactory.refreshReadiness`
//! (`aive_core::workflow::readiness`) the run status derivation (`aive_core::workflow::status`) the tasks downstream of a failure (`aive_core::workflow::downstream`) what a cancelled run is (`aive_core::workflow::cancel`) how long a retry waits (`aive_core::workflow::backoff`) and the hash fold of an event journal (`aive_core::workflow::chain`). One call carries a whole definition or run in and every answer out.

use crate::FfiError;
use aive_core::workflow::backoff;
use aive_core::workflow::cancel;
use aive_core::workflow::chain;
use aive_core::workflow::downstream::{self, Node};
use aive_core::workflow::failure;
use aive_core::workflow::fork;
use aive_core::workflow::graph::{self, Condition, GraphError, InputBinding, TaskNode};
use aive_core::workflow::readiness::{
    self, Definition, RunState, RunStatus, RunTask, Settlement, Why,
};
use aive_core::workflow::status::{self, TaskFact, WorkflowStatus};
use aive_core::workflow::timeline;
use aive_core::workflow::transitions;
use aive_core::workflow::ui_journal;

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
pub(crate) fn condition_of(kind: ConditionKind, target: Option<String>) -> Condition {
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

/// `RetryReason`.
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum FailureReasonKind {
    /// `ProviderFailure`.
    ProviderFailure,
    /// `PlanRejected`.
    PlanRejected,
    /// `VerificationFailed`.
    VerificationFailed,
    /// `TestsFailed`.
    TestsFailed,
    /// `IntegrationConflict`.
    IntegrationConflict,
}

/// Which `EscalationPolicy` a task has.
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum EscalationKind {
    /// `FailWorkflow`.
    FailWorkflow,
    /// `RequireHumanDecision`.
    RequireHumanDecision,
    /// `Reassign`: the role is `FailurePolicyFacts::reassign_role`.
    Reassign,
}

/// The failing task's retry and escalation policy.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct FailurePolicyFacts {
    /// `RetryPolicy.maxAttempts`.
    pub max_attempts: i32,
    /// `RetryPolicy.retryOn`.
    pub retry_on: Vec<FailureReasonKind>,
    /// `RetryPolicy.includeFailureContext`.
    pub include_failure_context: bool,
    /// `TaskDefinition.escalationPolicy`.
    pub escalation: EscalationKind,
    /// The role a `Reassign` names.
    pub reassign_role: Option<String>,
    /// `TaskDefinition.optional`.
    pub optional: bool,
}

/// The failing task's run.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct FailingTaskFacts {
    /// `TaskDefinition.id`.
    pub id: String,
    /// `TaskRun.id`.
    pub run_id: String,
    /// `TaskRun.status`.
    pub status: TaskRunStatusKind,
    /// `TaskRun.attempt`.
    pub attempt: i32,
    /// `TaskRun.failedProviders.size`.
    pub failed_providers: i32,
    /// `TaskRun.heldAttempts`.
    pub held_attempts: i32,
}

/// One task of the run, for the cancel of what waited on a failure.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct FailureWaiterFacts {
    /// `TaskDefinition.id`.
    pub id: String,
    /// `TaskDefinition.dependsOn`.
    pub depends_on: Vec<String>,
    /// `TaskRun.status`, or none for a task of the definition that has no run.
    pub status: Option<TaskRunStatusKind>,
    /// `TaskDefinition.condition is Always` (false for a task the definition lacks).
    pub condition_always: bool,
}

/// Everything one task failure is decided from.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct FailureFacts {
    /// The failing task's run.
    pub task: FailingTaskFacts,
    /// Its policy.
    pub policy: FailurePolicyFacts,
    /// Why it failed.
    pub reason: FailureReasonKind,
    /// False when this failure is never retried.
    pub allow_retry: bool,
    /// False when another creature must not take the task.
    pub allow_reassign: bool,
    /// The clock.
    pub now_epoch_millis: i64,
    /// The first retry's wait in milliseconds as an agent queen set it; none keeps the built-in one.
    pub retry_base_millis: Option<i64>,
    /// The longest retry wait as she set it; none keeps the built-in one.
    pub retry_max_millis: Option<i64>,
    /// Every task of the run, in the run's order.
    pub tasks: Vec<FailureWaiterFacts>,
}

/// What was decided (`FailureDecision`).
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum FailureDecisionKind {
    /// `Retry`.
    Retry,
    /// `RequireHumanDecision`.
    RequireHumanDecision,
    /// `Reassign`.
    Reassign,
    /// `FailWorkflow`.
    FailWorkflow,
}

/// Which journal entry.
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum FailureEntryKind {
    /// `RetryScheduled`.
    RetryScheduled,
    /// `HumanDecisionRequired`.
    HumanDecisionRequired,
    /// `TaskEscalated`.
    TaskEscalated,
    /// `TaskFailed`.
    TaskFailed,
    /// `WorkflowFailed`.
    WorkflowFailed,
    /// `TaskCancelled`.
    TaskCancelled,
}

/// One journal entry the failure appends.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct FailureEntry {
    /// Which entry.
    pub kind: FailureEntryKind,
    /// The task of a `TaskCancelled`; empty for the others (they are about the failing task).
    pub task: String,
    /// The attempt a `RetryScheduled` starts.
    pub next_attempt: i32,
    /// How long a `RetryScheduled` waits.
    pub delay_millis: i64,
    /// The role a `TaskEscalated` reassigned to.
    pub role: Option<String>,
}

/// A status change the task may not make.
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Record)]
pub struct TransitionRefusal {
    /// Where the task is.
    pub from: TaskRunStatusKind,
    /// Where the failure would have sent it.
    pub to: TaskRunStatusKind,
}

/// What one task failure did. When `refusal` is set nothing else is meaningful.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct FailureAnswer {
    /// Set when the step is refused.
    pub refusal: Option<TransitionRefusal>,
    /// What was decided.
    pub decision: FailureDecisionKind,
    /// The role of a `Reassign`.
    pub reassign_role: Option<String>,
    /// The journal entries, in order.
    pub entries: Vec<FailureEntry>,
    /// The failing task's status afterwards.
    pub task_status: TaskRunStatusKind,
    /// The failing task's attempt afterwards.
    pub attempt: i32,
    /// `retryNotBefore` of a retry that waits.
    pub retry_not_before: Option<i64>,
    /// Whether the next attempt is told why the output was turned back.
    pub keep_failure_context: bool,
    /// The run's status afterwards, or none when it is left as it is.
    pub run_status: Option<WorkflowRunStatusKind>,
    /// The tasks that waited on the failure and are Cancelled, in the run's order.
    pub cancelled: Vec<String>,
}

impl From<RunStatus> for TaskRunStatusKind {
    fn from(status: RunStatus) -> Self {
        match status {
            RunStatus::Created => Self::Created,
            RunStatus::Blocked => Self::Blocked,
            RunStatus::Ready => Self::Ready,
            RunStatus::Planning => Self::Planning,
            RunStatus::AwaitingApproval => Self::AwaitingApproval,
            RunStatus::Running => Self::Running,
            RunStatus::Verifying => Self::Verifying,
            RunStatus::Retrying => Self::Retrying,
            RunStatus::Completed => Self::Completed,
            RunStatus::Failed => Self::Failed,
            RunStatus::Escalated => Self::Escalated,
            RunStatus::Cancelled => Self::Cancelled,
        }
    }
}

impl From<FailureReasonKind> for failure::Reason {
    fn from(kind: FailureReasonKind) -> Self {
        match kind {
            FailureReasonKind::ProviderFailure => Self::ProviderFailure,
            FailureReasonKind::PlanRejected => Self::PlanRejected,
            FailureReasonKind::VerificationFailed => Self::VerificationFailed,
            FailureReasonKind::TestsFailed => Self::TestsFailed,
            FailureReasonKind::IntegrationConflict => Self::IntegrationConflict,
        }
    }
}

/// A task that has just failed, as far as [`route_task_failure`] reads it (`aive_core::workflow::failure::JustFailed`).
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct JustFailedFacts {
    /// `TaskDefinition.optional`.
    pub optional: bool,
    /// `TaskRun.timedOutAttempts`.
    pub timed_out_attempts: u32,
    /// `blockingReason.code`, empty for none.
    pub code: String,
    /// Its status before it failed, when it had a run.
    pub was: Option<TaskRunStatusKind>,
}

/// Where a failure goes (`aive_core::workflow::failure::Route`).
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum FailureRoute {
    /// Slow twice: straight to the keeper.
    TimedOut,
    /// Its policy, with no retry and no other creature.
    NoSecondTry,
    /// Its policy, for an output turned back for what it is.
    OutputRejected,
    /// Its policy.
    Policy {
        /// For this reason.
        reason: FailureReasonKind,
    },
}

/// Which way a task that has just failed goes, before [`handle_task_failure`] applies its policy.
#[uniffi::export]
pub fn route_task_failure(failed: JustFailedFacts) -> FailureRoute {
    match failure::route(&failure::JustFailed {
        optional: failed.optional,
        timed_out_attempts: failed.timed_out_attempts,
        code: &failed.code,
        was: failed.was.map(Into::into),
    }) {
        failure::Route::TimedOut => FailureRoute::TimedOut,
        failure::Route::NoSecondTry => FailureRoute::NoSecondTry,
        failure::Route::OutputRejected => FailureRoute::OutputRejected,
        failure::Route::Policy(reason) => FailureRoute::Policy {
            reason: match reason {
                failure::Reason::ProviderFailure => FailureReasonKind::ProviderFailure,
                failure::Reason::PlanRejected => FailureReasonKind::PlanRejected,
                failure::Reason::VerificationFailed => FailureReasonKind::VerificationFailed,
                failure::Reason::TestsFailed => FailureReasonKind::TestsFailed,
                failure::Reason::IntegrationConflict => FailureReasonKind::IntegrationConflict,
            },
        },
    }
}

/// What one task's failure does to the run: the decision, the journal entries, and what changed on the task, the run and
/// what waited on it (`aive_core::workflow::failure`, Kotlin `WorkflowEngine.handleFailure`). One call per failure.
#[uniffi::export]
pub fn handle_task_failure(facts: FailureFacts) -> FailureAnswer {
    let escalation = match (facts.policy.escalation, facts.policy.reassign_role) {
        (EscalationKind::FailWorkflow, _) => failure::Escalation::FailWorkflow,
        (EscalationKind::RequireHumanDecision, _) => failure::Escalation::RequireHumanDecision,
        // A reassignment always names its role; without one there is nobody to hand the task to.
        (EscalationKind::Reassign, role) => failure::Escalation::Reassign(role.unwrap_or_default()),
    };
    let input = failure::Input {
        task: failure::Failing {
            id: facts.task.id,
            run_id: facts.task.run_id,
            status: facts.task.status.into(),
            attempt: facts.task.attempt,
            failed_providers: facts.task.failed_providers,
            held_attempts: facts.task.held_attempts,
        },
        policy: failure::Policy {
            max_attempts: facts.policy.max_attempts,
            retry_on: facts.policy.retry_on.into_iter().map(Into::into).collect(),
            include_failure_context: facts.policy.include_failure_context,
            escalation,
            optional: facts.policy.optional,
        },
        reason: facts.reason.into(),
        allow_retry: facts.allow_retry,
        allow_reassign: facts.allow_reassign,
        now_epoch_millis: facts.now_epoch_millis,
        waits: backoff::Backoff {
            base_millis: facts
                .retry_base_millis
                .unwrap_or(backoff::RETRY_BACKOFF_BASE_MILLIS),
            max_millis: facts
                .retry_max_millis
                .unwrap_or(backoff::RETRY_BACKOFF_MAX_MILLIS),
        },
        tasks: facts
            .tasks
            .into_iter()
            .map(|t| failure::Waiter {
                id: t.id,
                depends_on: t.depends_on,
                status: t.status.map(Into::into),
                condition_always: t.condition_always,
            })
            .collect(),
    };
    let mut answer = FailureAnswer {
        refusal: None,
        decision: FailureDecisionKind::FailWorkflow,
        reassign_role: None,
        entries: Vec::new(),
        task_status: TaskRunStatusKind::Failed,
        attempt: 0,
        retry_not_before: None,
        keep_failure_context: false,
        run_status: None,
        cancelled: Vec::new(),
    };
    let outcome = match failure::handle_failure(&input) {
        Ok(outcome) => outcome,
        Err(refused) => {
            answer.refusal = Some(TransitionRefusal {
                from: refused.from.into(),
                to: refused.to.into(),
            });
            return answer;
        }
    };
    let entry = |kind| FailureEntry {
        kind,
        task: String::new(),
        next_attempt: 0,
        delay_millis: 0,
        role: None,
    };
    answer.entries = outcome
        .events
        .into_iter()
        .map(|event| match event {
            failure::Event::RetryScheduled {
                next_attempt,
                delay_millis,
            } => FailureEntry {
                next_attempt,
                delay_millis,
                ..entry(FailureEntryKind::RetryScheduled)
            },
            failure::Event::HumanDecisionRequired => entry(FailureEntryKind::HumanDecisionRequired),
            failure::Event::TaskEscalated { role } => FailureEntry {
                role,
                ..entry(FailureEntryKind::TaskEscalated)
            },
            failure::Event::TaskFailed => entry(FailureEntryKind::TaskFailed),
            failure::Event::WorkflowFailed => entry(FailureEntryKind::WorkflowFailed),
            failure::Event::TaskCancelled { task } => FailureEntry {
                task,
                ..entry(FailureEntryKind::TaskCancelled)
            },
        })
        .collect();
    match outcome.decision {
        failure::Decision::Retry { .. } => answer.decision = FailureDecisionKind::Retry,
        failure::Decision::RequireHumanDecision => {
            answer.decision = FailureDecisionKind::RequireHumanDecision;
        }
        failure::Decision::Reassign { role } => {
            answer.decision = FailureDecisionKind::Reassign;
            answer.reassign_role = Some(role);
        }
        failure::Decision::FailWorkflow => answer.decision = FailureDecisionKind::FailWorkflow,
    }
    answer.task_status = outcome.task_status.into();
    answer.attempt = outcome.attempt;
    answer.retry_not_before = outcome.retry_not_before;
    answer.keep_failure_context = outcome.keep_failure_context;
    answer.run_status = outcome.run_status.map(Into::into);
    answer.cancelled = outcome.cancelled;
    answer
}

/// `TaskRunTransitions.canTransition`: may a task move from `from` to `to`.
#[uniffi::export]
pub fn task_transition_allowed(from: TaskRunStatusKind, to: TaskRunStatusKind) -> bool {
    transitions::can_transition(from.into(), to.into())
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

/// One UI event of a run, as the journal keeps it (`aive_core::workflow::ui_journal::UiRecord`).
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct UiRecordView {
    /// Its number among the run's UI records, from 0.
    pub seq: u64,
    /// The run journal position it was written at.
    pub tick: u64,
    /// What happened, in the emitter's words.
    pub kind: String,
    /// The emitter's payload, a JSON object as text.
    pub payload: String,
    /// Where in the world, x.
    pub x: f64,
    /// Where in the world, y.
    pub y: f64,
}

fn ui_error(e: ui_journal::UiJournalError) -> FfiError {
    FfiError::Run {
        reason: e.to_string(),
    }
}

/// The canonical text of a UI record, checked: the text the event store keeps and the chain hashes. Refused (nothing is
/// written) for a bad kind, a payload that is not a JSON object, or a position that is not finite. Pure.
#[uniffi::export]
pub fn encode_ui_record(record: UiRecordView) -> Result<String, FfiError> {
    ui_journal::encode(&ui_journal::UiRecord {
        seq: record.seq,
        tick: record.tick,
        kind: record.kind,
        payload: record.payload,
        x: record.x,
        y: record.y,
    })
    .map_err(ui_error)
}

/// The record a canonical text stands for. Pure.
#[uniffi::export]
pub fn decode_ui_record(text: String) -> Result<UiRecordView, FfiError> {
    let r = ui_journal::decode(&text).map_err(ui_error)?;
    Ok(UiRecordView {
        seq: r.seq,
        tick: r.tick,
        kind: r.kind,
        payload: r.payload,
        x: r.x,
        y: r.y,
    })
}

/// The facts of one run event a replay reads (`aive_core::workflow::timeline::ReplayEvent`).
#[derive(Clone, Debug, Default, PartialEq, Eq, uniffi::Record)]
pub struct ReplayEventView {
    /// The kind, as Kotlin names its `WorkflowEvent`.
    pub kind: String,
    /// The task, empty for the run.
    pub task: String,
    /// `AgentAssigned`: the role.
    pub role: String,
    /// `TaskStarted`: the attempt; `RetryScheduled`: the next attempt.
    pub attempt: u32,
    /// `ArtifactCreated`: the artifact id.
    pub artifact: String,
    /// The reason a failure, escalation, failed check or retry carries.
    pub reason: String,
    /// `ProviderUsageRecorded`: input plus output tokens.
    pub tokens: u64,
    /// `ProviderUsageRecorded`: the memory addresses the request carried.
    pub memory: Vec<String>,
}

/// Where a task stands in a replay.
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum ReplayTaskStatus {
    /// Named but not ready.
    Pending,
    /// Ready to start.
    Ready,
    /// A session works on it.
    Running,
    /// Waiting for a retry.
    Retrying,
    /// Waiting for a person.
    AwaitingHuman,
    /// Done.
    Completed,
    /// Failed for good.
    Failed,
    /// Cancelled.
    Cancelled,
}

/// Where the run stands in a replay.
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum ReplayRunStatus {
    /// No end event yet.
    Running,
    /// Completed.
    Completed,
    /// Failed.
    Failed,
    /// Cancelled.
    Cancelled,
}

/// One task of a replayed run.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct ReplayTaskView {
    /// The task id.
    pub task: String,
    /// Its status at the tick.
    pub status: ReplayTaskStatus,
    /// The attempt last started or scheduled.
    pub attempt: u32,
    /// The role last assigned, empty for none.
    pub role: String,
    /// Artifact ids made, in order.
    pub artifacts: Vec<String>,
    /// The last reason written for it.
    pub reason: String,
    /// Tokens its usage reports summed.
    pub tokens: u64,
}

/// A run at a tick (`aive_core::workflow::timeline::ReplayState`).
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct ReplayStateView {
    /// How many events were applied.
    pub tick: u64,
    /// The run's status.
    pub run: ReplayRunStatus,
    /// The run's failure reason, empty for none.
    pub run_reason: String,
    /// The tasks, by id.
    pub tasks: Vec<ReplayTaskView>,
    /// Tokens spent so far.
    pub tokens: u64,
    /// The memory addresses delivered so far, sorted and unique.
    pub memory: Vec<String>,
    /// The UI records written at or before the tick, in order.
    pub ui: Vec<UiRecordView>,
}

/// The run's state at `tick`, rebuilt from its journal alone: the first `tick` events folded and the UI records written at
/// or before it. A tick past the end is the end. Refused when the UI records are not numbered from 0 without gaps in journal
/// order. Pure.
#[uniffi::export]
pub fn replay_run_at(
    events: Vec<ReplayEventView>,
    ui: Vec<UiRecordView>,
    tick: u64,
) -> Result<ReplayStateView, FfiError> {
    let events: Vec<timeline::ReplayEvent> = events.into_iter().map(replay_event).collect();
    let journal = ui_journal::UiJournal::from_records(
        ui.into_iter()
            .map(|r| ui_journal::UiRecord {
                seq: r.seq,
                tick: r.tick,
                kind: r.kind,
                payload: r.payload,
                x: r.x,
                y: r.y,
            })
            .collect(),
    )
    .map_err(ui_error)?;
    let s = timeline::replay_at(&events, journal.records(), tick);
    Ok(ReplayStateView {
        tick: s.tick,
        run: match s.run {
            timeline::RunStatus::Running => ReplayRunStatus::Running,
            timeline::RunStatus::Completed => ReplayRunStatus::Completed,
            timeline::RunStatus::Failed => ReplayRunStatus::Failed,
            timeline::RunStatus::Cancelled => ReplayRunStatus::Cancelled,
        },
        run_reason: s.run_reason,
        tasks: s
            .tasks
            .into_iter()
            .map(|(task, t)| ReplayTaskView {
                task,
                status: match t.status {
                    timeline::TaskStatus::Pending => ReplayTaskStatus::Pending,
                    timeline::TaskStatus::Ready => ReplayTaskStatus::Ready,
                    timeline::TaskStatus::Running => ReplayTaskStatus::Running,
                    timeline::TaskStatus::Retrying => ReplayTaskStatus::Retrying,
                    timeline::TaskStatus::AwaitingHuman => ReplayTaskStatus::AwaitingHuman,
                    timeline::TaskStatus::Completed => ReplayTaskStatus::Completed,
                    timeline::TaskStatus::Failed => ReplayTaskStatus::Failed,
                    timeline::TaskStatus::Cancelled => ReplayTaskStatus::Cancelled,
                },
                attempt: t.attempt,
                role: t.role,
                artifacts: t.artifacts,
                reason: t.reason,
                tokens: t.tokens,
            })
            .collect(),
        tokens: s.tokens,
        memory: s.memory.into_iter().collect(),
        ui: s
            .ui
            .into_iter()
            .map(|r| UiRecordView {
                seq: r.seq,
                tick: r.tick,
                kind: r.kind,
                payload: r.payload,
                x: r.x,
                y: r.y,
            })
            .collect(),
    })
}

fn replay_event(e: ReplayEventView) -> timeline::ReplayEvent {
    timeline::ReplayEvent {
        kind: e.kind,
        task: e.task,
        role: e.role,
        attempt: e.attempt,
        artifact: e.artifact,
        reason: e.reason,
        tokens: e.tokens,
        memory: e.memory,
    }
}

/// The activity of a run's journal in `buckets` equal slices (events plus thousands of tokens), for the scrubber's histogram.
#[uniffi::export]
pub fn run_activity(events: Vec<ReplayEventView>, buckets: u32) -> Vec<u64> {
    let events: Vec<timeline::ReplayEvent> = events.into_iter().map(replay_event).collect();
    timeline::activity(&events, buckets as usize)
}

/// A new token budget for one role in a fork.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct ForkRoleBudget {
    /// The role id.
    pub role: String,
    /// Its budget in tokens.
    pub tokens: u64,
}

/// Whether a fork of a run is well formed (`aive_core::workflow::fork::check`): `journal_len` is the parent's run events,
/// `tick` where it branches, the rest what changes. Refused with the reason in the keeper's words. Pure.
#[uniffi::export]
pub fn check_fork(
    journal_len: u64,
    tick: u64,
    role_budgets: Vec<ForkRoleBudget>,
    step_allowance: Option<u64>,
    objective: Option<String>,
) -> Result<(), FfiError> {
    let constraints = fork::ForkConstraints {
        role_budgets: role_budgets
            .into_iter()
            .map(|b| (b.role, b.tokens))
            .collect(),
        step_allowance,
        objective,
    };
    fork::check(&constraints, tick, journal_len).map_err(|e| FfiError::Run {
        reason: e.to_string(),
    })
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

    #[test]
    fn a_failure_crosses_as_one_call_and_comes_back_with_its_journal() {
        let task = |id: &str, deps: &[&str], status| FailureWaiterFacts {
            id: id.into(),
            depends_on: deps.iter().map(|d| (*d).to_owned()).collect(),
            status: Some(status),
            condition_always: true,
        };
        let facts = FailureFacts {
            task: FailingTaskFacts {
                id: "a".into(),
                run_id: "run-a".into(),
                status: TaskRunStatusKind::Running,
                attempt: 2,
                failed_providers: 0,
                held_attempts: 0,
            },
            policy: FailurePolicyFacts {
                max_attempts: 2,
                retry_on: vec![FailureReasonKind::ProviderFailure],
                include_failure_context: true,
                escalation: EscalationKind::FailWorkflow,
                reassign_role: None,
                optional: false,
            },
            reason: FailureReasonKind::ProviderFailure,
            allow_retry: true,
            allow_reassign: true,
            now_epoch_millis: 5,
            retry_base_millis: None,
            retry_max_millis: None,
            tasks: vec![
                task("a", &[], TaskRunStatusKind::Running),
                task("b", &["a"], TaskRunStatusKind::Blocked),
            ],
        };
        let answer = handle_task_failure(facts.clone());
        assert_eq!(answer.decision, FailureDecisionKind::FailWorkflow);
        assert_eq!(answer.run_status, Some(WorkflowRunStatusKind::Failed));
        assert_eq!(answer.cancelled, ["b"]);
        let kinds: Vec<_> = answer.entries.iter().map(|e| e.kind).collect();
        assert_eq!(
            kinds,
            [
                FailureEntryKind::TaskFailed,
                FailureEntryKind::WorkflowFailed,
                FailureEntryKind::TaskCancelled
            ]
        );
        assert_eq!(answer.entries[2].task, "b");

        let mut stuck = facts;
        stuck.task.status = TaskRunStatusKind::Blocked;
        stuck.policy.retry_on.clear();
        stuck.policy.escalation = EscalationKind::RequireHumanDecision;
        let refused = handle_task_failure(stuck).refusal.expect("refused");
        assert_eq!(refused.from, TaskRunStatusKind::Blocked);
        assert_eq!(refused.to, TaskRunStatusKind::Escalated);
    }

    #[test]
    fn the_transition_table_crosses() {
        assert!(task_transition_allowed(
            TaskRunStatusKind::Running,
            TaskRunStatusKind::Retrying
        ));
        assert!(!task_transition_allowed(
            TaskRunStatusKind::Completed,
            TaskRunStatusKind::Running
        ));
    }

    #[test]
    fn a_ui_record_crosses_and_comes_back_and_a_bad_one_is_refused() {
        let view = UiRecordView {
            seq: 0,
            tick: 4,
            kind: "card.shown".into(),
            payload: r#"{"id":"c1"}"#.into(),
            x: 1.0,
            y: 2.0,
        };
        let text = encode_ui_record(view.clone()).unwrap();
        assert_eq!(decode_ui_record(text).unwrap(), view);
        let bad = UiRecordView {
            kind: "Bad Kind".into(),
            ..view
        };
        assert!(matches!(encode_ui_record(bad), Err(FfiError::Run { .. })));
    }

    #[test]
    fn a_run_replays_across_the_boundary() {
        let ev = |kind: &str, task: &str| ReplayEventView {
            kind: kind.into(),
            task: task.into(),
            ..ReplayEventView::default()
        };
        let events = vec![ev("TaskBecameReady", "a"), ev("TaskCompleted", "a")];
        let ui = vec![UiRecordView {
            seq: 0,
            tick: 1,
            kind: "card.shown".into(),
            payload: "{}".into(),
            x: 0.0,
            y: 0.0,
        }];
        let mid = replay_run_at(events.clone(), ui.clone(), 1).unwrap();
        assert_eq!(mid.tasks[0].status, ReplayTaskStatus::Ready);
        assert_eq!(mid.ui.len(), 1);
        let end = replay_run_at(events.clone(), ui, 9).unwrap();
        assert_eq!(end.tasks[0].status, ReplayTaskStatus::Completed);
        let gap = UiRecordView {
            seq: 3,
            tick: 0,
            kind: "k".into(),
            payload: "{}".into(),
            x: 0.0,
            y: 0.0,
        };
        assert!(replay_run_at(events.clone(), vec![gap], 0).is_err());
        assert_eq!(run_activity(events, 2), vec![1, 1]);
    }

    #[test]
    fn a_fork_is_checked_across_the_boundary() {
        assert!(check_fork(5, 3, Vec::new(), None, Some("new aim".into())).is_ok());
        let err = check_fork(5, 9, Vec::new(), Some(10), None).unwrap_err();
        assert!(err.to_string().contains("past the end"));
        assert!(check_fork(5, 1, Vec::new(), None, None).is_err());
    }
}
