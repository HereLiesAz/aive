# Workflow composition

A role is the smallest valid workflow: one role, one task, one output contract. A workflow is a directed graph of tasks. Any role's task or workflow node can be replaced by another workflow, recursively. Installed, built-in and user-made roles and workflows all use the same machinery (`WorkflowComposer`, `WorkflowCompositionService`).

**What the world offers.** A nested node runs wherever a definition holds one. Swarm › Orchestrate starts any workflow in the library, and **Edit a copy** changes a copy's creatures and strands ([the keeper's decisions](../Keepers-Room.md)). Nesting, inlining and expanding a role are engine functions; no control in the world calls them.

## Libraries

Installing an Azphalt workflow publishes its definitions to the workflow library, its roles to the shared role repository, and its exported fragments beside them. Installing a role package publishes the same kind of role. After an install, the runtime's role registry must be refreshed before the role is dispatched, without restarting the app.

Role IDs are global. Two packages may use the same ID only when the definitions are equivalent; a conflicting one is refused, not overwritten. A run's generated workflow is not listed as an installed one.

## Role as workflow

`WorkflowComposer.roleAsWorkflow()` materializes any role as a one-node `WorkflowDefinition` using `TaskExecutor.RoleAgent`. It can be used anywhere another workflow can, and expanded later.

## Nested

`WorkflowComposer.nest()` adds a child workflow as a single `TaskExecutor.NestedWorkflow` node.

Use nesting when the child should keep its own run, lifecycle and artifacts. A nested workflow may contain others.

### Running a nested node

`ApplicationRuntime` registers `WorkflowRunNestedWorkflowClient` through `NestedWorkflowExecutorIntegration` on every platform. A nested node:

- starts a child `WorkflowRun` of the referenced definition, in the node's `projectId` when set and otherwise in the parent's project. The child uses the stored definition as it is, the parent run's role snapshot and its memory lineage;
- stores the child run ID as the task run's `externalRunId`. The ID is derived from the parent task run and attempt (`nested-d<depth>-<taskRunId>-a<attempt>`), so a repeated dispatch or a reconcile after restart reattaches to the same child run and never starts a duplicate;
- advances the child one cycle on each parent reconcile, through a coordinator owned by that child, and reports the fraction of child tasks done as progress;
- follows the parent's pause, and a spend stop or a Hall Monitor freeze reaches both;
- completes when the child completes and fails when the child fails or is cancelled. The parent task's own retry and escalation policy then applies;
- is cancelled with its parent. Cancelling the parent run cancels the child run through its own coordinator. That cancels the child's provider sessions, its external runs and its own nested children, recursively. A child that has already finished is left as it is.

Safeguards:

- **Depth limit.** A child deeper than `WorkflowRunNestedWorkflowClient.DEFAULT_MAX_DEPTH` (4) is refused.
- **Cycle refusal.** Before starting, the client walks the nesting graph from the child definition, including nodes wrapped in `TaskExecutor.Distributed`. It refuses the start if the graph reaches the parent definition or contains any cycle. Every ancestor reaches the parent through nesting, so this also covers cycles through ancestors further up.
- **Approval gates.** An approval, a plan or a failure escalation waiting inside the child is never decided automatically. The parent node stays `Running` and names what waits. Deciding on the node makes the decision in the child, or the grandchild, that waits (`approvePendingHumanApproval`, `decidePending`).

Refusals are not retried. Child artifacts stay on the child run and are not copied to the parent task.

## Inline

`WorkflowComposer.inline()` expands a child definition into the parent graph.

Inline composition:

- namespaces child task ids;
- remaps internal dependencies and branch conditions;
- connects selected parent predecessors to child entry points;
- connects child exit points to selected parent successors;
- optionally remaps child roles to any other installed roles.

Use it for one editable graph, for swapping roles across the two workflows, or for direct control of the dependencies between them.

## Expanding a role

`WorkflowComposer.expandRoleTask()` replaces one role-agent node with a workflow.

The operation preserves:

- prerequisites of the original role node;
- the original node's branch condition;
- downstream dependency edges;
- downstream branch-condition references when the replacement has one unambiguous exit.

For example,

~~~text
Intake -> Researcher -> Publish
~~~

can become

~~~text
Intake -> [Collect -> Corroborate -> Adversarial Review] -> Publish
~~~

without changing the surrounding workflow's contract.

## Dispatch

Parallel agent sessions are created as one batch. The engine writes no session handle into the run until the whole batch succeeds. If one fails or the batch is cancelled, every session that already returned a handle is cancelled before the failure escapes. The gateway also cancels a provider run that started but failed before its handle came back.

## What a composition surface must do

There is none in the world. `AzphaltCompositionLibrary` already lists installed workflows, exported fragments and every role as a one-node workflow, and has no caller outside its tests. A surface built on it must:

- keep installed workflows apart from run history;
- add a workflow nested or inline, and let any role be replaced or expanded;
- namespace inline additions and show collisions before they are saved;
- validate the graph before it is saved or started;
- keep showing which package each part came from.
