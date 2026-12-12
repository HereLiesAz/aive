# Roadmap

The one list of open work. Everything built is in [`../CHANGELOG.md`](../CHANGELOG.md); the closed items of the lists this file replaced are kept word for word in [`archive/completed-work-items.md`](archive/completed-work-items.md). Tracking issue: #35.

It folds together four lists that used to be separate: the product roadmap (the old `TODO.md`), the working list (the old `tasks/todo.md`), the 1.0 readiness plan (the old `tasks/v1-readiness.md`) and the open items of the [threat model](THREAT_MODEL.md). A checked box elsewhere means implemented and covered by automated tests, not verified live on a device or runtime; that evidence comes from a successful centralized Live Runtime Verification run ([LIVE_RUNTIME_ACCEPTANCE.md](architecture/LIVE_RUNTIME_ACCEPTANCE.md)). Items marked agent-reported in the readiness part are unverified until checked.

## Product roadmap

### 1.0 release scope
Decided 2026-10-12. Items outside this scope stay on this list as post-1.0 work; they do not block the release.

- **Platform:** Android first. Desktop and Wasm keep shipping preview builds and reach 1.0 in a later release.
- **Local models:** 1.0 ships on the built-in rule-based orchestration and memory clerks. No local orchestration specialist is released (`OrchestrationSpecialistCatalog.RELEASED` is empty; the generative specialists were retired, see `tools/orchestration_training/README.md`). The trained memory clerks, BitNet and the optimization pipeline are post-1.0.
- **Distributed compute:** not in the Google Play 1.0 build (the Other devices section of Settings is reduced to a one-line platform note there). The Android GitHub build and desktop ship it; the web app cannot join a pool (browser limit). See [`docs/Platform-Parity.md`](Platform-Parity.md).

Release blockers, in order:

1. Android on-device acceptance run (see "Make one complete workflow actually work end-to-end").
2. Live GitHub dispatch through the app (P1 — Provider system).
3. Memory store split verified on Android (P1 — Persistence and recovery).
4. Themed Android icon validated (P2 — Brand and release polish).
5. Distributed compute hidden from the 1.0 Google Play build (done: `DISTRIBUTED_COMPUTE_AVAILABLE` is `false` in `androidApp/src/play`).
6. Remote access relay Worker deployed (`relay/`, `cd relay && npx wrangler@4 deploy`): the Android GitHub build now shows Remote access, and its default relay URL has no Worker behind it until that is done (a keeper can enter their own relay). The Google Play build hides it behind a platform note.

Crash/ANR reporting is opt-in (off by default) and disclosed in `docs/PRIVACY.md`; that item is done.

A checked box means implemented and covered by automated tests. It does not mean verified live on a device or runtime: that evidence comes only from a successful centralized Live Runtime Verification run ([`LIVE_RUNTIME_ACCEPTANCE.md`](architecture/LIVE_RUNTIME_ACCEPTANCE.md)) and is tracked by the unchecked on-runtime verification item and the "Make one complete workflow actually work end-to-end" section below.

### Collective cognition — hive mind transition
Normative target, phase dependencies, migration constraints and acceptance criteria: [Collective cognition](architecture/COLLECTIVE_COGNITION.md).

