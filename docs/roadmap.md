# Roadmap

The one list of open work. What shipped is in [the changelog](../CHANGELOG.md). All of it comes before 1.0 (the owner, 2026-12-30).

Each line starts with who can move it: **Open** (can be built now), **Partly** (some is built; the line says what is left), **Owner** (needs the owner's account, secret, device or decision), **Watch** (nothing to do yet). "Owner" and "keeper" are the same person.

## 1. Releasing 1.0
The last steps, once the rest of this page is done.

### The owner's last step
The app is already in the Play Console and each release reaches the internal and alpha tracks by itself. The Console check (no purchases named, no `breed_` product) and the Pre-launch report are done (the owner, 2027-01-01). Details: [release checklist](RELEASE-CHECKLIST.md).

- **Owner.** Raise `versionMajor` to 1 in `version.properties`, then promote the release to production. No workflow does either.

## 2. Memory
Rules for all of it are in [the owner's design](Memory-Layer-Owner-Design.md).

- **Partly.** Bank size and recall time are measured at 1, 10 and 100 sessions of made-up chat (`cargo bench -p aive-memory --bench bank_size`; [numbers](architecture/GRAPH_OF_TAGS.md)). A bank holds about 10 bytes per byte of chat at 100 sessions and 29 at one, where about 135 KB is empty tables. Recall over ten banks is about twice as slow as over one holding the same chats, and takes twice the memory. The real 172 KB chat has not been measured again.
- **Partly.** The memory plugin for command-line agents. Wanted, but not the current focus (the owner, 2026-12-30). Memory banks kept as git commits belong to this plugin and never to the app ([design](architecture/MEMORY_GIT_BANKS.md)). Built for Claude Code, Codex and Gemini CLI, and not yet used in a live session. Antigravity waits: its transcript's line format is documented nowhere and it has no session-end hook. Each prompt waits about 1.6 seconds for it on a 4-core cloud machine with 20 sessions banked ([numbers](architecture/MEMORY_GIT_BANKS.md)).
- **Partly.** The [private repository](Private-Repository.md) for produced files, backups and archived hives is built and off until switched on. Left: use it with a real account.
- **Partly.** [Sync across devices](Private-Repository.md#sync-memory-across-devices) through that repository, sealed on the device: swarm memory, on a button, off until switched on. Left: try it between two devices. Not synced: procedures and habits, and the links between swarms.

## 3. World and controls
New controls need the keeper's agreement first.

- **Owner.** Account sign-in for Hugging Face and Pollinations needs each site's public client ID, given to the build as `aive.huggingfaceOAuthClientId` and `aive.pollinationsOAuthClientId`. Until then only OpenRouter offers it. The desktop has no account sign-in.
- **Owner.** Some of the queen's messages still name parts of the old interface: "Keeper's room" (now Settings and Evolve), a creature's "Mind" and "The Story" (`strings.xml`). Choose the words.
- **Owner.** One event in the ecology ledger is not drawn: capillaries need a design from you ([ecology](Ecology-and-the-Swarm.md), "The ledger").

## 4. Providers, agents and integrations
- **Owner.** Finish the Claude connector. The Worker is deployed, but `GOOGLE_CLIENT_ID` is empty in `connector/wrangler.toml`, so nobody can sign in. Create the Google OAuth client, set the id, add `GOOGLE_CLIENT_SECRET` and `CONNECTOR_KEK` to `HereLiesAz/workflows`, then submit it to the directory ([steps](../connector/README.md)).
- **Owner.** Set the relay secret `REPORTS_OWNER_TOKEN`. Until then the reports people share cannot be read.
- **Owner.** Google sign-in in the app, on the owner's Google Cloud client.
- **Owner.** Publish the Bisociation seed pack and a lexicon package to the Store, signed. The app can read both, and neither has been published.
- **Partly.** Role kits and plugins ([local agents](Local-CLI-Agents.md)). No kit or plugin, nor a script one brings, has been loaded in a real vendor CLI, and the phone's plugin fetch has not been run on a device.
- **Owner.** ChatGPT can use the plugin through `aive-mcp --http` on a public https address of your own, with a token you set ([how](MCP.md#a-public-address-for-chatgpt)). Its sign-in was built from OpenAI's documentation and not tried against ChatGPT.
- **Owner.** Google Play's version has neither Remote access nor the agent server until the `specialUse` foreground service is declared in the Console, with a video.

- **Partly.** Agents read the app's own documentation. Left: phone command-line agents, whose runtime cannot see the app's files, and API models that have no other tools.

### The terminal
- **Partly.** Standalone install ([CLI](CLI.md)): the scripts and the npm package are written, and releases are to attach the archives; none carries them yet. Left: publish `@hereliesaz/aive` once one carries all three.
- **Owner.** `aive-cli` still lacks parts of the app, each needing a new route behind the terminal key, which any program running under your account could read. Which to open? Approvals, lifting stops, installs and secrets stay in the app.
  1. Swarms: start from a bare goal, continue a finished one, give a creature work, rerun or fork from a step, hold its output, retry or stop a creature, read the full conversation, "Still missing", archive.
  2. Queen and evolution: her suggestions and notices, set aside a freeze, hatchlings and scores, adopt or undo improvements.
  3. Memory beyond one swarm: browse everything, habits, procedures, agents' notes and claims.
  4. Settings: Sources on, off and order, tool switches, chat bots, remote access, paired devices, export and import.

## 5. Security
- **Partly.** Shared compute: a signed approval proves that the paired device recorded it, not that a person pressed the button. Steps that start GitHub Actions stay on the device they came from ([design](architecture/COMPUTE_RELAY_E2E.md)).
- **Owner.** Set `AIVE_RELAY_OWNER_TOKEN` where the compute relay runs, different from the pool token: it does not start without one. Update every device and the relay together.
- **Owner.** Put the store's real public key in the repository. Until then a device trusts the keys the store names the first time it asks.
- **Owner.** Protect `main`: it has no branch protection. Require `unit-tests` and `build`.
- **Owner.** Add `gradle/verification-metadata.xml`, so Gradle checks its dependencies. It is written by one Gradle run on a computer with the Android SDK: `./gradlew --write-verification-metadata sha256 :androidApp:assembleDebug :desktopApp:assemble`. A dependency that only another system or task downloads must be added from a run there, or CI refuses it.

## 6. Collective intelligence and learning
- **Partly.** An agent queen changes steps, the swarm's rest and stop, creatures and the ecology's values herself, with the deny list held in code and every change recorded ([as built](architecture/REWARD_LEARNING.md#her-authority-as-built)). Left: the values not yet hers, and a rule by which a programmatic queen chooses among her options (none given).
- **Partly.** Scoring holds the queen's score (by rules when she has no model), the keeper's, and automatic step scores given at once. Left: perhaps a guest scorer whom only the keeper scores (same ruling).

The target is in [collective cognition](architecture/COLLECTIVE_COGNITION.md). The engine parts are built; these are what is left.

- **Owner.** Train a small model on accepted and rejected steps (`tools/refinement_training`). It needs about 200 kept examples, at least 40 of them turned back, and a GPU.
- **Watch.** xAI's newer models stay out of paid peer advice until their reasoning can be capped or switched off. `grok-4.3` can be chosen.
- **Owner.** Run `aive eval --go` on real Sources ([collective evaluation](Collective-Evaluation.md)); it costs money. World models and active inference wait for the result.

### The procedural ecosystem
The design, and what it would replace, is [Procedural-Ecosystem.md](Procedural-Ecosystem.md). Most of stage 0 is built, and most of stage 6. The stages are its section 7, in order; its questions for the owner are in section 11 here.

- **Partly.** Stage 0, retroactive scoring (design section B). Built: a verdict on any ended swarm, changed as often as you like, and everything built on the score follows it: the app's choices, the value tuning, creature reserves, hatchlings, the training export and what the queen is told. Two later signals are built, each marking a swarm doubted with no points: a swarm continuing it failing a test or CI step, and what it committed being read as taken back. Left: a fix that is not a revert, a later failure traced to a result, a later swarm redoing what it delivered, and a test or CI outside a continuing swarm. None of these is in the record without a guess: nothing traces a failure to a result, and nothing says two goals are the same one.
- **Owner.** Run `aive eval --arrangements --go` on real Sources: stage 1, the experiment, which shows whether arrangement and conflict help at all. It is built ([how](Collective-Evaluation.md#the-arrangement-experiment)) and costs money; `--cultures 10 --repeats 1` is the smallest worth reading.
- **Partly.** Stage 2, positions: agents are given the situation and answer as themselves. Built, not yet run: the built-in roles keep names, limits, tools and required forms and have lost their scripts; the rules every agent is sent first are cut to the permission rule; every run step is sent its situation, with what was said to it and by whom ([section A](Procedural-Ecosystem.md#a-from-parts-to-positions)). Ruled: the Antagonist keeps its prompt as written. Left: recording in runs what changed a mind, and saying how much room there is. The Nanny's role text (`HallMonitorRole.kt`) is still written as a character.
- **Partly.** Stage 3, places: several lines to one place, one arrival enough, and a lost line costs a line and not the swarm (section C). Built for planned agent steps. Left: lines that write code, and naming a place by hand.
- **Partly.** Stage 4, claims and feeding, in the dish only: the experiment records which claims are quoted and which fall ([how](Collective-Evaluation.md#the-arrangement-experiment)). It also records an agent's own word that a claim changed its mind. Feeding changes who is asked as stage 6 says.
- **Partly.** Stage 5, the generator: built for the arrangement experiment ([what is made](Collective-Evaluation.md#the-cultures)): seeded cultures with terrain, climate and afterlife, held-back cultures, and a store of seeds and results. The report marks late vindication: right claims that were turned down, as only use showed; and a clue taken back lifts its doubt. Left: crowding (nothing says how much one agent can hold, and a line is three agents whatever the problem), the afterlife's use (nothing says what the next problem argued on a result is), and the app's own settings as something the generator changes (section 3): the dish's problems use no memory, so a drawn likeness threshold would change nothing there.
- **Partly.** Stage 6, evolution. Built, not yet run: the generator sets the mutation amount and Echo adds to it; Echo lowers a confidence number on a completed swarm's result and holds nothing back, different models reaching a place apart raise it, and Past hives says how the less and the more confident results have held; a swarm that fell short has the places that rested on one model named for the queen to look at first; parents' likeness is the share of genes in common; a hatchling keeps one parent's instructions, unjoined and unmutated; where the record says nothing, the better fed role is asked; a starved creature goes dormant and wakes if what starved it is taken back (sections 4 and F). In the dish: genes and shared fate kept with each result, the best arrangement for each climate, and `--bred`. Left: memories or answered claims raising a confidence (nothing records them for a swarm), a descent ledger, and breeding a colony for your swarms (nothing carries one there). A spore bank needs nothing: every hive shares one roster.
- **Partly.** Stage 7, the return. Built, not yet run: real failures (a step or a line lost for good, a result you judged poor) are read from the desktop's record as fossils, and `aive eval --arrangements --wild` makes variants of them ([how](Collective-Evaluation.md#real-failures-fossils)). Release is the existing one: you switch a hatched creature on. A step lost after you changed what was asked makes a season, a second condition. Left: scarcity, fog, oddity and infestation read from a real swarm (nothing recorded means them), depth and what was lost shaping a variant, a phone's and a headless engine's records, carrying what did well in the dish into real swarms (nothing says how a colony is released, and release is yours), and measuring whether the wild improves.

## 7. Models and training

- **Owner.** Publish the twelve language model packages in `docs/azphalt-packages` (for llama.cpp: Qwen3 0.6B, 1.7B, 4B and 8B, gpt-oss-20b and two of LFM3 1.7B; for LiteRT-LM: Qwen3 0.6B, 1.7B and 4B, LFM3 1.7B and LFM3-VL 2B). `npm install && npm run build` at the root makes unsigned `build/azp/<slug>-1.0.0.azp` files; `azp-sign-release` in the workflows repository signs them once they are in a release. Until then the Store's list is empty.
- **Watch.** The memory the LiteRT-LM packages ask for (Qwen3 0.6B and 4B) is an estimate. The first run on a phone (section 10) gives the real number.
- **Owner.** Release a small specialist model. The release step is built (`package_model.py`), but no model from `tools/refinement_training` has been trained.
- **Owner.** Keep BITCOS, or delete it? Its converter, decoder and dot product are built and ship in the app. Its fast kernels, tokenizer and model runner are not, and no model uses it ([BITCOS](architecture/BITCOS.md)). llama.cpp already has ternary formats of its own, and the app now runs GGUF models with it. *Proposed:* delete BITCOS, and publish a ternary GGUF model in the Store if one proves good.
- **Watch.** The BitNet comparison waits for BitNet models trained for the same tasks. None exist.

## 8. Rust
- **Owner.** Send MCP over HTTP through Rust (`MCP_HTTP_CARRIER` in `NativeMcpHttp.kt`)? It is built and off. It would carry MCP tokens through a cryptography library nobody has audited, trust only the root certificates it ships with, ignore a system proxy, and need a processor with AES instructions ([runtime design](RUST-RUNTIME-DESIGN.md)). One-shot model calls stay in Kotlin.
- **Watch.** UTF-16 rules that exist only to match live Kotlin go when that Kotlin goes; none can go yet ([list](RUST-DE-JAVA.md)).
- **Watch.** The speed of the Rust run loop on a phone is not measured. It needs a phone (section 10).

## 9. Platforms
Desktop is part of 1.0.

- **Owner.** An Apple Developer ID to sign and notarize the .dmg, and a certificate to sign the .msi. The signing steps in CI follow.
- **Watch.** The installers now leave the JDK's developer tools out instead of bundling every module. Watch that an installed app starts: CI makes the installers and does not open them.

## 10. Built but never tried for real
Each needs one real run. Write the result in the changelog and delete the line.

**On a phone**
- GitHub sign-in: it finishes after the trip to the browser.
- Closing the app while a swarm works, ending the process, turning the phone: the swarm waits and goes on when the app is opened.
- A hive of ten or more creatures: is the force-close gone, and do the lighter creatures and water look right?
- "Run on this device" for a Store model, on a phone and on a computer ([local GGUF](Local-GGUF.md)).
- Deep sleep, the idle responsibilities and the mycelial layout, with the second embedder installed.
- The script sandbox (Android 13 and later): turn it on, run an agent with a server connected, and read the `Script sandbox` lines in the Log tab. The timings decide whether it stays.
- An MCP server that another app on the phone serves over HTTP; command-line agents; the switch that shares data with the maintainer.

**With live accounts**
- Claude, ChatGPT and Gemini through their web pages: sign-in (on the desktop it ends when you close its window), page selectors and model menus. Google AI Mode too, with a request long enough to go in [parts](Chunked-Prompts.md).
- Each command-line agent's model and thinking flags, signed in, and whether each loads its role kit. The Codex log reader against a real session.
- Peers that write typed lines, a real provider's acknowledgement timing, the spend ledger, and cancelling through the OpenAI-compatible endpoint.
- The chat bots; the MCP live acceptance test, and one tool run each on OpenAI and xAI.
- A real plan with a writing step: do planners fill `bisociation`, and does the gate get it fixed in three rounds?

**In other programs and on other computers**
- Each generated plugin in Claude Code, Codex, Antigravity and Gemini CLI, and a session that joins a swarm through it ([host plugins](Host-Plugins.md)).
- `aive desk` in a real terminal, and a join from a second computer.
- `aive-cli` against your running app, and its terminal passphrase.
- The standalone install scripts and the npm launcher, on Linux, macOS and Windows.
- The desktop app in the tray with its window closed, starting swarms there, on Windows, macOS and Linux ([how](Remote-API.md#with-the-window-closed)).
- Two devices sharing compute: pair both ways, run a step, and check that the relay's log and state hold no task text.
- A local MCP server on Windows. The code that ends its child processes has been compiled and never run.

**On a screen**
- The installed Windows app drawing with OpenGL: the band that tore across the window stays gone.
- The world against [the art references](Creature-Art-Spec.md), the lens blur on a GPU, the Antagonist in a running swarm, the Bisociate panel and the desktop crash log view.
- The interface at 200% font size and with reduced motion, and the reduced-motion signal on macOS, GNOME and Windows.

## 11. Owner's decisions
Each line gives the question, then what happens until it is answered.

**Memory and habits**
- Should banks outside every project (imported chats, role lessons, conversations with no run) reach other prompts? They reach only their own lineage.
- May the unused files of the `memory-layer-epoch8` release be deleted? All 54 files are still published.
- Habits ([list](architecture/HABITS_AS_MEMORY.md), section 10): is an operation named by its server's id or name; how strength, fading and overrides weigh; how many flags are shown; must a model have been offered a habit; do habits cross projects.
- Should the memory plugin bundle a Java runtime?

**Providers and Rust**
- Build the Rust library without its unused model-stream code, and get most of 5.1 MB back? Hosted streams stay on Ktor for now (the owner, 2026-12-30), so the code stays, unused.
- Choose MCP servers for each role? Every allowed server is offered to the whole swarm.
- What takes a remote MCP task's result when the run that asked has ended? Nothing does.
- Should a schedule started by a host have its own flag? It borrows the evidence flag, which also adds the swarm's evidence to each start.
- Write role files into the keeper's own checkout for a session already running, and take its results back? Nothing is built for a session that has not joined ([design note](Local-CLI-Agents.md)).
- Publish the host plugins to a marketplace? Nothing is published.
- May the app run `gemini extensions install <folder> --consent` after you approve an extension in it? It is the only supported way into Gemini's extensions folder, and the flag skips Gemini's own question. Until then the parts of an extension go to Gemini's user folders and settings.
- Is the GPL `proot` acceptable in the GitHub build? It ships there and not in the Play build.
- Seven Azphalt role ids exist in two packages with different instructions ([list](Azphalt-Templates.md)). Which set wins?

**Swarm and legal**
- Will someone review the [Terms of Service](TERMS_OF_SERVICE.md)? Nobody has.
- What counts as a stalled handoff? The card appears after three round trips of notes between two specialists while neither finishes a task or settles the matter ([Memory Web](Memory-Web.md)). Three is a guess.
- Force a Hall Monitor pause by hand? It opens by itself after the Antagonist's review, and has no button on purpose.
- Should a hostile result from the prompt-injection scan hold a task, should tool results be scanned, and should there be a switch? It labels and warns.
- Should a failed exit code raise `StalledExecution`?
- Self-improvement ([list](architecture/SELF_IMPROVEMENT.md), section 6): evidence of quality or only counts, how large a weekly sample, which kinds of proposal can be applied, whether a role change is global, and how deep the no-change check goes.
- Import a swarm from a card? Export only today ([A2A](A2A.md)).
- What should the old graph icon open, and should the app draw its own window controls? The icon is gone and the system draws the controls.

**The procedural ecosystem** ([its section 8](Procedural-Ecosystem.md)). Until answered, today's behaviour stands. Ruled 2026-12-31: the Antagonist keeps its prompt as written.
- What becomes of your own instructions to a creature? *Proposed:* keep them.
- If what you needed changed and the result did not, is it recorded apart, with no blame? *Proposed:* yes.
- Does a place open at the first line, or wait for every line still running? *Proposed:* wait.
- When has a claim fallen? *Proposed:* when everyone relying on it says so.
- May a clue change a score by itself, or only mark it doubted? *Proposed:* only mark it.
- Before the generator exists (stage 5), who sets how many lines a place gets? *Proposed:* the planner; one unless it names more.
- May lines write code? Using parts of several would need a merge. *Proposed:* not yet.
- A chat post, script or action cannot judge between lines. *Proposed:* refuse a place that feeds one directly.
- Is a line stopped by a budget or spend cap still running? *Proposed:* yes; the place waits for it.

**Built on a stated default; say so to change it**
- The only working rule sent to every role agent ahead of its own instructions is the permission rule: never make a change not requested; ask first (`SwarmInstructions.kt`).
- Memory sync: you type the passphrase each time (it is stored nowhere), keys and settings do not sync, changes merge by the import's rule, and it runs only when you press **Sync now**.
- A slotted habit takes one token or whole number per slot and at most one slot of each kind.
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

## Rulings kept here
These are recorded nowhere else in current documents. The wording is the roadmap's own record of each ruling.

- **Play publishing, 2026-12-30.** It does not wait for this repository's CI. The owner declined to change that.
- **Everything before 1.0, 2026-12-30.** What this page had after 1.0, and the procedural ecosystem, come before it: "the \"after 1.0\" items are pre-1.0 items, as is the procedural ecosystem." This replaces what the next ruling put off.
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
