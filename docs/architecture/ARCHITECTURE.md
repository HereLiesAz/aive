# The Aive architecture

## Product definition

The Aive is a persistent collective intelligence implemented in Compose Multiplatform, with a governed workflow runtime for intentional action.

> The Aive is the intelligence. Its specialists are its cognitive organs.

The architectural target is one conversational hive mind: specialists independently consult, deliberate, recruit and synthesize; the Queen facilitates. Workflows are downstream execution instruments, not the unit of cognition. The existing runtime turns an objective into explicit governed work, establishes dependency and verification structure, assigns executors, observes runs and surfaces human decisions. Retain those guarantees while migrating toward [Collective cognition](COLLECTIVE_COGNITION.md), which specifies the target, boundaries and acceptance criteria.

The Aive is not an IDE. Source editing, terminals, and generic filesystem tooling are outside the product boundary.

## First principles

1. A task describes **what must happen**.
2. A role describes **responsibility and authority**.
3. An executor describes **who or what performs the work**.
4. A provider is one possible execution mechanism, not workflow semantics.
5. Dependencies are explicit edges in a DAG.
6. Parallelism is derived from the graph and policy.
7. The same worker should not define, execute, and certify its own work when independent verification is available.
8. Human intervention happens through explicit gates and decisions.
9. Provider or executor failure must not corrupt durable workflow state.
10. The UI projects runtime truth; it does not invent a second source of execution state.

## Targets

- Android — namespace `com.hereliesaz.aive`; application ID `com.hereliesaz.aive` for both the `play` and `github` flavors (GitHub installs made under the earlier ID do not upgrade in place)
- Desktop JVM
- Independent headless JVM runtime (`cliApp/`), sharing the same engine and policy boundary
- Web (WebAssembly; the browser app is a preview for 1.0)

Shared code must remain portable across all four targets.

## Active modules

~~~text
shared/       domain, workflow engine, policies, persistence, memory, the 3D world and its HUD (Compose)
providers/    provider adapters: llm (native and OpenAI-compatible hosted adapters)
computeRelay/ distributed compute relay server (JVM)
mcpBridge/    stdio MCP server that talks to the running desktop app's control API (docs/MCP.md); shares no code with the app
androidApp/   Android launcher
desktopApp/   Desktop launcher
cliApp/       Headless JVM runtime, terminal launcher and local control daemon
webApp/       browser launcher
~~~

Outside the Gradle graph: `relay/` (the remote-access relay) and `connector/` (the Claude connector) are Cloudflare Workers tested with plain Node; `native/bitcos` and `native/djl-tokenizer` are Rust crates; `tools/` holds the standalone tooling (the training and benchmark scripts); `site/` is the Pages landing page.

The root Gradle settings are the authoritative active build graph.

### Inside `shared/`

Source sets: `commonMain` (everything portable), `androidMain`, `desktopMain`, `wasmJsMain`, `webMain`, and `jvmArchiveMain` (JVM-only archive code compiled into both JVM targets).

The packages under `commonMain/.../geministrator/` are:

| Package | Holds |
|---|---|
| `domain` | workflow, task, run, role, artifact and project models |
| `workflow` | the engine, the runtime coordinator, executor integrations, launch, rerun, approval, deadlines, spend breakers; `improvement`, `refinement`, `schedule` below it |
| `events`, `log` | the executor-neutral event journal (hash-chained), the run log |
| `persistence` | the workflow store (SQLite on Android and desktop, Settings on web), snapshots, `.ive` project files |
| `orchestration` | the planner, plan review, local orchestration specialists and utilities |
| `queen`, `research` | the Queen, the Nanny and the Antagonist (disputes, suggestions, takeover), collective answers, bounded research |
| `memory`, `retrieval`, `vector` | the memory layer, context retrieval, vector indexes |
| `providers`, `inference` | the provider contract, on-device text, local model catalog, BITCOS and compound-inference fabrics |
| `mcp`, `duplex` | the MCP host, consent and elicitation gates, the script sandbox; the duplex agent bus |
| `a2a`, `control`, `chat` | the A2A server and client, the local control API, chat-bot bridges |
| `distributed`, `mesh` | the compute pool client and worker; mesh primitives (no platform builds a mesh transport yet) |
| `azphalt`, `addons`, `template` | Azphalt packages and the design language, add-ons, step templates |
| `tour`, `intro` | lesson creatures, check-ins and the tutorial machinery |
| `policy`, `net`, `telemetry`, `prompts`, `puppet`, `agentui` | policy decisions, network safety helpers, OTLP trace export, prompt history, puppet rigs, declarative agent questions (the world does not draw the form yet; see [Agent-UI](../Agent-UI.md)) |
| (package root) | `App`, the world and its HUD (`Spatial*`, `World*`, `Creature*`), `ApplicationRuntime*`, settings sections, stores |

