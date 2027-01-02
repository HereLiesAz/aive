# Todo

The plan of the work in hand. Everything else that is open is in [the roadmap](../docs/roadmap.md), the one list. When a plan is done, its open lines go there and it is deleted from here; the changelog keeps what shipped.

## Stage 0: retroactive scoring (built)

Design: [Procedural-Ecosystem.md](../docs/Procedural-Ecosystem.md), section B. Ruled by the owner: scoring is retroactive. The steps below are proposed. `Q` is `shared/src/commonMain/kotlin/com/hereliesaz/geministrator/workflow/improvement`.

### First release
- [x] Any ended swarm can be judged, and judged again; the latest verdict stands, earlier ones are kept, the same answer adds nothing. Revisions keep the `KeeperVerdict` signal so they are not counted as outcomes. `Q/QueenScoring.kt`, `ApplicationRuntime.kt`. Test: good, poor, good.
- [x] Past hives shows the current verdict and lets you change it; the chat card still asks once. `WorldPlaces.kt`, `strings.xml`. Test: change an answered one.
- [x] A poor verdict turns that swarm's successes into failures when the app chooses, unchecked steps included. `Q/QueenScoreLedger.kt`. Test: counts after good, fails after poor, flips back.

### Then
- [x] The queen is told what was reversed.
- [x] Re-judge value tuning when a verdict flips. `Q/ScoreValues.kt`.
- [x] Creature reserves follow the verdict. `Trophic.kt`.
- [x] Say when a hatchling came from a swarm now judged poor; disable nothing. `WorldPlaces.kt`, `CreatureCard.kt`. A poor swarm's steps count as a barren run for reserves.
- [x] Leave poor swarms out of the training export. `workflow/refinement/LadderDataset.kt`.
- [x] First later signal: a continuing swarm fails a test, so its parent is marked doubted, with no points. A verdict given after the failure settles it.

