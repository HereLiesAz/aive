# The Aive architecture

## What it is

The Aive is one conversational hive mind: specialists that consult, argue and synthesize, with the Queen facilitating, over a governed workflow runtime that carries out intentional work.

> The Aive is the intelligence. Its specialists are its cognitive organs.

A workflow is the instrument the hive acts with, not the unit of cognition. The runtime turns an objective into explicit work, sets dependencies and verification, assigns executors, watches the run and surfaces the decisions a person must make. [Collective cognition](COLLECTIVE_COGNITION.md) holds the target for the collective side, its boundaries and its acceptance criteria.

The Aive is not an IDE. Source editing, terminals and generic file tools are outside the product.

## First principles

1. A task describes **what must happen**.
2. A role describes **responsibility and authority**.
3. An executor describes **who or what performs the work**.
4. A provider is one possible execution mechanism, not workflow semantics.
5. Dependencies are explicit edges in a DAG.
6. Parallelism is derived from the graph and policy.
7. The same worker should not define, execute and certify its own work when independent verification is available.
8. Human intervention happens through explicit gates and decisions.
9. Provider or executor failure must not corrupt durable workflow state.
10. The UI projects runtime truth; it does not invent a second source of execution state.

## Targets

- **Android**: application ID `com.hereliesaz.aive` for both flavors, `play` and `github`.
- **Desktop**: Linux, Windows and macOS on the JVM.
- **Headless**: `cliApp`, a JVM daemon and terminal launcher with the same engine and policy boundary and no desktop process ([CLI](../CLI.md)).

What each build can and cannot do is in [Platform parity](../Platform-Parity.md).

## Modules

### Gradle (`settings.gradle.kts`)

| Module | Holds |
|---|---|
| `:shared` | domain, workflow runtime, memory, policy, persistence, the 3D world and its HUD (Compose) |
| `:providers:llm` | provider adapters: the native OpenAI, Anthropic, Gemini and xAI APIs, OpenAI-compatible hosts, Moyai, A2A agents, the GitLab workspace agent |
| `:androidApp`, `:desktopApp` | the launchers and platform services |
| `:cliApp` | the headless engine, its control daemon, `aive desk` |
| `:computeRelay` | the relay server for [distributed compute](DISTRIBUTED_COMPUTE.md) |
| `:mcpBridge` | a stdio MCP server that talks to a running app's control API ([MCP](../MCP.md)); it shares no code with the app |

### The Rust workspace (`rust/`)

| Crate | Holds |
|---|---|
| `aive-core` | pure, deterministic state: the workflow rules and the run machine, the event chain and replay, the world's per-frame state, light, signals and meshes. No clock, no I/O |
| `aive-memory` | the memory layer: bank store, recall, consolidation, the graph of tags, habits and macros, the web |
| `aive-rules` | failure classification, failover, cooldown, backoff, injection scan, generation and pacing rules |
| `aive-runtime` | the async side: streaming clients for hosted models, the MCP client, the MCP server for a running app, supervised subprocesses |
| `aive-ascii`, `aive-cli` | the terminal renderer and the native command-line program |
| `aive-ffi` | the only boundary to Kotlin (UniFFI). Gradle builds it with cargo and packages it in the apps |

There is no Kotlin fallback for what Rust owns. A build made without the library runs until something calls it, and that call fails with "Aive native core". Building and packaging it is described in [Native libraries](../NATIVE-LIBRARIES.md), and the crates in [`rust/README.md`](../../rust/README.md).

### Outside both

`relay/` (the remote-access relay) and `connector/` (the Claude connector) are Cloudflare Workers. `native/bitcos` and `native/djl-tokenizer` are Rust crates of their own. `plugins/` and `browser-extension/` connect other programs. `tools/` holds the training, benchmark and checking scripts, and `site/` the Pages site.

### What lives where

| Rust | Kotlin |
|---|---|
| graph validation, readiness, run status, retries, cancellation, deadlines, spend and budget holds, the dispatch decision | the project, run and definition models; planning; policy; every effect: provider sessions, repositories, tools, storage |
| memory banks, recall, consolidation, habits | when memory is read and written, the model calls it asks for, the memory panels |
| the live world's state for each frame, its light and its geometry | the world's scene, GPU drawing, the HUD |
| hosted-model streaming, failure rules, local MCP processes | request building, credentials, Source choice |

