# Moving the workflow run loop into Rust

**Status: design, with slices 0 to 7 built (slice 4 completed by pause, resume, spend lift and rewind) and slice 8 partly built (section 7; Rust built, tested and parity-checked against a Java transcription here; the Kotlin side is uncompiled until CI runs it). The rest is not built.** This is roadmap item 7(f) ([`roadmap.md`](roadmap.md), group 1). It is written from reading the Kotlin; no code was compiled or run to write it, and the crossing counts in section 2 are counted from call sites, not measured. Every default is the author's and the owner may overrule it (list at the end).

What was read: `shared/.../workflow/WorkflowEngine.kt` (all of it), `WorkflowRunFactory.kt`, `WorkflowRuntimeCoordinator.kt` (`cycle`, `cycleLocked`, the dispatch and reconcile helpers), `events/EventChain.kt`, `events/WorkflowEventSink.kt`, `persistence/RepositoryWorkflowEventSink.kt` and the event write in `SqlWorkflowPersistence.kt`, `ManagedSessionGateway.kt`, `TaskRunTransitions.kt`, the `jvmNativeMain` actuals for each kernel call, `ApplicationRuntime.kt`'s cycle driver (`startCycling`), and on the Rust side `aive-core/src/workflow/*`, `aive-ffi/src/workflow.rs`, `aive-runtime/src/runtime_loop.rs`. Related: [`RUST-MEMORY-SWITCHOVER.md`](RUST-MEMORY-SWITCHOVER.md) (the same Kotlin-oracle method, which this follows), [`RUST-RUNTIME-DESIGN.md`](RUST-RUNTIME-DESIGN.md) (the effect executor and the generation rule), [`NATIVE-LIBRARIES.md`](NATIVE-LIBRARIES.md) (what already crosses).

## 1. The problem

Kotlin's engine is not an event reducer. A `WorkflowRun` is rewritten in place by about two dozen functions, and `WorkflowEvent`s are an audit journal written beside the rewrite (`aive_core::workflow` says the same in its module comment). The kernel that has been ported is the pure part: seven small functions, each with its own FFI export, each called from inside Kotlin's loop.

| Kernel function | Rust (`aive_core::workflow`) | FFI export | Kotlin caller |
|---|---|---|---|
| dependency settling | `readiness` | `settle_task_readiness` | `WorkflowRunFactory.refreshReadiness` through `settleDependencies` |
| run status from task statuses | `status` | `derive_workflow_status` | `WorkflowEngine.reconcile`, `completeTaskInternal` |
| tasks downstream of a failure | `downstream` | `tasks_downstream_of` | `WorkflowEngine.handleFailure` |
| a cancelled run's task flags | `cancel` | `cancelled_task_flags` | `WorkflowEngine.cancelWorkflow`, `ApplicationRuntime` (preview) |
| retry wait | `backoff` | `retry_backoff_millis` | `WorkflowEngine.handleFailure` |
| graph validator | `graph` | `validate_workflow_graph` | `WorkflowRunFactory.create` and about 25 authoring sites |
| event chain fold | `chain` | `fold_event_chain` | `SqlWorkflowPersistence.eventChainStatus` |

Each call carries a whole run or definition in as flat records and a small answer out, so each crossing re-encodes state the Rust side then forgets. The decisions that make a run behave (what starts, what is retried, what is cancelled, in what order, with which event) remain Kotlin. The ports prove the rules are right; they do not yet move the loop.

The goal of 7(f) is to move the loop: Rust owns the run's scheduling state and decides every transition; Kotlin gathers what the world reported, passes it in, and does what Rust asks.

## 2. Measurement: crossings per run today

Counted from the code, for the app as wired (`ApplicationRuntime.newCoordinator`, which does not pass a `remoteComputeCoordinator`, so `reconcileRemoteCompute` returns at once). **Not run.** Slice 0 (section 7) adds a counter that confirms or corrects these.

The loop ticks once a second (`CYCLE_INTERVAL_MILLIS = 1_000`, `ApplicationRuntime.kt`), plus the extra `cycle` calls approval handling makes (`ApplicationRuntime.kt` L1291 and L1356). One cycle of a live, non-terminal, not spend-stopped run, in the order `cycleLocked` runs it:

| # | Where in `cycleLocked` | Reached through | Crossing |
|---|---|---|---|
| 1 | `engine.reconcile`, L332 | `WorkflowEngine.kt:1102` `refreshReadiness` → `WorkflowRunFactory.refreshReadiness` → `settleDependencies` | `settle_task_readiness` |
| 2 | same call | `WorkflowEngine.kt:1103` `deriveWorkflowStatus` | `derive_workflow_status` |
| 3 | `refreshAfterSystemExecution`, L363 | `engine.refreshReadiness` | `settle_task_readiness` |
| 4 | `refreshAfterSystemExecution`, L514 (after `dispatchSystemExecutors`) | same | `settle_task_readiness` |
| 5 | `engine.refreshReadiness`, L552 | same | `settle_task_readiness` |
| 6 | `engine.dispatchReadyTasks`, L556 (skipped while the keeper has paused the hive) | `WorkflowEngine.kt:271` | `settle_task_readiness` |

So **an ordinary active cycle is six crossings (five while paused), five of them the same settling over the same run.** A cycle that returns early costs fewer: a run waiting on a person with no handles and nothing ready returns at L329, before pass 1, so it costs none; a terminal run or a spend-stopped one costs none.

Event-driven crossings, added to the cycle count when they happen:

- A task that fails for good: `downstreamOf` once (`handleFailure`, L1386). A retry of a provider failure: `retryBackoffMillis` once (L1294).
- A human-approval gate resolved in `reconcileResolvedApprovalGates` (L304): `completeHumanApprovalTask` adds one settle and one derive (L885, L886).
- A cancel: `cancelledRunView` once; the run's creation or rewind: `validate_workflow_graph` once (`WorkflowRunFactory.create`, L62); a rewind adds one settle (L665).
- The journal check, on demand: `fold_event_chain` once. The write path (`SqlWorkflowPersistence.writeEvent`) uses Kotlin's `EventChain.next`, so appending an event crosses nothing.

What one crossing carries. `settleDependencies` builds, for every task of the run, a `RunTaskFacts` holding a `RunStateFacts` and a `DefinitionFacts` (with the `dependsOn` id list), plus one more record for every definition task the run has no entry for; `deriveWorkflowStatus` builds one `TaskStatusFact` per task. With N tasks that is about 3N records and N small lists per settle, and N records per derive, rebuilt from the same unchanged `WorkflowRun` each time.

Per run, with C the cycles during which the run is active and not paused:

~~~
crossings ≈ 6·C + 2 per resolved human gate + 1 per failure + 1 per retry + 3 or so fixed (validate, cancel, chain check)
facts built ≈ 5·3N·C (settle) + N·C (derive) = 16·N·C
~~~

Illustration only (a worked instance of the formula, not a measured run): a run of N = 20 tasks that is active for ten minutes (C ≈ 600) is about 3,600 crossings and about 192,000 fact records built, nearly all of them to learn that nothing changed. Nothing here says crossings are slow: `:shared:benchAiveFfi` has never been run (roadmap item 5), so the cost of one crossing is unmeasured and this document does not claim a speed-up. The case for the move is the design (one owner of run state, one deterministic machine that can be replayed, one oracle); performance is a number slice 0 measures and the criteria in section 9 hold the design to.

A second count that shapes the design but is not an FFI crossing: `engine.reconcile` makes five gateway reads per active session per cycle (`status`, `progress`, `usageReport`, `artifacts`, `keeperQuestion`). The gateway is pull-based and its methods are `suspend`.

## 3. The Kotlin run loop as it is

