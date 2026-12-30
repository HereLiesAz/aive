# The run machine

A live workflow run is decided in Rust and carried out in Kotlin. `aive_core::workflow::run::RunMachine` is one state machine per run: it is fed what the world reported, applies the scheduling rules, and answers with what changed, what to write in the journal and what to do. It never calls out, reads no clock and does no I/O. Kotlin gathers the facts, runs the sessions and executors, writes the stores, and words what people read.

Code comments cite this document by section and by **default** number (section 10). Keep both when you edit it. Where a comment says "slice 0" it means the crossing counter (section 9), and "slice 1" the failure step (section 6).

Related: [`RUST-RUNTIME-DESIGN.md`](RUST-RUNTIME-DESIGN.md) (the generation rule and the async runtime), [`NATIVE-LIBRARIES.md`](NATIVE-LIBRARIES.md) (what else crosses into Rust).

## 1. Where it is

| What | Where |
|---|---|
| The machine | `rust/crates/aive-core/src/workflow/run.rs`, over `readiness`, `status`, `cancel`, `graph` and `transitions` beside it |
| The boundary | `rust/crates/aive-ffi/src/run_machine.rs` (`NativeRunMachine`: `open`, `step`, `step_passes`, `snapshot`) |
| Kotlin's types and handle | `shared/.../workflow/WorkflowRunMachine.kt`, `WorkflowRunMachine.jvm.kt` |
| One machine per live run | `RunMachines.kt` |
| The passes that wrap one step | `RunMachineDriver.kt` |
| Dispatch and reconcile | `WorkflowEngine.dispatchReadyTasks`, `WorkflowEngine.reconcile` |
| The facts sent in | `RunFacts.kt`, `WorkflowEngine.observeSession` |
| The journal entries written out | `RunJournal.kt` |
| The cycle | `WorkflowRuntimeCoordinator.cycleLocked` |

A native library that is missing or from another API version throws `NativeCoreUnavailable`. There is no Kotlin fallback.

## 2. A cycle

`ApplicationRuntime` calls the coordinator's `cycle` once a second (`CYCLE_INTERVAL_MILLIS`). The coordinator does every change to a run under one lock. `cycleLocked` is a list of phases:

1. `settleStoppedRun`: what a run that ended, or that a spend cap or a global pause stopped, still owes (its sessions).
2. `applyDecisions`: the gates decided since the last cycle, role-budget holds that no longer apply, executors that came or went, gates that are missing.
3. `observe`: what sessions and executors report, and the deadlines.
4. `settleFailures`: what each new failure comes to.
5. `holdForKeeper` and `followSessions`.
6. The spend caps. A reached cap stops the run before anything else starts.
7. `start`: system executors, then agents, then the write.

## 3. Rules of the loop

### 3.4 Invariants

1. Every task status change is checked against the transition table (`transitions::can_transition`, `TaskRunTransitions`); an illegal one is refused.
2. A run that did not change is returned as the same instance, so an idle run is not written again each second.
3. A failed task's dependants are settled only after the failure policy has decided.
4. Sessions are created before the run records them, and a throw in between cancels them. A refused start is that task's failure, not the batch's.
5. A step that declares an effect is never dispatched twice after a restart with no confirmed outcome. It goes to the keeper (`escalateOutcomeUncertain`).
6. A role's budget counts the estimates of work in flight. A step's allowance stops it without a retry. A spend cap starts nothing further in the pass that finds it.
7. A stopped session's last usage still counts.
8. Events are appended in decision order, before the run is persisted.
9. An attempt that did not pass never overwrites the artifacts of one that did.

## 4. The machine

### 4.1 Shape

~~~
 Kotlin                                        Rust (aive_core::workflow::run)
 gather what the world reported  ── inputs ──▶  RunMachine::step_passes(inputs, passes)
 apply  ◀── StepOutput { deltas, run_status, events, effects, persist }
   merge the deltas into the WorkflowRun
   append the events to the sink, in order
   run the effects
 the effects' results  ───────── inputs ──▶  the next step
~~~

Inputs are always applied and the run's status is always derived. The mask chooses which passes run after that, in this order:

