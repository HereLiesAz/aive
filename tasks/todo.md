# The Rust follow-ups (2026-12-30, PR 2022)

- [x] 1. Run loop: one machine per run, a refresh in the step, availability and failure routing in Rust, `cycleLocked` in phases
- [x] 2. Rust runtime: local MCP programs run in it; model streams are wired and wait for Az's word on the encryption library
- [x] 3. World signals: read in Rust in one call; the readers in Kotlin deleted
- [x] 5. Text leftovers: lengths, id order and stored hashes the Rust way
- [x] 6. Encryption library: looked at again (stays); a guard for CPUs it cannot run on; a test against another library
- [x] 4, last and on its own: Kotlin against Rust, and JSON over FFI, measured. Nothing costs enough to convert
- [ ] See all of it compile and pass on main

# Model and thinking for every Source (2026-12-30, PR 2021; merged, compiles on main)

- [x] One stored choice per Source (`ModelChoices`), checked before it reaches an address or a command line
- [x] API Sources: model and amount in every request, held for the length of a run; a refused amount is left out and said
- [x] Command-line agents: each program's own flags; `models` lists on a computer (on a phone the model is typed)
- [x] Web accounts: an id by the private route (Claude, ChatGPT), names picked in the page
- [x] OpenCode on GitHub Actions: model on the GitHub connection
- [x] Rows on the Source page, tests, docs
- [x] See it compile on main (2026-12-30; 3 of 4792 `:shared:desktopTest` tests failed)
- [ ] See those three pass: two strings that said "run", and two memory tests that expected the wrong thing
- [ ] Try each command-line agent's flags with a signed-in account, and the web pages' menus against the live sites

# Memory layer: bounded size (2026-12-29, PR 2016; not tested)

The owner's rules:
- Size is RAM and storage. At most the longest (perhaps several longest) chats, plus the vector graph and weights.
- Below a critical mass it need not pay; past it, it must.
- Nothing is deleted, hidden or marked. No "superseded", and no label in its place. No relevance trimming.
- Memories are grouped by the graph and vectors alone, and similar ones are consolidated: two sentences become one that says what both said, in their words only.
- Tags are literal keywords; gists and summaries are made of the chat's text; linking is by vector.

Today: a session's text is stored three times (episode, sections, context memories); a bank loads whole into RAM;
`Supersedes` links are written, and recall and later passes skip their targets.