**Interface status (0.91).** The screens that carried the Keeper-facing parts of the items below (Ask The Aive in Keeper Projects, the evidence ledger's inspection and erasure, collaboration and consultation inspection, the recall-grant UI) were deleted with the old UI. The engine pieces remain and the world has no view of them yet; each needs a place in [the consolidation plan](archive/consolidation-plan.md) before it is drawn. Where an item says "UI", "inspector" or "Keeper inspection", read it as engine-side only.

The Aive is the intelligence; specialists are its cognitive organs. The persistent communicating collective, rather than a workflow, is the unit of intelligence. Workflows remain the governed execution machinery: dependencies, approvals, budget enforcement and recovery must remain intact.

**Owner correction (2026-11-25):** One collective memory, individual attention. Every retained bank participates in passive association regardless of role, workflow, project or conversation; physical storage records provenance and write ownership only. Explicit message and execution permissions are separate. Prior scope-restricted implementation descriptions below are historical. Verify actual delivery across all chat families and recall cost at scale before closing universal participation.

**Direct reply capture slice:** Stage actual run-bound dispute and training responses before the next inference; release at exchange exit, never as Keeper speech or as a new memory-access grant. Test crash recovery, clear-before-release, disabled capture, and independent proposal isolation. Other direct families, absent-bank and provider-side interruption cases remain open; do not mark complete before live verification.

**Direct reply capture follow-up:** Queen wording and run-bound research fact synthesis use the same explicit journal/release path. Research source validation and lookup consent remain unchanged; a source grant alone is not capture authority. Dormant-specialist capture now stages accepted replies after the final exact grant/session recheck; denied and revoked replies stay out of memory. Run-bound failure repair and Hall Monitor trial planning now stage attributed descriptive projections of returned plans; the direct adapter also supports parsed reviewer opinions with explicit capture authority. Pre-run planning/review destinations and production coverage remain open. Production wording and live-provider verification remain open.

**Continuation order:** finish universal memory participation and provider-path verification; then shared evidence and dissent, bounded multi-party deliberation, governed autonomous action, procedural learning and idle consolidation, unified API/identity, cognitive telemetry and live acceptance. Evaluate research mechanisms against matched-budget isolated and centralized baselines, rather than treating increased message volume as intelligence. Do not close the encompassing items for a partial implementation.

#### Identity, communication and attention
- [ ] Persistent specialist identities, independently of task/run instances: role ID, expertise, configuration, permissions, relationships, history and learned skills. Existing role IDs are the initial identity anchor; peer admission now reads the current persisted roster and respects retirement and provider pins. Local collective chat now derives distinct durable advisory instance IDs from role revision and configured model route, scopes attention to each instance, records observed call outcomes across conversations, and exposes profiles in the inspector. Managed sessions now bind a configured role revision and actual provider to a durable instance on start; retained session bindings resolve on reconnect without reinterpreting edited roles. Actual model identity is unavailable at managed dispatch. Relationships, collaboration reliability, skills, and independently provisioned identities remain open.
- [ ] Peer consultation in live sessions: implemented initial same-project/run/provider, explicitly tool-free and repository-free advisory routing; verify actual provider delivery, failure handling, isolation and live integration.
- [ ] Durable asynchronous mailboxes: initial persisted redacted role-addressed queue implemented; durable transport receipts, scoped session provenance and restart deduplication within the retention window are implemented, with managed-gateway regression coverage. Exact directional cross-run grants, local Keeper confirmation, revocation with generation checks, and scoped gateway regression coverage are implemented. Remaining: retention controls, real-provider verification and receiver acknowledgements.
- [ ] Typed communication envelopes: inquiry, observation, hypothesis, objection, proposal, request, verdict and resolution; initial typed intents, scoped message IDs, validated reply correlation, and session/invocation provenance are implemented. Remaining: stable specialist identities, explicit schema versions, evidence references and richer causality; exact consent-scoped cross-run addressing is implemented.
- [ ] Attention-based routing and bounded wake events: relevance, expertise, relationships and current capacity; initial prompts list uniquely available eligible peers in the same run and provider (bounded to 16); expertise recruitment now selects one unique live same-scope peer using the deterministic router, pending-mail pressure and role-description relevance; recipient queue caps and restart/reassignment deduplication are enforced. Explicit WAKE now admits one dormant same-run role per retained scope under a separate Keeper grant, exact Source, active unpaused run, appropriate free or separately paid text-only adapter, one worker and timeout; RECRUIT now falls back to an unused separately consented dormant role only when no eligible live candidate exists, with exact grant-generation admission, cross-route deduplication, budget/role/occupancy checks and retained managed-instance topic relevance. Separate paid activation consent, bounded native Sonnet 5 generation, conservative durable run/role/hourly reservation and reported-usage settlement are implemented; other adapters, smaller-budget exact input counting, concurrent managed-work hard caps, broader relationship/reliability ranking and live acceptance remain open. No indiscriminate broadcasts or unbounded recursion.
- [ ] Specialist-initiated consultations and explicit expertise recruitment of already-running peers are implemented. Voluntary same-run working groups now use persisted invitations, explicit volunteer/decline replies and directed notes between confirmed session-bound members; group size, lifetime and isolation are regression-tested. Remaining: delegation, task proposals, broader paid-adapter support, recursive/independent scheduling and live-provider acceptance. Explicit WAKE remains separately consented same-run free advisory only; WAKE-PAID uses separate paid consent, the bounded supported native adapter and durable run accounting. Both return redacted advice to the requesting live session. Nonblocking delivery now uses coalesced runtime-owned workers, four concurrent delivery slots, timeout and recipient lifecycle cancellation; sender progress is regression-tested while peer transport is suspended.
- [ ] **Universal passive memory tags (owner invariant; priority prerequisite for further autonomous chat work).** Every agent in every chat, including Queen/planning, peer/group, disputes, review, synthesis, Keeper, remote, one-shot and resumed sessions, must receive recipient-scoped relevant noun/verb/category cues automatically at entry and each turn. Audit all real provider-bound paths; direct peer transport, group messages and structured Keeper answers now use recipient-scoped passive annotation; provider-bound regression tests cover actual peer cue delivery and original Keeper-answer banking. Launch and draft planners (including companions and repairs), plan reviewers, and dispute Queen/voices now receive bounded cue-only tags at each model call from explicitly selected existing run banks and their role bank. Research fact inference, tutorial planner/reviewer/antagonist/writer, training Nanny/Antagonist, failure repair (including automatic teaching mending) and Hall Monitor trial planning now also use scoped cue adapters; research lookup arguments remain unchanged. Direct-chat participants now retain independent attention/novelty for their conversation lifetime, and duplex ingress uses recipient cues without Keeper attribution or marker-based bypass. Queen wording revisions also receive scoped cues. Existing run-bound Queen wording and training ruling conversations now resume bounded attention checkpoints across controller recreation, keyed by conversation, participant, role and authorized banks. Checkpoints contain only counters and hashed IDs, expire after seven days, and clear on memory-layer reset. Ordinary report and training disputes now use stable host case keys and separate configured role/model-route participant identities with transient fallback for unknown metadata; controller-recreation tests inspect actual model prompts, case/role/route/revision separation and authorization isolation. This does not restart a previously raised dispute or resume incomplete inference. Managed sessions now checkpoint attention counters and hashed exposure state under exact task/provider/session, role, workflow and project scope; full-request reconnect restores it, terminal completion and memory reset clear it, and replacement sessions do not inherit it. New-invocation entry recall starts fresh and cannot consume an old session's pending recalled text; duplex reconstruction forwards the same hook. Trigger/dwell/pending-recall text remains transient. Remaining: stable identity and restart continuity for other direct conversation families, managed reconnect without request context, initial provider-bound reconnect context and full live acceptance, unified-response local advisory calls now use role- and conversation-scoped tags per participant and bank each actual specialist and facilitator reply separately with attribution and the actual Keeper question once, after the turn exits, through the existing consolidation queue; disabled memory and conversation isolation are regression-covered; returned replies now enter the existing crash journal before the next model call and are released at turn exit or recovered at restart with exact utterance IDs; regression tests cover live isolation, duplicate recovery and clear-before-release; explicit historical transcript import now queues retained utterances atomically into never-registered conversation banks, preserving available attribution and refusing cleared/existing banks; mixed-era backfill remains deliberately unsupported pending reliable receipts or explicit per-utterance recovery; explicit directional cross-conversation recall now permits up to seven retained source banks per destination through the existing cue-only adapter, with persisted grants, next-turn revocation, deletion/eviction cleanup, default-deny isolation and provider-bound prompt regression coverage; no transitive bank access or raw passage retrieval; capture before a provider reply reaches the host and live acceptance remain open; remaining direct inference audit, production-path coverage for training and failure repair, and live provider acceptance without reopening unrestricted planning-memory access. Preserve disabled-memory/empty-match behavior, attention bounds, lineage/privacy, provenance, redaction, progressive gist recall and no echo/rebank loops; no peer speech banked as Keeper speech. Regression-test actual delivered context for every chat family, including new dormant activations. See [universal associative memory participation](architecture/COLLECTIVE_COGNITION.md#universal-associative-memory-participation).
- [ ] Transactive specialist memory directory: local collective advisory now derives bounded role/instance pointers from query-relevant consolidated tag provenance and distinct retained agent episodes in exact authorized banks; disabled memory, forgetting, unknown attribution and revoked scopes exclude pointers. One advisory slot can prefer a matching current role revision/model route; the other preserves description-ranked exploration. Participants receive bounded untrusted pointers, not raw passages or new contact authority. Managed RECRUIT now consults exact same-project/run retained agent-message tag provenance, host-bound managed instance identity and current revision/provider, then prefers eligible uniquely live unsaturated peers; descriptor fallback and existing role-addressed transport remain. Directional collaboration observations now derive from exact same-run/provider/instance/session mailbox receipts: transport states, authored replies and accepted returns per distinct initial request; Keeper inspection and a conservative positive closed-loop tie-break in RECRUIT use these counts. No penalty for silence, no agreement/quality inference. Legacy unattributed episodes, verified skill/quality, causal collaborative effectiveness, Consented cross-run RECRUIT now considers uniquely live eligible unsaturated exact-grant recipients when local live peers are unavailable, ranks only origin-run experience and configured descriptions, binds grant generation and recipient session, and preserves reverse-consent requirements and cross-route deduplication. Destination-bank expertise discovery requires a distinct memory permission and remains unsupported. Verified dormant competence and matched-budget evaluation remain open. Distinguish individual ability from collaborative ability; route selectively without broadcasting private memories.
- [ ] Research-informed collective evaluation: compare isolated, centralized and collective modes under matched budgets; measure verified task quality, error correlation, disagreement retention, communication overhead, latency, cost and adaptation. Exercise heterogeneous model/strategy composition, sparse vs denser communication, independent exploration and protocol drift. No unsupported human-proxy or emergence claims. Research input: [Agent Models in Collective Cognition](archive/Agent%20Models%20in%20Collective%20Cognition.md).
- [ ] Shared working memory and evidence ledger: distinguish observation, inference and opinion; preserve contradictory evidence and attribution; never promote model agreement to verified fact.

#### Collective deliberation and action
- [ ] Durable evidence ledger and issue-level dissent: initial durable advisory contribution capture, typed Keeper entries, support/contradiction, explicit verification/retraction and erasure UI implemented. Initial automatic evidence capture projects bounded research leads and bundled excerpts at the shared research step, and newly persisted artifact versions at the runtime coordinator (including child runs); neither path verifies payloads. Historical artifacts are not replayed on resume. Newly written artifact versions now stage a redacted, fingerprinted pending receipt before the repository write, with recovery during coordinator persistence and runtime bootstrap; clearing the ledger erases pending receipts. Remaining: CI/runtime verification, handling unavailable/full evidence storage at initial capture, research capture recovery, independently obtained source corroboration, matching test execution to acceptance criteria, and adaptive deliberation integration. Actual correlated terminal local test-runner polls now retain a separate host process observation (exit code, start/timeout state, initial detached checkout when known) in the artifact journal; report text remains an untrusted claim. Research synthesis now retains typed claims with the actual numbered source excerpt and a host-computed exact-text check; mismatched assertions remain hypotheses and cannot enter a dispute as source-backed findings. Acceptance: real observations, cited claims, model hypotheses and Keeper decisions have separate types and provenance; contradictory entries remain independently inspectable; explicit verification/retraction is auditable; no agreement or generated text upgrades evidence to fact; storage, access, erasure and restart tests precede integration into deliberation.
- [ ] Research-grade cognitive mechanisms: evaluate explicit world models and active-inference-inspired exploration/exploitation under budgets; model partner uncertainty with bounded adaptive Theory-of-Mind rather than unbounded recursive reasoning. Test whether these improve verified task outcomes over matched-budget baselines. No claim of consciousness or implemented active inference merely from a prompt.
- [ ] Institutional adaptation: protected skeptics, accountable dynamic facilitation, independent exploration, convergence pacing, incentives for replication/negative results and external corrective anchors. Changes to institutions remain auditable proposals until Keeper-authorized, with rollback and effect constraints; no self-granted authority.

- [ ] Independent assessments before facilitator proposals: initial live dispute implementation collects separate specialist proposals; verify runtime and metering.
- [ ] Multi-party rhetoracratic deliberation, protected dissent, participant-reported persuasion, and access to external corrective evidence and genealogy. Local Ask The Aive now exposes all actual assessments independently of synthesis, carries separately bounded excerpts from the latest turn with advice through follow-ups (including after a failed turn), and prefers a distinct known configured model ID among unused Sources. Rhetoracratic conversation replaces the planning call quota: independent openings, reciprocal exposure even without a request, participant-requested further discussion, additional eligible peers, and a Keeper-selected time budget with synthesis time reserved. The only internal success is actual persuasion, as expressed by the participants; no judge or logic/evidence qualification, formal scoring or repetition suppression. The facilitator relays their current views rather than selecting a winner. Agreement is not verified reality or effect authorization. All retained utterances, reported changes of mind and unanswered requests remain inspectable. Direct Keeper associations between an advisory opinion and a durable typed local test process observation now expose that bounded observation on the next Keeper-initiated turn, prefer the previously involved exact configured instances, and record prompt observation IDs on returned contributions and missing recipients. Keeper-reported observations and source claims recorded under the same issue, and explicitly linked typed research excerpts, now use the same delivery path with distinct provenance. A source-text mismatch or retraction is disclosed rather than used to disqualify the contribution. No raw report, tool command, review rationale or unrelated issue enters the prompt. Local Keeper evidence inspection now discovers possible connections using existing topic similarity, with exact questions first. Neutral Relevant links explicitly authorize reconsideration without a support/contradiction verdict. Discovery itself does not transmit or associate candidates. With a persistent per-conversation Keeper opt-in, new strongly topic-matched bounded evidence is selected automatically on subsequent Keeper-initiated turns without manual links. Actual returned replies retain the evidence/retraction IDs; missing exact instances remain pending and a new retraction is eligible for reconsideration. No truth verdict or fabricated Keeper link is created. A separate persistent opt-in enables unattended, app-lifetime free-route reconsideration of one matching prior issue at a time, with a durable ten-minute per-conversation retry interval and the existing inference time/resource gates. Foreground conversation and preference changes cancel the wake; no synthetic Keeper prompt enters memory. Same-clock partial replies do not replace the original affected issue. A first active-workflow path supplies host-correlated local test receipts to read-only downstream agents through ordinary dispatch/resume context, but only for exact durable report versions already released as inputs of the same project/run. No extra provider messages, effectful task inputs, excluded/held artifacts or historical unbound receipts; rough token estimates include the projection. Remaining: full runtime verification, broader relevance evaluation, consented delivery to already-running sessions and across workflows, authorized metered background inference, other independently observed sources, durable cross-turn issue-level dissent, model-family/ancestry visibility and matched-budget evaluation. New regression tests await execution. Existing unanimous two-party agreement gates must not be weakened.
- [ ] Dynamic leadership and Queen facilitation rather than unilateral command; unresolved material objections escalate to the Keeper.
- [ ] Generate, revise and negotiate workflows downstream of deliberation; preserve validation, dependency, recovery, tool, effect and spend gates.
- [ ] Unified conversational identity: local Ask The Aive (Keeper Projects) persists bounded redacted completed turns and stable conversation IDs, ranks eligible text-only roles by description relevance, initially consults two, and recruits further peers for requested conversation, respects provider pins and prefers a different configured Source for the second assessment. Actual advice, configured single-Source/model provenance and missing participants remain inspectable; each participant receives scoped memory tags and admission is rechecked before each call. No tools or workflows launch. Remaining: extending advisory instance identity to managed sessions, independent model-family/genealogy verification, persistent collective participation and streaming/remote/API integration. Do not fabricate consensus or claim unperformed work.
- [ ] Expose the collective as one model through an authenticated OpenAI-compatible API with streaming, cancellation, metering, permission enforcement and conversation persistence.

#### Learning, continuity and observability
- [ ] Adopt Hermes-style reusable procedural skills and programmatic tool sequences by extending existing procedural memory rather than duplicating it.
- [ ] Deliberation → experience → procedure → habit → reflex: test, version, approve, bound permissions, roll back and return to deliberation on failure.
- [ ] Persistent specialist profiles and isolated execution/worktrees; reuse existing session search, context compression and scheduling mechanisms where applicable.
- [ ] Idle consolidation and ongoing responsibilities: associative recall, scheduled review and maintenance within explicit budgets; respect existing memory banking and contradiction-preservation rules.
- [ ] Real cognitive activity visualization: consultation queue and provider outcome metadata were shown in the creature activity panel and run log of the old UI; those are gone and the world's log carries only what agents say. Remaining: durable cognitive event stream, attention/recruitment/deliberation/dissent visualization, distinct cognitive links, conversation-level inspection and live acceptance; no fabricated thoughts or synthetic telemetry.
- [ ] Unified messaging gateway and external agent integration using existing duplex interfaces; preserve origin and trust boundaries.
- [ ] End-to-end acceptance: restart/recovery, concurrent sessions, delivery and privacy boundaries, cap enforcement, protected dissent, permission revocation, cancellation, verified work and unified response across supported platforms.

### P0 — Compound inference foundation
- [ ] Build the DSPy/GEPA/MIPRO-style offline optimization and release pipeline for small specialist/control models. Prompt/program optimization, held-out/adversarial gates, manifests, and bundles exist. The orchestration release pipeline once produced `orchestration-utilities-v1` (Agent Router and Handoff Composer); the generative specialists were then retired and the app's catalog lists none. What remains is the pipeline itself and applying its release discipline to any future specialist or control model.
- [ ] Finish the local orchestration utility family: Memory Query Composer, Context Packer, Agent Router, Tool Router, Handoff Composer, Escalation Gate, Completion Gate, Execution State Summarizer, and Verification Planner. Contracts, deterministic baselines, tests, production runtime wiring, and the injectable specialist-family seam exist. Desktop and Android can execute released merged models and the shared-base + per-role adapter shape, and expose SHA-verified install/remove controls under Settings > This device > Local orchestration (nothing is released to install). Per-role notebooks (`tools/orchestration_training/notebooks`) train and publish one adapter each on a shared `orchestration-base-v4`; the all-roles Kaggle-linked notebook is synchronized with its source, runs `MODE="both"`, and with `UPLOAD = True` publishes immutable `orchestration-utilities-v3` assets so the next training run gates multitask and per-role adapters independently without invalidating the shipped v1 SHA pins; no v3 run has passed its gates yet, and no role is released.
- [ ] Release trained local memory clerks. The epoch-8 generative releases cannot serve as local memory stages (their INT8 models do not load in ONNX Runtime and answer in their training schema), so they are no longer offered. Everything up to training is in place: `tools/memory_training` builds a contract-exact corpus from the current engine (`MemoryDatasetGenerator`; no label writes an engine-only relation, condense and keep-apart clusters are balanced in every split, and the Summary Synthesizer also learns the summary tree's and pair summaries' requests with their character limit), each clerk trains as its own LoRA adapter on one shared INT8 base (`tools/memory_training/notebooks`: `base.ipynb`, then `all.ipynb` or one notebook per clerk), and the gates score every row class separately and reject copy, empty and constant shortcuts, on the adapter and again on the shipped INT8 base plus fp16 adapter. Remaining: run `base.ipynb` and the clerk notebooks on Kaggle (publishing `memory-base-v1` and `memory-<clerk>-v1`), register the passing clerks (`register_catalog.py`), and verify a released clerk live (`DesktopMemoryLocalModelsLiveTest`). The embedding Association Linker is unaffected.
- [ ] Benchmark BitNet b1.58-native specialist models against the existing Qwen/ONNX family before adopting them. The gate review is done and BitNet was not adopted (`docs/architecture/BITNET_B1_58_ADOPTION_BENCHMARK.md`); the same-machine quality/performance benchmark still requires task-equivalent BitNet specialists.

### P0 — Make one complete workflow actually work end-to-end
- [ ] Verify this flow on Android, Desktop, and Wasm where provider/browser constraints permit.
  - The ticked steps above are exercised by the live lifecycle test. Desktop JVM is covered by centralized live verification; local runs cover Wasm. Android unit CI now covers the real project name + objective → planner → materialized persisted DAG → provider dispatch path (`AndroidWorkflowLifecycleSmokeTest`), but a physical-device/in-app acceptance run is still not recorded; its checklist is in `docs/architecture/LIVE_RUNTIME_ACCEPTANCE.md` ("Manual acceptance runs").

### P1 — Provider system
- [ ] Verify the app's own dispatch path end to end against live GitHub: `workflow_dispatch` with `run-name` lookup, plan approval of the workflow install, and resume after restart. Automated regression coverage now exercises that complete durable sequence—including a mid-run provider recreation with no redispatch—but a live external run through the app is still required before ticking this item. Its checklist is in `docs/architecture/LIVE_RUNTIME_ACCEPTANCE.md` ("Manual acceptance runs").

### P1 — Persistence and recovery
- [ ] Memory: verify the one-time split of the old shared store on Android and desktop (not yet run on a device or a desktop install).

### P2 — Brand and release polish
- [ ] Validate monochrome/themed Android icon on supported launchers.

### Definition of a useful alpha
The Aive is ready to call an alpha when a user can open a project, give it an objective, approve the generated plan where required, watch a real mixed workflow execute in the 3D world, leave/restart the app without losing the run, inspect evidence and failures, intervene at explicit gates, and reach a verified terminal outcome — without any non-agent executor pretending to be an AI employee.

**Memory follow-up:** Pre-run planning and draft replies enter collective recall via standalone provenance. Obsolete conversation recall-grant UI removed. Keeper-selected provider history is imported into the ordinary consolidation queue with provenance and no additional trust classification or grant. Live CI verification and large-corpus performance remain open.

## Working list

Moved from `tasks/todo.md` (open items only).

### The world's interface (consolidation; see the plan for the table of phases)
- [ ] Creatures toward the concept art (V1): round bodies with a large eye, bumps and a fringe of filaments, long stalks into the nucleus, a glowing nucleus with translucent tendrils, heavy foreground blur.
  - Built since: a honeycomb patch of pores and tiny armoured hitchhikers on some agents, denser blue root fuzz (docs/Creature-Art-Spec.md, "Where it lands"). Open: the stalk's teal top (the shader's under-light buries it), a look at the running app. The "other kinds" in the references (serpent, quadruped, burrower, lantern tree, jelly disc) are not to be built: the keeper ruled on 2026-12-04 that they are not neuron characters (docs/Creature-Art-Spec.md).