| Pass | Bit | What it does |
|---|---|---|
| `BUDGET_HOLDS` | 1 | returns tasks parked for a spent role budget to Ready when the role has budget |
| `STOPS` | 2 | stops sessions whose role budget or step allowance is spent |
| `DEADLINES` | 4 | steps the creatures' clocks and enforces their limits |
| `SPEND` | 8 | compares the spend caps with the spend |
| `SETTLE` | 16 | settles readiness to a fixed point |
| `AVAILABILITY` | 128 | parks system steps whose integration is gone and releases them when it is back; runs just before `SYSTEM` |
| `SYSTEM` | 32 | asks for system executors to be dispatched and polled |
| `DISPATCH` | 64 | asks for agents to be prepared, drafted and started |

The app sends one pass at a time. It does not use `SYSTEM`: Kotlin calls the integrations itself, because dispatching an executor is a call, a receipt and a contract check for each task, and the decision in it is one status test.

### 4.2 Effects are data, not callbacks

The gateway, the executors and the stores are `suspend` Kotlin. A callback from Rust would block a thread on a coroutine, and a machine that calls out cannot be replayed from its inputs. An effect names its task and attempt, and its result comes back as an input.

A task waits on one answer at a time. An answer to a question that was not asked, or that another has replaced, is `NotPending`, and the step that carries it is refused whole.

### 4.3 Inputs

`Input` in `run.rs` (Kotlin: `RunInput`):

| Input | Carries |
|---|---|
| `Tick` | the time; a tick also lets a vetoed release or a refused start be asked about again |
| `Reconcile` | what the gateway reads returned for one session, and Kotlin's verdict on the output |
| `Observed` | a session's status alone |
| `Clock`, `Flags`, `Spending`, `Availability`, `RoleBudget` | facts read each cycle |
| `Prepared`, `PrepareFailed`, `Drafted`, `DraftFailed`, `Started`, `Refused`, `Stopped`, `ExecutorObserved`, `Release`, `Veto` | answers to effects |
| `Undecided`, `Decided` | whether a failed task's policy has run |
| `Keeper(Command)` | a keeper's command or a decided gate |

The app does not send `Keeper` commands: `WorkflowEngine` and the coordinator apply approvals, escalations, pauses, spend lifts, rewinds and cancels in Kotlin, and the next pass gives the machine the run as it then stands. The machine's commands are held to those Kotlin rules by the parity tests.

### 4.4 Outputs

- **Events**: `RunEvent`, a typed enum, in decision order. A variant has the name of Kotlin's `WorkflowEvent` and holds only what Kotlin cannot recover from the task (default 43).
- **Deltas**: one `Delta` per changed task, with only the fields that changed, and the run's new status. A blocking reason is a code; Kotlin writes the sentence.
- **Effects**: section 4.5.
- **`persist`**: whether the run changed.

### 4.5 Effects

`RunEffect` is a typed enum. Every one but `SpendStop` carries its task and attempt. Kotlin maps them with a `when` that has no `else`, so a new variant does not compile until it is handled.

| Effect | What it asks | Answered by |
|---|---|---|
| `Prepare` | choose the provider and build the request | `Prepared` or `PrepareFailed` |
| `DraftPlan { provider }` | draft the plan (Kotlin runs at most four at a time) | `Drafted` or `DraftFailed` |
| `StartSession { provider, planning }` | create the session | `Started` or `Refused` |
| `CancelSession { why }`: `Deadline`, `RoleBudget` or `Allowance` | stop the session | `Stopped` (the final usage, or the refusal) |
| `CheckRelease { granted }` | may the task be released; `granted` says a person approved something upstream | `Release` or `Veto` |
| `DispatchExecutor`, `PollExecutor` | the integration's `dispatch` or `reconcile` | `ExecutorObserved` |
| `EnsureGate` | open the gate for an effect whose outcome is unknown | the keeper's decision |
| `NoteSoftDeadline` | nothing: the soft point is on the clock | none |
| `SpendStop(cap)`: `RunCost`, `RunCostUnknown` or `Hourly` | pause the run and word the stop | `Flags` |

### 4.6 What Kotlin decides first

Anything that needs a Kotlin object, a model or wording is decided in Kotlin and sent as a fact:

- **Output verdicts**: the gate verdict, contract, compiled and host-file checks read artifact bodies. Kotlin sends `Pass`, `GateTurnedBack`, `ContractViolated` or `Rejected`.
- **Policy vetoes**: `WorkflowRunFactory.releaseVeto` answers `CheckRelease`.
- **Requests**: prompt context, role surfaces and habit replay.
- **Roles**: a token budget is a number; the machine never sees a `RoleDefinition`.

