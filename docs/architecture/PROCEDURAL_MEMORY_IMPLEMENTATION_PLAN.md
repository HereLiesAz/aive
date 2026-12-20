> **Retired by the keeper's ruling on decision N13 (2026-11-20): habits are memory now.** Milestones 4 (verification, approval and promotion: `ProcedureValidator` and its files), 6 (governed reflex execution: `invokeProcedure` and the rest of that API) and 8 (the duplex `aive.procedure.v1` payload) were never built and will not be; typed procedures are not a separate store. What exists stays (the trace collector, the library and its SQL storage, habit replay under [HABITS_AS_MEMORY.md](HABITS_AS_MEMORY.md)); nothing in code was removed, because none of the retired names ever shipped.

> **Superseded where it conflicts with [Memory-for-agents.md](../Memory-for-agents.md) and the owner's model: memory is not a tool; the only command is a bare `/remindme`; keyword clouds arrive by themselves in the agent's thinking and chat and go deeper the longer it lingers; recall is gist, never exact; a contradiction is reasoned out loud and its resolution is condensed like everything else.** Contradicted here: milestones 4 (validator and promotion policy), 5 (a procedural recall provider offering references) and 7 (a habit DAG runner) are superseded by [HABITS_AS_MEMORY.md](HABITS_AS_MEMORY.md); recall of procedures is the Habits prompt block, not a tool.

# Procedural Memory: implementation and integration plan

Status: **Milestones 0 to 3 are built (trace collector, durable sidecar store, candidate extraction); milestones 4 to 8 are retired or superseded (see the end of this file). The macro validator, invoker and duplex procedure exchange were never built and will not be. Habit replay ([HABITS_AS_MEMORY.md](HABITS_AS_MEMORY.md), [PROCEDURAL_MEMORY.md](PROCEDURAL_MEMORY.md) section 11) is wired, but the world has no panel to approve a habit, so none replays today.** Companion design: [PROCEDURAL_MEMORY.md](PROCEDURAL_MEMORY.md). Scope: Aive's four memory pillars (recollection, consolidation, reflexes, habits) and its agent-neutral duplex MCP transport.

## Principles and decisions to lock first

1. **Ownership:** The contextual memory layer captures and indexes experience, the new procedural sidecar stores versions and execution evidence, and the existing workflow engine/executor integrations remain the only task/action authority.
2. **Clerk governance:** Existing memory micro-agents may summarize/cluster traces but cannot evaluate truth, promote candidates, choose an implementation, grant authority, or directly run a procedure.
3. **Procedure identity:** A stable versioned ID plus immutable digest, independent of the remembered summary. No unpinned code invocation, and no live rewriting of active scripts.
4. **Safety defaults:** Capture is configurable; suggestions are opt-in, invocation requires explicit selection; automatic low-risk reflex activation is a later separately gated capability. Mutating steps always retain existing permission and approval requirements.
5. **Remote peers:** Full-duplex MCP provides symmetrical coordination and reports; not a remote shell, second task scheduler, source of truth, or permission system.
6. **Persistence:** Use a dedicated per-workflow `ProcedureStore` interface (in-memory test backend, durable SQLDelight-backed platform adapters). Do not add executable free text to `MemorySnapshot` or put large script bodies in general Settings.
7. **Compatibility:** Android, Desktop and Wasm retain the common data model; platform-specific executor coverage is explicit rather than assumed.

The milestones below were drawn as a chain (0 contract, 1 tracing, 2 store, 3 candidates, then 4 to 9). Only 0 to 3 were built.

## Milestone 0 — contracts, instrumentation and baseline

**Code:** `docs/architecture/PROCEDURAL_MEMORY.md`, current memory/executor contracts, baseline benchmarks.

- Confirm the canonical set of structured execution events and their existing provenance. Inventory providers' actual tool-call receipts; do not claim visibility into provider-internal commands without an adapter.
- Identify live execution paths: `TaskExecutorIntegration.dispatch/reconcile`, script runners (Android JavaScript / GitHub Actions), test runner, repository operations, deployment, distributed execution, provider session artifacts.
- Define side-effect classes (`ReadOnly`, `Reversible`, `Mutating`, `Privileged`) and human-approval requirements delegated to existing workflow policies.
- Capture matched baseline provider input/output tokens, cost, latency, repeat-task success, retries and environmental context. Include cache-hit effects so savings are not falsely attributed to macros.
- Write explicit threat cases: prompt injection in captured output, poisoned remote procedures, hidden secrets, stale environment, revoked grants, retrying a non-idempotent action, duplicate delivery and broker restart.