Two locks and one live object. `ApplicationRuntime` holds the live `(project, definition, WorkflowRuntimeState)` under `runtimeMutex` and calls `coordinator.cycle` once a second; the coordinator serialises every mutation under `cycleMutex` and begins each cycle by adopting a newer stored run (`newestOf`). `WorkflowRuntimeState` is the `WorkflowRun` plus `Map<TaskDefinitionId, ManagedSessionHandle>`. The coordinator remembers what it last persisted and writes only a changed run, project or artifact (`persist`). Events go to a `WorkflowEventSink`; in the app that is `RepositoryWorkflowEventSink`, which appends to the store (the event and its chain tip in one transaction), cues the habit recorder (`EventHabitCues`), and cues the memory layer (`MemoryRuntimeBridge.workflowEventCue`).

### 3.1 What a cycle does, in order (`WorkflowRuntimeCoordinator.cycleLocked`)

| Pass (line) | What it writes to the run | Events it appends | Outside effect |
|---|---|---|---|
| terminal or spend-stopped run (L291, L298) | nothing | | stop sessions still held |
| `reconcileResolvedApprovalGates` (L304) | resolves escalations and plan gates the keeper decided; completes human-approval tasks | `TaskFailed`, `WorkflowFailed` on a rejection | reads the gate store |
| `releaseRoleBudgetHolds` (L309) | Blocked → Ready for a role with budget again | | |
| `recoverAvailableSystemExecutors`, `reconcileRemoteCompute` (L311, L312) | un-blocks tasks whose executor integration returned; remote results | | polls the compute pool |
| `ensure*Gates` (L313, L314) | nothing on the run | gate events through `ApprovalGateCoordinator` | writes the gate store |
| `engine.reconcile` (L332) | for every handle: task status mapped from the session's, artifacts merged (and labelled, gate-verdict, contract and compiled checks applied), usage summed, keeper question, plan text, progress; then `stopRolesOverBudget`, `stopStepsOverAllowance`, `refreshReadiness`, `deriveWorkflowStatus` | `ProviderUsageRecorded`, `ArtifactCreated`, `TaskCompleted`, `VerificationFailed`, `ExternalRunCancelFailed`, `WorkflowCompleted`, `WorkflowCancelled`, `PolicyDecisionRecorded` | five gateway reads per handle; may cancel sessions |
| `reconcileSystemExecutors` (L340) | statuses and artifacts of scripts, tests, deployments, repository operations | | `integration.reconcile` |
| `DeadlineReducer.reduce`, `stopForDeadlines` (L343 to L352) | clocks, `timedOutAttempts`, hard stops | | cancels sessions |
| `refreshAfterSystemExecution` (L363) | readiness; whole-run Cancelled or Completed | `WorkflowCancelled`, `WorkflowCompleted` | |
| per newly failed task (L369 to L457) | `escalateTimedOut`; or `handleFailure` (retry, escalate, reassign, fail the run and cancel what waited); or `failOver` to another provider | `RetryScheduled`, `TaskEscalated`, `HumanDecisionRequired`, `TaskFailed`, `TaskCancelled`, `WorkflowFailed` | `adviseFailover`; writes an escalation gate |
| `holdTaintedPrivilegedTasks`, AwaitingHuman (L464 to L472) | holds a privileged task fed by tainted context; run status | | gate |
| `settleDroppedHandles`, `spendCapTrip` (L489, L492) | usage from dropped sessions; the run's spend pause | | `release`, cancel sessions |
| `dispatchRemoteCompute`, `blockUnavailableSystemExecutors` (L498, L499) | executor placement and holds | | the compute pool |
| `persist` (L503) | | | writes the run |
| `dispatchSystemExecutors` (L506), `refreshAfterSystemExecution`, failure handling (L514 to L543) | statuses of system executors started this cycle, `externalRunId` | `HumanDecisionRequired`, `TaskFailed` and the failure events above | `integration.dispatch` |
| `engine.refreshReadiness` (L552), `holdTaintedPrivilegedTasks` (L553) | readiness | policy decisions | |
| `engine.dispatchReadyTasks` (L556) | see 3.2 | `AgentAssigned`, `ExecutorAssigned`, `TaskStarted`, `HumanDecisionRequired`, failure events | sessions created |
| `persistWhatStarted` (L578) | | | writes the run, under `NonCancellable` when sessions started |

### 3.2 Dispatch, the one place effects and state are interleaved (`WorkflowEngine.dispatchReadyTasks`)

Phase 1 is synchronous over the Ready (and due Retrying) tasks, in the run's order, until the run's `maxConcurrentTasks` is used: resolve the acting role (the Antagonist may act for a role it took over), fail a task whose role is missing or disabled, park it Blocked when its role's token budget is spent, ask the spend guard, reserve the in-flight estimate of the role's running tasks so parallel starts cannot together overrun a budget, ask the habit-replay planner, build a `ProviderSelectionRequest`, ask the gateway `resolveProvider`, check the per-provider limit, build the provider request (prompt context, role surfaces, corrective context), and either queue a start or queue a plan draft (a task at a plan gate). Human-approval tasks go AwaitingApproval at once. Plan drafts then run together, at most four at a time (`MAX_CONCURRENT_PLAN_DRAFTS`); a draft either holds the task at the gate with the plan text, or fails it, or (a provider that plans inside its own run) is queued to start.

Phase 2 creates the sessions concurrently. A refusal (`ManagedSessionFailure`) is kept aside as that task's failure; any other throw cancels every session already created and rethrows, so no session exists that the run does not know.

Phase 3 applies, one at a time: the handle is recorded, the task moves to Running (or Planning), `AgentAssigned`, `ExecutorAssigned` and `TaskStarted` are appended, then each refused start goes through `failTaskBeforeStart` (provider failover first, then the failure policy). A throw in this phase also cancels every created session.

### 3.3 What also mutates a `WorkflowRun` outside the cycle

| Where | What |
|---|---|
| `WorkflowRuntimeCoordinator.cancel` (L685), `rewind` (L614) | `engine.cancelWorkflow` (the `cancelledRunView` rule plus `TaskCancelled` and `WorkflowCancelled`); a rewind builds a fresh run with `WorkflowRunFactory.create` and copies the untouched tasks across |
| `ApplicationRuntime` keeper commands (pause, resume, spend lift `liftSpendPause`, approve, answer, retry, `completeHumanApprovalTask` at L1394) | `keeperPause`, `globalPause`, `spendPause`, task states |
| `WorkflowApprovalService`, `ApprovalGateCoordinator` | gate decisions (the run changes on the next cycle through `reconcileResolvedApprovalGates`) |
| `RunAmend`, `LiveDefinitionEdit`, `TaskRerunPlanner`, `HabitLiveFiring`, `OrchestrationRepairActions`, `WorkflowRunNestedWorkflowClient` | add, edit or restart tasks of a run, or create one |
| `queen/AntagonistReview`, `queen/AntagonistTakeover`, `ApplicationRuntimeAntagonist`, `HallMonitorGovernanceService` | `antagonistAttack`, `antagonistReviews`, `takeover`, resume after reviews |
| `distributed/*` | a run made on a worker |

### 3.4 What a rewrite must keep (invariants read out of the code)

1. Every task status change is checked against `TaskRunTransitions`; an illegal one throws.
2. A run that did not change is returned as the same instance (`reconcile` L1115, `refreshReadiness` L239), so an idle run is not rewritten each second.
3. A failed task's dependants are released only after the failure policy has decided (`undecidedFailures`).
4. Sessions are created before the run records them; a throw in between cancels them. A refused start is that task's failure, not the batch's.
5. A step that declares an effect is never dispatched twice after a restart with no confirmed outcome (`escalateOutcomeUncertain`).
6. A role's budget counts in-flight estimates; a step's allowance stops it without a retry; a spend cap starts nothing further in the pass that finds it.
7. A hard-stopped or cancelled session's last usage still counts (`stopSession` under `NonCancellable`).
8. Events are appended where the decision is made, in decision order, before the run is persisted.
9. An attempt that did not pass never overwrites the artifacts of one that did.