### Runtime
- [ ] **Plan review, run-time orchestration.** The launch-time reviewer is built (`orchestration/PlanReview.kt`) and a started run can be amended (`workflow/RunAmend.kt`, `ApplicationRuntime.amendRun`). Not built: a run-owned copy of its workflow, and the trigger that applies the Orchestrator's plan through the amend call, reviewer first. Each step needs its own design approval.
- [ ] **Antagonist.** Built: live and final reviews, the plea to the queen, the takeover and its budget, driven through the real runtime in `AntagonistRuntimeFlowTest`; the takeover plea reaches the keeper as an Ask. Open: not seen in a running swarm, the body's pick radius is smaller than its coil, the upload cost of the joined mesh is unmeasured, Android and phone checks.
- [ ] **Free creatures sort memory** (idea, not scheduled). An idle creature helps sort memories and weights each from its own role's view only. A free creature is a recorded state; the clerks organise but never rule on truth, so a weight is relevance, not correctness; it spends tokens, so it must be opt-in and under the spend caps. Needs a design and the keeper's approval.

### Providers and platforms
- [ ] "Run on this phone" for a Store GGUF model (docs/Local-GGUF.md) was built and unit-tested for its pure parts only: not run on a device, and not compiled here (no Android platform). Check first: `apt-get install llama-cpp`, proot's `-b host:guest` mapping onto `/azphalt-models`, and `llama-server`'s flags on the Termux build.
- [ ] Web-session Sources (Claude, ChatGPT, Gemini; docs/Web-Sessions.md) were built and tested against fixtures only: not run against the live sites or on a phone. First thing to check on a device: the Google sign-in inside the WebView, and each site's page selectors in `WebChatDriver`.
- [ ] Google AI Mode (a hidden WebView on Android, a headless browser on desktop) was not run in the build sandbox.