**Gate:** Baseline and event fields reproducible; every executor either has structured receipts or is marked unsupported for learning.

## Execution tracing slice (implemented behind opt-in setting)

- `ProcedureTracingTaskExecutorIntegration` decorates routed system executors at `TaskExecutorIntegrationRegistry.integrationFor`; it records dispatch and terminal reconciliation outcomes without substituting an executor. Repeated Running/Verifying reconciliations do not enter memory.
- `ProcedureTraceRedactor` structurally allowlists executor kind, phase, status, artifact kinds and counts, task/workflow/project IDs and attempt. It never reads command text, script source, response text, error messages, artifact labels/contents/URIs, credentials or remote run IDs. "Completed" is a reported state, **not** an independent verification.
- The receipt also carries the executor's configured target by name (`operation`, for example `github-action:ci.yml`; none for a script or test command, whose text is never read), a few allowlisted typed `slots` (integer, flag, or one short non-key-shaped token, from a GitHub Action's `ref` and inputs, never its context blob), and a `verification` field born `Unknown`. `ProcedureVerifications.of` derives `Verified` or `Rejected` from a later reviewing task's verdict, and `ProcedureVerificationObserver` (called from `WorkflowRuntimeCoordinator.persist`) records it as a new `Verification`-phase receipt beside the original, through the same opt-in sink. `HabitFormation.form` and `MemoryLayerController.formedHabits` add receipts up into single-operation habits (offered at three uses, low strength) without running or writing anything. `HabitOffers` and `habitOfferText` render the few habits a task names as a "Habits" prompt block (counts and facts, offer only); `CautionRecognizer` and `HabitFlagObserver` record an agent's own warning about a result as a `Flag` receipt, and `flagHabit` records the keeper's. The frame of a habit is its named operation, so a placement choice does not split it. The banked summary names the operation (the frame) and the slot values (the fillers) so condensation can group runs ([HABITS_AS_MEMORY.md](HABITS_AS_MEMORY.md)). A receipt with neither reads as it always did, and receipts stored before these fields decode unchanged.
- `MemoryRuntimeBridge.procedureTraceSink` routes a completed observation to `MemoryLayerController`. The controller adds a bounded, descriptive `MemorySourceKind.Artifact` bank entry to the task's workflow bank at normal priority; same-source identical receipts are checked against stored episodes before appending, including after restart. This entry is contextual experience only, not runnable code.
- `MemoryLayerSettings.proceduralTraceCaptureEnabled` defaults to **false** and requires explicit opt-in through `MemoryLayerController.updateSettings { it.copy(proceduralTraceCaptureEnabled = true) }`; all capture is also disabled while memory itself is disabled. UI exposure is deferred.
- Tests cover the registry decorator, redaction, observer-failure isolation, reported-vs-verified semantics, disabled behavior, contextual provenance and re-report deduplication.

**Not yet implemented:** raw typed tool-call capture inside hosted providers, replayable source-artifact capture, a separate durable typed receipt journal, user-facing enablement, benchmark instrumentation, promotion or executable reflexes. Current dedupe is a bank scan and cannot reconstruct a source after raw-history purging. These are follow-on tasks, not hidden guarantees.

## Milestone 1 — typed execution-trace collector

**Files (built):** `shared/src/commonMain/kotlin/com/hereliesaz/geministrator/memory/procedural/ProcedureTrace.kt` and `ProcedureTraceRedactor.kt`, with the decorator described under the execution tracing slice. A separate `ProceduralTraceObserver` was proposed and not built.

- Record exact operation identity, typed inputs and result, tool version, platform capability, task/run/role and evidence IDs.
- Redact secrets/PII before persistence or model exposure; impose input/output byte limits and allowlisted metadata.
- Instrument dispatch and reconcile without changing executor return values, retries, approvals, idempotency or task status.
- Mark `Unknown` verification explicitly when only an artifact/agent message exists. Distinguish requested, accepted, executed, verified, and merely reported states.
- Feed contextual banking the *summary and provenance pointer* via existing episode session sources; avoid duplicate prompt injection.

**Tests:** Completed/failed/partial/cancelled execution; redaction; platform capability differences; replay dedup; no observer failure may change task status.

**Gate:** A captured structured trace can be reproduced deterministically in tests, and failures still enter contextual memory without becoming "successful macros."

## Milestone 2 — procedural library and lineage-aware storage

**Files (built):** `ProcedureModels.kt`, `ProcedureStore.kt` (with `InMemoryProcedureStore`), `SqlProcedureStore.kt`, SQLDelight schema/query additions and platform adapters. `ProcedureProvenance.kt` and `ProcedureIndex.kt` were proposed and not built.