## 4. Target design

### 4.1 Shape

One state machine per run, in `aive-core` (pure, no async, no clock, no I/O; the same rule as the rest of that crate). It is fed **inputs** and answers with **events** (the journal), **deltas** (what changed on each task and on the run) and **effects** (what the outside world is asked to do). It never calls out. It is not the creature `State` of `aive_core::sim`; it is a second machine with the same shape (inputs in, effects out, replayable).

~~~
 Kotlin                                        Rust (aive-core::workflow::run)
 ------                                        --------------------------------
 gather what the world reported  ── StepInput ─▶  RunMachine::step(inputs, now)
   (gateway reads, executor polls,                   advance every task and the run
    keeper commands, gate decisions)                 to a fixed point, no I/O
 apply  ◀── StepOutput { events, deltas, effects, next_wake }
   append events to the sink (in order)
   merge deltas into WorkflowRun, persist if changed
   run effects (start / cancel / draft / dispatch ...)
 effect results ──────────────── next StepInput ──▶ (same or next cycle)
~~~

The machine is a uniffi object (`NativeRunMachine`, one per live run, `Arc` held by Kotlin). Its surface is four calls: `open(definition, run)`, `step(inputs)`, `snapshot()`, `close()`. A cycle is **one `step` call** with everything the cycle gathered; an effect whose result is needed in the same cycle (a provider resolved, a session created) is answered by a second `step`, bounded (default three steps per cycle, then the rest waits for the next tick), so a dispatch cycle is two or three crossings, not six, and an idle one is one.

### 4.2 Callbacks or a command stream: a command stream

Effects come **back as data**, not as callbacks into Kotlin. Reasons: the gateway, executors and persistence are `suspend` Kotlin, and a uniffi foreign trait is called synchronously from Rust, so a callback would have to block a Rust thread on a coroutine; a machine that calls out cannot be replayed from its inputs; and a pure `step` is the thing the oracle comparison needs. (`HabitRefProposer`, a foreign trait, is the one callback the memory slices use; none of the calls the run loop needs is synchronous in Kotlin.) Effects are tagged with the task and its **attempt**; results come back as inputs carrying the same tag. A result for an attempt the machine has moved past is dropped and counted, the generation rule of [`RUST-RUNTIME-DESIGN.md`](RUST-RUNTIME-DESIGN.md) section 2, which today is only implied by the `handles` map.

### 4.3 Inputs (sketch, not built)

| Input | Carries | Replaces |
|---|---|---|
| `Tick { now }` | the clock | the 1 Hz `cycle` entry; the machine never reads a clock |
| `SessionObserved { task, attempt, status, progress, usage, artifacts, question, verdicts }` | what the five gateway reads returned, plus Kotlin's verdicts on the output (see 4.6) | the body of `reconcile`'s per-handle loop |
| `ProviderResolved`, `FailoverAdvised` | the gateway's answer to an ask | `resolveProvider`, `adviseFailover` |
| `SessionStarted`, `SessionRefused`, `PlanDrafted`, `PlanDraftFailed` | the result of a start or draft effect | Phases 2 and 3 |
| `ExecutorObserved { task, attempt, status, artifacts, external_run }` | a system executor's or the compute pool's answer | `reconcileSystemExecutors`, `reconcileRemoteCompute`, dispatch results |
| `GateResolved { task, attempt, kind, approved }` | a decided approval, escalation or plan gate | `reconcileResolvedApprovalGates` |
| `Keeper(Cancel \| Pause \| Resume \| Rewind \| Retry \| Approve \| LiftSpend ...)` | a keeper command | the per-command functions of 3.3 |
| `Edited { ... }`, `RoleBudgetChanged { ... }` | a live edit of the definition or of a role's budget | `RunAmend`, `LiveDefinitionEdit`, the role editor |

### 4.4 Outputs

