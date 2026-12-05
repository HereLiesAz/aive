# The Aive — TODO

This is the canonical near-term roadmap for The Aive. It is ordered by product dependency: make the execution model correct first, then make it genuinely usable, then broaden providers and delivery.

Tracking issue: #35

## 1.0 release scope

Decided 2026-10-12. Items outside this scope stay on this list as post-1.0 work; they do not block the release.

- **Platform:** Android first. Desktop and Wasm keep shipping preview builds and reach 1.0 in a later release.
- **Local models:** 1.0 ships on the built-in rule-based orchestration and memory clerks. No local orchestration specialist is released (`OrchestrationSpecialistCatalog.RELEASED` is empty; the generative specialists were retired, see `tools/orchestration_training/README.md`). The trained memory clerks, BitNet and the optimization pipeline are post-1.0.
- **Distributed compute:** not in the Google Play 1.0 build (the Other devices section of Settings is reduced to a one-line platform note there). The Android GitHub build and desktop ship it; the web app cannot join a pool (browser limit). See [`docs/Platform-Parity.md`](docs/Platform-Parity.md).

Release blockers, in order:

1. Android on-device acceptance run (see "Make one complete workflow actually work end-to-end").
2. Live GitHub dispatch through the app (P1 — Provider system).
3. Memory store split verified on Android (P1 — Persistence and recovery).
4. Themed Android icon validated (P2 — Brand and release polish).
5. Distributed compute hidden from the 1.0 Google Play build (done: `DISTRIBUTED_COMPUTE_AVAILABLE` is `false` in `androidApp/src/play`).
6. Remote access relay Worker deployed (`relay/`, `cd relay && npx wrangler@4 deploy`): the Android GitHub build now shows Remote access, and its default relay URL has no Worker behind it until that is done (a keeper can enter their own relay). The Google Play build hides it behind a platform note.

Crash/ANR reporting is opt-in (off by default) and disclosed in `docs/PRIVACY.md`; that item is done.

A checked box means implemented and covered by automated tests. It does not mean verified live on a device or runtime: that evidence comes only from a successful centralized Live Runtime Verification run ([`LIVE_RUNTIME_ACCEPTANCE.md`](docs/architecture/LIVE_RUNTIME_ACCEPTANCE.md)) and is tracked by the unchecked on-runtime verification item and the "Make one complete workflow actually work end-to-end" section below.

## Collective cognition — hive mind transition

Normative target, phase dependencies, migration constraints and acceptance criteria: [Collective cognition](docs/architecture/COLLECTIVE_COGNITION.md).