- Versioned `ProcedureDefinition`, `ProcedureStep`, `ProcedureEvidence`, `ProcedureVersionEvent`, `ProcedureInvocation`, `ProcedureReference`.
- Canonical JSON serialization with schema version, integrity digests, bounded field lengths and strict import validation. Store script/recipe artifacts by immutable digest.
- Append-only candidate/validation/runs journal with atomic status transitions and optimistic revision/concurrency control.
- One writable library per workflow run, ancestor read through existing `MemoryBanks`/`MemoryLineage` rules; other same-project workflow libraries remain read-only.
- Link episode IDs both directions at the application layer, without creating model-writable execution edges. Handle lineage merge, additive export/import and revoked source evidence (there is no clear, forget or raw purge: the owner removed them, and import only adds).
- Provide stable migrations/backward compatibility across Android/Desktop/Web. No browser-local privilege assumptions.

**Tests:** Process restart; migration; lineage and cross-project isolation; additive import (a held version stays as it is); concurrent version approval; corrupted blobs; tampered digest; duplicate IDs.

**Gate:** Reload the same procedure/evidence after restart with identical digest and no unauthorized executable eligibility.

### Durable storage implementation status

The SQLDelight `ProcedureDatabase` schema is separate from the contextual `MemoryDatabase`: its own database per workflow bank holds candidate definitions, attributed evidence, a structured/redacted execution-receipt journal, and a monotonically advancing revision. Common validation runs inside the storage transaction and rejects cross-bank records, duplicate versions and receipts, dangling evidence, and invalid snapshots. The SQLite revision is read on every operation to reject stale writers after process restart. `clear(expectedRevision)` erases the sidecar's records while advancing its revision.

Platform adapters are `androidSqlProcedureCatalog`, `desktopSqlProcedureCatalog`, and `webProcedureCatalog`. The browser adapter uses a separately named OPFS worker; storage failure falls back to session-only in-memory memory and can be reported to the host. The platform memory bootstraps inject their procedure catalog into `MemoryLayerController` so opt-in redacted executor receipts are journaled *before* the corresponding contextual summary is queued. Tests exercise durable SQL reopen, stale revisions, corrupt/inconsistent writes, bank lineage, and receipt deduplication.

**Remaining before this milestone is complete:** stable content-addressed code/blob storage, bounded export/import, explicit deletion of proposals derived from individually forgotten or raw-purged episodes, cross-process multi-writer benchmark, migrations for later schema versions, and user-facing procedure-library management. No procedure is executable; even an evidence entry claiming `Verified` remains only a report. Until verification/promotion exists, candidates remain inspection-only.

### Content-addressed source and lifecycle (implemented)

The procedure sidecar now accepts explicitly supplied, bounded (64 KiB UTF-8) `ProcedureArtifact` source strings, computes SHA-256 content addresses with the installed multiplatform cryptography provider, and verifies digests before writes, reads, and import. A SQLDelight migration adds the dedicated artifact table without modifying contextual memory tables. The source remains private to the workflow's procedure bank and never automatically enters GRIP or a provider prompt. This is **storage, not execution**.

`ProcedureArchives` exports the selected workflow's metadata, evidence, receipts, and source as one strict, size-limited versioned JSON archive. Import checks scope, provenance episode availability (self or ancestors), exact digests, and required source before an additive commit (every version, evidence record and receipt is added under a per-import id prefix, so the same file imported twice is held twice; a source is content-addressed, so identical bytes are one source); the imported revision is not allowed to rewind the live bank. Receipts are never capped or deleted. `MemoryLayerController` exposes `exportProceduresJson()` and `importProceduresJson(...)`. There is no automatic MCP import or remote execution.

Individual `forgetEpisode` performs revision-checked physical deletion of dependent definitions, evidence, associated execution receipts and unreferenced script sources in the selected workflow **and any registered descendants** before removing contextual source evidence. Tests cover SHA-256 known vectors, digest tampering, archive tampering, stale imports, SQLite reload and erasure, lineage isolation, and cross-lineage provenance invalidation.

**Known limits:** This slice does not capture raw script text automatically (by design), inspect/approve imports in a dedicated UI, implement transport-level signed artifact exchange, expose verified executor invocations, or define automatic procedure promotion. No macro invoker exists. Cross-database memory/procedure erasure is ordered to fail closed, not a distributed ACID transaction.

## Milestone 3 — candidate discovery and generalization

**Files (built):** `ProcedureCandidateExtractor.kt`, `ProcedureParameterizer.kt` (which holds `ProcedureCompatibility`), `ProcedureCandidateProposalService.kt`.