### Inside `:shared`

`commonMain` holds everything portable, with `androidMain` and `desktopMain` beside it. Four source sets compile into both JVM targets: `jvmNativeMain` (the Rust bindings), `jvmArchiveMain` (archives), `jvmOrtMain` (on-device ONNX models) and `jvmSandboxMain` (the script sandbox).

The packages under `commonMain/.../geministrator/`:

| Package | Holds |
|---|---|
| `domain` | workflow, task, run, role, artifact and project models |
| `workflow` | the engine, the runtime coordinator, the Kotlin side of the run machine, executor integrations, launch, rerun, fork, approval; `improvement`, `refinement`, `schedule` below it |
| `events`, `log` | the executor-neutral, hash-chained event journal and the run log |
| `persistence` | the workflow store, snapshots, `.ive` project files |
| `orchestration` | the planner, plan review, the local orchestration clerks |
| `queen`, `research` | the Queen, the Nanny and the Antagonist, collective answers, blockers, bounded research |
| `memory`, `retrieval`, `vector` | the memory layer's Kotlin side, context retrieval, vector indexes |
| `providers`, `inference` | the provider contract, command-line and on-device agents, the local model catalog, BITCOS and compound inference |
| `mcp`, `duplex` | the MCP host, consent and elicitation gates; the duplex agent bus |
| `a2a`, `control`, `chat`, `gateway`, `hostbridge` | the A2A server and client, the control API, chat bots and the envelope their messages arrive in, joins from other agent programs |
| `distributed` | the compute pool's client and worker |
| `azphalt`, `addons`, `template` | Azphalt packages, add-ons, step templates |
| `tour`, `intro` | the tutorial and the check-ins |
| `scheduling`, `share`, `update` | which on-device model work goes first, sharing with the maintainer, app updates |
| `policy`, `net`, `telemetry`, `prompts`, `agentui` | policy decisions, network safety, trace export, prompt history, agent questions |
| (package root) | `App`, the world and its HUD (`Spatial*`, `World*`, `Creature*`), `ApplicationRuntime*`, settings sections, stores |

## Work, roles and executors

A workflow node is a unit of work, not another word for an agent. `TaskDefinition.roleId` is optional responsibility; `TaskDefinition.executor` says who or what does the work. A task with a role and no executor resolves through `effectiveExecutor()` to its role's [execution source](ROLE_EXECUTION_SOURCES.md), which is an agent unless the role says otherwise.

The executors are: a role's agent, a GitHub Action, a script, a test runner, a deployment, a repository operation, a human approval, an external service, a nested workflow, and any of these placed on another device (`TaskExecutor.Distributed`). Work that is not an agent's needs no invented role.

`TaskRun` keeps the resolved executor apart from `assignedRoleId`, `assignedProviderId`, `providerRunId` and `externalRunId`.