**Interface status (0.91).** The screens that carried the Keeper-facing parts of the items below (Ask The Aive in Keeper Projects, the evidence ledger's inspection and erasure, collaboration and consultation inspection, the recall-grant UI) were deleted with the old UI. The engine pieces remain and the world has no view of them yet; each needs a place in `tasks/consolidation-plan.md` before it is drawn. Where an item says "UI", "inspector" or "Keeper inspection", read it as engine-side only.

The Aive is the intelligence; specialists are its cognitive organs. The persistent communicating collective, rather than a workflow, is the unit of intelligence. Workflows remain the governed execution machinery: dependencies, approvals, budget enforcement and recovery must remain intact.

**Owner correction (2026-11-25):** One collective memory, individual attention. Every retained bank participates in passive association regardless of role, workflow, project or conversation; physical storage records provenance and write ownership only. Explicit message and execution permissions are separate. Prior scope-restricted implementation descriptions below are historical. Verify actual delivery across all chat families and recall cost at scale before closing universal participation.

**Direct reply capture slice:** Stage actual run-bound dispute and training responses before the next inference; release at exchange exit, never as Keeper speech or as a new memory-access grant. Test crash recovery, clear-before-release, disabled capture, and independent proposal isolation. Other direct families, absent-bank and provider-side interruption cases remain open; do not mark complete before live verification.

**Direct reply capture follow-up:** Queen wording and run-bound research fact synthesis use the same explicit journal/release path. Research source validation and lookup consent remain unchanged; a source grant alone is not capture authority. Dormant-specialist capture now stages accepted replies after the final exact grant/session recheck; denied and revoked replies stay out of memory. Run-bound failure repair and Hall Monitor trial planning now stage attributed descriptive projections of returned plans; the direct adapter also supports parsed reviewer opinions with explicit capture authority. Pre-run planning/review destinations and production coverage remain open. Production wording and live-provider verification remain open.

**Continuation order:** finish universal memory participation and provider-path verification; then shared evidence and dissent, bounded multi-party deliberation, governed autonomous action, procedural learning and idle consolidation, unified API/identity, cognitive telemetry and live acceptance. Evaluate research mechanisms against matched-budget isolated and centralized baselines, rather than treating increased message volume as intelligence. Do not close the encompassing items for a partial implementation.

### Identity, communication and attention

- [ ] Persistent specialist identities, independently of task/run instances: role ID, expertise, configuration, permissions, relationships, history and learned skills. Existing role IDs are the initial identity anchor; peer admission now reads the current persisted roster and respects retirement and provider pins. Local collective chat now derives distinct durable advisory instance IDs from role revision and configured model route, scopes attention to each instance, records observed call outcomes across conversations, and exposes profiles in the inspector. Managed sessions now bind a configured role revision and actual provider to a durable instance on start; retained session bindings resolve on reconnect without reinterpreting edited roles. Actual model identity is unavailable at managed dispatch. Relationships, collaboration reliability, skills, and independently provisioned identities remain open.
- [ ] Peer consultation in live sessions: implemented initial same-project/run/provider, explicitly tool-free and repository-free advisory routing; verify actual provider delivery, failure handling, isolation and live integration.
- [ ] Durable asynchronous mailboxes: initial persisted redacted role-addressed queue implemented; durable transport receipts, scoped session provenance and restart deduplication within the retention window are implemented, with managed-gateway regression coverage. Exact directional cross-run grants, local Keeper confirmation, revocation with generation checks, and scoped gateway regression coverage are implemented. Remaining: retention controls, real-provider verification and receiver acknowledgements.
- [ ] Typed communication envelopes: inquiry, observation, hypothesis, objection, proposal, request, verdict and resolution; initial typed intents, scoped message IDs, validated reply correlation, and session/invocation provenance are implemented. Remaining: stable specialist identities, explicit schema versions, evidence references and richer causality; exact consent-scoped cross-run addressing is implemented.
- [ ] Attention-based routing and bounded wake events: relevance, expertise, relationships and current capacity; initial prompts list uniquely available eligible peers in the same run and provider (bounded to 16); expertise recruitment now selects one unique live same-scope peer using the deterministic router, pending-mail pressure and role-description relevance; recipient queue caps and restart/reassignment deduplication are enforced. Explicit WAKE now admits one dormant same-run role per retained scope under a separate Keeper grant, exact Source, active unpaused run, appropriate free or separately paid text-only adapter, one worker and timeout; RECRUIT now falls back to an unused separately consented dormant role only when no eligible live candidate exists, with exact grant-generation admission, cross-route deduplication, budget/role/occupancy checks and retained managed-instance topic relevance. Separate paid activation consent, bounded native Sonnet 5 generation, conservative durable run/role/hourly reservation and reported-usage settlement are implemented; other adapters, smaller-budget exact input counting, concurrent managed-work hard caps, broader relationship/reliability ranking and live acceptance remain open. No indiscriminate broadcasts or unbounded recursion.
- [ ] Specialist-initiated consultations and explicit expertise recruitment of already-running peers are implemented. Voluntary same-run working groups now use persisted invitations, explicit volunteer/decline replies and directed notes between confirmed session-bound members; group size, lifetime and isolation are regression-tested. Remaining: delegation, task proposals, broader paid-adapter support, recursive/independent scheduling and live-provider acceptance. Explicit WAKE remains separately consented same-run free advisory only; WAKE-PAID uses separate paid consent, the bounded supported native adapter and durable run accounting. Both return redacted advice to the requesting live session. Nonblocking delivery now uses coalesced runtime-owned workers, four concurrent delivery slots, timeout and recipient lifecycle cancellation; sender progress is regression-tested while peer transport is suspended.
- [ ] **Universal passive memory tags (owner invariant; priority prerequisite for further autonomous chat work).** Every agent in every chat, including Queen/planning, peer/group, disputes, review, synthesis, Keeper, remote, one-shot and resumed sessions, must receive recipient-scoped relevant noun/verb/category cues automatically at entry and each turn. Audit all real provider-bound paths; direct peer transport, group messages and structured Keeper answers now use recipient-scoped passive annotation; provider-bound regression tests cover actual peer cue delivery and original Keeper-answer banking. Launch and draft planners (including companions and repairs), plan reviewers, and dispute Queen/voices now receive bounded cue-only tags at each model call from explicitly selected existing run banks and their role bank. Research fact inference, tutorial planner/reviewer/antagonist/writer, training Nanny/Antagonist, failure repair (including automatic teaching mending) and Hall Monitor trial planning now also use scoped cue adapters; research lookup arguments remain unchanged. Direct-chat participants now retain independent attention/novelty for their conversation lifetime, and duplex ingress uses recipient cues without Keeper attribution or marker-based bypass. Queen wording revisions also receive scoped cues. Existing run-bound Queen wording and training ruling conversations now resume bounded attention checkpoints across controller recreation, keyed by conversation, participant, role and authorized banks. Checkpoints contain only counters and hashed IDs, expire after seven days, and clear on memory-layer reset. Ordinary report and training disputes now use stable host case keys and separate configured role/model-route participant identities with transient fallback for unknown metadata; controller-recreation tests inspect actual model prompts, case/role/route/revision separation and authorization isolation. This does not restart a previously raised dispute or resume incomplete inference. Managed sessions now checkpoint attention counters and hashed exposure state under exact task/provider/session, role, workflow and project scope; full-request reconnect restores it, terminal completion and memory reset clear it, and replacement sessions do not inherit it. New-invocation entry recall starts fresh and cannot consume an old session's pending recalled text; duplex reconstruction forwards the same hook. Trigger/dwell/pending-recall text remains transient. Remaining: stable identity and restart continuity for other direct conversation families, managed reconnect without request context, initial provider-bound reconnect context and full live acceptance, unified-response local advisory calls now use role- and conversation-scoped tags per participant and bank each actual specialist and facilitator reply separately with attribution and the actual Keeper question once, after the turn exits, through the existing consolidation queue; disabled memory and conversation isolation are regression-covered; returned replies now enter the existing crash journal before the next model call and are released at turn exit or recovered at restart with exact utterance IDs; regression tests cover live isolation, duplicate recovery and clear-before-release; explicit historical transcript import now queues retained utterances atomically into never-registered conversation banks, preserving available attribution and refusing cleared/existing banks; mixed-era backfill remains deliberately unsupported pending reliable receipts or explicit per-utterance recovery; explicit directional cross-conversation recall now permits up to seven retained source banks per destination through the existing cue-only adapter, with persisted grants, next-turn revocation, deletion/eviction cleanup, default-deny isolation and provider-bound prompt regression coverage; no transitive bank access or raw passage retrieval; capture before a provider reply reaches the host and live acceptance remain open; remaining direct inference audit, production-path coverage for training and failure repair, and live provider acceptance without reopening unrestricted planning-memory access. Preserve disabled-memory/empty-match behavior, attention bounds, lineage/privacy, provenance, redaction, progressive gist recall and no echo/rebank loops; no peer speech banked as Keeper speech. Regression-test actual delivered context for every chat family, including new dormant activations. See [universal associative memory participation](docs/architecture/COLLECTIVE_COGNITION.md#universal-associative-memory-participation).
- [ ] Transactive specialist memory directory: local collective advisory now derives bounded role/instance pointers from query-relevant consolidated tag provenance and distinct retained agent episodes in exact authorized banks; disabled memory, forgetting, unknown attribution and revoked scopes exclude pointers. One advisory slot can prefer a matching current role revision/model route; the other preserves description-ranked exploration. Participants receive bounded untrusted pointers, not raw passages or new contact authority. Managed RECRUIT now consults exact same-project/run retained agent-message tag provenance, host-bound managed instance identity and current revision/provider, then prefers eligible uniquely live unsaturated peers; descriptor fallback and existing role-addressed transport remain. Directional collaboration observations now derive from exact same-run/provider/instance/session mailbox receipts: transport states, authored replies and accepted returns per distinct initial request; Keeper inspection and a conservative positive closed-loop tie-break in RECRUIT use these counts. No penalty for silence, no agreement/quality inference. Legacy unattributed episodes, verified skill/quality, causal collaborative effectiveness, Consented cross-run RECRUIT now considers uniquely live eligible unsaturated exact-grant recipients when local live peers are unavailable, ranks only origin-run experience and configured descriptions, binds grant generation and recipient session, and preserves reverse-consent requirements and cross-route deduplication. Destination-bank expertise discovery requires a distinct memory permission and remains unsupported. Verified dormant competence and matched-budget evaluation remain open. Distinguish individual ability from collaborative ability; route selectively without broadcasting private memories.
- [ ] Research-informed collective evaluation: compare isolated, centralized and collective modes under matched budgets; measure verified task quality, error correlation, disagreement retention, communication overhead, latency, cost and adaptation. Exercise heterogeneous model/strategy composition, sparse vs denser communication, independent exploration and protocol drift. No unsupported human-proxy or emergence claims. Research input: [Agent Models in Collective Cognition](docs/Agent%20Models%20in%20Collective%20Cognition.md).
- [ ] Shared working memory and evidence ledger: distinguish observation, inference and opinion; preserve contradictory evidence and attribution; never promote model agreement to verified fact.

### Collective deliberation and action

- [ ] Durable evidence ledger and issue-level dissent: initial durable advisory contribution capture, typed Keeper entries, support/contradiction, explicit verification/retraction and erasure UI implemented. Initial automatic evidence capture projects bounded research leads and bundled excerpts at the shared research step, and newly persisted artifact versions at the runtime coordinator (including child runs); neither path verifies payloads. Historical artifacts are not replayed on resume. Newly written artifact versions now stage a redacted, fingerprinted pending receipt before the repository write, with recovery during coordinator persistence and runtime bootstrap; clearing the ledger erases pending receipts. Remaining: CI/runtime verification, handling unavailable/full evidence storage at initial capture, research capture recovery, independently obtained source corroboration, matching test execution to acceptance criteria, and adaptive deliberation integration. Actual correlated terminal local test-runner polls now retain a separate host process observation (exit code, start/timeout state, initial detached checkout when known) in the artifact journal; report text remains an untrusted claim. Research synthesis now retains typed claims with the actual numbered source excerpt and a host-computed exact-text check; mismatched assertions remain hypotheses and cannot enter a dispute as source-backed findings. Acceptance: real observations, cited claims, model hypotheses and Keeper decisions have separate types and provenance; contradictory entries remain independently inspectable; explicit verification/retraction is auditable; no agreement or generated text upgrades evidence to fact; storage, access, erasure and restart tests precede integration into deliberation.
- [ ] Research-grade cognitive mechanisms: evaluate explicit world models and active-inference-inspired exploration/exploitation under budgets; model partner uncertainty with bounded adaptive Theory-of-Mind rather than unbounded recursive reasoning. Test whether these improve verified task outcomes over matched-budget baselines. No claim of consciousness or implemented active inference merely from a prompt.
- [ ] Institutional adaptation: protected skeptics, accountable dynamic facilitation, independent exploration, convergence pacing, incentives for replication/negative results and external corrective anchors. Changes to institutions remain auditable proposals until Keeper-authorized, with rollback and effect constraints; no self-granted authority.

- [ ] Independent assessments before facilitator proposals: initial live dispute implementation collects separate specialist proposals; verify runtime and metering.
- [ ] Multi-party rhetoracratic deliberation, protected dissent, participant-reported persuasion, and access to external corrective evidence and genealogy. Local Ask The Aive now exposes all actual assessments independently of synthesis, carries separately bounded excerpts from the latest turn with advice through follow-ups (including after a failed turn), and prefers a distinct known configured model ID among unused Sources. Rhetoracratic conversation replaces the planning call quota: independent openings, reciprocal exposure even without a request, participant-requested further discussion, additional eligible peers, and a Keeper-selected time budget with synthesis time reserved. The only internal success is actual persuasion, as expressed by the participants; no judge or logic/evidence qualification, formal scoring or repetition suppression. The facilitator relays their current views rather than selecting a winner. Agreement is not verified reality or effect authorization. All retained utterances, reported changes of mind and unanswered requests remain inspectable. Direct Keeper associations between an advisory opinion and a durable typed local test process observation now expose that bounded observation on the next Keeper-initiated turn, prefer the previously involved exact configured instances, and record prompt observation IDs on returned contributions and missing recipients. Keeper-reported observations and source claims recorded under the same issue, and explicitly linked typed research excerpts, now use the same delivery path with distinct provenance. A source-text mismatch or retraction is disclosed rather than used to disqualify the contribution. No raw report, tool command, review rationale or unrelated issue enters the prompt. Local Keeper evidence inspection now discovers possible connections using existing topic similarity, with exact questions first. Neutral Relevant links explicitly authorize reconsideration without a support/contradiction verdict. Discovery itself does not transmit or associate candidates. With a persistent per-conversation Keeper opt-in, new strongly topic-matched bounded evidence is selected automatically on subsequent Keeper-initiated turns without manual links. Actual returned replies retain the evidence/retraction IDs; missing exact instances remain pending and a new retraction is eligible for reconsideration. No truth verdict or fabricated Keeper link is created. A separate persistent opt-in enables unattended, app-lifetime free-route reconsideration of one matching prior issue at a time, with a durable ten-minute per-conversation retry interval and the existing inference time/resource gates. Foreground conversation and preference changes cancel the wake; no synthetic Keeper prompt enters memory. Same-clock partial replies do not replace the original affected issue. A first active-workflow path supplies host-correlated local test receipts to read-only downstream agents through ordinary dispatch/resume context, but only for exact durable report versions already released as inputs of the same project/run. No extra provider messages, effectful task inputs, excluded/held artifacts or historical unbound receipts; rough token estimates include the projection. Remaining: full runtime verification, broader relevance evaluation, consented delivery to already-running sessions and across workflows, authorized metered background inference, other independently observed sources, durable cross-turn issue-level dissent, model-family/ancestry visibility and matched-budget evaluation. New regression tests await execution. Existing unanimous two-party agreement gates must not be weakened.
- [ ] Dynamic leadership and Queen facilitation rather than unilateral command; unresolved material objections escalate to the Keeper.
- [ ] Generate, revise and negotiate workflows downstream of deliberation; preserve validation, dependency, recovery, tool, effect and spend gates.
- [ ] Unified conversational identity: local Ask The Aive (Keeper Projects) persists bounded redacted completed turns and stable conversation IDs, ranks eligible text-only roles by description relevance, initially consults two, and recruits further peers for requested conversation, respects provider pins and prefers a different configured Source for the second assessment. Actual advice, configured single-Source/model provenance and missing participants remain inspectable; each participant receives scoped memory tags and admission is rechecked before each call. No tools or workflows launch. Remaining: extending advisory instance identity to managed sessions, independent model-family/genealogy verification, persistent collective participation and streaming/remote/API integration. Do not fabricate consensus or claim unperformed work.
- [ ] Expose the collective as one model through an authenticated OpenAI-compatible API with streaming, cancellation, metering, permission enforcement and conversation persistence.

### Learning, continuity and observability

- [ ] Adopt Hermes-style reusable procedural skills and programmatic tool sequences by extending existing procedural memory rather than duplicating it.
- [ ] Deliberation → experience → procedure → habit → reflex: test, version, approve, bound permissions, roll back and return to deliberation on failure.
- [ ] Persistent specialist profiles and isolated execution/worktrees; reuse existing session search, context compression and scheduling mechanisms where applicable.
- [ ] Idle consolidation and ongoing responsibilities: associative recall, scheduled review and maintenance within explicit budgets; respect existing memory banking and contradiction-preservation rules.
- [ ] Real cognitive activity visualization: consultation queue and provider outcome metadata were shown in the creature activity panel and run log of the old UI; those are gone and the world's log carries only what agents say. Remaining: durable cognitive event stream, attention/recruitment/deliberation/dissent visualization, distinct cognitive links, conversation-level inspection and live acceptance; no fabricated thoughts or synthetic telemetry.
- [ ] Unified messaging gateway and external agent integration using existing duplex interfaces; preserve origin and trust boundaries.
- [ ] End-to-end acceptance: restart/recovery, concurrent sessions, delivery and privacy boundaries, cap enforcement, protected dissent, permission revocation, cancellation, verified work and unified response across supported platforms.


## P0 — Make the runtime model correct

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

## P0 — Wire the live runtime into the app

- [x] Remove the sample `ActiveWorkflow` as the normal startup path; keep it only as preview/demo data if still useful.
- [x] Create the real application bootstrap that builds persistence, provider registry, workflow engine, and runtime publisher.
- [x] Feed live `WorkflowDefinition` + `WorkflowRun` state into `LiveWorkflowPresentation` continuously.
- [x] Make selection/technical inspector survive live state updates.
- [x] Show real task artifacts, attempts, blocking reasons, provider/executor IDs, and progress in the inspector.
- [x] Add explicit empty, loading, disconnected, failed-to-resume, and no-project states.

## P0 — Runtime integrity audit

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
- [x] Build the Wasm output in CI (Wasm is the only web target). Pages serves the standalone puppet-rig editor at the root and the web app under `/app/` (`deploy-pages` in `multiplatform.yml`).
- [x] Reconnect the full Aive Wasm app to GitHub Pages (`/app/`; the first real run is the next merge to main). Offline use and install (a service worker) are not built.
- [x] Add regression coverage for concurrency, approvals, escalation atomicity, persistence, transitions, artifacts, and GitHub dispatch correlation.
- [x] Complete explicit on-device/on-runtime verification of launch → provider approval → execution → failure escalation → restart/resume → terminal outcome using real integrations.
  - Centralized run [36508417915](https://github.com/HereLiesAz/workflows/actions/runs/36508417915) passed against Kilo Gateway (no key) on 2026-09-29; JS and Wasm passed locally against LLM7 (see [`LIVE_RUNTIME_ACCEPTANCE.md`](docs/architecture/LIVE_RUNTIME_ACCEPTANCE.md)). No Android run is recorded yet.

## P0 — Compound inference foundation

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
- [ ] Build the DSPy/GEPA/MIPRO-style offline optimization and release pipeline for small specialist/control models. Prompt/program optimization, held-out/adversarial gates, manifests, and bundles exist. The orchestration release pipeline once produced `orchestration-utilities-v1` (Agent Router and Handoff Composer); the generative specialists were then retired and the app's catalog lists none. What remains is the pipeline itself and applying its release discipline to any future specialist or control model.
- [ ] Finish the local orchestration utility family: Memory Query Composer, Context Packer, Agent Router, Tool Router, Handoff Composer, Escalation Gate, Completion Gate, Execution State Summarizer, and Verification Planner. Contracts, deterministic baselines, tests, production runtime wiring, and the injectable specialist-family seam exist. Desktop and Android can execute released merged models and the shared-base + per-role adapter shape, and expose SHA-verified install/remove controls under Settings > This device > Local orchestration (nothing is released to install). Per-role notebooks (`tools/orchestration_training/notebooks`) train and publish one adapter each on a shared `orchestration-base-v4`; the all-roles Kaggle-linked notebook is synchronized with its source, runs `MODE="both"`, and with `UPLOAD = True` publishes immutable `orchestration-utilities-v3` assets so the next training run gates multitask and per-role adapters independently without invalidating the shipped v1 SHA pins; no v3 run has passed its gates yet, and no role is released.
- [ ] Release trained local memory clerks. The epoch-8 generative releases cannot serve as local memory stages (their INT8 models do not load in ONNX Runtime and answer in their training schema), so they are no longer offered. Everything up to training is in place: `tools/memory_training` builds a contract-exact corpus from the current engine (`MemoryDatasetGenerator`; no label writes an engine-only relation, condense and keep-apart clusters are balanced in every split, and the Summary Synthesizer also learns the summary tree's and pair summaries' requests with their character limit), each clerk trains as its own LoRA adapter on one shared INT8 base (`tools/memory_training/notebooks`: `base.ipynb`, then `all.ipynb` or one notebook per clerk), and the gates score every row class separately and reject copy, empty and constant shortcuts, on the adapter and again on the shipped INT8 base plus fp16 adapter. Remaining: run `base.ipynb` and the clerk notebooks on Kaggle (publishing `memory-base-v1` and `memory-<clerk>-v1`), register the passing clerks (`register_catalog.py`), and verify a released clerk live (`DesktopMemoryLocalModelsLiveTest`). The embedding Association Linker is unaffected.
- [ ] Benchmark BitNet b1.58-native specialist models against the existing Qwen/ONNX family before adopting them. The gate review is done and BitNet was not adopted (`docs/architecture/BITNET_B1_58_ADOPTION_BENCHMARK.md`); the same-machine quality/performance benchmark still requires task-equivalent BitNet specialists.
- [x] Implement Skeleton-of-Thought as a governed skeleton → independence analysis → parallel expansion → aggregation → verification strategy after the inference fabric is established.

## P0 — Make one complete workflow actually work end-to-end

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
- [ ] Verify this flow on Android, Desktop, and Wasm where provider/browser constraints permit.
  - The ticked steps above are exercised by the live lifecycle test. Desktop JVM is covered by centralized live verification; local runs cover Wasm. Android unit CI now covers the real project name + objective → planner → materialized persisted DAG → provider dispatch path (`AndroidWorkflowLifecycleSmokeTest`), but a physical-device/in-app acceptance run is still not recorded; its checklist is in `docs/architecture/LIVE_RUNTIME_ACCEPTANCE.md` ("Manual acceptance runs").

## P1 — GitHub as a first-class executor/integration

- [x] Add a repository integration boundary separate from agent providers.
- [x] Represent GitHub Actions jobs/steps as real workflow execution rather than agent roles.
- [x] Read workflow run/job/step status and project it into task progress.
- [x] Capture build/test artifacts and attach them to Aive task/run artifacts.
- [x] Support repository operations needed by workflows: branch, commit, PR, merge-state checks, and release metadata.
- [x] Add explicit approval/policy boundaries before destructive or publishing operations.
- [x] Handle GitHub failures, cancellation, reruns, and stale runs cleanly.

## P1 — Workflow authoring and governance

Status (0.91): the template editor, role editor, executor and policy screens and the retry/escalation screens were deleted with the old UI. In the world: the plan decision, the queen's takeover and suggestions are Asks; Approve, Reject plan, Retry and Stop are "Needs you" actions on the creature card; a role's standing instructions and preferred Source are edited on the card's Role tab. Validation (`WorkflowGraphValidator`), bounded concurrency and the injected policy stay engine rules. The ticked items below record the engine work; the editing surfaces they name no longer exist.

- [x] Build the workflow template editor around the DAG rather than a generic form.
- [x] Add/create/edit role definitions and standing instructions.
- [x] Add executor selection/policy per task or task class.
- [x] Make injected policy work visible: environment planning, pre-code verification, post-code testing, independent review, release gates.
- [x] Add human approval UI with clear evidence, decision scope, and consequences.
- [x] Add retry/escalation policy UI.
- [x] Add bounded concurrency controls.
- [x] Validate workflows before execution and explain invalid dependency/policy states in human language.

## P1 — Provider system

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
- [ ] Verify the app's own dispatch path end to end against live GitHub: `workflow_dispatch` with `run-name` lookup, plan approval of the workflow install, and resume after restart. Automated regression coverage now exercises that complete durable sequence—including a mid-run provider recreation with no redispatch—but a live external run through the app is still required before ticking this item. Its checklist is in `docs/architecture/LIVE_RUNTIME_ACCEPTANCE.md` ("Manual acceptance runs").

## P1 — Persistence and recovery

- [x] Memory lineage: set `WorkflowRun.parentWorkflowRunIds` when the app creates a run that continues or merges earlier runs (run creation in `ApplicationRuntime`/`ApplicationRuntimeOrchestration`; launches take `continuesWorkflowRunIds`; nested workflows and Hall Monitor trials continue their source run; repairs keep the run's parents; see Memory-layer.md). Memory reads it from `AgentOrchestrationContext.parentWorkflowRunIds` (`ProviderTaskRequestFactory`, `HallMonitorGovernanceService`).
- [x] Launch UI to continue or merge earlier runs: the launch form and its Lineage choice were deleted with the old UI. In the world, a finished swarm's next feed continues it, Work's **Merge** (pick two or more runs, say what the merged hive should do) starts a run that continues from all of them, and a finished step's card offers **Run again from here** (`rerunFromTask`); all pass `continuesWorkflowRunIds` to the launch functions (`RunLineageLaunch.kt` holds the state logic and the unwired panels, `LaunchLineageStateTest`).
- [x] Memory: top-down summary tree per banked episode and a pair summary for every link (on-device summarizer chain: local model clerk, MiniLM centroid, LexRank with cue/position/heading signals, Luhn), bounded per consolidation pass with a recall-time safety net counted as a violation.
- [x] Memory: show the summary tree and pair summaries on the Memory screen, and surface `MemorySummaryMetrics` (model calls, time, pair-summary violations) there. (The Memory screen is gone; the world's Memory place is the note panel with links and backlinks as rows, and shows neither the tree nor the metrics.)
- [x] Memory: UI for project expansion (`MemoryLayerController.expandProject`), per-project raw retention (`rawRetentionByProject`), the explicit history query (`MemoryLayerController.history`) and agent access to `MemoryTool.deliberate(chosen = …)`. (Only the agent access to `deliberate` survives; the expansion, retention and history controls had a screen that was deleted.)
- [x] Memory: verify the per-bank web worker (`shared/memory-worker/memory.worker.js` named `bank-*`, one OPFS pool per bank) in a browser, and the one-time split of the old shared store on web. Verified 2026-10-05 in headless Chromium 141, JS and Wasm (`tools/web_memory_banks/verify.mjs`; record in `docs/architecture/LIVE_RUNTIME_ACCEPTANCE.md`, "Browser memory banks").
- [ ] Memory: verify the one-time split of the old shared store on Android and desktop (not yet run on a device or a desktop install).

- [x] Add schema migrations; never silently reinterpret incompatible persisted workflow state.
- [x] Add corruption/recovery handling and a user-visible recovery path.
- [x] Ensure active provider/executor sessions reconnect rather than duplicate after restart.
- [x] Add run export/import for debugging and portability.
- [x] Decide when Settings-backed storage has reached its scale limit (triggers documented in `docs/architecture/STORAGE_SCALE.md`).
- [x] Implement a SQL backend behind the existing repository contracts once a documented trigger is hit. The trigger was hit (`StorageScaleMeasurementTest`: 10 runs already exceed the 500 KB snapshot limit); Android and desktop now use `SqlWorkflowPersistence`, with a one-time move from Settings. Web stays on Settings for 1.0.
- [x] Add retention/deletion controls consistent with `docs/PRIVACY.md`. (The screens that held them were deleted; today deletion is Android's or the browser's clear-data, as `docs/PRIVACY.md` says.)

## P1 — H2G2 execution surface

Status (0.91): the mindmap, terrarium and flowchart projections these items describe were replaced by the 3D world (`SpatialHive*`, `SpatialWorld.kt`); their screens are deleted. The ticked items record the work done on the retired 2D surface. The world's own rules (real data only, reduced motion, a plain message where there is no 3D) are in `tasks/hive-redesign.md`.

- [x] Keep the mindmap as a projection of runtime truth; do not put execution state into renderer state.
- [x] Add distinct visual identities for non-agent executor nodes without losing the shared H2G2 language.
- [x] Preserve role personality motion + inherited ancestry motion for role-backed nodes.
- [x] Define equivalent motion/behavior rules for system executors.
- [x] Make progress fill work for exact, indeterminate, phase-only, blocked, waiting, and terminal states.
- [x] Improve large-DAG navigation: focus, pan/zoom, branch isolation, and selected-node tracking.
- [x] Improve tiny-screen/mobile behavior without turning the product into a conventional dashboard.
- [x] Accessibility pass: reduced motion, contrast, semantics, keyboard/focus, screen-reader labels.

## P1 — The world (the only interface)

- [x] The 3D world is the only UI (0.91). The old shell, the Keeper's room, the library, inbox, roster and store screens, the flowchart and the 2D terrarium were deleted.
- [x] The HUD: header (wordmark, a view button for the camera controls, the bell, the gear) and a rail of places along the bottom edge on every layout: Colony, Train, Memory, Evolve (only places with something to do are drawn; Evolve has its own dialog).
- [x] Three forms: the log (what the hive says), Asks (plan decision, queen takeover, suggestions, MCP consent and elicitation, spend-stop lift, Android update and crash notices) and place panels, plus Settings behind the gear (This device, Other devices, Chat bots, Traces, Entire, Setup file, Log; the other sections are in the Colony, Memory and Evolve dialogs).
- [x] The creature card (Overview / Steps / Role) with real measures only; Colony (kept runs, search, Merge, Orchestrate, Run again from here); the Memory note panel; camera schemes Mouse and Trackpad.
- [x] Built since: Orchestrate in the Colony dialog, Evolve + Breed as one dialog, a hive-authored first-run tutorial, the Store as a Settings section (Evolve), a Memory tab on the card, and a repository on a first goal. See `tasks/consolidation-plan.md` (C5 to C8, Repositories on a goal) and `tasks/todo.md`.
- [x] Surface The Aive icon/brand consistently across Android, Desktop, and Web.

## P1 — Delivery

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

## P2 — Security and privacy hardening

- [x] Implement platform-secure credential storage; credentials must never enter workflow persistence.
- [x] Audit provider payloads so users can see what context leaves the device before execution.
- [x] Add optional redaction/exclusion rules for files/artifacts/context sent to providers.
- [x] Add clear data deletion controls for local workflow state. (No control in the world at present; clear the app's data.)
- [x] Keep analytics/telemetry opt-in if product analytics are ever introduced; update the privacy policy before shipping any such collection. GitHub-release crash/ANR reporting is disclosed in `docs/PRIVACY.md`; Play builds have none.
- [x] At the production release, make GitHub-release crash/ANR reporting opt-in: `CrashReportPolicy.DEFAULT_ENABLED = false`; `docs/PRIVACY.md` updated.
- [x] Add dependency/security scanning without blocking development on noisy non-actionable findings.
- [x] Threat-model repository write access, workflow injection, malicious artifacts, prompt injection, and compromised provider responses.

## P2 — Cost and observability

Status (0.91): the timeline, event viewer, Log tab and diagnostic-bundle screens were deleted with the old UI. The engine records (timing, tokens, cost, cache, retries, the hash-chained event journal) remain; the world shows what agents say as the log, and no screen shows the rest. Trace export has code and no control.

- [x] Per-run/provider/executor timing.
- [x] Token and cost accounting where available.
- [x] Cache-hit/cache-write observability where supported.
- [x] Retry and failure-rate metrics.
- [x] Run timeline/event viewer.
- [x] Exportable diagnostic bundle with secrets stripped.

## P2 — Workflow composition

- [x] Nested Aive workflows as executors.
- [x] Reusable workflow fragments/subgraphs.
- [x] Conditional branches grounded in explicit outputs/evidence.
- [x] Fan-out/fan-in helpers without hiding the underlying DAG.
- [x] Cross-project workflows where permissions allow them.

## P2 — Brand and release polish

- [x] Final Android adaptive-icon safe-zone check at launcher sizes.
- [ ] Validate monochrome/themed Android icon on supported launchers.
- [x] Final Play Store icon/screenshots/feature graphic.
- [x] Splash/loading treatment using the approved Aive mark.
- [x] Make the privacy-policy URL stable for Play Store listing.
- [x] Audit all user-facing text for leftover Geministrator branding; internal historical package names may remain only where intentionally preserved.

## Definition of a useful alpha

The Aive is ready to call an alpha when a user can open a project, give it an objective, approve the generated plan where required, watch a real mixed workflow execute in the 3D world, leave/restart the app without losing the run, inspect evidence and failures, intervene at explicit gates, and reach a verified terminal outcome — without any non-agent executor pretending to be an AI employee.

**Memory follow-up:** Pre-run planning and draft replies enter collective recall via standalone provenance. Obsolete conversation recall-grant UI removed. Keeper-selected provider history is imported into the ordinary consolidation queue with provenance and no additional trust classification or grant. Live CI verification and large-corpus performance remain open.