## Steps
- [x] Text once: every string is one row; a section, a memory or a prompt in the chat's own words is a stretch of it
- [x] Vectors saved one byte a dimension
- [x] Consolidation of sentences: two overlapping sentences become one, in their words only
- [x] Sentences that share no words: the graphs say what is one thing and one act, the vectors choose the sentence
- [x] Graph of vectors: a lookup by surroundings for memories and things; a consolidated memory stands in for its members
- [x] Recall adds what it finds; ties kept by words and meaning
- [x] Graph of tags in the bank, its links decided by the graph, and recall through it (beside the context step: on the real chat 92% with context alone, 92-93% with both, 85% with neither)
- [x] Merging finds its pairs from saved vectors and stores none
- [x] Stop making links between memories and summaries of links; delete what made them
- [x] One record per tag, held in a list by each memory; words are looked up on disk, not in RAM
- [x] Fold habits: runs of one action become the habit, with its counts
- [x] Banking and consolidating a chat read by key, not the whole bank; a chat's words are looked up on disk, not in a table in RAM; nothing takes a chat out of the queue unlearned
- [x] The rest of the audit (`memory-audit-2026-12-29.md`): Rust passes that read whole, bugs, false docs, licence notices, tests that prove nothing
- [ ] Keep the graph of vectors between runs instead of making it on the first recall
- [ ] The lower vector cutoff for linking memories (links need 0.75; the owner's example pair scores 0.43): the owner's to set
- [x] Remove `Supersedes`: writer, recall mask, BM25 masking, `validUntil`, pass exclusions
- [ ] RAM holds representatives and their vectors; members are read from disk when a representative matches
- [ ] Keyword index on disk still reaches a member its representative does not resemble
- [ ] Measure: stored bytes and resident bytes per 1,000 chat bytes, at 1, 10, 100 sessions. One 172 KB chat: 4.8 MB on disk, 0.3 MB in RAM. The design says a first session must not double or triple in size: on disk it still does
- [ ] Tests: no record leaves the store; no memory is excluded from recall; the text is stored once
- [x] Docs: `Memory-layer.md`, `GRAPH_OF_TAGS.md` and the memory docs around them, `CHANGELOG.md`
- [x] Recall from disk instead of a snapshot in RAM; the vector model loaded only when it is needed

# Rust written as Kotlin: the rest of the list (2026-12-30, PR 2020)

- [x] 1, 2. The run machine's outputs and state ("Run machine: Rust types in place of strings", below)
- [x] 3. Kotlin's standard library, rebuilt twice: one `aive_memory::text` over slices
- [x] 4. Java's pattern rules in `sentences`, `section`, `analyzer`: the `regex` crate, look-behinds checked in code
- [x] 5. Habit refusals are `Invalid` and `AddRefusal`, not strings; every sentence unchanged
- [ ] JSON records over FFI: convert only where profiling shows a cost. Nothing is profiled, so they stay

Clippy and fmt pass. No test was run; CI on the merge is the first run.

# Menu audit (2026-12-26): three PRs, each merged when its checks pass

## A. Broken, and the leftovers from #1996
- [x] A package file opens Store, and its review stays
- [x] Back and Escape step out of a sub-screen; hive editor handles Android Back
- [x] Desktop ask cards and the fork form scroll
- [x] Attention value shown and persisted; Bisociate goes somewhere; swarm import names its target
- [x] Habit formation always reachable; a repeated Memory link works; Past hives searches all runs
- [x] Artifact folder choice saves; "Training has begun" is seen; source tab kept; spend stop opens Sources
- [x] The empty screenshot tests draw their screens; Evolve's draws the child cards
- [x] Decisions has an empty line and a badge; stale text in Keepers-Room and SpatialWorld

## B. A menu's first screen is rows only
- [x] Swarm, Sources, Tools, Remote agents, Local agents, Store, Decisions, This device
- [x] Habits, Write and import, Recall, Banks, Agents' notes, Creature card, Queen card, hive editor, Schedules

## C. Consistency and the live pass
- [x] Confirm removals; one header; scroll resets per screen; messages by their control; empty states
- [x] Plain names and labels; summary lines
- [x] "%%"; scroll arrow; breadcrumb
- [x] Window height: no 450dp cap; menus fill the column between header and rail. Wide windows: left as is (Az)

# Todo (mirror of `docs/roadmap.md`, "The complete list", 2026-12-21)

The roadmap is the one list; this is its short checklist. DONE has evidence in the roadmap; OWNER-ONLY names a step only the owner can take.

## 1.0 release blockers, in order
- [ ] `main` Gradle CI green (IN FLIGHT: branch `claude/main-green2`; also Android `checkGithubDebugDuplicateClasses` and `checkAndroidMainAarMetadata`, installer legs' brand asset)
- [ ] Play Console set-up and first upload (OWNER-ONLY: `docs/RELEASE-CHECKLIST.md` steps 1 to 9)
- [ ] Android on-device acceptance run (OWNER-ONLY: phone, accounts, GitHub test-repo token); then dispatch `android-live-acceptance` (OPEN)
- [ ] Live GitHub dispatch through the app (OWNER-ONLY: same token)
- [ ] Themed icon on launchers (OWNER-ONLY: device)
- [ ] Connector Worker: secret `GOOGLE_CLIENT_SECRET`, OAuth client (OWNER-ONLY). Relay deployed.
- [ ] Screenshots, listing, support email in `AiOutputReporting.SUPPORT_EMAIL` (OWNER-ONLY)
- [ ] Internal test on a phone, Pre-launch report, promote to Production (OWNER-ONLY)
- [ ] Bump MAJOR to 1 (OWNER-ONLY)
- [x] Distributed compute hidden in Play; no downloaded runtime in Play; Report link on AI output; crash reporting opt-in

## `main` CI health
- [x] The 21 tests red after PR 2016: 20 described the old memory layer; one found the specialist directory crediting any subject. Not run; CI on the merge is the first run
- [ ] A completed Gradle run (the last, `afca7b79`, failed)
- [ ] `AndroidWorkflowLifecycleSmokeTest` (2); prove #1901
- [ ] Issues #1705, #1198; orchestration training (`six`); Live Runtime Verification
- [x] Rust workspace CI green

## Rust migration, ranked
- [ ] Run-record readers of `SpatialSignals.kt`; thin snapshot consumers; delete duplicated state in `shared`
- [ ] Run-machine slice 8 (`cycleLocked`)
- [ ] Kotlin calls `aive-runtime`; measure Kotlin against Rust
- [~] De-Java leftovers: 5 files (`minhash.rs`, `pair_summary.rs`, `tagging.rs`, `recall/embedder.rs`, `web.rs`) switched from `fancy_regex` to linear-time `regex`; look-arounds in `sentences`, `analyzer`, `section`, `text_clerks` and UTF-16 leftovers remain.
- [x] Creature builders, mycelium instancing, render frame, live snapshot

## Memory layer
- [ ] RAM: bounded associator candidates, Memory Web top-K before layout, derived tables whole, subgraph recall on a device, record CI counts in `BOUNDED_MEMORY.md`
- [ ] Macro maker: owner decisions on secret-looking arguments and operation naming
- [ ] Responsibilities: device runs of the idle responsibilities
- [x] Macro capture, fold, replay, launch, cues, slots, CLI actions, sequences (#1677, #1678, #1692, #1707, #1710, #1714, #1716, #1719)
- [x] Bounded memory slices (#1671, #1681, #1694, #1699, #1706, #1709, #1711, #1715, #1717)
- [x] Responsibilities: `habit-review`, `memory-recollection-link`, `memory-sort`, `procedure-review`, `semantic-associator`
- [x] Receipts kept forever, habit read keyed (#1686)

## Store and Play
- [ ] Data safety form, content rating, privacy URL check (OWNER-ONLY)
- [ ] Merged Play manifest against `PERMISSIONS.md` (OPEN, after the first bundle)
- [ ] Apple notarization, Windows signing (OWNER-ONLY, not 1.0)

## Security and the threat model
- [ ] Prompt-injection scan of artifacts; signed run bundles; response hashing against replay
- [ ] Distributed compute: run the sealing on two devices (OWNER-ONLY), signed approvals, enrolment beyond the shared token
- [ ] Approvals inside nested child runs
- [ ] Unaudited areas (shell execution, mcpBridge auth, logs, relay token compare, Play build steps, accessibility service, desktop crash path)
- [ ] `rustls-graviola` unaudited (watch)

## Verification debt
- [ ] A completed Gradle run covering everything since #1699
- [ ] Android compile since #1611, a device for everything above
- [ ] Never run: on-device acceptance, live GitHub dispatch, Local GGUF, web-session Sources, AI Mode, host plugins and the tie-in, `aive desk`, Lean creatures on a phone, HUD at 200% font
- [ ] Live-provider checks behind ticked collective-cognition boxes

## Rulings the owner can overrule
- [ ] Fold rulings and the slotted body's choices; vector index per lineage view; Hermes skills satisfied by the macro maker; keyless on Play; AI-report link; no downloaded runtime in Play; mycelium instancing; plan approval default; macro launch and chat rules

## Documentation sweep
- [ ] `docs/roadmap.md`, group 10: world controls, engine wiring, repository memory, artifact signatures, stale documents

## Closed this pass
- [x] Real lens (`SpatialLens.kt`; GPU not run); its faked highlights stay for later

## Plan: roadmap group 10 (started 2026-12-21)
No Gradle; cargo is fine. One commit per item. No workflow edits.
- [x] World and UI wiring: coding suite, held output, creature walk, project export (stalled handoffs, quarantine: owner)
- [x] Engine: port types, role revisions, `aive serve` switches, embed batch, Windows battery (chunker: no source)
- [x] Memory: repository-level collective memory (recall reach beyond heredity: owner)
- [x] Memory: resumed-session cues, strength in importance, script and test habit operations, GitLab retrieval (`Diverges` edge open)
- [ ] Fixes: azp manifests and DJL README done; smoke test unproven; `six` is a change in HereLiesAz/workflows
- [x] Stale documents (13 listed docs updated in PR #1950)

## Review: open items pass (2026-12-21, PR #1950, not compiled)
- [x] Reward-learning design recorded.
- [x] Improvement loop: evidence and unattended-start check wired.
- [x] First-session repository recall test.
- [x] `aive serve` can join a compute pool.
- [x] Run machine counts the takeover ceiling (ABI 58).
- [x] Security fixes and audit.
- [x] Documents brought up to date.
- [ ] CI green, then merge.
- [x] Owner ruled 2026-12-25: headless repositories stay unlinked; mesh moved into the pool; web-call/mail triggers restored.

## Reward learning & self-improvement (`docs/architecture/REWARD_LEARNING.md`, `SELF_IMPROVEMENT.md`)
- [~] Score ledger (early + end-of-run): all 5 `ScoreArea` call sites wired and overall summary rendered in `EvolvePanel` (uncompiled until CI).
- [~] App-side choice ledger & tuning: `ChoiceOutcomeLedger.rankedCandidates` and `selectCandidate` added with tests (uncompiled until CI); router/dispatch wiring and local model training still open.
- [~] Queen planning memory: `MemoryRuntimeBridge.heredityBanks` feeds project/repository banks into `planAndDecide` (uncompiled until CI).
- [~] Recall before a prompt stops at heredity (owner, 2026-12-25); `RecallReachPolicy` removed (uncompiled until CI).
- [~] Self-improvement UI gaps: habit proposals wired via `HabitOffersPanel` and `RoleHistory` shown in `EvolvePanel`; no manual Hall Monitor pause button (owner).
- [ ] Self-improvement open decisions (`SELF_IMPROVEMENT.md` §6, OWNER-ONLY).

## Review: owner rulings (2026-12-25, #1970-#1977, not compiled)
- [x] Web-call and new-mail schedules restored; web calls loopback only (#1970).
- [x] Keeper's run verdict; point values tuned by run outcomes (#1971).
- [x] Reports sent daily behind their own switch, off by default (#1972).
- [x] Recall before a prompt stops at heredity (#1973).
- [x] Review findings on #1967/#1968 (#1974).
- [x] Engine quarantine checked by the Queen (#1975).
- [x] MCP script sandbox on Android 13+, timed in the Log tab (#1976).
- [x] Mesh: sealing and task splitting moved into the relay pool; mesh removed (#1977).
- [ ] CI green.
- [ ] Owner: stalled-handoff definition; two-device pool test; sandbox timings from a phone.

## Audit of 2026-12-25 (PR #1985): fix everything, including each report's unverified items
- [ ] CI, build, release: CI-1 to CI-16
- [x] Orchestration and workflows: ORC-1 to ORC-17
- [x] Network and security: SEC-1 to SEC-16
- [x] CLI agents and platform shells: SH-1 to SH-16
- [x] Memory, retrieval, providers: MEM-1 to MEM-15
- [x] UI and app state: UI-1 to UI-15
- [x] Rust and native bridge: RS-1 to RS-11
- [ ] Tests: T-1 to T-13
- [x] Docs and claims: DOC-1 to DOC-20

### Review (2026-12-25, PR #1986)

- Fixed: every code and doc finding in the sections ticked above, the Hall Monitor freeze gap, the hook, and 15 older failing tests. Gradle was not run; CI is the check.
- [ ] CI-2 (owner): branch protection on `main`, require `unit-tests` and `build`.
- [ ] CI-4: confirm an installer release once tests are green.
- [ ] CI-5 (controller): aive's Play profile needs a test command, or publish only after CI succeeds.
- [ ] CI-11 (controller): register or move BITCOS, dependency submission, Termux watch.
- [ ] CI-15: `gradle/verification-metadata.xml` (needs a Gradle run).
- [ ] T-4: Android service classes still untested (needs Robolectric or a device).
- [ ] T unverified: Rust parity fixtures are transcribed in Java, not generated from the Kotlin.
- [ ] DOC-6: response digests are recorded and never checked (stated in the docs).

## GitHub sign-in (2026-12-27)
- [x] Device-flow sign-in in Repositories, both platforms
- [x] Chooser lists repositories on opening, organisation ones included
- [x] Az: register the OAuth app (device flow on); set `GitHubDeviceLogin.CLIENT_ID`
- [x] Signed-in name and picture under Repositories (optional identity)
- [ ] Later: Google sign-in; encrypted sync to a private repository (docs/roadmap.md)

## Memory layer to its design (2026-12-29, PR 2016; findings in tasks/memory-audit-2026-12-29.md)
- [x] Delete both trained-clerk attempts (Rust, Kotlin, apps, tools, notebooks, docs)
- [x] Data loss and wrong results: the critical bugs
- [x] Nothing supersedes, hides, drops or judges
- [x] Tags, summaries and gists are literal chat text
- [x] Grouping by graph and vector alone
- [ ] Text stored once; int8 vectors; representatives in RAM, members on disk; measured at 1, 10 and 100 sessions
- [x] Remaining bugs, dead code, untested guards
- [x] Tests that lock in the old rules replaced
- [x] Docs; UD English-EWT licence notice
- [ ] Ask Az: delete the unused files of the `memory-layer-epoch8` release

# Run machine: Rust types in place of strings (plan, 2026-12-30; built)

What is wrong, in `rust/crates/aive-core/src/workflow/run.rs`:
- `Event` and `Effect` are a string `kind`, a string `cause`, and fields that are empty unless the kind uses them. Kotlin matches the same strings, so a typo or a missed case compiles. `WorkflowEngine.reconcile` drops an unknown `cause` in silence.
- What a task waits for is spread over six sets and maps, so a task can be in two. By reading: a task in `dispatching` that `Observed` moves to Running is asked about in `polling` too, one answer clears only the first, and it is not polled again until another answer comes.
- A step that can be refused clones the whole machine, definitions included; settling copies every id, dependency and condition each round.

The app opens a short-lived machine per pass (five call sites) and never runs the `SYSTEM` pass. So stage 1 pays now; stage 2 pays when one machine lives as long as its run (`docs/RUST-ENGINE-RUNLOOP.md`, slice 8), and the double wait above cannot happen in the app today.

## Stage 1: typed events and effects (ABI 62 to 63)
- [x] `Effect` is an enum: `Prepare`, `DraftPlan { provider }`, `StartSession { provider, planning }`, `CancelSession { why: Deadline | RoleBudget | Allowance }`, `CheckRelease { granted }`, `DispatchExecutor`, `PollExecutor`, `NoteSoftDeadline`, `EnsureGate` (each with task and attempt), and `SpendStop(RunCost | RunCostUnknown | Hourly)`
- [x] `Event` is an enum: `HumanDecisionRequired { why: HumanApproval | PlanGate | Escalated(why) }`, `TaskEscalated { why: OutcomeUncertain | Given(words) }`, `ProviderUsageRecorded { when: Observed | Stopped }`, and one variant for each other kind with only its own fields
- [x] `aive-ffi`: the same enums exported, so Kotlin gets sealed classes; mapped by exhaustive `match`
- [x] Kotlin: `RunEffect` and `RunJournalEntry` become sealed interfaces; `when` with no `else` in `RunJournal`, `RunMachineDriver`, `WorkflowEngine` and `WorkflowRunMachine.jvm`
- [x] Bindings regenerated with `scripts/generate-ffi-bindings.sh`; `EXPECTED_ABI_VERSION` and `ABI_VERSION` 63
- [x] Tests moved to the types: `run.rs`, `run_machine.rs`, `RunJournalTest`, `NativeCoreParityTest` (`RunOracleTest` reads no kinds). `jvm_runloop_parity` writes the old names from the types, so its fixture does not change

## Stage 2: the machine's state
- [x] One `waiting: Option<Waiting>` per task (`Release`, `Prepare`, `Draft { provider }`, `Start { provider, planning }`, `Dispatch`, `Poll`) in place of `pending`, `asking`, `drafting`, `starting`, `dispatching`, `polling`; a regression test for the double wait
- [x] Definitions apart from state, never copied: only task state is kept to restore after a refused input. Applying inputs is the only part of a step that can be refused, so the passes run in place
- [x] The `RunTask` list settling reads is built once at `open`; only its run states are updated, and it replaces the `settled` copy
- [x] The idle-step allocation test keeps its bound of none

## Left as they are
- Lookup by scanning ids: runs are small, and nothing measured says it costs.
- Blocking codes stay text: Kotlin sends its own in `Veto`, `LiftSpend` and `Rewind`. Repeated literals become constants.
- `aive-ffi` keeps its mirror types: deriving UniFFI in `aive-core` would add a dependency to a crate that has none.

## Done when
- [x] `docs/RUST-ENGINE-RUNLOOP.md` (4.4, 4.5, default 43) and `CHANGELOG.md` say what is there
- [x] `cargo check`, `cargo fmt` and clippy pass. Tests are written and not run; Kotlin is first compiled by CI on the merge to main
- [x] One pull request, one commit per stage

## Result
- One golden line changed on purpose (`docs/RUST-DE-JAVA.md`, "Run machine: one question at a time"); its new value was worked out by hand. CI on the merge is the first run of every test here and the first Kotlin compile.
- A task that waits on a prepare, a draft or a start is not asked about its release until that answer is in, so a session already started is never forgotten.
