//! `WorkflowGraphValidator.validate` (`shared/.../workflow/WorkflowGraphValidator.kt`): the structural checks
//! on a workflow definition, in Kotlin's order, with Kotlin's errors.
//!
//! The policy decisions the Kotlin validator asks the policy decision point are reduced to facts the caller
//! derives (see [`TaskNode`]) because each is a closed rule over them:
//!
//! - A step that declares an effect is refused when it has no plan gate and no unconditional approval ancestor
//!   (`decideStepEffect` is `RequireApproval` only when the approval evidence is `None`).
//! - A chat-post step is refused when it has no unconditional approval ancestor.
//! - A mutating repository operation is refused when it has no unconditional approval ancestor (the decision is
//!   `Deny` for evidence `None`, `RequireApproval` for `Declared`, which is not an error).

use std::collections::{HashMap, HashSet};

/// What a task's condition waits on besides its dependencies.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Condition {
    /// Runs when everything it depends on completed.
    Always,
    /// Runs once the named task reached any terminal state.
    OnAnyOutcome(String),
    /// Runs once the named task failed, escalated or was cancelled.
    OnFailure(String),
}

impl Condition {
    /// The task this condition names, a scheduling edge of its own.
    pub fn target(&self) -> Option<&str> {
        match self {
            Self::Always => None,
            Self::OnAnyOutcome(t) | Self::OnFailure(t) => Some(t),
        }
    }
}

/// What a task's executor is, for the approval rules (after Kotlin's `withoutPlacement`).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum PlacedWork {
    /// Anything the approval rules do not name.
    Other,
    /// A repository operation that mutates.
    RepositoryMutation,
    /// "Post to my chat".
    ChatPost,
}

/// One input a step takes: its port and the task it is bound to (`@task.port`), or `None` for a literal.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct InputBinding {
    /// The input's name.
    pub port: String,
    /// The task whose output it takes.
    pub from_task: Option<String>,
}

/// The facts about one task the validator reads.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct TaskNode {
    /// `TaskDefinition.id`.
    pub id: String,
    /// `TaskDefinition.dependsOn`, in its (insertion) order, without repeats.
    pub depends_on: Vec<String>,
    /// `TaskDefinition.condition`.
    pub condition: Condition,
    /// `executor != null || roleId != null`.
    pub has_executor_or_role: bool,
    /// `executor is TaskExecutor.HumanApproval` (no placement unwrapped: a placed approval is not one).
    pub human_approval: bool,
    /// `isEffectfulStep()`.
    pub effectful: bool,
    /// `hasPlanGate()`.
    pub plan_gate: bool,
    /// What the executor is once its placement is unwrapped.
    pub placed: PlacedWork,
    /// `contract.inputs`, in order; empty without a contract.
    pub inputs: Vec<InputBinding>,
}

/// A problem found in a definition (Kotlin `WorkflowValidationError`).
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum GraphError {
    /// Two tasks share an id.
    DuplicateTaskId(String),
    /// `task` depends on `missing`, which is not in the workflow.
    MissingDependency {
        /// The task.
        task: String,
        /// The id it depends on.
        missing: String,
    },
    /// `task`'s condition names `missing`, which is not in the workflow.
    MissingConditionTarget {
        /// The task.
        task: String,
        /// The id its condition names.
        missing: String,
    },
    /// No executor and no role.
    MissingExecutor(String),
    /// A repository mutation with no unconditional approval before it.
    MissingRepositoryMutationApproval(String),
    /// A step that changes something with no approval.
    MissingStepApproval(String),
    /// An input bound to a step the task does not wait for.
    UnboundContractInput {
        /// The task.
        task: String,
        /// The input.
        port: String,
    },
    /// A task that lists itself as a dependency.
    SelfDependency(String),
    /// Tasks that can never all complete, in the order the depth-first search met them.
    Cycle(Vec<String>),
}

/// Validates a definition's tasks. Same errors, same order as Kotlin's `WorkflowGraphValidator.validate`.
pub fn validate(tasks: &[TaskNode]) -> Vec<GraphError> {
    let mut errors = Vec::new();

    // `groupBy` then the keys with more than one task, in first-appearance order.
    let mut counts: HashMap<&str, usize> = HashMap::new();
    for task in tasks {
        *counts.entry(task.id.as_str()).or_insert(0) += 1;
    }
    let mut reported: HashSet<&str> = HashSet::new();
    for task in tasks {
        if counts[task.id.as_str()] > 1 && reported.insert(task.id.as_str()) {
            errors.push(GraphError::DuplicateTaskId(task.id.clone()));
        }
    }

    // `associateBy`: the last task with an id wins.
    let by_id: HashMap<&str, &TaskNode> = tasks.iter().map(|t| (t.id.as_str(), t)).collect();

    let gated = gated_by_approval(&by_id);

    for task in tasks {
        if !task.has_executor_or_role {
            errors.push(GraphError::MissingExecutor(task.id.clone()));
        }
        for dependency in &task.depends_on {
            if dependency == &task.id {
                errors.push(GraphError::SelfDependency(task.id.clone()));
            } else if !counts.contains_key(dependency.as_str()) {
                errors.push(GraphError::MissingDependency {
                    task: task.id.clone(),
                    missing: dependency.clone(),
                });
            }
        }
        if let Some(target) = task.condition.target() {
            if !counts.contains_key(target) {
                errors.push(GraphError::MissingConditionTarget {
                    task: task.id.clone(),
                    missing: target.to_owned(),
                });
            }
        }
        for input in &task.inputs {
            if let Some(from) = &input.from_task {
                if !task.depends_on.contains(from) {
                    errors.push(GraphError::UnboundContractInput {
                        task: task.id.clone(),
                        port: input.port.clone(),
                    });
                }
            }
        }
        let ancestor = gated.contains(task.id.as_str());
        if task.effectful && !task.plan_gate && !ancestor {
            errors.push(GraphError::MissingStepApproval(task.id.clone()));
        }
        if task.placed == PlacedWork::ChatPost && !ancestor {
            errors.push(GraphError::MissingStepApproval(task.id.clone()));
        }
        if task.placed == PlacedWork::RepositoryMutation && !ancestor {
            errors.push(GraphError::MissingRepositoryMutationApproval(
                task.id.clone(),
            ));
        }
    }

    if errors
        .iter()
        .any(|e| matches!(e, GraphError::DuplicateTaskId(_)))
    {
        return errors;
    }

    let cycle = cycle_nodes(tasks);
    if !cycle.is_empty() {
        errors.push(GraphError::Cycle(cycle));
    }
    errors
}