## Work, roles, and executors

A workflow node is a unit of work, not a synonym for an agent.

`TaskDefinition.roleId` is optional responsibility/authority metadata. `TaskDefinition.executor` identifies who or what performs the task. Existing role-backed definitions without an explicit executor resolve through `effectiveExecutor()` to `TaskExecutor.RoleAgent`, preserving compatibility while keeping execution semantics separate from responsibility.

The current executor model represents:

- role-backed provider agents
- GitHub Actions
- scripts
- test runners
- deployments
- repository operations
- human approvals
- external services
- nested Aive workflows
- distributed placement of another executor on a remote compute node (`TaskExecutor.Distributed`; see [Distributed compute](DISTRIBUTED_COMPUTE.md))

Non-agent execution does not require a fabricated employee role. A GitHub Action, deployment, or repository operation may legitimately have no `roleId` at all. A human approval may still carry a responsibility role while remaining a human executor rather than an agent.

`TaskRun` persists the resolved executor independently from `assignedRoleId`, `assignedProviderId`, `providerRunId`, and `externalRunId`. The workflow engine dispatches provider-backed work through the provider/session boundary, moves human executors into explicit approval state, and exposes `completeTask` for externally driven system executors to report artifacts, external run IDs, and completion without pretending to be agent sessions.

Cancelling a run (`WorkflowRuntimeCoordinator.cancel`) cascades. The run and its unfinished tasks are cancelled and persisted, and its provider sessions are stopped. Then, for every unfinished system-executor task that holds an `externalRunId`, the coordinator calls `TaskExecutorIntegration.cancel` (default: no-op). GitHub Actions cancels the workflow run (`POST /repos/{owner}/{repo}/actions/runs/{id}/cancel`; a `409` for a finished run counts as done). A nested workflow cancels its child run through the child's own coordinator, which repeats the cascade down the tree. A distributed task cancels its relay lease. An external service task calls `ExternalServiceClient.cancel`. Remote cancels are best effort and idempotent, and they run after the local cancellation, outside the cycle lock. One that throws is recorded as an `ExternalRunCancelFailed` event, and the rest still run. Tasks whose work the compute mesh holds (`RemoteComputeCoordinator`, `externalRunId` starting `mesh:`) are cancelled through the coordinator's own `cancel`, which asks the mesh transport to cancel the lease group, and are recorded the same way when that fails. No app builds a `RemoteComputeCoordinator` yet (`ApplicationRuntime` passes none), so a run's compute placement only blocks or runs locally today; the mesh path is exercised by tests with a fake coordinator.

## Swarm model

Built-in responsibilities include:

- Orchestrator
- Product Manager
- Researcher
- Architect
- EPA Representative
- UX Designer
- Implementation Engineer
- Crash Test Dummy
- QA Engineer
- Adversarial Reviewer
- Code Reviewer
- Recovery Engineer
- Release Engineer

The roster also holds the Planner, Reviewer, Trainer and Worker, the Antagonist (always enabled, alongside the Queen), the Hall Monitor and a set of starting role templates (`aiveBuiltInRoles`).

Roles are data. They carry responsibility, instructions, capabilities, and authority. A role can be staffed by different providers without changing its meaning. The keeper edits a role's standing instructions and preferred Source in the **Role** tab of the creature's card; the role's id, authority and needs stay as they are.

## Workflow definition and run state

`WorkflowDefinition` is immutable execution structure: tasks, dependencies, acceptance requirements, policies, gates, responsibility, and executor declarations.

`WorkflowRun` and `TaskRun` are durable state. A run may continue other runs (`WorkflowRun.parentWorkflowRunIds`: one parent for a continuation, several for a merge); memory derives its workflow lineage from these. Each run has its own memory bank and reads its ancestors' banks through, and the other runs of its project read-only ([`docs/Memory-layer.md`](../Memory-layer.md#workflow-banks-and-lineage)).