## 5. Who owns what

| What | Owner |
|---|---|
| The rules of scheduling: settling, slots, limits, reservations, budgets, clocks, caps, the failure policy | Rust |
| The run, its stored JSON, the event store and its chain, gates, artifacts | Kotlin |
| Text and objects: objectives, messages, plans, questions, artifact bodies, roles | Kotlin; they do not cross, or cross by id |
| Sessions, the gateway, executors, integrations | Kotlin; Rust knows their ids |
| The machine | Rust; Kotlin holds one handle per live run |

Kotlin's run is the truth. It changes outside the machine (a keeper's command, a gate, an edit), so a pass gives the machine the run's facts again and never trusts it to have kept its own (default 60). There is no second stored format: a machine is always rebuilt from the `WorkflowRun`.

Records cross flat and by copy, one call per step and never one per task. A refused step comes back as an error, and Kotlin raises `NativeCoreUnavailable`.

## 6. What stays Kotlin

- Sessions, integrations, stores and the journal's writes.
- Anything that reads text: output verdicts, contracts, the taint hold, a provider's error.
- The words people read.
- Failover, which chooses among the keeper's own Sources.
- Nested runs.
- Everything that watches or commands a run: the world and its screens, the queen, the Antagonist, the Hall Monitor, governance, habits and the memory layer.

A failure is decided by two calls outside the machine. `route_task_failure` (`failure::route`) says what kind of failure it is: slow twice, no second try, output turned back, or the policy and its reason. `handle_task_failure` (`failure::handle_failure`) runs the policy: retry and its wait, escalate, reassign, or fail the run and cancel what waited. `failureStep` applies the answer.

The `…InKotlin` rules and `WorkflowRunFactory.refreshReadiness` remain as the oracle of the parity tests. `refreshReadiness` also builds launched, forked and rewound runs.

## 7. The parity tests

There are two drivers.

- **The first driver**, `RunOracleTest` (desktop), runs one script twice: through Kotlin's `WorkflowEngine.reconcile` and deadline pass against a scripted gateway, and through a native machine fed the same facts. It compares the two snapshots field by field after every step. Its scripts name shapes (diamond, join, on-failure, any-outcome) and add random ones. It leaves out dispatch, the failure policy and the wording Kotlin writes.
- **The Rust driver**, `rust/crates/aive-core/tests/jvm_runloop_parity.rs`, replays `tests/data/jvm_runloop_fixture.txt`, the frozen answers of the Kotlin rules. Those rules are gone, so nothing makes the file again. A case is one line (the format is at the head of the test): the run's tasks as flat facts, the steps' inputs, what each step answers and the final snapshot. The modes are `open`, `settle`, `reconcile`, `keeper`, `lifecycle`, `dispatch`, `system` and `clock`. One case was changed on purpose ([`RUST-DE-JAVA.md`](RUST-DE-JAVA.md)).

`NativeCoreParityTest` runs the same rules through the real library, and `jvm_failure_parity.rs` covers the failure step.

## 8. Failure and recovery

- **A crash between an effect and the write.** `persistWhatStarted` writes under `NonCancellable`, and stops the new sessions if the write fails. After a restart the machine is opened from the stored run; a running task with no session is reconnected or taken to the keeper.
- **An exception while an effect runs.** Kotlin sends the refusal or failure input. It never leaves an effect unanswered. `CancellationException` propagates.
- **A refused step.** The machine is dropped and the next pass opens a new one.
- **Determinism.** A step is a function of the machine's state and its inputs. The retry wait's jitter is a hash of the task (`backoff.rs`), not a random number.

## 9. Criteria

| # | Criterion | State |
|---|---|---|
| a, b, c | Few crossings, and records in proportion to what changed | one machine per run sends only changed tasks (default 60); the numbers per cycle have not been measured |
| d | Kotlin's allocations per idle cycle | not measured |
| e | A step with nothing to do allocates nothing in Rust | held by `rust/crates/aive-core/tests/runmachine_alloc.rs` |
| f | Rust and Kotlin agree at every step | section 7 |
| g | A recorded input stream replays to identical answers | held by `a_recorded_input_stream_replays_to_identical_outputs` |
| h | Cycle time for a run of 200 tasks | not measured |

