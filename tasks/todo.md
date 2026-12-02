# Eggs, birth, roaming, plan reviewer

Plan of record: three PRs, in order. Rules: no dice, no drift (docs/Ecology-and-the-Swarm.md); glance at the field and know where the run is.

## Step 0: a working build
- [x] Sandbox: Maven Central 429s through the egress proxy. A local Gradle init script (`~/.gradle/init.d/central-mirror.gradle`, not committed) routes Central through Google's mirror and puts Google Maven ahead of the Plugin Portal.
- [x] Sandbox: `vendor/conveyance-h2g2` (b17d8d9) and `vendor/conveyance-h2g2/vendor/Conveyance` (214e43e) cloned at CI's pinned commits. Both are gitignored.
- [x] Baseline `:shared:desktopTest` passes (full suite green, 1437 tests, most recently with saved-hive planning).

## PR 1: eggs, birth gating, growth, colour (one creature per task, no engine change)
- [x] `CreatureBirth.kt`: pure `projectBirths` (Hidden, Egg, Withered; absent = born).
- [x] `WorkflowRunFactory.WAITING_FOR_DEPENDENCIES` constant.
- [x] `CreatureBirthTest`.
- [x] `TissueScene.births` (defaulted).
- [x] Soma colour sampling per rig; egg tint blend (OKLab); seeded base tint. (`CreatureColour.kt`)
- [x] `WorkflowTerrarium.kt`: call `projectBirths`, skip in Build; `MascotNodeTerrarium.kt` hides Hidden creatures and their strands.
- [x] `MascotNodeTerrarium.kt`: draw egg / withered egg (`CreatureEgg.kt`), hatch transition, tap selects the task, semantics label.
- [x] Screenshot tests: eggs (chain, joined, withered) and the hatch. (Gallery row and a Rehearse sequence not done.)
- [x] Docs: Node-Creatures.md, Swarm-OS.md, Ecology-and-the-Swarm.md, CHANGELOG.md.
- [x] `:shared:desktopTest` green; screenshots looked at.

## Setup / Swarm (added to PR 1, from the keeper)
- [x] A shared `SetupSwarmSwitch`. Hive: Setup (flowchart kept simple, next-generation eggs) and Swarm (every creature at once), under the controls bar outside Build, remembered (`hive.view.swarm`). Memory swarm: its Simple / Technical switch is now Setup / Swarm.
- [x] The place that was "Swarm" (role list) is now the **Roster** (destination, rail, a hint string, current-behaviour docs). Historical docs and old changelog entries keep the old name.

## PR 2: role-bound creatures that roam (approved by the keeper; built)
Revised by the keeper: one creature per role is the **default**, not a rule. A workflow that genuinely needs several creatures of a role, or a keeper who explicitly sets same-role tasks side by side (two independent reviews of the same thing), gets separate creatures.
- Proposed line: same-role tasks that are **ordered** (one depends, directly or through others, on the other) share one creature, which moves between their sites; same-role tasks that can run **concurrently** (no path either way: parallel siblings, Mixture-of-Agents proposers, a deliberate second review) each keep their own creature.
- Consequence: no engine change. Ordered tasks already run one after another, so no per-role lock is needed, and the Mixture-of-Agents question goes away. PR 2 becomes a projection layer plus roaming.
- Grouping: walk the tasks in dependency order; a task joins the first creature of its role whose every task is an ancestor of it, else it starts a new creature.
- Open: an explicit "own creature" switch in Build for a keeper who wants separate creatures for ordered tasks? Not in scope unless asked.
Built as agreed (grouping: ordered share, concurrent separate; the creature walks along its places; Build and Swarm unchanged), with two narrowings the keeper should know about:
- [x] `CreatureRoam.kt` (`projectRoaming`, `RoamGroup`, `CreatureRoam.Rider/Site`, `rememberRides`), `RoamSite.kt`, wired through `TissueScene.roaming`; `CreatureRoamTest`; screenshots 46/47.
- [x] Selection stays per task: tapping the creature opens its current task, tapping a place opens that task, and the panel's Work tab lists the creature's other tasks (instead of one merged panel).
- [ ] Timeline rows are still per task, not grouped per creature (the waterfall has a row per task and the route to it is unchanged). Group them only if it proves confusing.

## PR 3: orchestrator's first egg is a plan reviewer (own approval first)
Revised by the keeper: a workflow saved in Build is a *rough design*. The orchestrator still decides exactly how best to execute it, at run time. So the reviewer is not a static insertion into the saved graph: the first thing the orchestrator makes, when it turns the rough design into its real plan, is a reviewer of *that* plan.