`WorkflowRun` and `TaskRun` carry status, attempts, resolved executor, responsibility assignment, provider/external run identifiers, artifacts, blocking reasons, and progress.

### Running again from a task

A finished run (completed, failed or cancelled) can be run again from one of its tasks (`ApplicationRuntime.rerunFromTask`, planned by `TaskRerunPlanner` in `shared/.../workflow/TaskRerunPlanner.kt`). In the world this is the **Run again from here** verb on the creature's card in a finished run; it sends the task unchanged. The edited-objective and replaced-output forms below are runtime API only: their panel (`RerunFromTaskPanel`, in `RunLineageLaunch.kt`) is not drawn in production. The finished run is never reopened: its tasks are terminal (`TaskRunTransitions`) and its journal says it ended. Instead a new run in the same project continues it (`parentWorkflowRunIds = [the finished run]`):

- The chosen task and everything downstream of it (through `dependsOn` and condition targets) start fresh: not started, attempt 1 in the new run, no artifacts. Earlier attempts and their artifacts stay in the finished run as history.
- Every other task that completed (or was skipped as a branch not taken) and is fed only by such tasks keeps its result. Its task run and artifacts are copied under the new run's ids, each artifact marked `carriedFrom` with the original's id, so the two runs never share a stored artifact. Work that had not finished runs again.
- An edited objective is written into a copy of the definition under a new id; the finished run keeps showing the definition it ran. An unchanged objective reuses the definition.
- Instead of an objective, the keeper may replace a completed task's text output (`TaskRerunRequest.replacementOutput`). The task keeps its place, its text artifacts are replaced by one artifact marked `editedBy: keeper` and `replaces`, and only what follows it runs again.
- A repository change that runs again always waits for a fresh approval: if no unconditional `HumanApproval` ancestor of it runs again, its approvals and what follows them run again too. Replacing an output that sits behind such an approval is refused.
- The new run's journal starts with `WorkflowCreated` and `TaskRerunRequested` (the task, the run it came from, the tasks that run again, any edited objective, whether the output was replaced). The new run becomes the active run; a live run it replaces is cancelled, as on a launch.

The engine owns:

- DAG validation, including the requirement that every task has an executable path
- readiness and blocking
- bounded parallel dispatch
- executor/provider selection for role-backed work
- explicit human approval transitions
- externally reported system-executor completion
- plan approval
- progress reconciliation
- artifact collection
- independent verification
- retries and escalation
- durable state transitions
- resume after process death or restart

## Progress

Progress belongs to `TaskRun`, not to agents.