### Bisociation (docs/Bisociation.md)
- [ ] Run a real plan with a writing step on a live Source: do planners fill `bisociation`, and does the gate turn a bare plan back and get it fixed in three rounds?
- [ ] A keeper-facing **Bisociate** action on a note or goal, and a setting for the reach.
- [ ] The seed pack (rhetorical devices, system archetypes) as a Store package, and mechanism extraction for new notes.
- [ ] Per-role switching of the gate in Settings (`Bisociation.ROLE_IDS` is fixed in code).
- [ ] Give the writing step's own prompt the pair it recorded.

### Memory on a phone
- [ ] Confirm on a phone whether the force-close is gone (a hive of ten or more); send the `OutOfMemoryError` stack if it persists. If it does, the next levers are a hard creature cap per world and drawing far creatures as billboards.
- [ ] Look at the lighter Lean creatures and water on a phone: coarser frills, sails and hair were never seen drawn.

### Open with the keeper
- The graph icon (what it opens; the button was removed with the old HUD) and window controls (the OS title bar owns them today); both are unchanged from this file's earlier list and the consolidation plan.
- **Hive editing beyond dependencies.** Colony › Orchestrate › Edit a copy can change the wait relationships between existing creatures and save them as a new hive. Step creation and removal, general rename/duplicate, and share-as-card are still open.