Findings (read-only survey of the code):
- Nothing adds tasks to a run once it has started. The plan is made once, before the run exists (`launchOrchestratedWorkflow` runs a planner utility model, then `WorkflowRunFactory.create`); the Orchestrator creature plays no part in it. `RoleAuthority.ProposePlan` has no consumer. Docs claiming tasks "hatch from the Orchestrator's bulb" are not backed by code.
- A run has no copy of its workflow, and launching overwrites the saved Build workflow with the expanded one (added test, environment, Mixture-of-Agents tasks).
- PR 1 therefore has no hole today: every task exists when the run starts.

Decision (keeper: "both"): ship the launch-time reviewer first, then build run-time orchestration in stages, carrying the reviewer into it.
- [x] 3a (built, as the keeper chose: option α + a three-review cap): the planner's plan is reviewed and reworked before the run exists, then shown to the keeper for the final say (`orchestration/PlanReview.kt`, `PlanDecisionOverlay.kt`, `TextGenerationPlanReviewer`); also on a drafted hive (notes). Then, as the keeper described: while the plan is made the field shows the planner's egg growing, the reviewer hatching from it, and the first step's egg gestated by both and held until the keeper starts the run (`PlanningStage`, `PlanningScene.kt`, `PlanningOverlay.kt`; a stand-in three-task hive drawn by the existing eggs and births, so no engine change was needed). Not done and flagged: a saved hive's launch has no planner step, so nothing is reviewed; the pending decision is now persisted across a restart (`ReviewedPlanStore`, fingerprint of everything prior). Keeper's rule: reusing a workflow is a new run with fresh planning, review and approval; only resuming keeps a decision. No approval is ever carried between runs. Original 3a text, superseded:
- [ ] (superseded) 3a. Launch-time reviewer: a step in `WorkflowDefinitionPreparer.prepare` inserts a reviewer-kind task that every task with no dependencies waits on, so its egg is the first one visible. Reconcile with `EnginePlanGate`, `PlanRejectionService` and the Hall Monitor (define what a rejection does; THREAT_MODEL invariant 4: an agent reviewer decides no approval gate). Pure function plus tests.
- [ ] (not built: planning before the run covers it; revisit only on request) 3b. A run-owned copy of the workflow (also stops launch overwriting the Build design); the terrarium and `projectBirths` read it.
- [x] 3c. (`workflow/RunAmend.kt`, `ApplicationRuntime.amendRun`, `RunAmendTest`) An engine call that amends a started run (validate with `WorkflowGraphValidator`, never touch terminal or running tasks, create the `TaskRun`s, `refreshReadiness`, persist atomically), new events, policy checks for injected tasks.
- [ ] 3d. The trigger: the Orchestrator's task returns a plan the coordinator applies through 3c, reviewer first. Move the reviewer from 3a into it.
Each step gets its own design approval.

Decided: unborn creatures beyond the next generation stay hidden (no ghost nodes).

## Saved-hive planning (keeper: "okay, do it")
- [x] `SavedHivePlanning.kt`: `savedHiveRoughDesign`, `plannedHiveDefinition`.
- [x] `ApplicationRuntimeOrchestration.kt`: shared `planAndDecide`; `launchPlannedSavedWorkflow`; pending decision carries `savedDefinitionId` + `supplementalRoles`; fingerprint includes the design.
- [x] `launchSavedWorkflow(planner, planReviewer, confirmPlan, planStore)`; App library-host launch passes them and installs LaunchProgress + PlanningStages.
- [x] `SavedHivePlanningTest` (11).
- [x] A package hive that is not in the library resumes a pending decision from the design kept with the plan (`PendingPlanLaunch.design`); a library hive is read again so an edit is seen.

## Hive options (keeper: long-press a hive in the district for a list of options, particularly delete)
- [x] `HiveActionsMenu.kt` (Open, Delete hive, Close), `HiveDeleteRequest` (check, ask, delete, or say why not), `DistrictScreen(hiveDeletion)`, wired in `ControlRoomUi`.
- [x] `HiveMenuTest` (long press vs tap, delete checked first and never before confirming, refusal says why); screenshots 40, 41.
- [ ] Not offered yet: rename, duplicate, share hive card from the menu (each needs its own design); say which you want.