/// The ids of tasks with a gate upstream of them through `dependsOn`: a task is gated when it can reach, going
/// upstream, a task that depends directly on a gate (`is_gate` says which dependencies are). Kotlin searches
/// upstream from each task it asks about; this answers for every task at once, from the gates outward, so a long
/// chain costs one pass. `by_id` holds each task's `dependsOn`; a dependency that is not in it is ignored.
pub(crate) fn gated_by<'a>(
    by_id: &HashMap<&'a str, &'a [String]>,
    is_gate: impl Fn(&str) -> bool,
) -> HashSet<&'a str> {
    let mut downstream: HashMap<&str, Vec<&str>> = HashMap::new();
    let mut frontier: Vec<&str> = Vec::new();
    for (&id, depends_on) in by_id {
        let mut direct = false;
        for dependency in depends_on.iter() {
            if !by_id.contains_key(dependency.as_str()) {
                continue;
            }
            direct |= is_gate(dependency);
            downstream.entry(dependency.as_str()).or_default().push(id);
        }
        if direct {
            frontier.push(id);
        }
    }
    let mut gated: HashSet<&str> = frontier.iter().copied().collect();
    while let Some(id) = frontier.pop() {
        for &below in downstream.get(id).into_iter().flatten() {
            if gated.insert(below) {
                frontier.push(below);
            }
        }
    }
    gated
}

/// The ids of tasks with an unconditional human-approval task upstream (a conditional approval can be skipped at
/// run time, so only an `Always` one gates).
fn gated_by_approval(by_id: &HashMap<&str, &TaskNode>) -> HashSet<String> {
    let deps: HashMap<&str, &[String]> = by_id
        .iter()
        .map(|(&id, task)| (id, task.depends_on.as_slice()))
        .collect();
    gated_by(&deps, |id| {
        by_id
            .get(id)
            .is_some_and(|t| t.human_approval && t.condition == Condition::Always)
    })
    .into_iter()
    .map(str::to_owned)
    .collect()
}

/// `detectCycleNodes`: the tasks on cycles of the graph made of `dependsOn` and condition edges, in the order
/// Kotlin's depth-first search records them.
fn cycle_nodes(tasks: &[TaskNode]) -> Vec<String> {
    let mut index: HashMap<&str, usize> = HashMap::new();
    let mut edges: Vec<Vec<usize>> = Vec::with_capacity(tasks.len());
    for (i, task) in tasks.iter().enumerate() {
        index.insert(task.id.as_str(), i);
    }
    for task in tasks {
        let mut out: Vec<usize> = Vec::new();
        let named = task
            .depends_on
            .iter()
            .map(String::as_str)
            .chain(task.condition.target());
        for name in named {
            // `.distinct()` then `.filter { it in dependencies }`.
            if let Some(&i) = index.get(name) {
                if !out.contains(&i) {
                    out.push(i);
                }
            }
        }
        edges.push(out);
    }

    let mut dfs = Dfs {
        visiting: vec![false; tasks.len()],
        visited: vec![false; tasks.len()],
        path: Vec::new(),
        found: Vec::new(),
        in_found: vec![false; tasks.len()],
    };
    for root in 0..tasks.len() {
        dfs.enter(root);
        while let Some(&(node, next)) = dfs.path.last() {
            if let Some(&child) = edges[node].get(next) {
                if let Some(frame) = dfs.path.last_mut() {
                    frame.1 += 1;
                }
                dfs.enter(child);
            } else {
                dfs.path.pop();
                dfs.visiting[node] = false;
                dfs.visited[node] = true;
            }
        }
    }
    dfs.found.into_iter().map(|i| tasks[i].id.clone()).collect()
}

/// Kotlin's recursive `visit`, with its call stack made explicit so a long chain cannot overflow ours.
struct Dfs {
    visiting: Vec<bool>,
    visited: Vec<bool>,
    /// Each task on the current path and how many of its edges are done.
    path: Vec<(usize, usize)>,
    found: Vec<usize>,
    in_found: Vec<bool>,
}

impl Dfs {
    fn record(&mut self, node: usize) {
        if !self.in_found[node] {
            self.in_found[node] = true;
            self.found.push(node);
        }
    }

    fn enter(&mut self, node: usize) {
        if self.visited[node] {
            return;
        }
        if self.visiting[node] {
            if let Some(start) = self.path.iter().position(|&(n, _)| n == node) {
                for at in start..self.path.len() {
                    self.record(self.path[at].0);
                }
            }
            self.record(node);
            return;
        }
        self.visiting[node] = true;
        self.path.push((node, 0));
    }
}
