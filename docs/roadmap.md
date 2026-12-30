# Roadmap

The one list of open work. What shipped is in [the changelog](../CHANGELOG.md). Checked against the code at `e7e43f9b` and GitHub on 2026-12-30.

Each line starts with who can move it: **Open** (can be built now), **Partly** (some is built; the line says what is left), **Owner** (needs the owner's account, secret, device or decision), **Watch** (nothing to do yet). "Owner" and "keeper" are the same person.

## 1. Needed for 1.0
1.0 is Android first, on the built-in rule-based clerks, with no distributed compute in the Google Play build (decided 2026-10-12). Everything outside this section can ship after it.

### The owner's steps, in order
The app is already in the Play Console and each release reaches the internal and alpha tracks by itself. Details: [release checklist](RELEASE-CHECKLIST.md).

1. **Owner.** Put the support address in `AiOutputReporting.SUPPORT_EMAIL` (`androidApp/src/play`). It is null, so a report about AI output opens with no recipient.
2. **Owner.** Capture four screenshots of the running app, run `tools/play_store_assets.py`, and upload them with the listing text (`store-assets/google-play/`). No workflow uploads them.
3. **Owner.** In the Play Console, fill in or confirm Data safety (with the two rows for sharing with the maintainer), content rating, app access and the privacy address. Nothing in the repository can show which forms are done.
4. **Owner.** On a phone, from the internal link, take one workflow from objective to verified result, following "Manual acceptance runs" in [live runtime acceptance](architecture/LIVE_RUNTIME_ACCEPTANCE.md).
5. **Owner.** In the same session, with a token for a test repository, let the app install its workflow, approve the plan, dispatch it, and resume after a restart. This path has only automated tests.
6. **Owner.** Look at the themed icon on a launcher that supports it.
7. **Owner.** Read the Pre-launch report. If the Play account is a personal one made after November 2023, keep the closed-test group opted in for the required period.
8. **Owner.** Raise MAJOR to 1 in `version.properties`, then promote the release to production. No workflow does either.

### Buildable
- **Open.** Dispatch `android-live-acceptance` by hand (`.github/workflows/android-ci.yml`, an emulator with a keyless provider). The one dispatch, on 2026-12-29 (run 52518275970), stopped at a compile error that has since been fixed.
- **Open.** Compare the built Play bundle's merged manifest with `store-assets/google-play/PERMISSIONS.md`. That file was written from the source manifests.
- **Open.** Update `fastlane/metadata/android/en-US/changelogs/whatsnew-en-US` (500 characters) before each release that needs its own wording.
- **Open.** At 1.0, check that the GitHub build's update check finds it: 0.x releases are marked prereleases and 1.0 will not be.
- **Open.** Delete the painted creatures, breeds and shop, in one pull request of its own. The plan is `tasks/painted-creatures-removal.md` on branch `claude/affectionate-bell-o4g0fn`; the pull request it waited for (#2022) has merged. Hatching needs a new fertility rule in the same change: pairs under 60% alike need three breed genera today, and could never hatch without breeds.

## 2. Memory
Rules for all of it are in [the owner's design](Memory-Layer-Owner-Design.md).

- **Open.** Make a bank smaller on disk. One 172 KB chat takes 4.8 MB; the design says a first session must not double or triple in size ([graph of tags](architecture/GRAPH_OF_TAGS.md)).
- **Open.** Measure stored and resident bytes per 1,000 chat bytes at 1, 10 and 100 sessions, and recall time on a large bank. Only one chat has been measured.
- **Open.** Keep the graph of vectors between runs. It is rebuilt on the first recall of each lineage (`rust/crates/aive-memory/src/consolidate/context.rs`).
- **Partly.** Add tests that a text is stored once and that no memory is left out of recall. `MemoryNeverDeletesTest` covers deletion.
- **Partly.** Deep sleep runs each bank's upkeep (`MemoryLayerController.runLongTermWhileDeepRem`). Consolidating across the banks of a lineage is not built ([sleep](architecture/SLEEP.md)).
- **Open.** Encrypted memory banks as git commits, for the LLM plugin only ([design](architecture/MEMORY_GIT_BANKS.md)). Nothing is built. Left to settle: how a new bank is announced, the Android route, and the workflow that runs it.
- **Open, later.** Sync across devices through a private repository in the keeper's own GitHub, encrypted on the device. `MemoryBackupCrypto` and `MemoryBackupDestination` exist, with a local file as the only destination. The questions to settle first are in section 11.
- **Open.** A memory's importance still changes its rank and length in recall (`recall/engine.rs`, `MemoryGist.kt`, `consolidate/salience.rs`). The owner's design says it must not.
- **Open.** Recall cuts its list of candidates before ranking them (`recall/engine.rs`, `recall/index.rs`, `MemoryLayerController.kt`), so a memory can be left out unseen.
- **Open.** Thinking in a language without Latin letters never triggers recall (`MemoryCueWatcher.kt`, `BisociationSource.kt`).
- **Open.** A run with no project cannot reach its child's bank (`MemoryLineage.kt`).
- **Open.** The on-device agent drops recalled blocks past 2,400 characters (`OnDeviceTextAgentProvider.kt`), and role lessons past 2,000 characters are silently not proposed (`RoleInstructionProposals.kt`).
- **Open.** A hosted clerk's phrase or summary is not checked to be the chat's own words (`StructuredMemoryMicroAgent.kt`).
- **Open.** The first prompt of a session may be stored twice (`MemoryConsolidation.kt`). Not confirmed.
- **Open.** Built and called by nothing: `AgentMemoryLayer.temporalIndex` and `episodesAround`, `suppressAttention`, `setAttentionLevel`. A bridge's card gets no signals (`SpatialHiveField.kt`), and a note's history is not in its panel.
- **Open.** The Kotlin vector indexes (`QuantizedVectorIndex`, `BinaryVectorIndex`, `HnswVectorIndex`) and `TextGenerationMemoryManagerAgent.kt` were replaced by Rust and can go.
- **Open.** Check what the last memory audit did not: limits in the Memory Web view, growth of `MemoryDeliveryLedger`, weak habit and cue tests, and unpinned downloads in `tools/memory_lexicon`.

## 3. World and controls
New controls need the keeper's agreement first.

- **Open.** Schedules: no control sets a trigger's smallest gap or daily cap, or changes what starts an existing schedule (`SchedulesSection.kt`; the engine has all three in `ScheduleTriggers.kt`).
- **Open.** No control lets the keeper hold and release a creature's output (`setTerrariumHold` has no caller).
- **Open.** No control turns on pruning of starved roles (`trophic.prune`, read in `App.kt`).
- **Open.** OpenRouter and device-code sign-in are built for Android (`MainActivity.kt`) and no screen offers them.
- **Open.** The engine has these and the world has no screen for them: workflow composition, add-on screens (`AddonScreen`), the Agent Directory, and a role's execution source and surfaces.
- **Open.** Not back since the old interface: the Entire clone and its card, saving all artifacts at once, a box for a remote agent that asks for input, suggested agents, the 2D memory map and the notes list. No gesture or button for these creature verbs: message, connect, bud, fork, release.
- **Partly.** The keeper's verdict on a run is asked when it finishes. Giving one to an earlier run from the history is not built.
- **Partly.** Editing a copied hive can rename, duplicate, add and remove steps (`HiveStructureEdits.kt`). It cannot change a step's role, objective or acceptance criteria.
- **Partly.** A hive's card can be copied to the clipboard (`A2aHiveCard.export`). It cannot go through the share sheet.
- **Open.** The startup notice offers Retry and Start fresh, but no export of the damaged data (`StartupNotice.kt`).
- **Open.** One run is active at a time: forking a live run cancels it (`ApplicationRuntime.forkFromTick`). Parallel live runs are not built.
- **Open.** A failed agent looks like a healthy one: its body has no mark (`agent()`, `SpatialHiveMesh.kt`).
- **Open.** The Hall Monitor can freeze a swarm and nothing calls the step that releases it (`applyHallMonitorReviewStep`).
- **Open.** Adopting a habit in the Habits panel says a step was added and adds none (`ImprovementApplier.kt`).
- **Open.** No control: opening, folding and inlining a nested hive; a budget class; requiring review; choosing which parts of an `.ive` file to import; a scheduled swarm's delegation offers; `rehearsalFrames`, `addTerrariumCreature` and `removeTerrariumCreatures`.
- **Owner.** Two of the queen's suggestions still say "Keeper's room" (`strings.xml`). That place is now Settings and Evolve; choose the words.
- **Open.** Some events in the ecology ledger are never drawn ([ecology](Ecology-and-the-Swarm.md), "The ledger").
- **Open.** Text passed to a control's label or click label is not checked for translation ([localization](LOCALIZATION.md)).

## 4. Providers, agents and integrations
- **Owner.** Finish the Claude connector. The Worker is deployed, but `GOOGLE_CLIENT_ID` is empty in `connector/wrangler.toml`, so nobody can sign in. Create the Google OAuth client, set the id, add `GOOGLE_CLIENT_SECRET` and `CONNECTOR_KEK` to `HereLiesAz/workflows`, then submit it to the directory ([steps](../connector/README.md)).
- **Owner.** Set the relay secret `REPORTS_OWNER_TOKEN`. Until then the reports people share cannot be read.
- **Owner.** Google sign-in in the app, on the owner's Google Cloud client. GitHub sign-in is done.
- **Owner.** Publish the Bisociation seed pack and a lexicon package to the Store, signed. The app can read both, and neither has been published.
- **Open.** Role kits, from [local agents](Local-CLI-Agents.md): install in the Android runtime's home; a verified user folder for Copilot CLI and Crush; use of a Store kit or plugin for one run; browsing a vendor's `marketplace.json`; approving a plugin's hooks and MCP servers one by one; plugin commands; other CLIs' plugin formats; an Azphalt package kind for kits.
- **Open.** The OpenAI-compatible endpoint sends no token counts and does not stream token by token (`OpenAiCompat.kt`). It answers on loopback only.
- **Open.** ChatGPT cannot use the plugin without a public, authenticated MCP host. `aive-mcp --http` is loopback only.
- **Open.** An MCP server installed from an Azphalt package does not record which package it came from (`packageId`, `mcp/McpServers.kt`).
- **Open.** Remote access in the Play build needs a foreground service declaration. A desktop or CLI relay host, an A2A server on Android and the CLI, and starting workflows over the relay while the app is closed are not built ([platform parity](Platform-Parity.md)).
- **Open.** Splitting a task across devices works in the engine; no screen sets `slices`, and desktop workers do not offer `script`.
- **Open.** The desktop's web-call listener and the headless control server both default to port 41243 (`HeadlessControlServer.kt`, `DesktopWebCallListener.kt`), so they cannot run together.
- **Open.** Secrets reach only the tools The Aive calls ([secrets](architecture/MCP_HOST.md#secrets)). A vendor's command-line agent, a remote agent and the headless command line cannot use one.
- **Open.** The CLI cannot link a repository, and builds its prompts with its own copy of the prompt code.
- **Open.** Training and dispute swarms ignore a role's generation.

## 5. Security
- **Open.** Provider responses are chained by digest and nothing checks the chain (`ResponseDigestChain`, `ProviderBackedManagedSessionGateway`; it is also held in memory only). Refusing an exact repeat would be wrong, because a provider may say the same thing twice, so this needs a design first.
- **Partly.** Exported project bundles can be signed and verified (`ExportedBundleSignature.kt`), but export and import do not use it.
- **Partly.** Shared compute: tasks are sealed end to end to paired devices. A worker still cannot verify an approval by itself, and one shared token is enough to enrol ([design](architecture/COMPUTE_RELAY_E2E.md)).
- **Open.** The trust keys for Azphalt packages come from the package repository's own index.
- **Open.** Not audited: the Play build steps in `HereLiesAz/workflows`, the GitHub build's accessibility service (`InstalledGeminiAccessibilityService`), and the Azphalt package verifier.
- **Owner.** Protect `main`: it has no branch protection. Require `unit-tests` and `build`.
- **Open.** Add `gradle/verification-metadata.xml`, so Gradle checks its dependencies. Making it needs a Gradle run.
- **Open, in the controller.** Play publishing does not wait for this repository's CI to pass.
- **Open.** A GitLab agent may still change its project's CI files: `isAutomationPath` knows GitHub's paths only.
- **Open.** The privacy policy does not mention guest chats, Antigravity, sign-in through the browser extension, or what a command-line agent sends by itself.
- **Open.** No warning when a prompt goes to a keyless gateway.
- **Open.** `aive-memory` and `aive-rules` do not forbid `unsafe` code, and no CI check says OpenSSL stays out of the build.

## 6. Collective intelligence and learning
The target is in [collective cognition](architecture/COLLECTIVE_COGNITION.md). The engine parts are built; these are what is left.

- **Open.** Let the app choose from its own record: `ChoiceOutcomeLedger.rankedCandidates` and `selectCandidate` are called only by tests ([reward learning](architecture/REWARD_LEARNING.md)). Training a local model on accepted and rejected work is not built either.
- **Open.** Causes that link notes across runs, and drawing a note's extra causes. Reliability ranking between creatures, which needs closed results from live runs.
- **Open.** Peer consultation through more paid providers; each needs its own accounting check. A step a peer proposes does not depend on its proposer unless the keeper adds the link.
- **Open.** Passive memory for the direct chats that still lack it: planning and review before a run, and capture of a reply that is cut off ([audit table](passive-memory-tag-audit.md)).
- **Open.** The specialist directory does not find expertise in another run's bank, or check the skill of a dormant specialist.
- **Open.** One conversational identity across managed sessions and remote clients. Today it covers Ask The Aive and the local endpoint.
- **Open.** Replication records come only from disputes ruled again. Other sources, and proposed changes to how the swarm decides with a way back, are not built.
- **Open.** Show attention, recruitment and deliberation in the world, and the history of settled dissent.
- **Open.** A worktree for each specialist. It needs a real checkout and a provider that can be started in a folder.
- **Open.** Genealogy findings are recorded and trigger nothing (`GenealogyGovernance.kt`).
- **Open.** The refinement ladder's artifact check is only text in the prompt; it does not stop a bad artifact (`LadderArtifactContract`).
- **Open.** Compare isolated, centralized and collective work on real providers at equal budgets. The runner exists (`CollectiveEvalHarness.kt`); it needs a task set, money and live models. World models and active inference wait for this.

## 7. Models and training
None of this blocks 1.0.

- **Open.** Capture for refinement training has no control and no notebook.
- **Open.** A release pipeline for small specialist models. No specialist is released: exact code does those jobs. Prompts 12 to 18 of [the orchestration layer](Orchestration_layer.md) were never run.
- **Open.** BITCOS: the last push run of its workflow failed (2026-12-21, "Shared planner tests"). Fix it or retire `native/bitcos`. Its fused kernels and tokenizer are not built, and no model uses it ([BITCOS](architecture/BITCOS.md)).
- **Open.** The BitNet comparison needs BitNet models trained for the same tasks. None exist.
- **Owner.** `tools/orchestration_training/dashboard/` and `train_local_gpu.py` only run on one Windows computer (a fixed folder in `server.py`). Delete them, or keep them and make the folder a setting?

## 8. Rust
- **Open.** Kotlin still paces and retries providers itself; the port in `aive-rules/src/pacing.rs` has no caller.
- **Open.** `aive-cli` does not use `aive-runtime`, and there is no MCP server in Rust.
- **Open.** Command-line agents, one-shot model calls and MCP over HTTP still run in Kotlin. The CLI agents need a line stream from Rust first ([runtime design](RUST-RUNTIME-DESIGN.md)).
- **Open.** UTF-16 rules that exist only to match live Kotlin (`workflow::backoff`, hygiene, `kotlin_random`) go when that Kotlin goes ([list](RUST-DE-JAVA.md)).
- **Open.** The Rust parity fixtures are written by hand in Java, not generated from the Kotlin.
- **Open.** Nothing in the app calls the Kotlin builders of the agent and Antagonist meshes any more. They go together with the scripts that generate their Rust fixtures.
- **Open.** The speed of the Rust run loop on a phone is not measured.

## 9. Platforms
Desktop reaches 1.0 after Android.

- **Owner.** An Apple Developer ID to sign and notarize the .dmg, and a certificate to sign the .msi. The signing steps in CI follow.
- **Open.** The desktop app says when a newer version exists (`DesktopUpdateCheck.kt`). It does not download or install it.
- **Open.** The desktop crash log stays on the computer. Sending it needs an endpoint and a consent screen.
- **Open.** Drop `includeAllModules = true` in `desktopApp/build.gradle.kts` after 1.0; it makes the installers larger.
- **Open.** Android service classes have no tests. They need Robolectric or a device.

## 10. Built but never tried for real
Each needs one real run. Write the result in the changelog and delete the line.

**On a phone**
- A hive of ten or more creatures: is the force-close gone, and do the lighter creatures and water look right?
- "Run on this phone" for a Store model ([local GGUF](Local-GGUF.md)).
- Deep sleep, the idle responsibilities and the mycelial layout, with the second embedder installed.
- The script sandbox (Android 13 and later): turn it on, run an agent with a server connected, and read the `Script sandbox` lines in the Log tab. The timings decide whether it stays.
- An MCP server that another app on the phone serves over HTTP; command-line agents; the switch that shares data with the maintainer.

**With live accounts**
- Claude, ChatGPT and Gemini through their web pages: sign-in, page selectors and model menus. Google AI Mode too.
- Each command-line agent's model and thinking flags, signed in, and whether each loads its role kit. The Codex log reader against a real session.
- Peers that write typed lines, a real provider's acknowledgement timing, the spend ledger, and cancelling through the OpenAI-compatible endpoint.
- The chat bots; the MCP live acceptance test, and one tool run each on OpenAI and xAI.
- A real plan with a writing step: do planners fill `bisociation`, and does the gate get it fixed in three rounds?

**In other programs and on other computers**
- Each generated plugin in Claude Code, Codex, Antigravity and Gemini CLI, and a session that joins a swarm through it ([host plugins](Host-Plugins.md)).
- `aive desk` in a real terminal, and a join from a second computer.
- Two devices sharing compute: pair both ways, run a step, and check that the relay's log and state hold no task text.
- A local MCP server on Windows. The code that ends its child processes has been compiled and never run.

**On a screen**
- The world against [the art references](Creature-Art-Spec.md), the lens blur on a GPU, the Antagonist in a running swarm, the Bisociate panel and the desktop crash log view.
- The interface at 200% font size and with reduced motion, and the reduced-motion signal on macOS, GNOME and Windows.

## 11. Owner's decisions
Each line gives the question, then what happens until it is answered.

**Memory and habits**
- How alike must two memories be to link by vector? They need 0.75; the owner's own example pair scores 0.43.
- Should banks outside every project (imported chats, role lessons, conversations with no run) reach other prompts? They reach only their own lineage.
- May the unused files of the `memory-layer-epoch8` release be deleted? All 54 files are still published.
- Habits ([list](architecture/HABITS_AS_MEMORY.md), section 10): is an operation named by its server's id or name; how strength, fading and overrides weigh; how many flags are shown; must a model have been offered a habit; do habits cross projects.
- For sync: where the passphrase comes from (never the GitHub token, never the repository), whether keys sync, and how two devices' changes merge.
- Should the memory plugin bundle a Java runtime?

**Providers and Rust**
- Move hosted model streams to Rust? They use Ktor (`HostedStreamTransport.kt`). Moving them puts keys and prompts behind an encryption library with no independent audit. If the answer is no, the recorded suggestion is to build the library without that code and get most of 5.1 MB back.
- Choose MCP servers for each role? Every allowed server is offered to the whole swarm.
- What takes a remote MCP task's result when the run that asked has ended? Nothing does.
- Should a schedule started by a host have its own flag? It borrows the evidence flag, which also adds the swarm's evidence to each start.
- Write role files into the keeper's own checkout for a session already running, and take its results back? Nothing is built for a session that has not joined ([design note](Local-CLI-Agents.md)).
- Publish the host plugins to a marketplace? Nothing is published.
- Is the GPL `proot` acceptable in the GitHub build? It ships there and not in the Play build.
- Seven Azphalt role ids exist in two packages with different instructions ([list](Azphalt-Templates.md)). Which set wins?

**Swarm and legal**
- Will someone review the [Terms of Service](TERMS_OF_SERVICE.md)? Nobody has.
- What counts as a stalled handoff? The card exists (`BridgeKind.StalledHandoff`) and nothing raises it, because a workflow has no step that goes back.
- Force a Hall Monitor pause by hand? It opens by itself after the Antagonist's review, and has no button on purpose.
- Should a hostile result from the prompt-injection scan hold a task, should tool results be scanned, and should there be a switch? It labels and warns.
- May the attention dial hide a memory from recall altogether, as it does today (`AttentionGatedRecall.kt`), or only lower it?
- Should a failed exit code raise `StalledExecution` ([runtime design](RUST-RUNTIME-DESIGN.md), section 5)?
- Self-improvement ([list](architecture/SELF_IMPROVEMENT.md), section 6): evidence of quality or only counts, how large a weekly sample, which kinds of proposal can be applied, whether a role change is global, and how deep the no-change check goes.
- Import a swarm from a card? Export only today ([A2A](A2A.md)).
- What should the old graph icon open, and should the app draw its own window controls? The icon is gone and the system draws the controls.

**Built on a stated default; say so to change it**
- A slotted habit takes one token or whole number per slot and at most one slot of each kind; a declined replay restarts the count.
- A repository is its host and `owner/name`, and a moved project belongs to both. Habits read the newest 12 banks of the repository besides the project's 12.
- Every step that can write to a linked repository waits for plan approval.
- Keyless providers stay on in the Play build, which also has a Report link on AI output and no downloaded Linux runtime.
- Point values tune themselves by run outcomes within fixed bounds (`ScoreValues.kt`).
- The blur's highlights (gain, bloom, colour fringe) are unchanged since the real lens; look again after seeing it.
- A habit that names a kept secret counts as sensitive, so it asks until its continued use is approved. "Always" on a secret's question means that one tool; the switch on the secret's own screen means the whole server.

## 12. Watching
- `rustls-graviola` 0.4.6 has no independent audit. Look again when it publishes one. The swap is confined to `build_client` in `rust/crates/aive-runtime/src/llm/client.rs`.
- `tokenizers` 1.0 has no offsets, word ids or overflows, which `native/djl-tokenizer` needs ([audit](DEPENDENCIES.md)). Look again when it does.
- `npm install -g` of a command-line agent and Termux packages have no digest we control to check against.
- No source has a known per-message limit that needs a request cut into chunks ([chunked prompts](Chunked-Prompts.md)).

## Rulings kept here
These are recorded nowhere else in current documents. The wording is the roadmap's own record of each ruling.

- **1.0 scope, 2026-10-12.** "**Platform:** Android first. Desktop keeps shipping preview builds and reach 1.0 in a later release." "**Local models:** 1.0 ships on the built-in rule-based orchestration and memory clerks." "**Distributed compute:** not in the Google Play 1.0 build".
- **Memory, 2026-11-25, as the owner's correction:** "One collective memory, individual attention. Every retained bank participates in passive association regardless of role, workflow, project or conversation; physical storage records provenance and write ownership only." On 2026-12-25 the owner replaced this for recall before a prompt, which stops at heredity. Explicit searches still read every bank.
- **The ladder, 2026-12-20.** "Deliberation → experience → procedure → habit → reflex: **retired by the owner (2026-12-20).** The ladder is gone as a gate and as a concept".
- **Repositories without a project, 2026-12-25.** "headless repositories stay unlinked".
- **Compute mesh, 2026-12-25.** Retired; its encryption and task splitting moved into the relay pool.
- **Delegation.** "a specialist may NOT hand work to a peer." It may propose a step, which waits at its own approval gate.
- **Accounts, 2026-12-27.** "no server of ours."
- **Shared workflows.** `HereLiesAz/workflows` at `@main` is accepted, and pinning it is not work to do.
- **Browser build, 2026-12-20.** "Remove the web attempt. It's been nothing but problems."
- **The old interface.** "absolutely nothing about the old UI should survive".
- **Habits, 2026-12-30.** "Secrets that appear in memories weren't handled like secrets. Therefore, an action whose arguments look like a secret are no different that any other action." and "Habits that don't handle sensitive materials shouldn't need approval for replaying".