Roles are data: identity, instructions, capabilities, authority and a budget class. The roster (`aiveBuiltInRoles`) is the built-in roles, the Hall Monitor and the [starting role templates](../Step-Templates.md#starting-roles-and-budget-classes). The Antagonist is always enabled, like the Queen. Different providers can staff a role without changing its meaning. In the world the keeper changes a role on the **Role** tab of the creature's card: its standing instructions, preferred Source, [how its work is done, what it can read and write](ROLE_EXECUTION_SOURCES.md), and its budget.

The saved role collection is what new workflows are built from. Starter steps and the test and environment steps the app adds find their role by authority, not by a fixed role ID. A removed role is kept as a disabled definition, so an old or running workflow can still resolve it.

## Definitions, runs and the run machine

`WorkflowDefinition` is immutable structure: tasks, dependencies, acceptance requirements, policies, gates, responsibility and executors. `WorkflowRun` and `TaskRun` are durable state: status, attempts, resolved executor, provider and external run IDs, artifacts, blocking reasons and progress. A run may continue others (`parentWorkflowRunIds`: one parent for a continuation, several for a merge), and memory takes its lineage from that ([workflow banks and lineage](../Memory-layer.md#workflow-banks-and-lineage)).

The rules that move a run are the Rust run machine (`aive_core::workflow::run::RunMachine`), one for each live run. The coordinator ticks once a second. On each pass Kotlin gathers facts (what a session reported, whether an integration is available, what was spent, the keeper's pause) and steps the machine with them. The machine answers with changes to the run, journal entries and effects. Kotlin performs the effects (start a session, poll it, cancel it, ask an executor), keeps the artifact bodies and stores the result. The machine reads no clock and does no I/O, so the same inputs give the same run. The design is in [the run loop](../RUST-ENGINE-RUNLOOP.md); the Kotlin side is `WorkflowRunMachine.kt`, `RunMachineDriver.kt`, `RunFacts.kt`, `WorkflowEngine.kt` and `WorkflowRuntimeCoordinator.kt`.

Between them they own DAG validation (every task must have an executable path), readiness and blocking, bounded parallel dispatch, approvals, deadlines, spend and budget holds, reconciliation, retries and escalation, and resuming after the process dies.

**Cancelling** cascades. The run and its unfinished tasks are cancelled and stored, and their provider sessions stopped. Then each unfinished system task with an `externalRunId` is cancelled through its integration: a GitHub run is cancelled, a nested child cancels through its own coordinator, a distributed task cancels its lease. Those calls are best effort, can be repeated, and run after the local cancellation. One that fails is recorded as `ExternalRunCancelFailed` and does not stop the others.

**Progress** belongs to the task run. An exact fraction from the executor is kept as it is; otherwise the app shows the executor's own status words and no percentage.

**Events** do not depend on the executor. `ExecutorAssigned` names the executor and the optional role for every task; agent work adds `AgentAssigned`. The journal is a hash chain.

### Running again from a task

A finished run can be run again from one of its tasks: **Run again from here** on the creature's card. The finished run is never reopened. A new run in the same project continues it (`ApplicationRuntime.rerunFromTask`, planned by `TaskRerunPlanner`):

- The chosen task and everything after it start fresh at attempt 1. Earlier attempts stay in the finished run.
- A task that completed, or was skipped, and depends only on such tasks keeps its result. Its artifacts are copied under the new run's IDs and marked `carriedFrom`. Unfinished work runs again.
- A repository change that runs again always waits for a fresh approval. If no unconditional approval before it runs again, its approvals run again too.
- The new journal opens with `WorkflowCreated` and `TaskRerunRequested`. The new run is put on show. If the run it continues was still live, that run is cancelled first; other live runs go on.

The runtime also accepts an edited objective, written into a copy of the definition, or a replacement for a completed task's text (`TaskRerunRequest`). The world offers neither.

### Forking from a tick

The timeline can branch a run from any point of its journal with changed limits (`ApplicationRuntime.forkFromTick`, `TimelineFork`). What had completed by that tick keeps its result; the rest starts fresh under the new role budgets, step allowance or objective. The parent run and its journal are not touched.

## Plan approval

The plan gate belongs to the engine, not the provider. For a task that needs an approved plan, the engine asks the chosen provider to draft one (`AgentProvider.draftPlan`) before any run exists and holds the task at `AwaitingApproval` with it. Nothing has started, so a restart only restores the plan, and a rejection has no session to cancel; the retry drafts again. Approval makes the task `Ready`, and the run starts with the plan in an `Approved plan` context block and no second gate. If the provider refuses to draft, the task fails with its reason and follows its retry policy.

A provider whose `draftPlan` returns null plans inside its own run instead (`PlanGenerated`, then `approvePlan`).

## Providers and Sources

A **Source** is a way into a model that the keeper has connected; a **provider** is the adapter behind it. Payloads, credentials and event formats stay inside the adapter. Sources (Evolve › Sources, Local agents and Remote agents) are:

- hosted model APIs, through the native adapters or the OpenAI-compatible one, a few of them without a key;
- the keeper's own endpoints;
- language models installed from the Store, on-device text models and installed local models;
- command-line agents installed on the device ([Local CLI agents](../Local-CLI-Agents.md));
- sites the keeper signed in to ([Web sessions](../Web-Sessions.md));
- remote A2A agents ([Agent directory](AGENT_DIRECTORY.md)).

Repository work has its own agents: OpenCode on GitHub Actions for a linked GitHub repository, the GitLab workspace agent, and the desktop's local workspace agent. The last two return validated file changes and commit them to a branch; neither runs repository code.

**The model and the thinking level are chosen per Source** (`ModelChoices.kt`). For each Source the keeper picks a model and an amount of thinking, from off to max; with nothing picked, both are "as it comes". An API is asked in the request, a command-line agent with its flag, and a chat site on its own page. A run keeps the choice it began with, and a change applies from the next run. If a model refuses the amount asked for, the request goes again without it and the Source says so.

Selection applies only to agent work. The registry never picks an `explicitOnly` provider by itself: it runs only as a role's preferred provider or when a task names it. Every selection asks `supportsRepository`, also when there is none, so an agent that works only inside a repository never gets other work. `canStaff` answers the same question for planning: the planner is offered only roles some agent can take.

What a request may send, how prompts are reused and how spend is counted are in the [threat model](../THREAT_MODEL.md) and [Prompt caching](PROMPT_CACHING.md).

## Artifacts and evidence

Workers pass each other artifacts and events, not a shared transcript. An artifact is requirements, research, a plan, a code change, a test result, a review, a pull request and so on, labelled with where it came from. Verification rests on evidence, not on a worker saying it is done.

## The world

The 3D world is the only UI. `SpatialHiveScreen` and `SpatialHiveField` draw it from the live run, and the HUD (`WorldHud.kt`) floats over it. A task is a creature, a dependency is tissue between two creatures, and a task not yet started is an egg. The projection invents nothing: a measure the run has not reported is left out, not drawn as zero. Where the device cannot draw the world, it says so in a plain message; there is no flat fallback.

There are three ways to interact:

1. **The chat**: everything said, as a tree by creature. The mailbox counts what waits on an answer and opens the chat filtered to it.
2. **Asks**: a card for each decision waiting on the keeper, such as a plan, a permission or an agent's question.
3. **Places**, from the rail at the bottom: **Swarm**, **Train**, **Memory**, **Evolve** and **Settings**. One panel is open at a time, and a place is drawn only when there is something to do in it.

Selecting a creature opens its card (Overview, Steps, Role, Memory). A run has a timeline that can be scrubbed and forked.

[The keeper's decisions](../Keepers-Room.md) describes each part and the rulings behind it. [The navigation map](../Navigation-Map.md) lists everything that can be reached.

## Storage

Workflow state is in SQLite on Android and desktop, memory in one database per run, and the keeper's non-secret choices in small settings. Provider credentials, tokens, signing keys and secret values are never in workflow storage; a workflow may carry only the **name** of a secret. See [Persistence](PERSISTENCE.md) and the [privacy policy](../PRIVACY.md).

## Delivery

A pull request is checked by Android CI, Build and Deploy and, when their code changes, the Rust workspace and the BITCOS engine. A push to `main` also builds and publishes:

- `HereLiesAz/workflows` builds the signed GitHub APK (`android-github-release.yml`) and the Linux, Windows and macOS installers and terminal programs (`desktop-release.yml`), and publishes them as one release per merge. Native libraries are checked for 16 KB alignment.
- `multiplatform.yml` (Build and Deploy) runs aive's own checks and deploys the Pages site, including the privacy and terms pages generated from `docs/`. It publishes no release.
- Google Play is published by the central `android-play-release.yml` run in `HereLiesAz/workflows`, not from this repository.

The build runs on JDK 21 and every module targets JVM 21 bytecode. H2G2 and Conveyance come from public JitPack releases.

Which workflows run here and which run centrally is in [CI](../CI.md), the version rules are in [Versioning](../VERSIONING.md), and the build commands are in [Building](../BUILDING.md). A workflow that is not CI must be submitted to `HereLiesAz/workflows` first; the sync rejects one it does not know.