## Unpinning h2g2 and Conveyance (keeper: h2g2 must not pin; everything updated as soon as possible)
- [x] aive: CI checks out h2g2 and Conveyance at their latest `main` (no `ref:`), and the Gradle dependency is `main-SNAPSHOT`, not a commit hash. (Superseded 2026-11-21: the coordinate is now the release tag `0.6.0`, a tag not a commit; CI builds the `vendor/` checkout at the commit pinned by `ref:` in the workflows (README, "Bumping the vendor pins"), not `main`; the substitution matches that checkout by module and, in the root build.gradle.kts, by this version, so the two must change together. Correction 2026-11-22: the pin had stayed at the old h2g2 `8591c98`, which has neither `H2g2.yellow` nor `LocalH2g2Ground`, so CI failed to compile once the palette and ground bridge landed; it is now `b85c269`.)
- [x] (aive is on AGP 9.5.1 in `gradle/libs.versions.toml`) HereLiesAz/Conveyance#80 and HereLiesAz/conveyance-h2g2#17: AGP 9.5.1 (Gradle refuses two AGP versions in one composite). Verified locally with all three on 9.5.1. h2g2#17 also adds Dependabot (h2g2 had none).
- [x] aive#650 (tokenizers) merged; #648 closed, its change already in main.
- [x] (done: catalog entry `conveyance`, aive reads it from the checkout) Decide h2g2's own pin: `build.gradle.kts` hard-codes `conveyanceRevision = "0.5.0"` (comment: a floating main-SNAPSHOT can resolve stale per-target publications through JitPack). Dependabot cannot track it. aive's root `build.gradle.kts` mirrors it (`conveyanceRevision`) and must follow.

## Log tab (keeper: a Log tab on the Timeline row; the full log; switch between every log source)
Decided with the keeper: App log is persisted (newest 500, scrubbed, on device); Memory layer log is recorded as it happens (in memory, this launch); Agent activity is timestamped and its cap raised (60 -> 300 a session).
- [x] `log/LogJournal.kt`: bounded, scrubbed, optionally persisted journal; `AppLog.Shared`; UTC `formatLogTime`.
- [x] `appLog()` wraps `platformDebugLog` and records; all 12 call sites use it.
- [x] `MemoryLayerController.journal` + `MemoryConsolidationResult.logText()`, written in `drain`.
- [x] `SessionActivityLine.atEpochMillis`, cap 300.
- [x] `log/RunLog.kt` (`runEventLines`, `agentActivityLines`), `LogView.kt` (`RunLogView`), `RunTimeline(logSources)`, wired in `ControlRoomUi`.
- [x] `LogJournalTest`; screenshot `38-timeline-log`.
- [x] Docs: Keepers-Room.md, PRIVACY.md, CHANGELOG.md.
- [ ] Known and left alone: `loadRunTimeline()` returns the active run's events, so Events and Log > Run events show the active run even when a past run is opened (pre-existing; needs `persistence.events.forRun(viewedRun)`).

## Ideas (not scheduled)
- **Free creatures sort memory.** When a creature is free (idle, nothing waiting on it), it helps sort the memories and gives each a weight from its own role's perspective only (keeper, in passing). Notes: a free creature is a recorded state, so it fits "every change has a cause"; the memory clerks organise but never rule on truth, so a weight is relevance to that role, not correctness; it spends tokens, so it must be opt-in and under the role budgets and spend caps; pairs with PR 2's roaming (a free creature walks to the memory field). Needs a design and your approval before any build.

## Review
(filled in as each PR lands)

## Hive: starting points and blockers
A blocker is anything that must be created or obtained for a particular hive to be complete. The 36 steps of the Artifact tool are starting points for such things, not a checklist and not blockers themselves; the 13 that cannot run in Aive are listed in docs/Step-Templates.md and are not something to waive.
- [x] Starting points: presets of the six templates, the diagram step and the files-on-a-branch step, with typed outputs and tests (`template/StepPresets.kt`, `ArtifactStepCoverage.kt`, `StepPresetsTest`).
- [x] Blockers: data, the planner's `blockers`, state following the run, `hiveReached` held by an open one, Messages and finish sentences (`queen/Blockers.kt`, `BlockersTest`).
- [x] Keep a run's blockers across a restart (`BlockerStore`, already saved at every change).
- [x] The queen and the Nanny add blockers mid-run (`Blockers` origin Queen/Nanny, `BlockerAddedQueen/Nanny` notes). The queen's `assignStep` now runs through the run-amend call (`ApplicationRuntime.assignBlockerStep`); nothing calls it on its own yet.
- [ ] The keeper adds, marks done or drops a blocker in the existing hive form.
- [x] `Blockers.carryForward` is read when a continuation is planned (`carriedBlockers`: the parent runs' unmet blockers join the new run's). The Nanny's findings still do not add blockers.
- [ ] Nothing was compiled or run; CI verifies.

## Immersive intro tour: the swarm shows the swarm

Today: a hint layer rings static controls while the hive fed the same goal is an unrelated run (`intro/TutorialDirector.kt`, `tour/`). Wanted: the tour IS the swarm at work, and the keeper watches and does what the creatures do.