`RunMachineCrossings` counts the calls into the machine. No baseline has been taken, so nothing here claims that the machine is faster than the Kotlin loop was.

## 10. Defaults the owner may overrule

These are the author's choices, not rulings. The numbers are cited in code, so they are kept; a missing number is a default that no longer applies.

3\. **Kotlin keeps the wording** of blocking reasons and messages. Rust returns codes and arguments.

8\. **The Kotlin rules stay as the parity oracle** until the owner says otherwise.

16\. **The failure step takes tasks that have no run as chain carriers**, so a chain through a task added by a live edit is still found.

17\. **A refused status change is an answer, not an exception.** Kotlin raises the same `IllegalArgumentException` as `TaskRunTransitions.requireAllowed`.

21\. **Settling is a fixed point inside a step.** A task skipped in a pass settles what waits on it in the same step.

22\. **A release Kotlin may veto is a two-step conversation.** The machine asks `CheckRelease` once and holds the task Blocked. A veto that does not cancel leaves it Blocked until the next tick asks again. `releaseCheckNeeded` says which tasks may be vetoed: a mutating repository operation, an effectful step, or any step with a contract.

23\. **The machine clears an unreachable task's message** and sets its code; Kotlin writes the sentence.

24\. **A session's report is one input, `Reconcile`.** `observeSession` gathers it without touching the run. The verdict is Kotlin's, sent whole with its wording; the machine maps it to Failed and the code.

25\. **Artifact bodies never cross.** The machine tracks an id, a content key (text length, text hash and URI) and the not-passed mark, and answers with the ids now held.

26\. **A task in an active status has a session**, so budget and allowance stops apply to every Planning, Running or Verifying task. A role's spend is the sum of its tasks' tokens.

27\. **A stop's final usage comes back as `Stopped`** in a later step, not inside the pass that stops.

28\. **Pause, resume, spend lift and rewind are machine commands; retry is not.** A retry forks a new run.

30\. **Role-budget holds are released by a pass**, not by a command.

31\. **Dispatch asks before it reserves.** The machine asks `Prepare`, then applies the role's reservation and the provider's limit when `Prepared` arrives.

32\. **A slot is taken when a task is asked about** and given back if the reservation or the limit refuses it.

34\. **A refused start or draft is that task's failure.** Kotlin tries failover first, then the failure policy.

37\. **Clock facts come from Kotlin**: the session's last sign of life, the queen's own allowance, and whether it waits on the keeper. `DeadlinePolicy.resolveAuto` stays Kotlin.

38\. **Deadlines run after stops and before settling**, so a creature stopped by its deadline is undecided for what waits on it. Hard stops are always enforced.

39\. **Spend caps are compared in whole micro-dollars** that Kotlin sums, so a cost within a micro-dollar of a cap can differ from a comparison of doubles.

41\. **What the switch to the machine needed.** (b) The oracle driver of section 7, `RunOracleTest`. (d) The facts the machine reads each cycle, gathered in `RunFacts.kt`: `Flags`, `Spending`, `Clock`, `Availability` and `RoleBudget`.

43\. **A journal entry carries what Kotlin cannot recover from the task**: what is to be decided, why a task was escalated, which usage report, the verdict's message, the acting role, the attempt, the artifact's id, and the provider's words when it refuses a cancel. Kotlin fills the rest from the definition, the observation it sent and its session handle. Entries that are not the machine's stay Kotlin's: the failure path, the gates, policy decisions, reruns, and the usage of a plan draft.

44\. **The creature clock stops under the keeper's pause.** The session keeps running; what stops counting is the creature's allowance. `DeadlineReducer.counting` does the same.

46\. **A `Prepare` can be answered `PrepareFailed`** when the role is missing or disabled. The task fails with no retry and its slot is given back.

47\. **The reconcile split.** The machine decides the status, tokens, which artifact ids are new or kept, the blocking code, the journal entries and the effects. Kotlin keeps progress, the plan text, the keeper's question, and artifact bodies, labels and checks.

48\. **A step runs a chosen set of passes** (`step_passes`). A pass Kotlin does itself is left out of the mask.

