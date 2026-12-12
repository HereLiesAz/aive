# Completed work items

The checked items of the lists that [`../roadmap.md`](../roadmap.md) replaced, kept as they were written: the product roadmap (`TODO.md`), the working list (`tasks/todo.md`) and the 1.0 readiness plan (`tasks/v1-readiness.md`). Sections whose items were all closed are here whole. What shipped, by date, is in [`../../CHANGELOG.md`](../../CHANGELOG.md); these lines are the older record and may name screens that no longer exist.

## From TODO.md

### P0 — Compound inference foundation
- [x] Document the compound-inference architecture and preserve the existing human-like memory/reconsolidation authority boundary.
- [x] Keep memory contrasts apart: deterministic frame/filler contrast detection (with an entity alias table) bars contrasting memories from condensation for every engine; divergence markers, an add-only variant register and deliberation records are stored; recall returns divergent partners as one unit by default; only the engine writes `Supersedes`, and only on exact sentence coverage.
- [x] Let a running agent record a deliberation (`MemoryTool.deliberate`) from its session; the `/deliberate` session command that once did this was retired for agents (the owner's model has `/remindme` as the only command; docs/Memory-model-gap.md).
- [x] Add provider-neutral compound-inference strategy and direct genealogy contracts.
- [x] Attach baseline single-model compound-inference metadata to every `AgentTaskRequest`, including direct dependency artifact ancestry.
- [x] Populate complete workflow/project/task/role coordinates before provider dispatch so genealogy is fully namespaced without fallback inference.
- [x] Persist the genealogy graph and expose it to verification/aggregation without turning it into a truth database.
- [x] Add genealogy governance for common ancestry, unsupported consensus, circular derivation, missing evidence, and independence checks.
- [x] Establish the Blueprint-style runtime fabric: model/agent registry, data registry, typed stream fabric, task/data planning boundary, and provider resource telemetry for provider-backed inference.
- [x] Persist/restore inference registries, streams, and resource history, and ingest non-agent executor evidence directly instead of only when it later enters model context.
- [x] Make task/data planning resource-aware and capable of choosing an implemented execution topology rather than only honoring the already-authorized strategy.
- [x] Implement centralized mixture-of-agents as a governed proposer → genealogy gate → aggregator → verifier subgraph with bounded candidate and aggregation budgets.
- [x] Generalize the Epoch-8 FP16/INT8/LoRA specialist assets into a reusable local model library with shared-base residency where supported and merged-model fallback where not.
- [x] Implement Skeleton-of-Thought as a governed skeleton → independence analysis → parallel expansion → aggregation → verification strategy after the inference fabric is established.

### P0 — Make one complete workflow actually work end-to-end
- [x] Create/import a project.
- [x] Define an objective.
- [x] Materialize a workflow definition.
  - The live test `launchFromObjectiveThroughTheLivePlanner` takes the app's own launch path (project name + objective → hosted planner → persisted DAG → dispatch to the real provider). It passed in its first centralized run, against Kilo on `main` at `715489be` (2026-10-03, [central run 37149991506](https://github.com/HereLiesAz/workflows/actions/runs/37149991506)), alongside the full lifecycle test.
- [x] Approve any required plan/specification gates.
- [x] Dispatch provider-backed work through a configured real provider.
- [x] Reconcile provider progress without fabricating percentages.
- [x] Persist and resume the run after process/browser restart.
- [x] Collect artifacts.
- [x] Run verification/review stages.
- [x] Reach a terminal run state with a clear outcome.

### P1 — Provider system
- [x] Finish a reference provider implementation (Jules; removed in 0.9.6).
- [x] Define provider configuration UI and secure credential handling per platform. (Now Settings > Sources: a key to paste, replace or remove, a switch per Source, and the global spend caps per run and per hour.)
- [x] Add provider health/capability reporting.
- [x] Add provider-neutral token/cost/latency telemetry where providers expose it.
- [x] Implement prompt-reuse telemetry without making cache behavior part of workflow correctness.
- [x] Add a second provider to prove interchangeability; native OpenAI, Anthropic, Gemini, and xAI adapters plus OpenAI-compatible hosted providers now share the provider-neutral task contract.
- [x] Test provider substitution for the same role/task contract.
- [x] Support explicit-only providers: they run where a role names them and are never selected automatically.
- [x] Add the OpenCode agent on GitHub Actions as the automatic coding agent for GitHub repositories, with per-step progress.
- [x] Verify the OpenCode agent runner on real GitHub infrastructure. Live run on `HereLiesAz/test` (2026-09-26): the runner created its check run and streamed the step log, OpenCode's free model fixed a planted bug, the runner pushed the fix to an `aive/opencode-*` branch, and the `aive-result` artifact matched what the app parses.

### P1 — Persistence and recovery
- [x] Memory lineage: set `WorkflowRun.parentWorkflowRunIds` when the app creates a run that continues or merges earlier runs (run creation in `ApplicationRuntime`/`ApplicationRuntimeOrchestration`; launches take `continuesWorkflowRunIds`; nested workflows and Hall Monitor trials continue their source run; repairs keep the run's parents; see Memory-layer.md). Memory reads it from `AgentOrchestrationContext.parentWorkflowRunIds` (`ProviderTaskRequestFactory`, `HallMonitorGovernanceService`).
- [x] Launch UI to continue or merge earlier runs: the launch form and its Lineage choice were deleted with the old UI. In the world, a finished swarm's next feed continues it, the Colony dialog's **Merge** (pick two or more runs, say what the merged hive should do) starts a run that continues from all of them, and a finished step's card offers **Run again from here** (`rerunFromTask`); all pass `continuesWorkflowRunIds` to the launch functions (`RunLineageLaunch.kt` holds the state logic and the unwired panels, `LaunchLineageStateTest`).
- [x] Memory: top-down summary tree per banked episode and a pair summary for every link (on-device summarizer chain: local model clerk, MiniLM centroid, LexRank with cue/position/heading signals, Luhn), bounded per consolidation pass with a recall-time safety net counted as a violation.
- [x] Memory: show the summary tree and pair summaries on the Memory screen, and surface `MemorySummaryMetrics` (model calls, time, pair-summary violations) there. (The Memory screen is gone; the world's Memory place is the note panel with links and backlinks as rows, and shows neither the tree nor the metrics.)
- [x] Memory: UI for project expansion (`MemoryLayerController.expandProject`), per-project raw retention (`rawRetentionByProject`), the explicit history query (`MemoryLayerController.history`) and agent access to `MemoryTool.deliberate(chosen = …)`. (Only the agent access to `deliberate` survives; the expansion, retention and history controls had a screen that was deleted.)
- [x] Memory: verify the per-bank web worker (`shared/memory-worker/memory.worker.js` named `bank-*`, one OPFS pool per bank) in a browser, and the one-time split of the old shared store on web. Verified 2026-10-05 in headless Chromium 141, JS and Wasm (`tools/web_memory_banks/verify.mjs`; record in `docs/architecture/LIVE_RUNTIME_ACCEPTANCE.md`, "Browser memory banks").
- [x] Add schema migrations; never silently reinterpret incompatible persisted workflow state.
- [x] Add corruption/recovery handling and a user-visible recovery path.
- [x] Ensure active provider/executor sessions reconnect rather than duplicate after restart.
- [x] Add run export/import for debugging and portability.
- [x] Decide when Settings-backed storage has reached its scale limit (triggers documented in `docs/architecture/STORAGE_SCALE.md`).
- [x] Implement a SQL backend behind the existing repository contracts once a documented trigger is hit. The trigger was hit (`StorageScaleMeasurementTest`: 10 runs already exceed the 500 KB snapshot limit); Android and desktop now use `SqlWorkflowPersistence`, with a one-time move from Settings. Web stays on Settings for 1.0.
- [x] Add retention/deletion controls consistent with `docs/PRIVACY.md`. (The screens that held them were deleted; today deletion is Android's or the browser's clear-data, as `docs/PRIVACY.md` says.)

### P2 — Brand and release polish
- [x] Final Android adaptive-icon safe-zone check at launcher sizes.
- [x] Final Play Store icon/screenshots/feature graphic.
- [x] Splash/loading treatment using the approved Aive mark.
- [x] Make the privacy-policy URL stable for Play Store listing.
- [x] Audit all user-facing text for leftover Geministrator branding; internal historical package names may remain only where intentionally preserved.



### The Aive — TODO
This is the canonical near-term roadmap for The Aive. It is ordered by product dependency: make the execution model correct first, then make it genuinely usable, then broaden providers and delivery.

Tracking issue: #35

### P0 — Make the runtime model correct
- [x] Separate **task responsibility** from **executor identity**.
  - `TaskDefinition` must stop assuming every task is backed by a `RoleDefinitionId`.
  - Introduce an executor-neutral contract that can represent role-backed agent work, GitHub Actions, test runners, deployments, repository operations, human approvals, external services, and nested Aive workflows.
  - Preserve role semantics for responsibility/authority without forcing non-agent work to masquerade as an employee.
- [x] Refactor dispatch around executor capabilities rather than role-only provider assignment.
- [x] Update workflow validation for the new executor model.
- [x] Update persistence/schema for executor-neutral task definitions and runs, with an explicit migration from the current schema.
- [x] Update workflow events so executor assignment/progress/completion are neutral across agent and non-agent execution.
- [x] Extend `WorkflowMindMapProjection` so node identity can come from role, executor type, or system operation without inventing fake roles.
- [x] Add tests for mixed workflows: agent + GitHub Action + approval + deployment in the same DAG.

### P0 — Wire the live runtime into the app
- [x] Remove the sample `ActiveWorkflow` as the normal startup path; keep it only as preview/demo data if still useful.
- [x] Create the real application bootstrap that builds persistence, provider registry, workflow engine, and runtime publisher.
- [x] Feed live `WorkflowDefinition` + `WorkflowRun` state into `LiveWorkflowPresentation` continuously.
- [x] Make selection/technical inspector survive live state updates.
- [x] Show real task artifacts, attempts, blocking reasons, provider/executor IDs, and progress in the inspector.
- [x] Add explicit empty, loading, disconnected, failed-to-resume, and no-project states.

### P0 — Runtime integrity audit
- [x] Enforce terminal workflow/task guards and legal task transitions across provider and system executors.
- [x] Make runtime cycles single-writer and cover concurrent dispatch against duplicate external work.
- [x] Resume durable provider/system sessions instead of redispatching existing external work.
- [x] Correlate GitHub workflow dispatches to the exact returned workflow-run ID.
- [x] Keep provider completion behind explicit approval and route application approval through durable gates.
- [x] Make plan approval rejection, transport failure, recovery, and audit events consistent.
- [x] Make failure-escalation gates actionable from the application boundary.
- [x] Commit failure-escalation gate decision, workflow transition, and audit event atomically.
- [x] Preserve retry-attempt artifact identity and deduplicate replayed provider artifacts.
- [x] Replace whole-snapshot event rewrites with append-only Settings event journaling.
- [x] Preserve reconstructable workflow-created events and strict approval-gate identity.
- [x] Build the Wasm output in CI (Wasm is the only web target). Pages serves the intro page at the root and the web app under `/app/` (`deploy-pages` in `multiplatform.yml`).
- [x] Reconnect the full Aive Wasm app to GitHub Pages (`/app/`; the first real run is the next merge to main). Offline use and install (a service worker) are not built.
- [x] Add regression coverage for concurrency, approvals, escalation atomicity, persistence, transitions, artifacts, and GitHub dispatch correlation.
- [x] Complete explicit on-device/on-runtime verification of launch → provider approval → execution → failure escalation → restart/resume → terminal outcome using real integrations.
  - Centralized run [36508417915](https://github.com/HereLiesAz/workflows/actions/runs/36508417915) passed against Kilo Gateway (no key) on 2026-09-29; JS and Wasm passed locally against LLM7 (see [`LIVE_RUNTIME_ACCEPTANCE.md`](../architecture/LIVE_RUNTIME_ACCEPTANCE.md)). No Android run is recorded yet.

### P1 — GitHub as a first-class executor/integration
- [x] Add a repository integration boundary separate from agent providers.
- [x] Represent GitHub Actions jobs/steps as real workflow execution rather than agent roles.
- [x] Read workflow run/job/step status and project it into task progress.
- [x] Capture build/test artifacts and attach them to Aive task/run artifacts.
- [x] Support repository operations needed by workflows: branch, commit, PR, merge-state checks, and release metadata.
- [x] Add explicit approval/policy boundaries before destructive or publishing operations.
- [x] Handle GitHub failures, cancellation, reruns, and stale runs cleanly.

### P1 — Workflow authoring and governance
Status (0.91): the template editor, role editor, executor and policy screens and the retry/escalation screens were deleted with the old UI. In the world: the plan decision, the queen's takeover and suggestions are Asks; Approve, Reject plan, Retry and Stop are "Needs you" actions on the creature card; a role's standing instructions and preferred Source are edited on the card's Role tab. Validation (`WorkflowGraphValidator`), bounded concurrency and the injected policy stay engine rules. The ticked items below record the engine work; the editing surfaces they name no longer exist.

- [x] Build the workflow template editor around the DAG rather than a generic form.
- [x] Add/create/edit role definitions and standing instructions.
- [x] Add executor selection/policy per task or task class.
- [x] Make injected policy work visible: environment planning, pre-code verification, post-code testing, independent review, release gates.
- [x] Add human approval UI with clear evidence, decision scope, and consequences.
- [x] Add retry/escalation policy UI.
- [x] Add bounded concurrency controls.
- [x] Validate workflows before execution and explain invalid dependency/policy states in human language.

### P1 — H2G2 execution surface
Status (0.91): the mindmap, terrarium and flowchart projections these items describe were replaced by the 3D world (`SpatialHive*`, `SpatialWorld.kt`); their screens are deleted. The ticked items record the work done on the retired 2D surface. The world's own rules (real data only, reduced motion, a plain message where there is no 3D) are in `tasks/hive-redesign.md`.

- [x] Keep the mindmap as a projection of runtime truth; do not put execution state into renderer state.
- [x] Add distinct visual identities for non-agent executor nodes without losing the shared H2G2 language.
- [x] Preserve role personality motion + inherited ancestry motion for role-backed nodes.
- [x] Define equivalent motion/behavior rules for system executors.
- [x] Make progress fill work for exact, indeterminate, phase-only, blocked, waiting, and terminal states.
- [x] Improve large-DAG navigation: focus, pan/zoom, branch isolation, and selected-node tracking.
- [x] Improve tiny-screen/mobile behavior without turning the product into a conventional dashboard.
- [x] Accessibility pass: reduced motion, contrast, semantics, keyboard/focus, screen-reader labels.

### P1 — The world (the only interface)
- [x] The 3D world is the only UI (0.91). The old shell, the Keeper's room, the library, inbox, roster and store screens, the flowchart and the 2D terrarium were deleted.
- [x] The HUD: header (wordmark, a view button for the camera controls, the mailbox) and a rail of places along the bottom edge on every layout: Colony, Train, Memory, Evolve, then Settings as its last item (only places with something to do are drawn; each opens its own dialog).
- [x] Three forms: the log (what the hive says), Asks (plan decision, queen takeover, suggestions, MCP consent and elicitation, spend-stop lift, Android update and crash notices) and place panels, plus Settings, the last item of the rail (This device, Other devices, Chat bots, Traces, Entire, Setup file, Log; the other sections are in the Colony, Memory and Evolve dialogs).
- [x] The creature card (Overview / Steps / Role) with real measures only; Colony (kept runs, search, Merge, Orchestrate, Run again from here); the Memory note panel; camera schemes Mouse and Trackpad.
- [x] Built since: Orchestrate in the Colony dialog, Evolve + Breed as one dialog, a hive-authored first-run tutorial, the Store as a Settings section (Evolve), a Memory tab on the card, and a repository on a first goal. See `tasks/consolidation-plan.md` (C5 to C8, Repositories on a goal) and `tasks/todo.md`.
- [x] Surface The Aive icon/brand consistently across Android, Desktop, and Web.

### P1 — Delivery
- [x] Keep `main` CI green across shared tests, providers, Android, Desktop, and Wasm.
- [x] The GitHub-flavor APK is built and signed by `multiplatform.yml` (android-keystore action) and attached to the grouped release as `TheAive-<version>-android.apk`.
- [x] Google Play track publishing happens in the central `HereLiesAz/workflows` android-play-release run, not in this repo.
- [x] Automatically publish the desired Google Play internal-testing track after a successful release build.
- [x] versionName has one source (`version.properties`; `gradle.properties` is only the local default); versionCode is passed monotonically (`-Papp.versionCode`, timestamp-derived in `multiplatform.yml`, set by the central run for Play); the checked-in value is only a local default.
- [x] Verify GitHub Pages deployment after the rename to `aive`: the page loads `aive.js`.
- [x] Package Desktop icon/metadata correctly for each supported OS.
- [x] Add release notes/changelog generation from actual shipped changes.
- [x] Centralize four-part build versioning and GitHub Release policy in `HereLiesAz/workflows`.
- [x] Bring every local workflow under the `HereLiesAz/workflows` policy: CI declared with the central `ci-report` action, no locally duplicated version derivation.
- [x] Group immutable `MAJOR.MINOR.PATCH.BUILD` artifacts under one `MAJOR.MINOR` GitHub Release without moving exact-build tags (docs/VERSIONING.md).
- [x] Make large Android local-model downloads resumable and integrity-verified across transport failures.
- [x] Recover Azphalt workflow/role discovery from incorrectly empty app-scoped catalog responses without broadening host compatibility.

### P2 — Security and privacy hardening
- [x] Implement platform-secure credential storage; credentials must never enter workflow persistence.
- [x] Audit provider payloads so users can see what context leaves the device before execution.
- [x] Add optional redaction/exclusion rules for files/artifacts/context sent to providers.
- [x] Add clear data deletion controls for local workflow state. (No control in the world at present; clear the app's data.)
- [x] Keep analytics/telemetry opt-in if product analytics are ever introduced; update the privacy policy before shipping any such collection. GitHub-release crash/ANR reporting is disclosed in `docs/PRIVACY.md`; Play builds have none.
- [x] At the production release, make GitHub-release crash/ANR reporting opt-in: `CrashReportPolicy.DEFAULT_ENABLED = false`; `docs/PRIVACY.md` updated.
- [x] Add dependency/security scanning without blocking development on noisy non-actionable findings.
- [x] Threat-model repository write access, workflow injection, malicious artifacts, prompt injection, and compromised provider responses.

### P2 — Cost and observability
Status (0.91): the timeline, event viewer, Log tab and diagnostic-bundle screens were deleted with the old UI. The engine records (timing, tokens, cost, cache, retries, the hash-chained event journal) remain; the world shows what agents say as the log, and no screen shows the rest. Trace export has code and no control.

- [x] Per-run/provider/executor timing.
- [x] Token and cost accounting where available.
- [x] Cache-hit/cache-write observability where supported.
- [x] Retry and failure-rate metrics.
- [x] Run timeline/event viewer.
- [x] Exportable diagnostic bundle with secrets stripped.

### P2 — Workflow composition
- [x] Nested Aive workflows as executors.
- [x] Reusable workflow fragments/subgraphs.
- [x] Conditional branches grounded in explicit outputs/evidence.
- [x] Fan-out/fan-in helpers without hiding the underlying DAG.
- [x] Cross-project workflows where permissions allow them.

## From tasks/todo.md

### The world's interface (consolidation; see the plan for the table of phases)
- [x] C5: Search (runs, and notes in the Memory place), Merge, "Run again from here" and Orchestrate.
- [x] C6: Evolve lists hatched children (**Adopt**) and the ledger's proposals (Adopt / Dismiss / Undo / Use this generation), plus what the stable hatched; the starter picker and the card's Body choice are in.
- [x] C8: the Store is a Settings section for workflow, role, model and language-model packages (a key is asked for at install), with removal of each.
- [x] **Assign work** to a working creature: a field on its card sends the words to its live session (`messageTask`).
- [x] **Search**: Work filters runs; the Memory place finds notes by their words. Creatures are found by tapping them.
- [x] A long agent reply in the **log** opens whole when tapped. The log can be kept across restarts: Settings > Log, off by default (`WorldLogKeeping`).
- [x] Controls with logic and no surface: chat bots, local CLI agents, schedules (and the ticker), trace export, setup files, memory on/off, remote agents, Entire, artifact folders, an agent's question, the short film (Orchestrate) now have controls. Still without one: the workspace agent's read-only mode, the memory export and "write a memory" (`MemoryWebExport.kt`, `bankKeeperMemory`), the memory bank choice and the habits switches, delegations.

### Runtime
- [x] **Run blockers**: the Work panel lists what the live hive still needs, each with Done and Drop, and a line to add one. Nothing was compiled or run when the queen's side was written; CI verifies.

### Providers and platforms
- [x] The other HTTP clients (A2A, chat bots, repository services, GitLab, trace export, Moyai) now set a socket timeout equal to their request timeout, so OkHttp's 10 s read timeout no longer cuts a slow answer off.
- [x] Web: the browser plans and calls the Sources that answer CORS (LLM7, OVHcloud; Kilo and BlockRun send no CORS headers and are left out). Seen in Chromium: the world and HUD draw, a first hive runs to Completed (models answered through a local relay, since the sandbox browser had no network).
- [x] Web: Kilo Gateway and BlockRun are no longer listed in Sources (`ProviderCatalog.unreachableIds`, set by the web build): a browser cannot call them.
- [x] Web: the wheel over a HUD panel no longer also zooms the world (`keepWheelFromWorld` on every HUD card; the world ignores a consumed wheel). Compiled and unit-tested for the list only; the wheel itself was not exercised in a browser.

### Bisociation (docs/Bisociation.md)
- [x] Bisociation engine: first vendored as `com.hereliesaz.creativity` (HereLiesAz/infinite-prompts), now `com.hereliesaz:otherwise` via the `external/otherwise` submodule (its common sources compiled into `shared`; a composite build broke the web target), data package excluded; `BisociationSource` reads the memory layer; `R-bisociation` gates writing and rhetoric steps; the planner is told and given candidates.

### Memory on a phone
- [x] Lean world budgeted (`aLeanWorldStaysWithinWhatAPhoneHolds`), crowd mode past `SPATIAL_CROWD` creatures, a lighter backdrop, `largeHeap`.



### Working list: what is still open (2026-12-02)
Shipped work is in `CHANGELOG.md` (0.91 at the top) and `git log`; the plan for the interface is `tasks/consolidation-plan.md`; the picture and the keeper's rulings on the world are in `tasks/hive-redesign.md`; release work is in `tasks/v1-readiness.md`; the product roadmap is `TODO.md`. This file holds only what is open. The earlier contents (eggs and birth, roaming creatures, the Log tab, the district and hive menu, the colony-prototype stages, the HUD phases P0 to P8, retiring the old shell) were built, replaced or deleted with the old UI and were removed.

## From tasks/v1-readiness.md

### Major
- [x] Run blockers (`queen/Blockers.kt`): the Colony dialog lists what the live hive still needs, each with Done and Drop, and a line to add one (`tasks/todo.md`).

### Done
- [x] **verified** `research.ResearchTest` failed on main: #878 made the queen skip research for tutorial goals and the test used "teach me this app". The objective is now non-tutorial. (A red `:shared:desktopTest` stops every merge's release build.)
- [x] Web app published: `multiplatform.yml` assembles the bundle with `index.html`, styles and `manifest.webmanifest` and `deploy-pages` serves it under `/app/` (the intro page is the root and `/apps/` links the installers). First real run: check the next merge to main.
- [x] First run with no reachable Source: a failed launch leaves a **Sources** action beside the notice, which opens Settings > Sources (CHANGELOG 0.91).
- [x] Decided 2026-11-20: CI on merge to main only; keyless free Sources on by default; TLS with a pinned self-signed certificate for the desktop A2A server (docs/A2A.md); English only for 1.0; web app on GitHub Pages.

### Minor and docs (carried over as done)
- versionCode scheme: the central Play run and `multiplatform.yml` read one counter (`version.properties`, `versionCode=`), recorded in VERSIONING.md.