## 1.0 readiness

Moved from `tasks/v1-readiness.md` (open items only).

Goal (the keeper): reach 1.0 before MINOR passes 99 (now 0.92), production-ready on Android first; the desktop (Linux, Windows, macOS) and the web app keep shipping preview builds and reach 1.0 in a later release (decided 2026-10-12, see "1.0 release scope" above).
Budget: about nine feature merges. Fixes, tests, docs and CI work are patches and cost none. Anything that is a feature needs the keeper's OK first.

Source: five read-only audits on 2026-11-19, trimmed on 2026-12-02 after the old UI was deleted (the 3D world is the only interface; see [the consolidation plan](archive/consolidation-plan.md)). They were fast passes and have gaps (see "Not audited"). Every item is **agent-reported and unverified** unless marked **verified**. Check an item before building it. Items that cited a screen that no longer exists were removed or rewritten; file references are by name only because line numbers have moved.

### Needs the keeper (decisions and secrets)
- [ ] **Apple Developer ID and notarization** for the .dmg. Gatekeeper blocks an unsigned .dmg. Needs your certificate and Apple secrets in CI.
- [ ] **Windows code signing** for the .msi (SmartScreen "unknown publisher"). Needs a certificate or Azure Trusted Signing.
- [ ] **Play production track.** The central workflow only reaches the internal track (`publish_play`, default false). Confirm it can promote, or plan a manual promotion in the Play Console. The Data safety form is drafted in `store-assets/google-play/DATA_SAFETY.md`.