An executor may provide an exact fraction. When it does, the runtime preserves that value. Some executors provide only qualitative progress. In that case The Aive shows their status message (the card's Focus line and the log) and lifecycle state, and no percentage.

This makes the same UI capable of representing both a provider activity like “Writing tests” and an automated executor that knows “7 of 11 steps complete.”

## Events

Workflow events are executor-neutral. `ExecutorAssigned` records the concrete executor plus optional responsibility role for every task. Role-backed agent work may additionally emit the legacy/specialized `AgentAssigned` event where provider-agent history is useful, but agent assignment is no longer the universal workflow concept.

Task start, completion, failure, retry, escalation, approval, artifact, and workflow terminal events remain independent of executor type.

`TaskRerunRequested` opens the journal of a run started by running a finished run again from a task (above).

## Plan approval

The plan gate belongs to the engine, not the provider. For a task that requires plan approval, the
engine asks the selected provider to draft a plan (`AgentProvider.draftPlan`) before any run exists
and holds the task at `AwaitingApproval` with that plan (`TaskRun.isHeldAtEnginePlanGate`). Nothing is
started, so a restart only restores the persisted plan and a rejection has no session to cancel; the
retry drafts again. Approval makes the task `Ready`, and dispatch starts the run with the plan in an
`Approved plan` context block and no second gate. A provider refusal while drafting fails the task with
the provider's reason through the task's retry policy. Remote compute leaves an approved plan to the
local provider that drafted it.

Every bundled provider drafts this way: text LLMs draft a plan-only answer, the GitLab and Local
workspace agents execute the approved plan text, and OpenCode's draft discloses a workflow
install/update, so approving it is the consent that change needs. A provider whose `draftPlan` returns
null still plans inside its run (`PlanGenerated` → `approvePlan`).

## Provider boundary

Provider adapters translate external APIs into neutral runtime contracts.

Registered agent providers are built from the configured credentials:

- OpenCode on GitHub Actions (`OpenCodeActionsAgentProvider`) — the automatic coding agent for linked GitHub repositories; it needs only the linked GitHub token.
- Text LLM providers from `providers/llm` — native OpenAI, Anthropic, Gemini, and xAI adapters plus OpenAI-compatible hosted providers.
- GitLab workspace agent (`providers/llm`) for linked GitLab repositories, and the Desktop-only local workspace agent for linked Local Git projects. Both return validated file changes and commit them to a branch; neither executes repository code.

A provider may declare itself explicit-only (`AgentProvider.explicitOnly`): the registry then never selects it automatically, and it runs only as a role's preferred provider or when a task requires it by ID. Every selection asks `supportsRepository(repository)`, also when the run has no repository, so an agent that works only inside one (OpenCode on GitHub Actions) never gets repository-less work. `canStaff(required, repository)` answers the same question for planning: the planner's role list holds only roles some agent can take for that repository (all of them when none can, so the failure names the gap), and `WorkflowDefinitionPreparer` adds test-design steps only when some test-authoring role can be staffed. Provider-specific identifiers, payloads, credentials, and event schemas stay inside each adapter.

Jules was removed in 0.9.6.

Remote A2A providers are found through the read-only [Agent Directory](AGENT_DIRECTORY.md) engine, which has no surface in the world today (its screen was removed in 0.91). The public registry supplies *leads*, not authenticated identities or auto-routable providers; the keeper must separately connect and assign one. Agent Cards are re-read at invocation with same-origin restrictions and explicit-only provider routing. New providers implement the same neutral contracts without changing workflow semantics. Provider selection is only relevant to role-agent executors; system executors do not pass through the agent-provider registry.

## Artifacts and evidence

Workers and systems communicate through explicit artifacts and events rather than implicit shared transcript inheritance.

Examples include requirements, research, architecture, plans, code changes, test results, reviews, verification evidence, failure analysis, pull requests, and release outputs.

Verification and integration decisions should rely on concrete evidence rather than a worker merely claiming completion.

## The world

The 3D world is the only UI. There are no screens, tabs, dialogs or pages: the world is drawn by `SpatialHiveScreen` / `SpatialHiveField` (`shared/.../Spatial*.kt`) from the live run, and the HUD (`WorldHud.kt`) floats over it. The Material shell, the Keeper's Room, the Swarm, Messages, Memory-web, launch, Azphalt store, role editor and Train screens, and the technical inspector were deleted (consolidation C1, 0.91; see [`tasks/consolidation-plan.md`](../archive/consolidation-plan.md)). The workflow mindmap went with them (`WorkflowMindMapProjection` remains, with tests only).

### What is drawn

Each creature is projected from real run state (`projectWorkflowTerrarium`, `projectTissue`, `projectBirths`): a task is a creature, a dependency is tissue between creatures, a task not yet started is an egg, and a strand carrying an artifact shows it. The projection invents nothing: a measure the run has not reported is left out, not shown as zero. Where the device cannot draw the world, `SpatialHiveScreen` says so in a plain message; there is no flat fallback.

### The HUD

- **Header:** the wordmark, a view button (the camera's hand controls, shown only when asked for), and the mailbox (an envelope: its badge counts what waits on the keeper, and its dialog lists the creatures and asks waiting and every message said). Settings is not in the header.
- **Rail of places** along the bottom edge on every layout: Colony, Train, Memory, Evolve (`HudPlace { Colony, Train, Memory, Evolve }`), then Settings as the last item. A place is drawn only when there is something to do in it. Colony is always there; Memory appears with a run or where the platform has memory settings; Train with a selected creature whose role can be trained; Evolve wherever there is a place or settings to offer (it holds every way into a model, and Breed). There is no Work place: the kept runs live in the Colony dialog.
- **Panels** float over the world in frosted "HUD glass" (`HudCard`, `HudAction`, `HudField`, `HudSwitch`, `hudSerif`, `hudCaps`). One place panel is open at a time.

### Three forms of interaction

1. **The log** (`WorldLog`): what the hive says. Lines only.
2. **Asks** (`WorldPrompts`, `WorldAsks`): a stack of cards at the bottom, one per decision waiting on the keeper: the plan decision, the Antagonist's takeover plea, the Queen's suggestions, MCP consent, MCP elicitation, the spend-stop lift, and the platform's Android update and crash notices. A gate holds its question, so a layout change loses nothing.
3. **Place panels** (`WorldPlacePanel`), plus the Settings panel, the last item of the rail.

### The creature card

Selecting a creature opens its card: a header and the tabs **Overview**, **Steps**, **Role** and **Memory** (the notes the creature wrote or was given, `memoryNoteRefs`; only when there are some). Overview shows State, Focus, Collaboration and Capabilities. Capabilities are real measures only (Integrity, Echo, Reserve, Budget left, where the run reports them) plus the role's Authority, Needs, Tools and Prefers lines; there is no level and no invented score. Steps shows the attempt, tokens spent and artifacts made. Role holds the keeper's standing instructions and preferred Source. A creature that needs the keeper carries the verbs Approve, Reject plan, Retry and Stop, and, in a finished run, **Run again from here**. On a desktop window the card sits under the header at the right; on a phone, a tablet and the web it is a sheet above the rail.

### Places

- **Colony:** the kept runs (open one), a search line once there are more than four, and **Merge** (pick two or more runs, say what the merged hive should do; the new run continues from all of them). A finished swarm's next feed continues it.
- **Train:** a line naming what the selected creature's role should get good at; it starts a training swarm.
- **Memory:** the note panel floats over the world, with a note's links and backlinks as rows.
- **Evolve (Breed inside it):** the ways into a model (Sources, Local agents, Tools, Remote agents, Store), then the children a finished run hatched and the keeper has not adopted (`evolveChildrenOf`, `WorldPlaces.kt`), each with **Adopt**, which enables the role. It also lists the ledger's improvement proposals (not the queen's, which are Ask cards) with Adopt / Dismiss / Undo, through `ImprovementAdoption` and a `WorkflowLibraryHost` that `App.kt` builds. It opens with what the stable hatched until the keeper marks it Seen.

### Settings

Settings (the last item of the rail) holds **This device** (local planner, local orchestration specialists, on-device small tasks, the agent server / A2A with its token and LAN allowlist, remote access, crash reports, and a line for each platform limit) **Other devices** (the compute pool: relay, pool, device name, tokens, sharing, enrolled nodes, leave pool), **Chat bots**, **Traces**, **Entire** and **Setup file**. The other sections live in the dialog of the place they belong to, each present only where the platform offers it: **Evolve** holds **Sources** (providers, and the global spend caps per run and per hour), **Local agents**, **Tools** (MCP servers, the script sandbox, research switches), **Remote agents** and **Store** (the Azphalt workflow, role and model packages: search, read who signed one and what it asks, install); **Colony** holds **Repositories** (the token for repository services), **Schedules** and **Artifacts**; **Memory** holds Memory. See [Keepers-Room.md](../Keepers-Room.md).

### Camera

Dragging orbits; right-drag, middle-drag or shift-drag pans; the wheel zooms (Mouse scheme). Under the Trackpad scheme, two-finger scroll orbits, shift pans, and ctrl or a pinch zooms. The scheme is the keeper's choice, kept on the device (`PointerScheme`). The camera bar opens on request.

### Planned, not built

The stable's starter picker and breed assignment, language-model packages that need a key in Evolve › Store.

## Persistence compatibility

The current persistence schema is `3`. Schema `2` introduced executor-neutral task definitions and task runs (schema `1` role-backed tasks/runs are mapped to `TaskExecutor.RoleAgent`); schema `3` rewrites legacy provider and GitHub artifact IDs to include the task attempt so retries cannot collide. Migrations preserve workflow IDs, task-run IDs, statuses, provider IDs, artifacts, and progress, and are written back immediately.

`WorkflowPersistenceFactory.durable` is the one store per process. Android (`aive-workflows.db`) and desktop (`~/.aive/workflows.db`) use `SqlWorkflowPersistence`: one SQLite row per project, definition, run, event, role, artifact and approval gate. The web build keeps `SettingsWorkflowPersistence`, whose snapshot lives under `geministrator.workflow.persistence.v2`; it is a preview for 1.0. Both write the same JSON, so whole-store export and import and `.ive` project files are identical across backends. See [Persistence](PERSISTENCE.md) for detail.

The keeper's own non-secret choices (the camera scheme, layout positions, drafts) go through `DurableUiStateStore` and small per-device settings. Secrets stay in the platform's secure stores.

## Human attention

Asks are for unresolved decisions and gates, not general conversation: the world's Asks stack (see [The world](#the-world)) carries each decision as a card, and the mailbox lists the creatures that wait. Human attention is scarce and is requested only when policy or judgment actually requires it. `inboxEntries` still decides what waits on the keeper (plan approval, task approval, nested approval, escalation, a question, a spent budget); no Messages screen draws it.

## Security boundary

Workflow persistence must never contain provider credentials, OAuth tokens, private signing material, or secret values. The runtime may persist references to required secret names, but secret values belong in platform-secure credential handling or an external service boundary.

See the [privacy policy](../PRIVACY.md) for user-facing data handling.

## Delivery

`.github/workflows/multiplatform.yml` is the canonical CI/CD workflow.

Pushes to `main`:

- run shared workflow tests
- test and compile provider targets
- test the Claude connector Worker (Node)
- build Android release artifacts
- build a Desktop distribution
- build the Wasm web app
- upload Android and Desktop artifacts
- derive the four-part public build version through the centralized `HereLiesAz/workflows` version action
- publish exact-build assets into the grouped GitHub Release through the centralized release action
- deploy the Pages site: the intro page at the root, the apps page under `/apps/`, the privacy and terms pages (generated from `docs/PRIVACY.md` and `docs/TERMS_OF_SERVICE.md` by `site/legal_pages.py`), and the Aive web app under `/app/`. Everything but `/app/` is static, staged by `site/stage.sh`, and deploys independently of the builds: when the web app artifact is missing, the site still deploys without `/app/`.

The build runs on JDK 21, and every module (Android included) targets JVM 21 bytecode. H2G2 and its Conveyance dependencies resolve their published Kotlin Multiplatform metadata and platform variants from public JitPack. Android, desktop and Wasm use the same release coordinates; no composite source checkouts or Maven Local substitutions are required.

The sideloaded GitHub-flavor APK is built and signed by `multiplatform.yml` (the `android-keystore`
action, then `assembleGithubRelease` and `bundlePlayRelease` with a timestamp-derived monotonic
`versionCode`). It checks the native libraries' 16 KB alignment on every event and again on the signed
Play bundle, uploads the signed APK, the R8 mapping and the Play bundle as workflow artifacts, and the
`release` job attaches `TheAive-<version>-android.apk` to the grouped release alongside the desktop
installers. Publishing to Google Play tracks is done by the central `HereLiesAz/workflows`
`android-play-release.yml` run, not here.

The checked-in release line remains four-part (`MAJOR.MINOR.PATCH.BUILD`; `versionName` in
`version.properties`). Exact builds keep immutable four-part Git tags, while GitHub Release objects
group many builds. Asset filenames retain the exact build number so multiple builds coexist safely.
The version calculation, release grouping, legacy-release migration, and collision policy live in
`HereLiesAz/workflows` (see [Versioning](../VERSIONING.md)); Aive's workflow only produces
Aive-specific artifacts and delegates those semantics.

### Workflow centralization

Every workflow in `.github/workflows/` follows the `HereLiesAz/workflows` policy:

- **Target-local CI** (`local`, `ci: true` in the central registry): `multiplatform.yml`
  (Build and Deploy), `android-ci.yml`, `bitcos-engine.yml` and `dependency-submission.yml` run
  in this repository and declare themselves with the central `ci-report` action. Release
  semantics inside `multiplatform.yml` come only from the central `four-part-version` and
  `minor-grouped-release` actions; the desktop installers take their version from the same
  central action through the `version` job. The signed GitHub APK is built here, but Google Play track publication is not in this repository:
  the central `android-play-release.yml` builds the `playRelease` bundle and publishes it to the
  internal track.
- **Centrally executed** (trackers carrying `# centralized-by: HereLiesAz/workflows`):
  `live-runtime-verification.yml`, `security-review.yml`,
  `orchestration-specialist-training.yml`, `android-play-release.yml`, `aive-opencode-agent.yml`,
  and the Worker deploys `relay-deploy.yml` and `connector-deploy.yml`. Do not edit trackers; the sync rewrites them.
  Orchestration training is fire-and-forget: the central run submits the Kaggle kernel and exits,
  and Kaggle reports its result back through the central Worker.

A new non-CI workflow must be submitted to `HereLiesAz/workflows` first; the sync rejects an
unregistered one.