- [ ] 1. Tour hive. "Teach me" launches a real swarm with a fixed cast: Scout (reads the app's own docs and nav map), Planner, Writer (one per chapter), Reviewer, Antagonist. They hatch, work, hand off and message on screen like any hive; their artifacts are the chapters.
- [ ] 2. Chapters play as artifacts land, one ahead of the keeper. Each is voiced by the creature that made it and rings a real control or a real thing in the run (that creature's card, its Needs/Work/Mind tabs, Messages, the Story, Memory, "What it made").
- [x] 3. Steps wait on run events as well as taps (creature hatched, need raised, artifact made, dispute opened). `TourExpect` gains run-event kinds fed from the run's event stream. (Built, compiled and tested green in main run 3209: `RunSignal` has Hatched, HandedOff, Artifact, Done, QueenSpoke, NeedRaised, DisputeOpened; `RunSignalsTest`.)
- [ ] 4. The keeper does it for real, in a sandbox: the tour hive raises a real decision (approve a plan), a real disagreement, a real artifact to open and copy. No repository, spend under the cap, keyless Source.
- [ ] 5. Immersion: full-screen spotlight, a named creature's voice per chapter, chapter strip with skip, replay and resume; the last chapter hands the keeper the hive and its output (the finished tour).
- [ ] 6. Waiting is never empty: the swarm's own work is the thing on screen while the next chapter is written; no Source says so with a link.
- [ ] 7. Tests: pure reducers (event expectations, chapter queue), director against a fake run; nav map and docs updated.

Ruling (keeper, 2026-11-20), the shape of the whole: the tutorial hive is BOTH. The swarm writes the lessons AND the swarm IS the lesson: the queen assigns tasks whose results create overlays that highlight what the swarm is doing, how it is doing it, and how the keeper can control it, WHILE the swarm accomplishes the workflow that presents all of this. The keeper is never tested; the only thing asked of them is qualitative ("With me so far?"). The queen may adjust throughout: reconstruct, rewrite, redo, take an entirely different approach (built so far: a failing lesson escalates and she repairs the remainder, `QueenMending.kt`; a reviewing creature is optional; the planner is told no step may judge the keeper). Not built, in this order:
- [~] (slice built, compiled and tested green (main run 3209): `tour/LessonArtifactBridge.kt`, `LessonCreatures.kt`, planner wording, `lesson-payload` output check; check-ins now continue for creature lessons (the director stays in its loop, #987); still open: the closing chapter for creature lessons, the Needs/Work/Mind ringing, the Story) The lesson creatures' own artifacts become the overlays: a creature that writes a lesson hands in a lesson payload (target, sentence, explain, checkpoint) that `LessonValidator` checks against the registry and `TourController.addLesson` plays, voiced by that creature and ringing it (its card, its Needs/Work/Mind tabs, Messages, the Story), instead of `TutorialDirector` writing them in-process from its own model calls.
- [~] (built, compiled and tested green (main run 3209): `tour/LessonRevision.kt`, `LessonRevisions.kt`, `LessonRevisionTest`; Lost: smaller, With me: pass over what they are comfortable with, a stopped step rebuilt through `repairFailureEscalation`; bounded, once per lesson, never a played lesson. Still open: a lesson whose creature already finished cannot be redone, there is no re-run of a completed step; and a creature-lesson check-in has no handler while the in-process director steps aside, so replies reach her only through `TourController.reply`) The queen revises lessons not yet played from what the keeper's qualitative replies and the run's events show, not by a rewrite of the whole plan.
- [~] (built, compiled and tested green (main run 3209): `tour/CheckInMessage.kt`, `MessageRow.TourCheckIn`, `TourCheckInDetail` in `LiveInboxScreen.kt`, `CheckInMessageTest`) Check-ins ride the question path into Messages, with the four quick replies, answered into the same `TourController.checkInSink`; the overlay answer closes the row. Still open: the same question on a creature's sheet (needs a creature that owns the check-in; a tour has no real step waiting, so it is not a `keeperQuestion`).
- [x] Steps wait on run events (`TourExpect` run-event kinds) as well as taps. (Built, compiled and tested green in main run 3209: `tour/RunSignals.kt`, wired in `ControlRoomUi.kt`.)
Decisions (keeper, 2026-11-18): a fixed opening begins at once while the swarm writes the rest, and the swarm continues the tour on its own. "Fully immersive, not simple written text": a chapter is something the keeper sees and does in the real app (creature cards moving, hand-offs lighting up, a real decision to make, a real artifact to open), with the narration beside it, never a card of text.
- Opening (fixed, instant): the tour hive hatches on screen with the keeper watching; the opening chapters are the real hatching, first hand-off and first message, spotlit.
- Continuation (swarm-made): the Planner and Writer extend the chapter list from what the run has shown so far, paced by the Source.

## Spec decisions page: audit of 2026-11-20 (90 items; the keeper's answers over the recommended option)
Built or already true: D1, D2, D3, D4, D5, D6, D7, D8, D9, D10, D11, D12 (the six parts and Advanced exist; the "More" is Advanced), D13, D14, D16 (launch refuses a queenless swarm; ensureQueen exists), D18, D19, D20, D21, D26, D27, D29 and D30 (pack members, hidden kinds; the pack schema is a best reading), D31, D32, D33, D34, D35, N1 to N4, N6, N8, N9, N12, N14, tutorial D18 and D24 (Antagonist only when the queen brings her), Q-9 on plan resume. No code by decision: D22, D23.
- [x] D15 (keeper: yes): decide whether trusted creatures skipping the in-run approval satisfies "later runs auto-start only for trusted creatures".
- [x] D16: the queen is always present (keeper ruling): `ensureQueen` runs on save, save-as and launch; the launch refusal and its string are gone.
- [x] D17: settled by the keeper: a project (neighborhood) is made of hives, as a repo is made of files; a hive carries its own goal (its objective). No schema change.
- [x] D24, D25: the registry's "saw it answer on <date>" needs a health date from searcha2a; check that an orphan counts as unpriced in the Allowance (the budget already reads "not reported" when no tokens are known).
- [x] N5: keeper: "so what". Duplicate role ids in the two packages stay; no rename, no republish.
- [x] N10: keeper: Ollama stays the default; other keyless Sources exist; it is only no longer free of credits, which its description already says.
- [x] N13: retired by the keeper (page default): milestones 4, 6 and 8 of the procedural-memory plan are marked retired in docs; their code names never shipped, so no code was removed.
- [x] Headless engine (`aive serve`) takes only environment keys as providers; enabled CLI agents are not used there, by design: a CLI agent runs only after a person approved a plan, and the control API has no route that approves, so a headless swarm could never start one. Source switches (Use/Off) are still not read by the headless engine.
- [ ] Tutorial D16, D19 are built (the check-in also rides into Messages; not on a creature's sheet, no creature owns it). D12: the extra "Teach me" controls (About, the first form's pill) contradict "first run only". D21, D22, D30 to D34, D39, D41, D42: the queen as a creature in the tutorial (Bring: role, optional creatures, rulings, call budget, degrade ladder); blocked on the keeper's D40 question ("how does the queen keep up with progress and know when to ask?"). D37 and D38 are met: the tutorial hive is the first hive and a lesson goal is never a question.


## Findings 2026-11-20 (run 3198, first green main since #957)
- The desktop first hive now completes (6 creatures, plan approved by the Reviewer, then the tour plays with the lesson creatures' overlays).
- The web app (aive-web-app artifact, Chromium via Playwright) renders the first-hive form with no page errors; pressing Work ends in "The swarm can't reach its agents" with Try again and Connections, although LLM7 and OVHcloud answer CORS preflights with `access-control-allow-origin: *`. Not traced: whether the web build links a free Source at all.

- Web, after #981 and #990 (run for #993, green): the browser plans and calls the Sources it can reach (LLM7, OVHcloud; Kilo and BlockRun send no CORS headers and are left out). With both rate-limited from the test IP it ends in the plain "Out of credit with this source" line with Check connections. Not seen: a full web first hive to Completed.
- Desktop, same run: the queen plans alone while a candidate Source is limited to five requests a minute or fewer; OVHcloud failed over to BlockRun on screen; the first hive completed with two creatures and the tour played in the lesson creature's voice.

## Antagonist: unasked run reviews, the plea, takeover (keeper answers: each settled run; record and hold; plea to the queen; queen or keeper approves)
Machinery found: first terminal pass is `queenSuggestLocked`'s `terminalPass` (ApplicationRuntime.kt); one-off Antagonist voice calls go through `trainingModels()` + `memory.configuredVoice` + `askWithin`; disputes carry verdicts only (`acceptRuling` refuses any option not `safe`); no acting-agent substitution exists (`roleOverrides` is composition-time only); `pauseAfterAntagonistPass` requires a non-terminal run.
- [ ] A. Review: on a run's first terminal pass, `launchQueenWork` makes one Antagonist call (spend-gated, skipped without a model) over the run's tasks and artifacts as data; fixed reply `VERDICT: PASS|REVISE|REJECT` plus cited facts; stored once per run as an artifact (replay-safe key = run id). Record only, never changes the run.
- [ ] B. Hold: a REJECT opens a keeper gate. A settled run cannot be paused, so the hold must attach to something else (see Decision 1).
- [ ] C. Plea: a REJECT raises a dispute, Antagonist v. the queen, with options revise / stand / takeover-of-role. Takeover is not `safe`, so a model cannot rule it today (see Decision 2).
- [ ] D. Takeover record: a durable (role id -> acting agent = Antagonist, approved by queen|keeper, run id, time). The engine consults it where it resolves the role at dispatch (`roleDefinition`/`assignedRoleId`); role, acting agent and host stay separate identities; keyed per (run, task) so nothing executes twice. The Antagonist stays the Antagonist (no Echo, birth, mutation).
- [ ] E. Spatial stages (Searching ... OperatingAsHost) drawn only from A-D's records.
- [ ] Tests per step; full `:shared:desktopTest`; docs (Node-Creature-Genome.md "The Antagonist", Ecology-and-the-Swarm.md), CHANGELOG.
- Update: keeper chose live reviews (not at settle), record and hold, plea as a rhetoracratic conversation, one takeover per run that a rerun does not carry, and the Antagonist reads every role's ongoing session. Built: A (live and final review recorded on the run), C (plea to the queen; only her reported persuasion grants), D (takeover on the run; the Antagonist acts with the role's powers only), session access (read-only text). Open: B (what a rejection holds), keeper approval path, E (spatial stages).
- Update: the Antagonist inherits only the remainder of the taken role's token budget (`RoleTakeover.antagonistTokenCeiling`, enforced in `WorkflowEngine.roleTokenBudget`). B (a hold on rejection) is dropped: the keeper does not want it; a review is recorded and nothing is held. Open: keeper approval path, E (spatial stages).
- Update: no PASS/REVISE/REJECT. The Antagonist's job is to find an incapable agent and do that job better; it starts from the principle that no role is capable until its work shows it, and takes one or none. Reviews record findings and the role asked for.
- Update: the Antagonist keeps its own token budget and gains whatever is left of the taken role's (ceiling = its allowance + the role's remainder), not the remainder alone.
- Update: the queen decides whether a takeover plea is hers or the keeper's (`takeoverRoute`); keeper pleas are `AntagonistTakeover` approval gates (never delegated), applied by the cycle (`TakeoverGates`). Open: the keeper's screen for the gate (placement to settle with the keeper), E (spatial stages).
- Update: the keeper decides a takeover plea in Messages (a queen row with approve and decline; `QueenNote.takeover`, `MessageActions.decideTakeover`). Open: E (spatial stages).
- Update: the Antagonist argues incompetence (not a list of errors); the run records its case (Auditing while it writes the audit, Assessing while the queen hears both sides), drawn as the Antagonist attacking then burrowed into one of the host creature's connecting tissues; the body enters the creature only on a takeover. Open: memory spores/hyphae/tardigrade, contextual controls, phone/wide + Android checks, legacy removal.
- Update: tardigrade clerks collect released spores and tend the hyphae (`MemoryFlights.kt`), rebuilt per 0.5 s step only while a clerk works. Open: contextual controls, phone/wide + Android checks, legacy removal, overshoot cap.
- Update: spatial camera buttons live; selected creature's waits (approve/reject/retry/stop) shown in the world; the world fits narrow surfaces. Android shared module compiles with the SDK at /root/Android/sdk (ANDROID_HOME). Overshoot cap done. Open, needs the keeper: Edit in 3D, rehearsal, flowchart/Setup replacement, no-GL fallback, TissueScene extras, tour targets, then legacy removal.
- Correction (keeper): editing does NOT need 3D. The 2D editor stays as the editing surface (not a fallback), so 'edit in 3D' is dropped and the legacy renderer is not removed. Remaining for the spatial view: old extras as spatial forms (Echo, held outputs, surface, conditional links and knots, capillary names), tour targets, hyphae upkeep, device checks.
- Update: old extras drawn in the world (held ring, fevered ring, insane glow, surface glow, dashed conditional strands); capillary names not carried. Open: tour targets for the spatial view, hyphae upkeep, device checks.
- Update: the tour's creature ring works in the 3D hive (`CreatureSpots` registered from the field). Open: hyphae upkeep, device checks, the contextual-controls acceptance gate review.
- Update: idle tardigrades patrol the network strands (memory upkeep); clerk mesh kept apart from the world's. Open: device checks; contextual-controls gate review.
- Update: cold audit (glee) findings fixed (relaunch loop, ended-run final review, stranded attack, scrubbing, TAKEOVER anchor, Nanny refusal, persisted plea cap, patrol step, doc rot). Open: the runtime orchestration has no end-to-end test (no test builds ApplicationRuntime); upload cost of the joined mesh unmeasured; Antagonist body pick radius is smaller than its coil.

## Retire the old shell: the 3D world is the only UI (2026-11-30)

Keeper's decision: delete the shell now (rail, header, pill toolbar, plan dialog and its 2D creature picture, flowchart, Keeper's room screens). Nothing about the old UI survives. The world is the only screen; everything the keeper needs is reached in it.

- [ ] A. Extract `SpatialHiveScreen(definition, run, roles, selected, onSelect)` from `GeministratorWorkflowTerrarium` (projection, tissue, births, roaming, animated relationships, the field, the no-3D message). Compile.
- [ ] B. Move the CompositionLocals the field reads (`ControlRoomUi.kt:304-398, 804-818`) into the world host.
- [ ] C. New `App` body: keep the runtime bootstrap and host callbacks (`onRuntimeAvailable`, `onRuntimeStateChanged`, `onSwarmDrafterAvailable`, external launches, MCP consent and elicitation dialogs); drop the shell composition (`App.kt:822-1645`). Show the run's world, or a resting world with the queen's nucleus.
- [ ] D. In-world controls for what the shell used to carry: feed the hive (start a swarm), approve or decline the plan, the Antagonist's takeover, spend stop, rest/stop.
- [ ] E. Delete the shell files (about 110-120, name patterns in the investigation), compile desktop, Android, wasm after each batch.
- [ ] F. Delete or rewrite the tests of deleted files; update `docs/Navigation-Map.md`, `nav-graph.json`, README and the user docs so they describe only the world.
- [ ] G. Run the desktop app under Xvfb and look at it: only the world on screen.

## Close the gap to the React colony prototype (2026-11-30)

The keeper's prototype (the uploaded "Aive Compose Live Integration Mycelium" colony: React Three Fiber scene) is the reference. All of these are to be done; order does not matter. Each stage compiles on desktop, Android and wasm and is looked at in a render.

- [x] 1. Atmosphere: teal background (#0b3038), exponential-squared teal fog (#103b45), the prototype's light rig (hemisphere + cyan, ember and violet directionals). Seen in a desktop render.
- [x] 2. Peripheral biosphere: decorative cells with tendrils and organs around the colony (static, non-interactive). Seen in a desktop render. Also bounded the memory network to its strongest 1,200 notes (an indication of the memory, per the keeper).
- [x] 3. Suspended motes (three size bands, glowing, drifting with the world's sway) and pocket haze about the nucleus and each cell. Needed a translucent pass (see 7). Seen in a desktop render.
- [x] 4. Functional links: thick sculpted axons with swellings, two winding fibres, a translucent web between them, and stationary glowing organelles along the cord. NaN end radii found and fixed by a test.
- [x] 5. Labels and selection: the selection ring is drawn in the GL scene (three crossed rings on the selected creature) and a caption line in the layout names it (label · task · state; the queen when nothing is selected). Seen in a desktop render. The selection is highlighted (brightened), by the keeper's ruling not dimmed.
- [x] 6. Surface finish: wet patches that vary roughness, a finer clearcoat normal, a procedural reflection environment (sky-to-deep gradient and two windows) and a tight second highlight, in the fragment shader. A procedural stand-in for the prototype's texture maps (no image assets to ship on three platforms). Seen in a desktop render.
- [x] 7. Translucency: a last, additive pass (depth-tested, not depth-written) on desktop, Android and the browser: axon webs, the memory's strands, motes. (Shells and haze were tried and removed at the keeper's word.) Additive, not alpha-blended: the optics pass keeps the blur in the alpha channel, so true alpha would corrupt it. Seen in a desktop render.
- [x] 8. Spores are not drawn; the memory is a thin faint yellow cloud stream along the real associations (supersedes coats and braids). Seen in a desktop render.
- [x] 9. Hair tips lag the body's sway (vertex shader, by material); nucleus veins, an outer shell and a halo; luminous organs pulse. Seen in a desktop render except the sway and the pulse, which are in motion.
- [x] 10. Quality tiers (a pill: balanced or cinematic: motes, tendrils, sphere detail, braids), the vignette, and the input gaps: web pinch and two-finger pan, Android two-finger pan, desktop and Android keyboards, Tab and Shift+Tab cycling (Esc hands the keyboard back). Tiers and the vignette seen in a desktop render; Tab seen working on desktop; the Android and browser gestures compile but are untried on a device.


## The world's HUD and look, from the keeper's second set of mockups (2026-12-01)

The keeper sent two sets of concept art; the second supersedes the first. Real data only: no invented levels or capability percentages. What has no feature behind it is drawn dimmed and does nothing.

- [x] H1. HUD in common code (`WorldHud.kt`): wordmark and tabs (Colony, Memory, Work, Evolve), left rail (Explore live; Breed, Train, Orchestrate, Evolve dimmed), right inspector (state, focus, links, what it waits on) or bottom sheet on a phone, bottom toolbar (fit, pan, orbit, zoom out, zoom in, slider), orientation globe, creature labels with leader lines, phone tab bar and "drag to orbit". Serif (Cormorant Garamond) for names, Azrienoch for small caps. Seen in the real desktop app (workspace layout, and the immersive layout wide and at phone width); both sets of concept art are used, by screen size (the keeper's ruling).
- [x] H2. Desktop: Compose cannot be seen over the native GL view (software Skia here; unknown on a GPU). Draw the world to an offscreen drawable and show it as an image in Compose, so the HUD is above it everywhere; input moves to Compose pointer and key handlers. Verified under Xvfb.
- [ ] V1. Creatures toward the art: round bodies with a large eye, bumps and a fringe of filaments, long stalks into the nucleus, a glowing nucleus with translucent tendrils, heavy foreground blur.

## HUD from the concept art, phase by phase (2026-12-02)

The keeper: the mockups in `docs/references/hud/` are the specification, every control is contextual, and the app has to do what the mockups show. An audit of the code against the mockups (this date) found the HUD exists only while a hive is live, most of its tools are drawn dimmed and do nothing, and the old shell's features survive as logic with no screen. Rule for each phase: a control is drawn only when it does something now; a mockup element with no data behind it (levels, capability percentages, "12.8 GB") is not invented; the closest real figures stand in its place.

- [ ] P1 Always-on HUD. Before the first run: wordmark, breadcrumb, the gear, orbit by drag and its hint (the globe is cancelled by the keeper, 2026-12-02). The bell lists what waits on the keeper (`inboxEntries`) with an unread dot (`InboxBadgeLogic`).
- [~] P2 The inspector tells the truth. DONE (2026-12-02): role description, localized task status, Focus from the progress message (`creatureFacts`). STILL OPEN: Condition bars, the Overview/Memory/Tasks tabs, the phone bottom sheet. Original scope: Role description under the name (not the task name), Focus from the task's progress message, localized state, "Condition" bars from `creatureNeeds` (integrity, budget left, output used) where the mockup has Capabilities; tabs Overview, Memory (the role's lessons) and Tasks (its steps) work. The phone gets the bottom sheet (name, description, chevron, expands).
- [ ] P3 Work and Orchestrate. Work: the runs of this hive (`loadRunHistory`, `switchToRun`) with Rest, Wake, Stop. Orchestrate: start one of the built-in hives (`CodingWorkflowSuite`, `launchSavedWorkflow`).
- [ ] P4 Train and Assign. Train: `startTrainingFromActive` for the selected creature. Assign work: `messageTask` to the selected creature.
- [ ] P5 Breed and Evolve. Breed: the hatched, unadopted children and their parents; Evolve: lineage and the improvement proposals. Adoption goes through the keeper's approval.
- [ ] P6 Search. A client-side filter over creatures, memory notes and runs.
- Open with the keeper: the graph icon (what it opens); window controls (the OS title bar owns them today); where editing lives, since `tasks/hive-redesign.md` still says the 2D editor and the changelog says it is deleted.
- [x] P0 (2026-12-02, keeper): nothing non-pertinent is ever drawn, so no dimmed inert items; the orientation globe and disk are removed. Done: dimmed items, rail, tabs, "···" and the gizmo removed; the bell shows only while someone waits; the gear only when Sources can be kept. Rule for P2-P6: each control joins the HUD in the same change as its feature, and is then always available where it applies.
- [x] P3a (2026-12-02, keeper pointed at the last concept art, the phone's bottom bar: Colony, Train, Work, Memory, Evolve): the bar is back, each place drawn only when it applies. Work = kept runs, open one (`loadRunHistory`, `switchToRun`); Train = `startTrainingFromActive` for the selected agent's role. Rest/Wake/Stop stay with the live run's prompts. Not done: Evolve (lineage, improvement proposals, hatched children: no host is wired in `App.kt`; `WorkflowLibraryHost` is built nowhere in production), Orchestrate (saved hives: same), Assign work (`messageTask`), Search.
- [x] P7 (2026-12-02, keeper: "the log should show the user's prompts and intermediate text obtained from the agents and informative responses from the app, not inside a rectangle"): `WorldLog.kt`. Keeper prompts, agent progress/questions (from `TaskRun.progressMessage` / `keeperQuestion`) and app reports (notice, queen notes that ask nothing) as borderless lines, newest at the bottom. Not done: the log is not kept across restarts (the run stores no per-message history), and a long agent reply is cut at 360 characters with an ellipsis; a place to read the whole message is open.
- [x] P8 (2026-12-02, keeper: "STILL, all of the free providers are failing for me"): the shared LLM client set no socket timeout, so OkHttp on Android cut every slow free model off at 10 s. Fixed with explicit socket timeouts and tested. Open: Google AI Mode (hidden WebView, not runnable here), and whether Android's other HTTP clients (a2a, mcp, research) need the same; they set a request timeout only.


- [ ] C. Consolidation (2026-12-02, keeper: fold screens into contextual dialogs in the spatial UI, mixing like content): plan in `tasks/consolidation-plan.md`, phases C1 to C8. Decisions taken 2026-12-02 (hive-authored tour, spend caps and role editing on the creature card, Evolve+Breed one panel, store redesigned in the world); still open: other devices/compute, company customization, chat bots, repository services, the store's form. C1 done (dead composables and the dead platform branch removed).