### Blockers
Release
- [ ] Web app offline and install: no service worker; check the manifest's icons exist (`webApp/src/webMain/resources`).
- [ ] macOS signing, notarization, hardened runtime and entitlements (secrets above); Windows signing step after `packageMsi`.
- [ ] MSI version guard (`desktopApp/build.gradle.kts`): it accepts public MAJOR 0..2, MINOR 0..99 and BUILD 0..65535 and encodes `1.(MAJOR*100+MINOR).BUILD`; check the result stays within the installer's field limits (255 for the second part) when MAJOR is 1, and that BUILD (the GitHub run number) stays at or below 65535.

Tests and CI
- [ ] Desktop installer legs in `multiplatform.yml` run no tests on Windows or macOS.

Data safety
- [ ] The 0.x to 1.0 memory-store split has only been run on web (Persistence and recovery above). Run it on an Android device and a desktop install holding an old store before release.

### Major
Correctness
- [ ] Desktop code that throws where a user can reach it: `LocalTestRunnerClient.kt`, `DesktopOrchestrationAgentRuntime.kt`, `DesktopOrtMemoryRuntime.kt` (unknown OS or arch crashes on start).
- [ ] Android Play flavor: confirm the stubbed `InstalledGeminiTextGenerationApi` Source is hidden, not a dead option.