### Decisions (the first three ruled; the rest proposed)
- [x] Which swarms can be judged: all ended, stopped and unplanned included.
- [x] Poor counts as failure, unchecked steps included: yes.
- [x] A verdict can be withdrawn to none: no.
- [x] Verdicts change creature reserves: yes (built on the recommendation; say so to change it).
- [x] A later signal changes points: no, it only marks (the design's proposed answer; say so to change it).

## Stage 1: the experiment (built 2026-12-30, not yet run)
- [x] Two problem families with a check at once and a check on use. `queen/ArrangementCultures.kt`.
- [x] Ten arrangements on equal tokens, one kind of prompt, wrong claims removed on request. `queen/ArrangementExperiment.kt`.
- [x] `aive eval --arrangements`; tests; docs.
- [ ] Owner: run it on real Sources (costs money).

## Stage 2: positions (built 2026-12-30 and 2026-12-31; not yet run)
- [x] Built-in role instructions: what is put to it, limits, required forms. `domain/Roles.kt`, `BuiltInRoleScriptsTest.kt`.
- [x] The rules sent to every role agent first are cut to the permission rule (the proposed default). `workflow/SwarmInstructions.kt`.
- [x] Owner ruled: the Antagonist keeps its prompt as written.
- [x] A run's step is sent its situation: what waits on it, what was said and by whom, what is permitted, the form (design section A, rows 1, 4 and 5). `aive-queen/src/situation.rs`, `workflow/StepSituation.kt`.
- [ ] Not built: a changed mind recorded in runs (`persuadedBy`); "room" in the situation.

## Stage 6: evolution (built 2026-12-31, not yet run)
- [x] The generator's amount of mutation reaches every birth, and Echo adds to it. `rust/crates/aive-queen/src/evolution.rs`, `dish.rs`.
- [x] Parents' match is the share of genes in common. `evolution.rs`, `Hatchery.kt`.
- [x] No output is held for Echo; the quarantine is deleted.
- [x] A completed swarm has a confidence, lowered by Echo, kept in the score ledger and shown to you only. `ResultConfidence.kt`.
- [x] A starved creature goes dormant and wakes if what starved it is taken back. `Trophic.kt`, `ApplicationRuntime.kt`.
- [x] Lines to one place no longer split a meal (already built with stage 3).
- [x] CI: unit tests and Rust tests passed on main (dbb98e7b0).

## Stage 7: the return (built in part 2026-12-31, not yet run)
- [x] A real failure's shape, without its content, worked out from the record. `rust/crates/aive-queen/src/dish/fossil.rs`, `queen/Fossils.kt`.
- [x] The generator makes variants under a fossil's condition; `aive eval --arrangements --wild`; the store keeps the shape.
- [x] CI: unit tests and Rust tests passed on main (dbb98e7b0).
- Defaults to change: what counts as a failure; drought is the only condition read; depth and what was lost shape nothing.

## Stage 3: places (built 2026-12-30)
Built on the optional-step mechanism (`orchestration/Places.kt`), for planned agent steps. Left: lines that write code, and naming a place by hand (needs a control: ask first).

## The queen's review of every swarm (built 2026-12-30, not yet run)

Az: "Score the swarm harshly, smaller penalties for well performing creatures. For both poorly and well performed swarms, no creature may have the same score as any other. And a hive cannot be finished without the queen completing the review … without ALL creatures receiving a -10 penalty. The queen must review her reviews as part of her hive setup and planning stage."

- [x] Review at the end of every swarm (completed, failed, stopped, nested), after the Antagonist.
- [x] An order, not numbers: marks cannot tie. Good +1 upward; poor -5, -10, -15 …
- [x] No complete review: -10 each, written once she has been asked.
- [x] Az: "If the app closes, the swarm should be paused." / "That's not a swarm ending." A cut-off or unaskable review marks nothing and is taken up at the next opening.
- [x] Az: "I said no to the elevated permissions you'd need to run them in the background." Android closed-app swarms switched off (`ClosedAppSwarms.ENABLED`).
- [x] Marks move reserve (100 a point); card shows them; planning packet carries her last 8 reviews.
- [x] Tests (`SwarmReviewTest`, `TrophicTest`), docs.

Defaults Az can change: the point scale; 100 reserve a point; "hive finished" read as a swarm ending.

- [x] Az: "Keeper scoring is added to scores. It does not replace. It does not automatically mix. It SHOULD tell the queen something else that she didn't know before." The verdict changes no mark of hers, is not in her review prompt, keeps its own cost, and reaches her beside her review.

Review: compiled and tested on main; not yet run.


## Finish the roadmap (Az: "You need to finish the list", 2026-12-30)

Every line of docs/roadmap.md that can be moved without Az's account, device, secret or money. A *proposed* answer in a design is used as the default. One pull request per item.

- [x] Installers: drop `includeAllModules` (§9). Everything but the developer tools.
- [x] Stage 2, rest: shared working rules cut to the permission rule; the Antagonist keeps its prompt as written (ruled); run steps sent as a situation (design section A). Not yet run.
- [x] Stage 0, rest: a first clue marks a score doubted (section B).
- [x] Stage 3, places: several lines to one place (section C). Defaults: wait for every working line; a line never writes code or needs approval.
- [x] Stage 4, claims and feeding, in the dish (sections D, E). Default: fallen when nobody who held its answer still does; fed by being quoted.
- [x] Stage 5, generator and store (sections 3, G): seeded cultures in `aive-queen` (`dish`), run by `aive eval --arrangements`, with `--store`. Not yet run. Left out: crowding, use, late vindication, app settings.
  - Defaults to change: the detour family and oddity are held back; area, richness and drought shares are the generator's own numbers.
- [x] Stage 6, evolution (part; sections 4, F). Left: docs/roadmap.md §6.
- [x] Stage 7, return (part): fossils (`dish/fossil.rs`, `queen/Fossils.kt`, `--wild`). Release is the existing switch on a hatchling.
- [x] Private repository by GitHub sign-in: produced files, backups, archived hives (§2). Defaults: `aive-keep`, off until switched on.
- [x] Sync across devices through it, encrypted on the device (§2). Defaults: a passphrase you type; keys do not sync.
  - Also by default: the passphrase is stored nowhere, sync runs only on **Sync now**, memory banks only. Not compiled (Kotlin) or tested.
- [x] Controller: Play build steps audited (2026-12-31; findings in roadmap §5).
- [x] Controller: Play publishing waits for CI. Declined by the owner (2026-12-30).
- [x] Memory plugin and bank measurement leftovers (§2), where no device or live session is needed. Prompt delay: 1.6 s median.

### Agent queen's authority and scoring (ruled 2026-12-30, docs/architecture/REWARD_LEARNING.md)
- [x] A programmatic queen's swarm review, by rules (order: lost steps, share completed, retries; default, not ruled).
- [x] An agent queen changes the ecology and the swarm herself (steps, rest and stop, creatures, the ecology's values; not yet: antagonist counts, consolidation threshold, Echo effect constants, dish mutation). Not run.
- [x] Deny list for her: the owner's rules (not their values), all scoring, approvals, permissions, tool ceilings, spend caps (last four: default, not ruled). In code (`aive-queen/src/authority.rs`).
- [x] Automatic scores given at once: the per-step scores, shown per creature on its card.
- [x] Guest scorer: an agent scored only by the keeper; off until turned on (owner: "Yes, build it", 2027-01-01). Tests not run, Kotlin not compiled.
- [x] The Antagonist is not a creature: out of the queen's ranking.


## Several Antagonists (ruled 2026-12-30)

- [x] One per five creatures, rounded up; two cases each; one takeover each; no two on one role. Rules in `aive-core::antagonist`, Kotlin calls them.
- [x] Records as lists, one body per Antagonist, one token total (ABI 69).
- [x] Second-compiler findings fixed; merged (#2067, #2068).
- [x] CI on main green: unit tests and Rust tests passed on dbb98e7b0.

## Port the queen to Rust (the owner, 2026-12-30: "No, port the rest of the queen. This was supposed to be done already.")

- [x] Map every queen file. Pure rules move behind one export, `queen_call(op, json)`; conversations with models become
      step functions (state and input in, state and effects out); Kotlin keeps model calls (Ktor), stores, screens and words.
      Kotlin signatures stay, so the existing Kotlin tests check the port.
- [x] 0. `aive-queen`, the export, `askQueenRules`, her text rules.
- [x] 1. planning: PlanningGate, NeedsKeeper, Missing, PlanningRecord, DisputeWiring, QueenCallContext.
- [x] 2. plan: PlanReview, Requirements, PlanSizing, PlanParents, PlanningStage, QueenStaffing, ResearchInvestigation, QueenRevisionProposer.
- [x] 3. nanny: NannyRelay, NannyFindings, NannyTemplateFindings, QuarantineReview, the queen's part of HallMonitorGovernanceService.
- [x] 4. lifecycle: Blockers, Guidance, HiveLifecycle, TutorialNotes, TutorialFailures, RevisionAdvisoryNotes, SwarmQueen.
- [x] 5. signals: QueenSignals, QueenSuggestions, QueenUpdate.
- [x] 6. training: TrainingLoop, TrainingSwarm, TrainingSuggestion, SpecialistAdoption.
- [x] 7. scoring: QueenScoring, ScoreValues, QueenScoreLedger, SettingsQueenScoreStore.
- [x] 8. improvement: ImprovementLedger, CycleIngest, ProposalMirrors, ImprovementApplier, SelfImprovementLoop, ImprovementAdoption.
- [x] 9. review: SwarmReview, SwarmEvidence.
- [x] 10. evidence: CollectiveEvidenceLedger, ExternalAnchors, CollectiveSpecialists, CollectiveConversationStore, SpecialistProfileStore, QueenWording, DecisionRules.
- [x] 11. revision: WorkflowRevision, WorkflowNegotiation.
- [x] 12. dispute (step function): Disputes, DeliberationRecord, DeliberationNotes, ReplicationRecord, DisputeTestSwarm.
- [x] 13. collective (step function): CollectiveAnswer. After 10.
- [x] 14. plan loop (step function): reviewUntilApproved, planAndDecide. After 2.
- [x] 15. training loop (step function): TrainingDriver and its runtime files. After 6 and 12.
- [x] 16. residual: the decisions still inline in ApplicationRuntime*.kt, QueenMending, OrchestrationRepairActions, PlanRejectionActions.
- [x] 17. eval harness: CollectiveEvaluation, CollectiveEvalHarness, ArrangementCultures, CollectiveEvalTasks, ArrangementExperiment.

Traps for every slice: lengths are UTF-16 units; the JVM's `\s \d \b \w (?i)` are ASCII, Rust's are not; `round` is
ties-to-even; keep insertion order and stable sorts; ids are `{"value":…}`; a map with id keys is a flat array; sealed
types carry `"type"` with the full class name; clock and random ids are inputs; never write a whole record back.

Open: whether the local orchestration specialists (`orchestration/Local*`, `ModelBacked*`, about 2,400 lines of context and
memory planning the engine also uses) are the queen.

### Found while porting (carried over unchanged; fix after the port, each as its own change)

- [x] Default hive signs drop "nothing failed" when the plan has six or more final steps.
- [x] The eight-blocker limit counts Done and Dropped blockers, so a hive that has settled eight never gains another.
- [x] The Nanny gate accepts `VERDICT:` anywhere on the first line ("I cannot say VERDICT: APPROVE" approves).
- [x] The gate matches `VERDICT:` case-sensitively and the relay does not: `verdict: approve` is refused, then reported unreadable.
- [x] An Antagonist `pass` naming no report counts for the relay but not for the pause: she says nothing and no pause opens.
- [x] Two Nanny findings with one id carry two rows with that id; a template draft uses the first one's solutions for both.
- [x] The revision gate accepts a proposal that drops a step's dependency on a human approval, turns off `holdOutput`, changes
      a `condition` so an approval or check may never run, swaps the verifier role, criteria, `validatorId` or role-approval
      authority within one policy kind, or adds a `Distributed` placement. Fixed: each is now refused, or put to the keeper (condition, placement).
- [x] A training domain with no ASCII letter or digit gives an empty slug: that specialist can never be adopted.
- [x] A later unreadable `LIMIT` line from the trainer wipes an earlier valid one of its kind.
- [x] `LIMIT SPEND: Infinity` is accepted.
- [x] A bisociation record that starts with "none" counts as `none`, so an anchor like "nonequilibrium" is refused.
- [x] `R-structure` says steps depend only on earlier ones; only unknown ids and self-dependency are rejected.
- [x] After the keeper asks for the other plan size, the planning-call count starts again, so earlier calls escape the limit.
- [x] A plan round that code rejects makes no review call but counts as two at the next review gate.
- [x] The training report line carried to the next swarm uses the Nanny's first reason, even when her answer revised the
      ruling or the queen settled a dispute.
- [x] The training driver starts only at launch and `trainingOffered` is held in memory: after a restart a round is no longer
      driven, and approving a pending offer adopts nothing.
- [x] The Antagonist's audit prompt section "Its ongoing session" lists every role's session, not only the host's.

Review (2026-12-30): slices 0-17 are in `aive-queen` and clippy is clean. Rust tests run only in CI; no Kotlin was compiled
here. Left in Kotlin by design: model calls, stores, screens, words, store bounds and the one-open-question rule of
`SessionDialogues`.

## The rest of the procedural ecosystem (2026-12-31)

Stages 0, 4, 5, 6 and 7: what the roadmap listed as left, built where the design says enough. No tests run, no Gradle.

- [x] Stage 0: a commit read as taken back marks its swarm doubted. Left: a fix, a traced failure, a redone goal.
- [x] Stage 4: the dish counts an agent's own word that a claim changed its mind (`PERSUADED:`). Never scored.
- [x] Stage 5: late vindication reported in the dish. Left: crowding, the afterlife's use, the app's settings drawn by the generator.
- [x] Stage 6: confidence raised and checked, places to look at first, the better fed asked, hatchling instructions, dish genes, shared fate, best per climate and `--bred`. Regression tests written, not run; no Kotlin compiled.
- [x] Stage 7: a changed ask is read as a season fossil. Regression tests written, not run; no Kotlin compiled.
- Left: scarcity, fog, oddity and infestation from the record; depth and loss shaping a variant; carrying a dish colony into real swarms.


## Termux proot package pin (2026-12-31)

- [x] Update the build-time proot package from Termux 5.1.107.106 to 5.1.107.107 using the SHA-256 published in Termux's Packages index.
- [x] Update the bundled third-party notice to the same package and digest.
- [ ] Verify Android release/CI build and the daily Termux pin watcher on the updated main commit.

## The app in a terminal (`aive-cli`) — planned 2027-01-01, approved 2027-01-01

Today it draws a canned simulation (`hygiene_cascade`) and starts no agent. It becomes a client of the running app or `aive serve`, over the control API (`rust/crates/aive-runtime`).

- [x] Scrub and fork a replay (`[` `]`, `--fork`, `--rule`), as the original design asked. Written; tests not run here.
- [x] The world shows real hives, swarms and creatures; the simulation stays behind `--scenario` and `--replay`.
- [x] Screens: hives and swarms; start and stop; a swarm's events; creatures and their Sources; what is waiting for you.
- [x] Answer the keeper desk from it (`--serve`).
- [x] Out, as the API refuses them: approving, installing agents, secrets. Those stay in `aive`.
- [x] Docs (`rust/crates/aive-cli/README.md`, `docs/CLI.md`, `docs/FULL-UI-CLI.md`) and tests with each part. Tests not run; run by hand against a stand-in app, not a real one.

## The app in a terminal, the rest — approved 2027-01-01

What the control API already allows (Rust only):

- [x] Hives: new, drafted by the queen, renamed, deleted. Creatures: added, changed, removed.
- [x] Proposals, schedules, packages, repositories and settings, to look at.
- [x] Remove a desk session (`--serve`).
- [x] Docs and tests. Tests not run; run by hand against a stand-in app.

New routes the app has to open (Kotlin), under a second key that connected agents never receive (any program running as the keeper can still read it). The desktop app now makes it.

- [x] Pause, resume and judge a swarm.
- [x] Start a swarm with files or a repository.
- [x] Answer an agent's question.
- [x] Memory: read, search, add (nothing is ever forgotten, so no forget). Training.
- [x] Schedules on, off, run now.
- [x] Spend caps, models, MCP servers (see, check, remove), the compute pool.
- [ ] Out: approving, gate decisions, lifting a spend stop, installing (so adding an MCP server or letting one run unasked stays in the app), secrets.
- [x] `aive serve` has no scores, caps, memory or MCP host to act on: say so there rather than add them.

## A terminal passphrase in place of the desk key file (2027-01-01)
- [x] The key is made from the passphrase and kept nowhere; `desk-check` only checks it. `TerminalPassphrase.kt`, `desk_key.rs`.
- [x] Field under This device › Control API; `aive desk --set-passphrase`; `aive-cli` and `aive desk` ask.
- [x] Docs, changelog, tests (shared vector in both languages). Rust lints clean. Tests and Gradle not run.

## Google AI Mode in parts (2027-01-01)
- [x] Messages under 1,300 characters (the owner). Longer requests go in parts (`GoogleAiMode.kt`, `ChunkedPrompt.kt`); past twenty, as a file. Desktop types into the page.
- [ ] Try it on the live page. Tests written, not run; Kotlin not compiled.

## Free keyless sources on by default (2027-01-01)
- [x] The owner: "All free, keyless models should be enabled by default." AI Mode and guest chats added; headless `aive` links the gateways. Tests written, not run.

## Agents read the app's documentation (2027-01-01)
- [x] The owner: bundle the documentation at build, agents read it without permission, told where with their tools. `AppDocs.kt`, `bundleAiveDocs`.
- [ ] Not told: phone CLIs (their runtime cannot see the app's files) and API models that have no other tools (a tool of their own would end live thinking).
- [ ] Tests written, not run; Gradle and Kotlin not built; `--add-dir` / `--include-directories` not tried.

## GitHub sign-in (2027-01-01)
- [x] The owner: nothing happens after entering the code. One failed poll ended the wait; it now carries on. `GitHubDeviceLogin.await`.
- [ ] Not built, tested or tried on a phone.

## Standalone terminal install (2027-01-01)
- [x] The owner: a standalone CLI installer, npm if possible. `:cliApp:standaloneCli`, `scripts/install-cli.*`, `cliApp/npm`.
- [x] Releases: build the archive per platform and attach it (the owner said yes). A failure to build it leaves the installers and the release alone.
- [ ] Releases: confirm one carries the three archives.
- [x] npm: publish `@hereliesaz/aive` (the owner's npm account). 0.1.0, 2027-01-01.
- [ ] Nothing built or run: the Gradle task, the installers, the npm launcher and its tests.

## The rest of the roadmap's buildable lines (2027-01-01)
- [x] Phone command-line agents get a copy of the documentation and are told where.
- [x] Runs record what an agent says changed its mind (`MindChanged`); the Nanny's role text is no longer a character.
- [x] Descent ledger: parents and shared genes, once at birth.
- [x] The owner agreed to a view: Evolve › Decisions › Family lines (`FamilyLines.kt`, `evolution.family`). Rust lints clean; tests written, not run; Kotlin not compiled.
- [x] `--wild` reads the headless engine's record too.
- [x] The queen's remaining values (`docs/architecture/REWARD_LEARNING.md`). Concurrency and timeout escalation left out.

### Review
- Rust lints clean. Tests written, not run; Kotlin not compiled.
- Not built: lines whose record, design or decision is missing. They go to Az as one list.

## Arguments in the chat (2027-01-01)
- [x] The owner: the whole argument inline, collapsible, no change to how the chat is formatted. `ArgumentFeed`, `ChatEntry.Argument`.
- [ ] Tests written, not run; Kotlin not compiled; not seen on screen.

## Mood tint (2027-01-01)
- [x] The owner: a very subtle tint on each role's window for that role's state, and on the chat for the whole swarm. Cards: only what needs knowing at once. Chat: the hive's Echo, half from the creatures and half from how few Sources can answer. Creature Echo scores are unchanged. `MoodTint.kt`, `dialogSurface(wash)`, `signals.hiveEcho`.
- [ ] Tests written, not run; not seen on screen.

## The queen's last values (2027-01-01)
- [x] Memory, planning and training numbers, steps at once (`docs/architecture/REWARD_LEARNING.md`). Antagonist untouched.
- [ ] Rust lints clean. Tests written, not run; Kotlin not compiled.

## The queen wipes nothing (2027-01-01)
- [x] The owner: she may not wipe anything without permission, least of all Echo; setting it is only a test cheat. Removed: setting Echo or reserve and every value that counts Echo. A creature she makes begins with its parent's Echo. ABI 75.
- [x] Every attempt is kept on the swarm (`earlierAttempts`) and counts toward Echo; exports carry them.
- [x] The owner: the reserve adds up across attempts too. It and the observed traits read every attempt (the score ledger already appends), so redo is hers again.
- [x] The owner named it **Resonance** ("It goes along with echo"); states Resonant, Faint, Fading, Silent. Renamed in strings, prompts, Kotlin, Rust and docs.
- [ ] Rust lints clean. Tests written, not run; Kotlin not compiled.

## Commands, asked first (2027-01-01)
- [x] The owner: "Yes, build it, user should be able to allow all commands from a role (always disallow antagonist) for the remainder of the hive, and use Termux's Blood." Read as: the Antagonist is never allowed blanket; its commands are still asked one at a time.
- [x] `command_permit` (ABI 84), `CommandBridge`, loopback MCP server, model Sources, Claude Code, Codex (its shell off), desktop, phone, `aive`, `aive-cli`, the card.
- [ ] Gemini CLI, Copilot and the others.
- [ ] Rust lints clean. Tests written, not run; Kotlin not compiled; not run on a device.

## Pairing code refused (2027-01-01)
- [x] The owner: "I keep being told the pairing code is no longer valid." Same-account Worker fetch answered 1042 as 404. `global_fetch_strictly_public`.
- [ ] Test written, not run. The owner to pair again once the connector has deployed.
- [x] The owner approved the build line for Google's desktop secret; dropped Gemini sign-in.
- [x] The two Google client ids: secrets of the `aive` environment, passed to the release build.
- [x] Read a release build log: each shows as `***`.

## aive-cli for Termux (2027-01-02)
- [x] The owner: "I actually want you to create a termux version of it".
- [x] `aive-cli` and `aive-ffi` compile and link for `aarch64-linux-android`.
- [x] `:cliApp:termuxCli`, its launcher, the release step, the install script, the npm launcher, `PREFIX`/`LD_PRELOAD` for child programs, docs.
- [x] Release 0.140.8.4906 carries `aive-cli-0.140.8.4906-termux-aarch64.tar.gz`.
- [x] CLI agents get `PREFIX`/`LD_PRELOAD` too; the installer and launcher insist on Java 21. Tests written, not run.
- [x] The owner: "go through the workflows repo". Chosen: move the whole release, not only Termux.

## The whole release in `HereLiesAz/workflows` (2027-01-02)
- [x] Central profiles cover the terminal programs, Termux, the Google client ids, Rust 1.101.0, Zulu on macOS, the proot check and the signing pin (workflows#449).
- [x] Here: the two reviewed trigger files; the release jobs and signed steps are out of `multiplatform.yml`.
- [x] Build counter lifted to 4950: central numbers were below the released 4906.
- [ ] Merge workflows#449, then this.
- [ ] Read the first central Android and Desktop runs. Check a release carries all eight files.
- [ ] Reply on the #2131 thread.
- [ ] Run it on a phone. Nothing has.
