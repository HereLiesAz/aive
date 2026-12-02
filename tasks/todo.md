# Working list: what is still open (2026-12-02)

Shipped work is in `CHANGELOG.md` (0.91 at the top) and `git log`; the plan for the interface is `tasks/consolidation-plan.md`; the picture and the keeper's rulings on the world are in `tasks/hive-redesign.md`; release work is in `tasks/v1-readiness.md`; the product roadmap is `TODO.md`. This file holds only what is open. The earlier contents (eggs and birth, roaming creatures, the Log tab, the district and hive menu, the colony-prototype stages, the HUD phases P0 to P8, retiring the old shell) were built, replaced or deleted with the old UI and were removed.

## The world's interface (consolidation; see the plan for the table of phases)
- [ ] C5: **Orchestrate** line in Work (start a built-in or saved hive; `CodingWorkflowSuite`, `launchSavedWorkflow`). Search, Merge and "Run again from here" are done. Search also filtering the Memory panel is open.
- [ ] C6: **Evolve + Breed as one panel.** `HudPlace.Evolve` exists and nothing makes it available. `WorkflowLibraryHost` and `ImprovementAdoption` are built nowhere in production (tests only). Hatched children are born disabled and nothing adopts them; adopting one would be `saveRole(child.copy(enabled = true))`.
- [ ] C7: **Hive-authored first-run tutorial.** `App.kt` still starts a tutorial for a tutorial goal, but `TourOverlayHost` is composed nowhere, so nothing is drawn. The ring and card become the presentation of a tutorial run the swarm writes.
- [ ] C8: **The Azphalt store as a world panel.** `App(...)` still takes `azphaltStoreService` and the package-import request and uses neither. Form not decided with the keeper.
- [ ] A **Memory tab on the creature card** (only with real data) and the mockup's drag-handle sheet.
- [ ] **Attach a repository to a goal from the world.** The world launches with `repository = null`; the repository search and local-folder pickers have no surface.
- [ ] **Assign work** to the selected creature (`messageTask` exists, no verb on the card).
- [ ] **Search** over creatures and notes (the Work search filters runs only).
- [ ] The **log** is not kept across restarts (the run stores no per-message history) and a long agent reply is cut at 360 characters (`WorldLog.kt`); a place to read the whole message is open.
- [ ] Creatures toward the concept art (V1): round bodies with a large eye, bumps and a fringe of filaments, long stalks into the nucleus, a glowing nucleus with translucent tendrils, heavy foreground blur.
- [ ] Controls with logic and no surface yet: chat bots (`LocalChatBotHost`), local CLI agents (`LocalCliAgentHost`), schedules, the workspace agent's read-only mode, trace export, setup files, the memory export and "write a memory" (`MemoryWebExport.kt`, `bankKeeperMemory`), the memory bank choice and the habits switches, delegations. Each needs the keeper to say where it lives (the plan lists chat bots and company customization as unanswered).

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