49\. **Deadlines** are `RunMachineDriver.deadlines`. The creatures it stopped are the `CancelSession` effects whose cause is `Deadline`; Kotlin stops their sessions and words the timeout. `DeadlineReducer` stays as the rule behind `slowCreatureAllowedMinutes` and as the oracle.

50\. **Budget holds** are `RunMachineDriver.releaseBudgetHolds`. The run goes back to Running unless it waits on the keeper or ended.

51\. **Settling** is `RunMachineDriver.settle`. It answers each `CheckRelease` with `WorkflowRunFactory.releaseVeto`, the one veto rule.

52\. **The spend caps** are `RunMachineDriver.spendTrip`. The coordinator decides when to sum the hour and words the stop. `runCostTrip` stays as the rule the machine is tested against.

53\. **Dispatch** is `WorkflowEngine.dispatchReadyTasks`. The machine keeps the slots, the provider limits and the reservations, settles a person's step, and parks a task whose role budget is spent. Kotlin answers `Prepare` (the acting role, the spend guard, the provider, the request), runs the drafts, then creates together the sessions the machine let start, and cancels them all if one throws. Each task is asked about once in a pass. Kotlin writes the dispatch events itself, because `AgentAssigned` names the Antagonist when it has taken a role over.

54\. **Reconcile** is `WorkflowEngine.reconcile`, in two steps: the reports with no pass, then `STOPS`. Kotlin keeps the content and stops the sessions. Every report is read against the run as it was before the pass.

55\. **The run journal carries UI-event records.** What the world showed during a run is written as `UiEventRecorded`: a `kind` (lower-case `a-z 0-9 _ . -`), a JSON object the emitter owns, a position `x`, `y`, a `seq` (from 0, no gaps) and a `tick`, which is how many run events were written before it, not wall time. `aive_core::workflow::ui_journal` checks and numbers records; `UiEventJournal` writes and reads them. The journal never reads a payload's meaning. A refused record writes nothing.

56\. **A run's state at any tick is rebuilt from its journal** (`aive_core::workflow::timeline`, `replayRunAt`). It is a pure fold over the first `tick` run events and the UI records written by then. It gives the run's status, each task's status, attempt, role, artifacts and last reason, the tokens spent, and the memory addresses delivered into requests so far (not a snapshot of a bank). UI records are not ticks. A tick past the end is the end. `runActivity` gives the scrubber's histogram: events plus thousands of tokens per slice.

57\. **A run can be forked from any tick with changed constraints** (`TimelineFork`, `ApplicationRuntime.forkFromTick`). The child continues the parent and opens its journal with `WorkflowCreated` and `RunForked`. What had completed by the tick keeps its result, except what `TaskRerunPlanner.rerunSet` pulls back in; the rest starts fresh. The constraints are a token budget per role, a token allowance for each step that has a contract, and a new objective. `check_fork` refuses a tick past the end, a zero budget or allowance, an empty role or objective, and a fork that changes nothing; Kotlin also refuses one when every task had finished. The parent's run and journal are never rewritten. The branch is put on show and a live parent goes on beside it. Each live run has its own coordinator, state, lock and cycle (`ApplicationRuntime.LiveRun`); Source pacing, the hourly spend and the ledgers are shared. Which runs are live is kept (`LiveRunBook`), so a restart brings all of them back.

58\. **The timeline rail is a view over the journal** (`RunTimeline`). It reads the run's events, the chat tree's grouping and open state, and the replay for the world at a tick, and forks through `forkFromTick`. Files are the journal's `ArtifactCreated` events. The pure parts are in `TimelineModel.kt`.

59\. **The machine counts a takeover's budget.** `open` takes the run's takeover. The host role's work that has not begun counts against the Antagonist, whose budget is the ceiling less what the host has spent since the grant. With no ceiling it keeps its own budget. A task parked for the host's spent budget is released to the Antagonist if the Antagonist has budget.

60\. **One machine per run, kept between passes** (`RunMachines`, at most 8 idle). A pass takes it out, and its first step carries a `RunReopen`: the run's status, limits and budgets, and only the tasks whose facts changed since the machine was last given them. `RunMachine::reopen` starts from the facts it is given and keeps nothing it decided, so it answers as a machine opened fresh would. The machine is closed when the run ends. A step found while it was being started (`DISPATCH_IN_FLIGHT`) goes to the keeper, never back to Ready.
