# Working list: what is still open (2026-12-02)

Shipped work is in `CHANGELOG.md` (0.91 at the top) and `git log`; the plan for the interface is `tasks/consolidation-plan.md`; the picture and the keeper's rulings on the world are in `tasks/hive-redesign.md`; release work is in `tasks/v1-readiness.md`; the product roadmap is `TODO.md`. This file holds only what is open. The earlier contents (eggs and birth, roaming creatures, the Log tab, the district and hive menu, the colony-prototype stages, the HUD phases P0 to P8, retiring the old shell) were built, replaced or deleted with the old UI and were removed.

## The world's interface (consolidation; see the plan for the table of phases)
- [x] C5: Search (runs, and notes in the Memory place), Merge, "Run again from here" and Orchestrate.
- [x] C6: Evolve lists hatched children (**Adopt**) and the ledger's proposals (Adopt / Dismiss / Put back / Use this generation), plus what the stable hatched; the starter picker and the card's Body choice are in.
- [x] C8: the Store is a Settings section for workflow, role, model and language-model packages (a key is asked for at install), with removal of each.
- [x] **Assign work** to a working creature: a field on its card sends the words to its live session (`messageTask`).
- [x] **Search**: Work filters runs; the Memory place finds notes by their words. Creatures are found by tapping them.
- [x] A long agent reply in the **log** opens whole when tapped. Open: the log is not kept across restarts (the run stores no per-message history).
- [ ] Creatures toward the concept art (V1): round bodies with a large eye, bumps and a fringe of filaments, long stalks into the nucleus, a glowing nucleus with translucent tendrils, heavy foreground blur.
- [x] Controls with logic and no surface: chat bots, local CLI agents, schedules (and the ticker), trace export, setup files, memory on/off, remote agents, Entire, artifact folders, an agent's question, the short film (Orchestrate) now have controls. Still without one: the workspace agent's read-only mode, the memory export and "write a memory" (`MemoryWebExport.kt`, `bankKeeperMemory`), the memory bank choice and the habits switches, delegations.

## Runtime
- [ ] **Plan review, run-time orchestration.** The launch-time reviewer is built (`orchestration/PlanReview.kt`) and a started run can be amended (`workflow/RunAmend.kt`, `ApplicationRuntime.amendRun`). Not built: a run-owned copy of its workflow, and the trigger that applies the Orchestrator's plan through the amend call, reviewer first. Each step needs its own design approval.
- [x] **Run blockers**: the Work panel lists what the live hive still needs, each with Done and Drop, and a line to add one. Nothing was compiled or run when the queen's side was written; CI verifies.
- [ ] **Antagonist.** Built: live and final reviews, the plea to the queen, the takeover and its budget, driven through the real runtime in `AntagonistRuntimeFlowTest`; the takeover plea reaches the keeper as an Ask. Open: not seen in a running swarm, the body's pick radius is smaller than its coil, the upload cost of the joined mesh is unmeasured, Android and phone checks.
- [ ] **Free creatures sort memory** (idea, not scheduled). An idle creature helps sort memories and weights each from its own role's view only. A free creature is a recorded state; the clerks organise but never rule on truth, so a weight is relevance, not correctness; it spends tokens, so it must be opt-in and under the spend caps. Needs a design and the keeper's approval.

- [ ] The old Azphalt widget kit (`AzphaltUi.kt`, `AzphaltControls.kt`, `AzphaltContrast.kt`, `AzphaltMotion.kt`: buttons, fields, pills, records, notes, entrance transitions) is drawn by nothing in the world now; only its three accessibility tests and the palette, fonts and reduced-motion object are still used. Delete it with those tests, keeping the palette, fonts and `AzphaltMotion`.

## Providers and platforms
- [ ] Google AI Mode (a hidden WebView on Android, a headless browser on desktop) was not run in the build sandbox.
- [x] The other HTTP clients (A2A, chat bots, repository services, GitLab, trace export, Moyai) now set a socket timeout equal to their request timeout, so OkHttp's 10 s read timeout no longer cuts a slow answer off.
- [ ] Web: the browser plans and calls the Sources that answer CORS (LLM7, OVHcloud; Kilo and BlockRun send no CORS headers and are left out). A full web first hive to Completed has not been seen.

## Open with the keeper
- The graph icon (what it opens; the button was removed with the old HUD) and window controls (the OS title bar owns them today); both are unchanged from this file's earlier list and the consolidation plan.
- **Hive editing beyond dependencies.** Work › Orchestrate › Edit a copy can change the wait relationships between existing creatures and save them as a new hive. Step creation and removal, general rename/duplicate, and share-as-card are still open.