Robustness
- [ ] No `CoroutineExceptionHandler`; many `.launch {` calls. Add one on the UI scope that logs and shows an error.
- [ ] Raw exception text shown to users (`App.kt`, `HallMonitorActions.kt`): route through `UserFacingError`.
- [ ] Silent catches (`App.kt`, `WorkspaceAgentMode.kt`).
- [ ] Startup failure: confirm the world offers retry, export and reset. Corrupt store: keep the blob aside and say so (`SettingsWorkflowPersistence.kt`).
- [ ] No desktop or web crash reporting; Android has opt-in (Settings > This device > Send crash reports). Add a local crash log at least.
- [ ] No desktop auto-update.

Security (from THREAT_MODEL.md open items)
- [ ] CI files (`.github/workflows/`, `.gitlab-ci.yml`) not blocked in workspace-agent change sets. Add a path denylist. S.
- [ ] Workspace agents write branches without a `HumanApproval` task (invariant 4). Make plan approval the default.
- [ ] Stored secrets fall back to plaintext on desktop (relay node keys) and on web (`WebCredentialStore.kt`, http origins). Refuse or warn.
- [ ] Android `allowBackup="true"`: confirm backup and extraction rules exclude secrets and the run store.
- [ ] Trace-export headers stored as plain settings (`TraceExportSettings.kt`): move to the secret store before any control for trace export returns.
- [ ] Connector CORS on `/register` and `/token` (`connector/src/worker.js`): check the allowed origin.
- [ ] Imported `.ive` bundles: re-validate on restore and mark imported approvals unverified.
- [ ] computeRelay: one shared enrolment token, any node can revoke others, envelopes not end-to-end encrypted. Fix or keep computeRelay out of 1.0 (the Play build already hides it).

