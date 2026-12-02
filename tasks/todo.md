# Working list: what is still open (2026-12-02)

Shipped work is in `CHANGELOG.md` (0.91 at the top) and `git log`; the plan for the interface is `tasks/consolidation-plan.md`; the picture and the keeper's rulings on the world are in `tasks/hive-redesign.md`; release work is in `tasks/v1-readiness.md`; the product roadmap is `TODO.md`. This file holds only what is open. The earlier contents (eggs and birth, roaming creatures, the Log tab, the district and hive menu, the colony-prototype stages, the HUD phases P0 to P8, retiring the old shell) were built, replaced or deleted with the old UI and were removed.

## The world's interface (consolidation; see the plan for the table of phases)
- [ ] C5: Search, Merge, "Run again from here" and Orchestrate are done. Open: Search also filtering the Memory panel.
- [ ] C6 (nearly done): Evolve lists hatched children (**Adopt**) and the ledger's proposals (Adopt / Dismiss / Put back). Plus what the stable hatched, until Seen. Open: a starter picker and breed assignment, and a new template generation's "Use this generation" (`ImprovementAdoption.select`).
- [ ] C8 (nearly done): the Store is a Settings section for workflow, role and model packages. Open: language-model packages that need a key (`prepareLlmInstall`), and a workflow package's uninstall (removing its record would leave its hives and roles behind).
- [ ] **Assign work** to the selected creature (`messageTask` exists, no verb on the card).
- [x] **Search**: Work filters runs; the Memory place finds notes by their words. Creatures are found by tapping them.
- [ ] The **log** is not kept across restarts (the run stores no per-message history) and a long agent reply is cut at 360 characters (`WorldLog.kt`); a place to read the whole message is open.
- [ ] Creatures toward the concept art (V1): round bodies with a large eye, bumps and a fringe of filaments, long stalks into the nucleus, a glowing nucleus with translucent tendrils, heavy foreground blur.
- [x] Controls with logic and no surface: chat bots, local CLI agents, schedules (and the ticker), trace export, setup files, memory on/off, remote agents, Entire, artifact folders, an agent's question, the short film (Orchestrate) now have controls. Still without one: the workspace agent's read-only mode, the memory export and "write a memory" (`MemoryWebExport.kt`, `bankKeeperMemory`), the memory bank choice and the habits switches, delegations, a starter picker and breed assignment (a breed is not drawn in the world).

## Runtime
- [ ] **Plan review, run-time orchestration.** The launch-time reviewer is built (`orchestration/PlanReview.kt`) and a started run can be amended (`workflow/RunAmend.kt`, `ApplicationRuntime.amendRun`). Not built: a run-owned copy of its workflow, and the trigger that applies the Orchestrator's plan through the amend call, reviewer first. Each step needs its own design approval.
- [ ] **Run blockers.** The queen and the Nanny add them and a continuation carries unmet ones forward; the keeper cannot add, mark done or drop one (no surface). Nothing was compiled or run when they were written; CI verifies.
- [ ] **Antagonist.** Built: live and final reviews, the plea to the queen, the takeover and its budget, driven through the real runtime in `AntagonistRuntimeFlowTest`; the takeover plea reaches the keeper as an Ask. Open: not seen in a running swarm, the body's pick radius is smaller than its coil, the upload cost of the joined mesh is unmeasured, Android and phone checks.
- [ ] **Free creatures sort memory** (idea, not scheduled). An idle creature helps sort memories and weights each from its own role's view only. A free creature is a recorded state; the clerks organise but never rule on truth, so a weight is relevance, not correctness; it spends tokens, so it must be opt-in and under the spend caps. Needs a design and the keeper's approval.

## Providers and platforms
- [ ] Google AI Mode (a hidden WebView on Android, a headless browser on desktop) was not run in the build sandbox.
- [ ] Android's other HTTP clients (A2A, MCP, research) set a request timeout only; the shared LLM client now sets socket timeouts (the free Sources had been cut off at 10 s by OkHttp's default).
- [ ] Web: the browser plans and calls the Sources that answer CORS (LLM7, OVHcloud; Kilo and BlockRun send no CORS headers and are left out). A full web first hive to Completed has not been seen.

## Open with the keeper
- The graph icon (what it opens; the button was removed with the old HUD) and window controls (the OS title bar owns them today); both are unchanged from this file's earlier list and the consolidation plan.
- Where **hive editing** lives. The 2D editor and flowchart were deleted with the shell; a role's instructions and preferred Source are edited on the card's Role tab and nothing edits a hive's structure. Rename, duplicate and share-as-card for a hive have no surface either.
