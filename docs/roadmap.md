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
- [ ] Persistent specialist identities, independently of task/run instances: role ID, expertise, configuration, permissions, relationships, history and learned skills. Existing role IDs are the initial identity anchor; peer admission now reads the current persisted roster and respects retirement and provider pins. Local collective chat now derives distinct durable advisory instance IDs from role revision and configured model route, scopes attention to each instance, records observed call outcomes across conversations, and exposes profiles in the inspector. Managed sessions now bind a configured role revision and actual provider to a durable instance on start; retained session bindings resolve on reconnect without reinterpreting edited roles. Actual model identity is unavailable at managed dispatch. Directional relationships (notes accepted, rejected, uncertain, acknowledged between two instances) are recorded durably by `SpecialistProfileStore.observeRelationship` and written by the gateway; no screen shows them yet. Learned skills are now a bounded per-instance ledger of observed completions (`observeSkill`, written when a managed session completes) and Keeper-provisioned named identities have a role-independent id (`provision`); neither is shown on a screen and neither has been verified by a build. A bug that made binding a managed session drop saved skills and provisioned identities is fixed. The Settings specialists panel (`specialistRows`) draws the observed rows. A Keeper-set per-identity limit now exists (`IdentityRestriction`, `narrowAllowedTools` in `queen/SpecialistProfileStore.kt`): it can only narrow the tools the role and step allow (the same `effectiveAllowedTools` resolution as a role's ceiling), is set only from the panel (Limit to no tools / Lift the limit), is applied when a managed session starts, and refuses to start rather than silently drop the limit on a provider that cannot enforce a tool filter; unset identities and books written before it behave as before.  and step allow (the same `effectiveAllowedTools` resolution as a role's ceiling), is set only from the panel (Limit to no tools / Lift the limit), is applied when a managed session starts, and refuses to start rather than silently drop the limit on a provider that cannot enforce a tool filter; unset identities and books written before it behave as before. 