Tests and CI
- [ ] No web tests of any kind (`wasmJsBrowserTest`, a bundle smoke test, offline and manifest checks).
- [ ] No emulator smoke test for Android; JVM unit tests only.
- [ ] Rust and cargo-ndk installs are `continue-on-error`; `cliApp`, `mcpBridge` and `relay` tests are not run in the release workflow; `cancel-in-progress` on main can leave a commit unverified; release is not gated on lint.

Accessibility and UX
- [ ] Re-audit the HUD (`WorldHud.kt`, `WorldPlaces.kt`, `WorldAsks.kt`, `SettingsPanel.kt`): roles on clickable rows, icon-only buttons, 48dp targets, 200% font scale, reduced motion. The earlier counts were taken on screens that are gone.
- [ ] Hard-coded `Text("...")` literals in the HUD (the Settings sections and `SourcesPanel.kt` use literals, not string resources).
- [ ] Desktop has no OS reduced-motion signal.

### Minor and docs
- 0.x releases are GitHub prereleases and 1.0 is not: check the Android update check. (The versionCode scheme is one counter, `version.properties` `versionCode=`, recorded in [VERSIONING.md](VERSIONING.md).)
- Release runbook (who bumps MAJOR, Play promotion, store assets, secret rotation); record the Windows `upgradeUuid` as never-change.
- `includeAllModules = true` bloats installers; trim after 1.0.
- Hatched children are born disabled; the Evolve dialog adopts them (consolidation C6, done); `Hatchery.kt`.
- Step token allowance and the MCP "package" field are shown nowhere and not enforced or filled (`StepContract.kt`, `McpServers.kt`); `aive agents install|test` is unbuilt.
- Possible: main-thread store reads.
- Pin workflows and vendored checkouts to SHAs (the owner accepted `HereLiesAz/workflows` at `@main`; see THREAT_MODEL.md, Accepted risks).

### Not audited (do next)
Shell and process execution (CLI agent specs, the npm Install button, local git argv); mcpBridge auth; secrets in logs; constant-time token compare in the relay; Play build steps in `HereLiesAz/workflows`; the `github` flavor's accessibility service; the desktop crash path. (Whether PRIVACY.md matches what is sent was checked against the code on 2026-12-02 and corrected.)

### Order
1. The keeper's decisions and secrets above.
2. Blockers, release first (they need the secrets and the longest lead).
3. Robustness and correctness majors (small, safe, patches).
4. Security majors; tests and CI.
5. Run every platform for real: Android device, desktop installers on each OS, the web app in a browser with touch. Record the result in this file (and the date in `CHANGELOG.md`).
6. Bump MAJOR to 1 (owner-managed).

## Security open items

Moved from the threat model's Open Items. The accepted risks stay in [THREAT_MODEL.md](THREAT_MODEL.md#accepted-risks).

- Automated prompt-injection scanning of artifact content before use as provider context.
- Cryptographic signing of exported run bundles.
- Verification that a dispatched `workflow_run_id` matches the expected workflow file name.
- Per-session provider response content hashing to detect replay.
- Distributed compute: end-to-end envelope encryption, enforced `wss://`, signed approvals so workers can verify gates rather than trust the submitted run, and an enrolment step that the shared token alone cannot pass (for example, approval of new nodes by an enrolled one).
- Block CI configuration files (for example `.gitlab-ci.yml`, `.github/workflows/`) in workspace-agent change sets.
- Deciding plan approvals and failure escalations inside nested child runs from the parent node.
- Web credential protection against same-origin script (for example, a passphrase-derived key).
- Trace export headers in the platform credential store instead of app settings.