- **Events**: a list of `EmittedEvent { kind, task, fields }` in decision order. Kotlin builds the `WorkflowEvent` data class and appends it to the sink it already has. The sink stays Kotlin (store, habit cues, memory cue); the journal's format and chain do not change.
- **Deltas**: one `TaskDelta { task, only the fields that changed }` per changed task and one `RunDelta`. Kotlin merges them into its `WorkflowRun` with `copy`. A changed blocking reason is returned as a code plus arguments (`ROLE_BUDGET_SPENT`, the role id, spent, budget); Kotlin keeps the wording, so text is not ported and stays editable and localisable (the rule `readiness.rs` already follows for its messages).
- **Effects**: see 4.5.
- **`next_wake`**: the earliest time the machine could act with no new input (a retry's `retryNotBefore`, a deadline). It lets Kotlin skip ticks, which is how an unchanged run reaches zero crossings.
- **`persist`**: whether the run changed, so Kotlin's `lastPersistedRun` comparison is the machine's answer, not a deep equality.

### 4.5 Effects

| Effect | Kotlin does | Result comes back as |
|---|---|---|
| `ResolveProvider { task, attempt, selection }` | builds nothing; asks `sessionGateway.resolveProvider` | `ProviderResolved` |
| `AdviseFailover { task, attempt, provider, reason, selection }` | `sessionGateway.adviseFailover` | `FailoverAdvised` |
| `StartSession { task, attempt, provider }` | builds the provider request (prompt context, surfaces, corrective context, habit-replay decision, plan-gate rule), `createSession`; many in parallel | `SessionStarted` or `SessionRefused` |
| `DraftPlan { task, attempt, provider }` | builds the request, `draftPlanWithUsage`, at most four at a time | `PlanDrafted` or `PlanDraftFailed` |
| `CancelSession { task, attempt, reason }` | `cancelFailure`, last `usageReport`, `release`, under `NonCancellable` | `SessionObserved` (final usage) or a refusal count |
| `DispatchExecutor`, `PollExecutor { task, attempt }` | the integration's `dispatch` or `reconcile` | `ExecutorObserved` |
| `EnsureGate { task, attempt, kind, reason }` | writes the escalation, plan or context-taint gate through `ApprovalGateCoordinator` | `GateResolved`, later |
| `Release { task }` | `sessionGateway.release` | none |

Effects are idempotent by `(task, attempt, kind)`. The machine emits an effect once and tracks it as in flight; if Kotlin never answers (a crash), `open` from the persisted run re-derives it exactly as today's `resume` does (a Running task with no handle is reconnected or escalated as outcome-uncertain by the existing Kotlin recovery, which stays).

### 4.6 What the machine is asked and what Kotlin decides first

Anything that needs a Kotlin domain object, a model, or wording is decided in Kotlin and handed over as a fact, the way `readiness` already hands back settlements for Kotlin to veto:

- **Output verdicts**: gate verdict from artifacts, contract violations, compiled output checks, host-file proposal checks, context-taint labels. Kotlin runs them (they read artifact bodies) and sends the verdict (`none | gate_turned_back | contract(codes) | rejected(codes)`) inside `SessionObserved`; the machine maps it to Failed and the blocking code.
- **Policy decisions** (`InProcessPolicyDecisionPoint`, `CheckWorkWrap`, missing contract inputs): the machine's readiness answer is "may run"; Kotlin may veto with a code, as `refreshReadiness` does now, and sends the veto as an input.
- **Request building and the replay planner**: Kotlin.
- **Role facts**: effective token budget and the Antagonist's takeover ceiling are sent as numbers (`RoleBudgetChanged`, `RunDelta`), so the machine never sees a `RoleDefinition`.

## 5. Data ownership across the boundary

| What | Owner | How it crosses |
|---|---|---|
| Per-task scheduling state: status, attempt, held and timed-out attempts, retry-not-before, failed providers, assigned role, provider and run ids, external run id, blocking code, usage totals, artifact ids with kind and provenance label, clock | **Rust**, from the slice that moves that pass (section 7) | `open` takes it from the `WorkflowRun`; afterwards only `TaskDelta`s come back |
| The graph and its policies: `dependsOn`, conditions, retry and escalation policy, concurrency policy, per-provider limits, optional flag, effect and plan-gate flags | **Rust**, as flat facts | `open`; `Edited` for a live change |
| Run-level state: status, pause flags (presence), spend pause, takeover host and ceiling | **Rust** | `open`, `RunDelta` |
| Text and objects: objective, progress messages, provider plan text, keeper question JSON, artifact bodies and metadata, role definitions and snapshots, prompt context, antagonist records, advisory charges, `definitionSnapshot` | **Kotlin**, opaque to Rust | carried by id; a delta says "progress message is now X" with the string by copy |
| Provider sessions: `ManagedSessionHandle`, the gateway, executors, integrations | **Kotlin** | Rust knows `(task, attempt, provider id, provider run id)` strings |
| The persisted `WorkflowRun`, the event store and chain, approval gates, artifacts | **Kotlin** (store, SQLDelight) | the store's format does not change; `open` rebuilds the machine from a stored run, so there is no second persisted format |
| The machine object | **Rust**; Kotlin holds one `Arc` per live run | dropped on `close`; a process restart reopens from the store |

Rules, the same as the memory switchover: records cross flat, by copy, one crossing per step and never one per task; Rust never holds a pointer into Kotlin, Kotlin never holds one into Rust except the machine handle; errors come back as `FfiError::Run { reason }` and Kotlin raises `NativeCoreUnavailable("the native core refused the call: ...")` like every other native call. A step is given exactly the tasks that changed since the last one, so the bytes crossing scale with change, not with N (the criterion in section 9). Kotlin's `lastPersistedRun` guard stays as a cheap second check.

## 6. What stays Kotlin

- **Executors and providers**: every `ManagedSessionGateway`, `TaskExecutorIntegration`, MCP, CLI and hosted-LLM adapter, remote compute, distributed workers. The effect types are chosen so a later Rust executor (`aive-runtime`, [`RUST-RUNTIME-DESIGN.md`](RUST-RUNTIME-DESIGN.md)) can take `StartSession` for providers it has ported, without changing the machine.
- **Request building**: `buildProviderTaskRequest`, prompt context, role surfaces, habit-replay planning, corrective and creature context, receipts.
- **Output checks**: contract, named, kind and compiled validators; context taint labelling. They read artifact bodies and return verdicts.
- **Persistence and sinks**: `WorkflowPersistence`, the SQL and settings stores, `RepositoryWorkflowEventSink` and its habit and memory cues, the approval gate store, artifact store.
- **Everything that watches or commands a run**: the world and every screen, the queen, the Antagonist, the Hall Monitor, governance, habits and the memory layer. They read the `WorkflowRun` Kotlin assembles from deltas and send keeper commands.
- **No web build.** The browser build was removed (2026-12-20), so every target that runs the engine has the native library. The Kotlin engine and coordinator stay only as the oracle below.
- **The oracle**: the Kotlin engine and coordinator. The `…InKotlin` kernel functions stay beside them. Nothing is deleted until Rust has replaced it and the owner says the oracle may go.

## 7. Order of slices

Each slice ships Rust, the Kotlin side, and a parity test; the CHANGELOG entry says what ran. Every slice leaves the app working on the Kotlin loop except where it says it switches a pass. Smallest vertical slice first: a slice is vertical when an input crosses, Rust decides, and Kotlin applies events, deltas and effects, even if it covers one rule.

**The parity harness (built in slice 0, used by all).** A script is data: a definition, its roles, and a list of steps, each `{ now, inputs }` where the inputs are the vocabulary of 4.3 (session observations, executor results, gate decisions, keeper commands, edits). Two drivers read it:

- the **Kotlin oracle driver** (`commonTest`/`desktopTest`) turns a script into a scripted `ManagedSessionGateway` (and integration fakes) whose answers at each step are the script's, then runs the real `WorkflowRuntimeCoordinator.cycle` (and the keeper-command functions) at each step's `now`;
- the **Rust driver** (`aive-core` test, and `NativeCoreParityTest` through the FFI) feeds the same inputs to `RunMachine::step`.

After every step both produce a **run snapshot**: run status; per task, sorted by id, status, attempt, held and timed-out attempts, retry-not-before, failed providers, assigned role, provider id and provider run id, external run id, blocking code and rendered message, usage totals, artifact ids, progress, keeper-question key; the events appended this step (kind and task, in order); the effects asked (kind, task, attempt). Two snapshots are compared field by field, and the first difference is reported with the script, step and field. Expected snapshots are committed as goldens under `rust/crates/aive-core/tests/data/engine/`, produced by the Kotlin oracle in CI (the sandbox cannot run Gradle), so the Rust test can run alone, as `jvm_*_parity.rs` does with its Java transcriptions.

| # | Slice | What crosses | Parity script covers | Switches in the app? |
|---|---|---|---|---|
| 0 | **Measure and rails.** A crossing counter and a facts-built counter in each `jvmNativeMain` actual; a desktop allocation measurement per cycle (`com.sun.management.ThreadMXBean.getThreadAllocatedBytes`); the script format, the snapshot, both drivers; a Rust `RunMachine` that can `open` a run and return the same snapshot (no rules). | `open`, `snapshot` | `open → snapshot` equals Kotlin's snapshot for every run in the existing fixtures (a fresh run, a half-run, a failed run) | no; prints the baseline of section 2 **BUILT (ABI 31), as a reduced form:** `aive_core::workflow::run::RunMachine` (`open`, `step`, `snapshot`; `step` knows only `Tick` and answers nothing), FFI `NativeRunMachine` (`aive-ffi/src/run_machine.rs`), Kotlin `openRunMachine` / `RunMachineHandle` / `runSnapshotInKotlin` (`WorkflowRunMachine.kt`, `.jvm.kt`, `expect`/`actual`, `NativeCoreUnavailable` on failure) and a crossing counter (`RunMachineCrossings`). The script format and goldens are Java-generated, not Kotlin-oracle-generated (defaults 18 to 20). Parity: `jvm_runloop_parity.rs` (400 `open` cases against `scripts/gen-jvm-runloop-fixture.java`, with two break tests) and `NativeCoreParityTest.anOpenedRunMachineSnapshotsAsKotlinDoesAndAnIdleTickAsksNothing`. The facts-built counter, the allocation measurement and the section 2 baseline are NOT built: they need Kotlin to run. |
| 1 | **The failure path.** `FailurePolicyEvaluator` and `handleFailure` as one step: retry, escalate, reassign, fail the run and cancel what waited (`downstreamOf` becomes internal), the retry wait (`retryBackoffMillis` becomes internal), optional-step skip, the allowance rule. Input `TaskFailed`, `GateResolved`; delta and events; no effects. Also `Keeper(Cancel)` (the `cancelledRunView` rule, internal). The stateless form: the call carries the run facts (as today's kernel calls do), so ownership has not moved yet. | one call per failure or cancel instead of one to three | scripts for every `FailureDecision`, optional and non-optional tasks, `allowRetry` false, `allowReassign` false, a run that fails with dependants Blocked, Ready and condition-bearing; cancel of a mixed run | yes: `handleFailure` calls it (`failure_step`). **BUILT** (ABI 30): `aive_core::workflow::failure::handle_failure` and `transitions::can_transition`, FFI `handle_task_failure` and `task_transition_allowed`, Kotlin `failureStep` (`expect`/`actual`, `NativeCoreUnavailable` on failure) with `failureStepInKotlin` as the oracle, `WorkflowEngine.handleFailure` applying the answer. `cancelWorkflow`'s decision was already one Rust call (`cancelled_task_flags`) and stays so; its journal entries move with slice 4. Parity: `jvm_failure_parity.rs` (3,000 cases against `scripts/gen-jvm-failure-fixture.java`) and `NativeCoreParityTest` (2,000 random failures, every status pair). |
| 2 | **Own the task states: settle and status as consequences.** The machine becomes stateful for scheduling facts (section 5). Readiness settling and `deriveWorkflowStatus` run inside `step` as a fixed point after any input, never as a call of their own. Inputs `Tick`, `SessionObserved` (status mapping only, no artifact work). Kotlin's `reconcile` keeps its other work and applies deltas. | one `step` per cycle replaces passes 1 to 6 of section 2 for the settling | scripts of staggered completions through diamond, join, on-failure and any-outcome shapes, undecided failures, optional skips, policy vetoes sent back as inputs | yes: the five settle crossings and the derive go away; this is where the cycle count falls from 6 to 1 **BUILT (ABI 32), reduced:** the machine holds each task's status, attempt, blocking code and message and the undecided flag; `Observed` carries a status only; settle and derive run as a fixed point inside `step`; Kotlin vetoes through `CheckRelease` and `Release`/`Veto` (defaults 21 to 23). Parity: 1,500 `settle` goldens in `jvm_runloop_parity.rs` and `NativeCoreParityTest.aRunMachineSettlesBlockedTasksAsKotlinsReadinessRuleDoesToAFixedPoint`. |
| 3 | **Reconcile.** Artifact merge and retention, usage summing, keeper question, plan text, the verdict mapping of 4.6, role budget and step allowance stops (emit `CancelSession`), `WorkflowCompleted` and `WorkflowCancelled`. | `SessionObserved` carries the full observation | scripts with artifacts that pass, turn back, retry; usage crossing a budget; a stop whose cancel is refused | yes **BUILT (ABI 33), reduced:** see defaults 24 to 27. Parity: 2,500 `reconcile` goldens in `jvm_runloop_parity.rs` and `NativeCoreParityTest.aRunMachineReconcilesASessionWithKotlinsBlockingCodesAndTokenArithmetic`. |
| 4 | **Gates and keeper commands.** `approvePlanGate`, `resolveEscalation`, `escalateTimedOut`, `escalateOutcomeUncertain`, `completeHumanApprovalTask`, `releaseRoleBudgetHolds`, pause, resume, spend lift, rewind, retry. `EnsureGate` effect. | `GateResolved`, `Keeper(...)` | each command against each legal and illegal state (the illegal ones must be rejected the same way) | yes **BUILT (ABI 34), reduced:** see defaults 28 to 30. Parity: 3,000 `keeper` goldens and `NativeCoreParityTest.aRunMachineAppliesKeeperDecisionsAsTheEngineDoes`. **Pause, resume, spend lift and rewind BUILT later (ABI 41, default 28):** 3,000 `lifecycle` goldens and `NativeCoreParityTest.aRunMachineLiftsASpendStopAsKotlinsLiftDoes` and `aRunMachineRewindsTheChosenTasksAsTheCoordinatorDoes`. |
| 5 | **Dispatch.** The whole of `dispatchReadyTasks`: slots, per-provider limits, role-budget reservations, human-approval tasks, plan-gate tasks; `ResolveProvider`, `StartSession`, `DraftPlan` effects; the refused-start path and `failOver`. Kotlin builds requests and creates sessions. Rollback on a throw stays Kotlin (it cancels what it created and sends `SessionRefused`). | an ask and its answer: two or three steps in the dispatch cycle | scripts with limits, budgets near the line, refusals, failovers, draft failures, a concurrency cap smaller than the ready set | yes **BUILT, reduced:** see defaults 31 to 34. Parity: 3,000 `dispatch` goldens and `NativeCoreParityTest.aRunMachineAsksAboutAsManyReadyTasksAsTheConcurrencyPolicyHasSlotsFor`. |
| 6 | **System executors and remote compute.** `DispatchExecutor` and `PollExecutor` effects for scripts, tests, deployments, repository operations, nested workflows, the pool. The effect-outcome-uncertain rule on `open`. | `ExecutorObserved` | each executor kind's dispatch, poll, failure, and a restart in the middle | yes **BUILT (ABI 37), reduced:** see defaults 35 and 36. Parity: 3,000 `system` goldens and `NativeCoreParityTest.aRunMachineEscalatesAnEffectfulStepWhoseOutcomeIsUnknownInsteadOfDispatchingItAgain`. |
| 7 | **Deadlines and spend breakers.** `DeadlineReducer` and `SpendCircuitBreakers` as machine logic fed `Tick` and usage totals. | none new | clock scripts: soft and hard points, active-time pauses, a cap reached in the dispatch pass | yes **BUILT (ABI 38), reduced:** see defaults 37 to 40. Parity: 3,000 `clock` goldens and `NativeCoreParityTest.aRunMachineStepsATaskClockAndDecidesItsDeadlineAsKotlinsReducerDoes`. |
| 8 | **Switch the loop.** `cycleLocked` becomes: gather, `step` (bounded repeat), apply, run effects. The per-call exports the machine has absorbed (`settle_task_readiness`, `derive_workflow_status`, `tasks_downstream_of`, `cancelled_task_flags`, `retry_backoff_millis`) are removed from the app's call path; the Rust modules stay as the machine's parts, and the Kotlin `…InKotlin` rules stay as the oracle. `validate_workflow_graph` and `fold_event_chain` stay as they are (authoring and journal check, not the run loop). | the section 9 numbers | the full corpus, plus a replay of a recorded input stream | yes **PARTLY BUILT:** the replay check (criterion g) and the idle-step allocation measurement exist (criterion e met: an idle step allocates nothing, down from about 11 per task); the switch of `cycleLocked` is NOT made (default 41). |

Slice 2 is the first that moves ownership, so it is the first that can break a running app; its fallback is the same as the rest of `aive-ffi` (no fallback on native targets: a library that does not load throws `NativeCoreUnavailable`).

## 8. Failure and recovery

- **Crash between effect and persist.** Same window as today (a session created, the run not yet saved). `persistWhatStarted` keeps its `NonCancellable` write; `open` from the stored run plus the existing `resume` reconnect or escalate. The machine adds no new durable state.
- **A late result.** Tagged `(task, attempt)`; dropped if the attempt moved on (a retry, a failover, a rewind).
- **A Kotlin exception while executing effects.** Kotlin sends the matching refusal or failure input; it never leaves an effect unanswered. `CancellationException` keeps propagating as now.
- **Determinism.** `step` is a function of `(machine state, inputs, now)`; no clock, no random (the retry jitter is the seeded hash `backoff.rs` already has). A recorded input stream replays to the same events, deltas and effects, which is the replay check in slice 8.

## 9. Success criteria

Measured by slice 0's counters and the parity harness; baselines come from slice 0, not from section 2, which is arithmetic. A criterion that fails after its slice is a reason to stop and report, not to adjust the number.

| # | Criterion | Baseline | Target |
|---|---|---|---|
| a | FFI crossings per active cycle | 6 (5 paused), counted in section 2 | **1**; 2 or 3 on a dispatch cycle; **0** on a cycle where nothing observed changed and `next_wake` has not arrived (stretch) |
| b | FFI crossings per run | about 6·C | the number of cycles with a change plus the commands; for the illustration in section 2 (N = 20, ten minutes) a few dozen, not about 3,600 |
| c | Boundary records built per crossing | 3N per settle, N per derive | proportional to changed tasks; **0** on an unchanged run |
| d | Allocated bytes per active idle cycle, Kotlin side (desktop, `getThreadAllocatedBytes` over a fixed script) | measured in slice 0 | at most a quarter of baseline (proposed default; the owner may set it) |
| e | Rust allocations for a `step` with no input change | n/a | none beyond the empty output (a counting global allocator in a `--ignored` test, run in CI like `graph_bench`) |
| f | Parity | none for the loop | every script in the corpus equal at every step, including every legal edge of `TaskRunTransitions` exercised and every illegal edge rejected with the same error |
| g | Replay | none | a recorded input stream replays to identical events, deltas and effects |
| h | Cycle wall time at N = 200 tasks (desktop) | measured in slice 0 | not worse than baseline at any slice; the claim "faster" is made only if slice 8 shows it |

If slice 0 shows a crossing costs well under what the per-cycle Kotlin work costs, criteria (a) to (c) still hold as design targets (one owner, replay, one oracle) but the performance case is withdrawn in the CHANGELOG entry that says so.

## 10. Defaults the owner may overrule

Each of these is the author's choice, made so the document is complete, and none is ruled.

1. **Effects as data, no callbacks** (4.2). Overrule if a synchronous foreign trait is preferred for some effect; the cost is a blocked Rust thread per call and a machine that cannot be replayed.
2. **The machine lives in `aive-core::workflow::run`** (pure) with a uniffi object in `aive-ffi`; the tokio effect executor in `aive-runtime` is not used for providers until its LLM transports are ported.
3. **Kotlin keeps the wording of blocking reasons and messages**; Rust returns code and arguments.
4. **Kotlin runs the output checks and policy vetoes** and sends verdicts; the checks are not ported in this work.
5. **The 1 Hz tick stays**; `next_wake` lets Kotlin skip ticks later (criterion a, stretch).
6. **At most three steps per cycle** when an effect's result is needed the same cycle.
7. **No new persisted format**: the `WorkflowRun` JSON stays the durable truth and the machine is rebuilt from it. (The no-backwards-compatibility ruling would allow a native layout; it is not taken here because nothing is gained that the section 9 numbers ask for.)
8. **The Kotlin engine stays as the parity oracle** until the owner says otherwise, so the parity harness stays.
9. **Goldens are generated by the Kotlin oracle in CI and committed**, since Gradle cannot run in the sandbox.
10. **Ownership moves at slice 2**, not slice 1: slice 1 is stateless on purpose, so the first rules move before the first risk does.
11. **The Antagonist, queen, Hall Monitor and governance stay Kotlin observers** of the assembled run, not machine inputs, in this work.
12. **Crossing counts are for the app as wired today** (no `remoteComputeCoordinator`); with one set, `reconcileRemoteCompute` adds a settle to every cycle (7).
13. **The slice 5 provider ask is per task in one effect batch**, so the ask costs one extra step, not one per task.
14. **The target in criterion (d)** (a quarter of baseline) is a proposal.
15. **Slice 1's parity is the repository's existing Java-transcription fixture plus a `NativeCoreParityTest` case, not the script harness**: slice 0 (counters, script format, drivers) is not built, so the golden-script method of section 7 starts with the first slice that needs state (slice 2). Overrule if the harness should come first.
16. **The failure step takes the definition's tasks that have no run as chain carriers** (status none, never cancelled), so a chain through a task with no run is found exactly as `downstreamOf` finds it; a run built by `WorkflowRunFactory` has a run for every task, so this only matters after a live edit.
17. **A refused status change is an answer, not an exception**: `FailureAnswer.refusal` carries the two statuses and Kotlin raises the same `IllegalArgumentException("Illegal task transition: A -> B")` as `TaskRunTransitions.requireAllowed`, so callers see no difference.
18. **Slice 0's goldens come from a Java transcription of the Kotlin rules, not from the Kotlin oracle run in CI** (this reverses default 9 for the goldens; the repository's established method, `scripts/gen-jvm-*-fixture.java`, needs no Gradle). `scripts/gen-jvm-runloop-fixture.java` writes `rust/crates/aive-core/tests/data/jvm_runloop_fixture.txt`; each slice adds a mode and its cases. The Kotlin side is pinned by `NativeCoreParityTest` against Kotlin's own rules, as for slice 1. Overrule to have CI produce the goldens from the real engine instead.
19. **The script format is one text line per case**, in the generator's header: a run's tasks as flat facts, steps of inputs, what each step answers and the final snapshot. The snapshot compared is the status, attempt, blocking code and message and the undecided flag of every task, sorted by id; the fields the later slices own (usage, artifacts, provider ids, retry time) join it with those slices.
20. **Nothing in the app's loop calls the machine before slice 8.** Slices 2 to 4 build and prove the rules in Rust, the FFI and the Kotlin handle, and pin them to the oracle; `cycleLocked` is switched once, at slice 8, where the whole loop can be switched and measured together. Section 7's "Switches in the app?" column reads "no" until then. Overrule to have a slice switch its pass as it lands; the cost is a half-moved loop in the running app that no CI test exercises.
21. **Settling is a fixed point inside `step`**, where Kotlin applies `refreshReadiness` once per call site; a task skipped in a pass settles what waits on it in the same step. The end state is what repeated Kotlin passes reach.
22. **A release Kotlin may veto is a two-step conversation**: the machine emits `CheckRelease` (or `CheckReleaseGranted` when a human approval upstream was granted) once and holds the task Blocked until `Release` or `Veto` arrives; a veto that does not cancel leaves the task Blocked, and the next step asks again, as `refreshReadiness` re-decides every cycle. Which tasks Kotlin may veto is `releaseCheckNeeded` (a mutating repository operation, an effectful step, or any contract), conservatively wide.
23. **Message wording stays Kotlin**: the machine sets an unreachable task's code and clears its message; Kotlin applies the delta and writes its sentence.
24. **A verdict is Kotlin's, sent whole** (`Pass`, `GateTurnedBack`, `ContractViolated`, `Rejected`) with its wording; the machine maps it to Failed and the code. `gate-verdict-blocked` is the gate's code as Kotlin spells it (`ArtifactVerdict.kt`).
25. **Artifact bodies never cross**: the machine tracks an id, a content key (`artifactKey`: text length, text hash and uri) and the not-passed mark, and answers the ids now held; Kotlin merges bodies by id. A key collision could only change the (today unreachable) retention branch.
26. **A task in an active status has a session**, so the budget and allowance stops apply to every Planning, Running or Verifying task; Kotlin's `handles` map is not an input. A role's spend is the sum of its tasks' tokens; the Antagonist's takeover ceiling is the budget Kotlin sends (`RoleBudget`), not the machine's business.
27. **A stop's final usage returns as `Stopped`** in the next step, not inside the pass that stops, and a refused cancel (`ExternalRunCancelFailed`) is not modelled: Kotlin appends that event itself. The keeper question, progress fraction and message, and plan text stay Kotlin and are merged from the observation directly.
28. **Pause, resume, spend lift and rewind are machine commands (built after slice 7, ABI 41); retry is not an input.** Pause and resume set the hive's pause; the spend lift restores the parked tasks from Kotlin's snapshots; a rewind resets the tasks Kotlin chose, each as `WorkflowRunFactory` builds it (Kotlin keeps `TaskRerunPlanner`, the sessions and the gates); retry (`rerunFromTask`) forks a new run, so the machine is opened on the fork. Original wording, kept for the reasoning: **Pause, resume, spend lift, rewind and retry are not machine inputs in slice 4.** Pause and the spend pause are presence flags on the run that gate only dispatch (slice 5 reads them); rewind rebuilds tasks with `WorkflowRunFactory` and `TaskRerunPlanner`, which need the definition's objects; retry is rewind's twin. They move with the slice that uses them (5 for the flags) or stay Kotlin. Overrule to have the machine own the flags now; they would have no reader until slice 5.
29. **The gate store and approval round-trips stay Kotlin.** The machine is told the decision (`ApprovePlanGate`, `ResolveEscalation`, `CompleteHumanApproval`); Kotlin writes and closes the gates, as it does today.
30. **Role-budget holds are released every step**, not on a command: `releaseRoleBudgetHolds` is a cycle pass in Kotlin, and a raised budget arrives as `RoleBudget`.
31. **Dispatch asks before it reserves**: Kotlin's `dispatchReadyTasks` checks the role budget, reserves in-flight estimates and only then resolves the provider; the machine asks `Prepare` first (Kotlin builds the selection request and resolves the provider, which needs the estimate anyway) and applies the budget reservation and the provider limit when `Prepared` arrives. The tasks that end up started are the same; which tasks were asked about differs.
32. **A slot is taken when a task is asked about** and given back if the reservation or the provider limit refuses it, so a pass may ask about more tasks than it starts but never more than the slots.
33. **Role resolution, the acting role (Antagonist takeover), the missing-or-disabled-role failure, request building, the habit-replay planner, the spend guard's own check and the session-creation rollback stay Kotlin.** Kotlin sends the budget role as a fact and the spend stop as `Flags`; a task whose role is missing is failed by Kotlin through `failTaskBeforeStart` before it asks.
34. **A refused start or draft is the task's failure, not the batch's**: the machine marks it Failed and undecided; Kotlin's `failTaskBeforeStart` (failover first, then the failure policy) runs on that delta, as slice 1 left it.
35. **The remote compute pool is not a machine concern in slice 6**: a task `remoteComputeCoordinator.owns` is sent as executor `Other` and Kotlin keeps polling it. The integrations themselves (`dispatch`, `reconcile`, output labelling, local test evidence) stay Kotlin; the machine asks and takes the status and remote run back.
36. **A dispatch is asked once, not every cycle**: Kotlin's `dispatchSystemExecutors` calls the integration for every Ready task with no remote run each cycle and relies on the integration to start it once; the machine tracks the ask as in flight (the generation rule), so a crash between ask and answer re-asks after `open`. Retrying system tasks are dispatched without waiting for `retryNotBefore`, as Kotlin does.
37. **Clock facts come from Kotlin each cycle** (`Clock`: the session's last sign of life, the queen's own allowance for a creature with no clock for this attempt, whether it waits on the keeper for a reason the machine cannot see); `DeadlinePolicy.resolveAuto` (kind, size, source, history) stays Kotlin. The machine's `time_limit` is the keeper's `TimeLimit`; `Auto` reads the clock's own `autoMillis`.
38. **The deadline pass runs after reports and stops and before settling**, so a creature stopped by its deadline is undecided for what waits on it, as one that failed in `reconcile` is. A hard stop here is always enforced (`HARD_DEADLINES_ENABLED` is a constant `true`); the soft-only switch is not modelled.
39. **Spend caps are decided from micro-dollar facts Kotlin sums** (`knownCostUsd`, `hourlySpend` read other runs and the ledger); the comparison is on integers, so a cost within a micro-dollar of a cap can differ from Kotlin's double comparison. Parking the run and lifting the stop (`pauseRunForSpendCap`, `liftSpendPause`, the snapshots) stay Kotlin; the machine reports the trip once and reads the stop back through `Flags`.
40. **Autonomous advisory reservations** (`reserveAutonomousAdvisory`) are not a machine concern: they reserve before any provider request, outside the run loop.
41. **The loop is not switched in this work.** Slice 8 changes the live loop of the whole app, and every Kotlin file of slices 0 to 7 is uncompiled and its parity cases have never run: CI is the first compile. Before the switch: (a) CI must be green on the slice 0 to 7 Kotlin and on `NativeCoreParityTest`; (b) the missing driver must exist: a Kotlin oracle driver that replays a fixture script through the real `WorkflowRuntimeCoordinator.cycle` with a scripted gateway and integrations (section 7's first driver); **(b) BUILT, uncompiled, reduced:** `RunOracleTest` (desktop) replays a script through `WorkflowEngine.reconcile` and the deadline pass with a scripted gateway, not through `cycle` (dispatch and the failure policy are not compared; the machine only asks for the one and the other has its own parity test); (c) DONE: the machine's `step` no longer clones itself or rebuilds the settling facts on an idle cycle (criterion (e) met, 0 allocations; it was about 11 per task); (d) Kotlin must send the facts the machine reads and does not yet get (`Clock`, `Spending`, `Flags`, `Availability`, `RoleBudget`, the estimate and the acting role) each cycle. **(d) BUILT, uncompiled:** `RunFacts.kt` gathers `Flags`, `Spending`, `Clock`, `Availability` and `RoleBudget`, and `WorkflowEngine.observeSession` gathers a session's `Reconcile` (see the CHANGELOG entry for what ran: nothing was compiled); the estimate and the acting role are not gathered yet, they belong to the dispatch half of the switch. One divergence: the machine's creature clock stops under `Flags.paused` (the keeper's pause), Kotlin's `DeadlineReducer.counting` does not. Then `cycleLocked` becomes gather, `step` (up to three steps), apply, run effects, and the absorbed per-call exports leave the app's call path. Overrule to have the switch made now, behind a setting, with the Kotlin loop as the fallback.
42. **There is no slice 9**: section 7 ends at slice 8. A request for a slice 9 was read as the rest of slice 8 (the switch), which default 41 holds back.
43. **The machine's journal entries and effects carry what Kotlin needs to write each `WorkflowEvent` as its loop does today (ABI 43).** An `Event` has a `cause` (`human_approval`, `plan_gate`, `outcome_uncertain`, `escalation_rejected` on `HumanDecisionRequired`, `TaskEscalated`, `TaskFailed` and `WorkflowFailed`; `observed` or `stopped` on `ProviderUsageRecorded`), a `reason` (what Kotlin sent in with an `EscalateTimedOut` or `EscalateOutcomeUncertain` command, the verdict's message on `VerificationFailed`, the provider's words on `ExternalRunCancelFailed`), the acting `role` (`AgentAssigned`), the `attempt` (`TaskStarted`), the new `artifact` id (`ArtifactCreated`) and the `run_id` (`ExternalRunCancelFailed`); `Stopped` gained `refusal`, so a refused cancel is journalled by the machine. An `Effect` has the `provider` (`StartSession`, `DraftPlan`), `planning` (`StartSession`) and a `cause` (`CancelSession`: `deadline`, `role_budget`, `allowance`; `EnsureGate`: `outcome_uncertain`). Kotlin keeps the wording of every reason and fills what it holds by task: `ExecutorAssigned`'s executor and responsibility role come from the definition, the usage figures of `ProviderUsageRecorded` and the `ArtifactRef` of `ArtifactCreated` from the observation it sent in, the provider and run ids from its session handle. Events that are not the machine's stay Kotlin's: the failure path (`RetryScheduled`, `TaskEscalated` with a reassigned role, `TaskFailed`, `TaskCancelled` on a failed run: `failureStep` returns their fields), the gate events (`ApprovalRequired`, `ApprovalDecisionReceived`), `PolicyDecisionRecorded`, `TaskRerunRequested`, and the usage of a plan draft (Kotlin charges it when it answers `Drafted`, as `chargePlanDraft` does, so the Java goldens are unchanged). The existing goldens compare kind and task only and still pass; the new fields are covered by unit tests in `run.rs`.
44. **The creature clock stops under the keeper's pause (decided: the machine's behaviour is the intended one; overrule to have it keep counting).** The run machine's clock does not count while `Flags.paused` is set; Kotlin's `DeadlineReducer.counting` ignored `keeperPause`, so a paused hive could time a working creature out. `counting` now also requires `run.keeperPause == null` (`DeadlineTest.aRunTheKeeperPausedNeverAdvancesItsCreaturesClocks`). A pause is no stop (the session keeps running), so what stops counting is the creature's allowance, not the session.
45. **Switch part B is not complete: what exists is the journal writer.** `RunJournal.kt` (`journalEvent`, `RunJournalSource`, `RunJournalTest`) writes every event of the machine's entries as the Kotlin loop's own `eventSink.append` does, given what Kotlin holds by task. `cycleLocked` is not replaced and not deleted: it interleaves, in about three hundred lines, the gate store, remote compute, the tainted-task hold, failover advice, the antagonist and the system executors' integrations with the engine's passes, and nothing in this work could compile or run Gradle, so replacing it blind would trade a working loop for an unchecked one. What remains of B: the effect executor (`Prepare`, `StartSession`, `DraftPlan`, `CancelSession`, `EnsureGate`, `DispatchExecutor`, `PollExecutor`, `CheckRelease`, `NoteSoftDeadline` and the spend stops, each by the engine's existing primitive), the `expect`/`actual` driver that owns one `RunMachineHandle` per live run, the removal of `cycleLocked`, `dispatchReadyTasks`, `handleFailure`'s loop call site and the old loop's tests, and the port of their behavioural cases to run through the machine.
46. **A `Prepare` can be answered "cannot" (`PrepareFailed`, ABI 45).** `dispatchReadyTasks` fails a task before it starts when its role is missing or disabled, with no retry; the machine could only be told a provider. `Input::PrepareFailed` fails the task as a refused start does (Failed, undecided for what waits on it) and gives the slot back. Kotlin then runs `failTaskBeforeStart(allowRetry = false)` for it. Covered by a unit test in `run.rs`; the Java goldens do not generate it.
47. **The reconcile split.** The machine decides what is a decision: the task's status (with the transition table), tokens, which artifact ids are new or kept, the blocking code, the journal entries and the effects. Kotlin keeps the content that is not a decision and applies it beside the machine's deltas: `progress`, `progressMessage`, the plan text, the keeper's question, artifact bodies and labels and their gate-verdict, contract and compiled-output checks (which produce the `Verdict` it sends in), and the wording of every blocking message. The passes the machine does not own stay in Kotlin around its steps: the approval gate store (`ensure*Gates`, `reconcileResolvedApprovalGates`), remote compute, the tainted-task hold, failover advice, the system executors' integration dispatch and poll, `terminate`, and the spend-cap stops.
48. **A step can run a chosen set of passes (`passes`, ABI 48).** `RunMachine::step_passes(inputs, mask)` (FFI `NativeRunMachine.stepPasses`, Kotlin `RunMachineHandle.step(inputs, passes)`) runs only the passes in the mask: `BUDGET_HOLDS`, `STOPS`, `DEADLINES`, `SPEND`, `SETTLE`, `SYSTEM`, `DISPATCH`, in that order; `step` is `ALL`. Inputs are always applied and the run's status is always derived. This is what lets `cycleLocked` move onto the machine one pass at a time: a pass Kotlin still runs itself is left out of the mask, and the machine opened for a cycle asks nothing about it.
49. **The deadline pass runs on the machine (`RunMachineDriver.deadlines`).** `cycleLocked` no longer calls `DeadlineReducer.reduce`: it opens a machine over the run, sends `Tick`, `Flags` and one `Clock` per working creature, steps with `DEADLINES` only, and applies the clocks, the `Failed` status and `timedOutAttempts` of the deltas; the creatures stopped are the `CancelSession` effects with cause `deadline`, and Kotlin still stops their sessions and executor runs (`stopForDeadlines`). The timed-out wording stays Kotlin's (`DeadlineReducer.timedOutMessage`). `DeadlineReducer` stays as the pure rule behind `slowCreatureAllowedMinutes` and as the oracle of `RunOracleTest` and `NativeCoreParityTest`. The coordinator's `enforceDeadlines` switch and its "soft only" test are removed: the machine always enforces, as `HARD_DEADLINES_ENABLED` always was.
50. **The role-budget release pass runs on the machine (`RunMachineDriver.releaseBudgetHolds`, `BUDGET_HOLDS`).** `WorkflowEngine.releaseRoleBudgetHolds` is deleted; the coordinator sends the role budgets (`runBudgetInputs`) and applies the tasks the machine returns to Ready (the run goes back to Running unless it waits on the keeper or ended, as before).
51. **Readiness settling runs on the machine (`RunMachineDriver.settle`, `SETTLE`).** `WorkflowEngine.refreshReadiness` (the loop's readiness refresh, with `undecidedFailures`) no longer calls `WorkflowRunFactory.refreshReadiness`: it opens a machine, steps `SETTLE` to a fixed point, answers each `CheckRelease` with `WorkflowRunFactory.releaseVeto` (the repository-mutation and effectful-step policy, a contract's missing inputs, the check-work wrap: extracted from `refreshReadiness`, which now uses it too, so there is one rule) as `Release` or `Veto`, and applies the statuses and blocking reasons of the deltas; the machine only asks for tasks `releaseCheckNeeded` says may be vetoed. `WorkflowRunFactory.refreshReadiness` stays for launching, forking and rewinding a run (outside the loop) and as the oracle. A session that keeps one machine open across a whole cycle is needed only by dispatch (`Prepare` asked in one step, answered in the next) and is built with it.
53. **Dispatch runs on the machine (`WorkflowEngine.dispatchReadyTasks`, `DISPATCH`).** The pass opens a machine over the refreshed run (with the role budgets and, new in `openRunMachine`, the `estimates` of what tasks under way that reported no usage are expected to spend, so the reservation of `roleTokensInFlight` is the machine's) and steps `DISPATCH` up to eight times: the machine settles a person's step (`AwaitingApproval`, `HumanDecisionRequired`) and parks a task whose role budget is spent, and asks `Prepare`, `DraftPlan` and `StartSession`, keeping the slots, the per-provider limits and the reservations. Kotlin answers `Prepare` with the acting role (a missing or disabled role is `PrepareFailed` after Kotlin has failed the task with no retry), the spend guard, the provider the gateway resolves and the request (`Prepared`), runs the plan drafts the machine asks for (at most four at a time, charged as `chargePlanDraft` did: `Drafted`, `DraftFailed`), then creates the sessions the machine let start, together, with the same rollback, and applies state and journal as before (the dispatch events are written by Kotlin, not from the machine'"'"'s entries, because the machine'"'"'s acting role is the host'"'"'s and `AgentAssigned` names the Antagonist when it takes over). A refused start is that task'"'"'s failure through `failTaskBeforeStart`. The machine is dropped after the pass, so what it was told (`Started`, `Refused`) is not sent back. Known difference: an Antagonist taking over is held by its own ceiling in Kotlin (`roleBudgetSpent`), answered as `PrepareFailed` so the slot is given back; the machine does not see that ceiling, so its reservation for that role counts the host role.
52. **The spend caps are compared by the machine (`RunMachineDriver.spendTrip`, `SPEND`).** The coordinator's `spendCapTrip` still decides when the hour is summed (a read of the store and the ledger, only while an hourly cap is set, when this run's cost rose, and at least once a minute) and words the stop; the comparison of the run-cost and hourly caps with the spend, in whole micro-dollars (default 39), is the machine's, which answers with `SpendStopRunCost`, `SpendStopRunCostUnknown` or `SpendStopHourly`. `runCostTrip` stays as the Kotlin rule the machine is tested against. The hour is now also summed when the cap is set and nothing has been summed yet, as before.