- Build simple reflex candidates from one structured successful operation, not transcript text alone.
- Generalize repeat candidates into declarative parameter schemas from multiple evidence-bearing traces; retain environment and precondition constraints.
- Detect provenance duplicates and failed variants; attach evidence without resolving contradictory outcomes inside the memory clerks.
- Keep procedure generation by normal agents separate from clerk indexing; proposals never automatically become callable.
- Refuse command templating that permits shell expansion, unbounded arbitrary paths, secret embedding or hidden tools.

**Tests:** Semantically similar but different flags; conflicting versions; malicious stdout containing instructions; untrusted agent proposals; repeated failures; opaque binary artifacts.

**Gate:** Candidate procedures are reproducible *as proposals*, not yet executable.

### Candidate discovery implementation (provisional only)

`ProcedureCandidateExtractor` now recognizes evidence-backed, metadata-only **reflex patterns** from successful terminal dispatch/reconciliation records grouped by task definition/executor, deduplicating each run attempt and rejecting any attempt with a conflicting failure. Every accepted trace must match the exact contextual executor-receipt episode and workflow/project/task lineage; missing, tampered or purged source context is never counted.

A **habit pattern** can be suggested only when the bank contains 2–8 different task definitions with distinct observation timestamps. Its order is explicitly *observed chronology*, **not** inferred causal dependencies. Traces capture no command body, arguments or verified postconditions, so discovery never invents these.

`ProcedureParameterizer` generalizes **explicit typed adapter declarations**, not redacted argument values, and rejects conflicting parameter types, unsafe command/secret slots and unbounded schemas. `ProcedureCompatibility` requires host-provided symbolic operation descriptors matching the observed executor kinds; this first stage accepts read-only operations only. `ProcedureCandidateProposalService` rechecks the live evidence before committing a versioned `ProcedureDefinition`, a SHA-256-addressed declarative JSON manifest and attributed **Completed (not Verified)** evidence to the existing workflow-scoped `ProcedureStore`. Repeated identical proposals return the same version, while differing sources or templates create new versions.

`MemoryLayerController.discoverProceduralPatterns()` and `proposeProceduralCandidate(...)` expose read-only discovery and explicit proposal entry points without new background execution or automatic model access. All resulting definitions still have `ProcedureCandidate.executable == false`. Tests exercise duplicates, tampered/foreign source episodes, conflicting reported outcomes, chronological habits, typed schema contradictions, privileged-operation rejection, deduplication, and stale evidence.

**Not included here:** capturing provider-internal tool calls that lack a typed adapter, validated causal dependency graphs, independent verification, approval/promotion policies, macro invocation, dynamic replay or duplex MCP dispatch. These remain gated by the later milestones.

## Retired and superseded milestones

The keeper's ruling N13 (2026-11-20) made habits memory ([HABITS_AS_MEMORY.md](HABITS_AS_MEMORY.md)). Nothing below exists in code, and the names it proposed never shipped.

- **Milestone 4, verification, approval and promotion** (`ProcedureValidator`, `ProcedurePromotionPolicy`, `ProcedureLifecycle`): retired. A habit is approved by the keeper at its current version and quarantined on a turned-back result.
- **Milestone 5, compact recall** (`ProceduralRecallProvider`, `ProcedureMatcher`): superseded. Recall of habits is the `Habits` prompt block (`HabitOffers`), not a tool; an agent may write `/habit <ref>`.
- **Milestone 6, governed reflex execution** (`invokeProcedure` and its API): retired.
- **Milestone 7, a habit DAG runner** (`ProcedureHabitPlanner`): superseded. An approved habit becomes ordinary workflow steps, each behind a human-approval task.
- **Milestone 8, duplex procedure exchange** (`aive.procedure.v1`, `duplex/Procedure*`): retired. The duplex link stays a message channel ([DUPLEX_MCP.md](DUPLEX_MCP.md)).
- **Milestone 9, the procedure library UI and token dashboard**: the Habits panel in Settings > Memory is built (`MemoryHabitsPanel.kt`): habits and sequences with Approve and Revoke, the keeper's words on a habit, a list of discovered patterns that become candidates, and an export and import of procedures. It was not compiled or run when written. The token dashboard beyond the replay summary line is not built. Trace capture (`MemoryLayerSettings.proceduralTraceCaptureEnabled`) is set by no control today and stays off.

What stays true of the principles at the top: the clerks never judge or promote, the workflow engine is the only task authority, and a remembered procedure is never an instruction or a permission. The tests to run are the memory and procedural ones under `shared/src/commonTest/.../memory/`; run them (`./gradlew :shared:desktopTest`) before claiming verification.
