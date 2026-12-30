# Roadmap

The one list of open work. What shipped is in [the changelog](../CHANGELOG.md). Checked against the code at `e7e43f9b` and GitHub on 2026-12-30.

Each line starts with who can move it: **Open** (can be built now), **Partly** (some is built; the line says what is left), **Owner** (needs the owner's account, secret, device or decision), **Watch** (nothing to do yet). "Owner" and "keeper" are the same person.

## 1. Needed for 1.0
1.0 is Android first, on the built-in rule-based clerks, with no distributed compute in the Google Play build (decided 2026-10-12). Everything outside this section can ship after it.

### The owner's steps, in order
The app is already in the Play Console and each release reaches the internal and alpha tracks by itself. Details: [release checklist](RELEASE-CHECKLIST.md).

Done, by the owner's word on 2026-12-30: the support address, the screenshots and listing, the Console forms, the two runs on a phone (one workflow to a verified result, one workflow install), and the themed icon.

1. **Owner.** Read the Console's listing, content rating and Data safety once more: the shop and Google Play Billing left the app on 2026-12-30. Switch off any `breed_` product there.
2. **Owner.** Read the Pre-launch report. If the Play account is a personal one made after November 2023, keep the closed-test group opted in for the required period.
3. **Owner.** Raise MAJOR to 1 in `version.properties`, then promote the release to production. No workflow does either.

### Buildable
- **Open.** Dispatch `android-live-acceptance` by hand (`.github/workflows/android-ci.yml`, an emulator with a keyless provider). The one dispatch, on 2026-12-29 (run 52518275970), stopped at a compile error that has since been fixed.
- **Open.** Update `fastlane/metadata/android/en-US/changelogs/whatsnew-en-US` (500 characters) before each release that needs its own wording. Last written 2026-12-30.

## 2. Memory
Rules for all of it are in [the owner's design](Memory-Layer-Owner-Design.md).

- **Partly.** Bank size and recall time are measured at 1, 10 and 100 sessions of made-up chat (`cargo bench -p aive-memory --bench bank_size`; [numbers](architecture/GRAPH_OF_TAGS.md)). A bank holds about 10 bytes per byte of chat at 100 sessions and 29 at one, where about 135 KB is empty tables. The real 172 KB chat has not been measured again, nor recall over several banks. Smaller pages were measured: they save 14 to 19% at one session and cost 7 to 16% more space at 100, so the page stays 4 KB.
- **Partly.** Encrypted memory banks as git commits, for the LLM plugins only ([design](architecture/MEMORY_GIT_BANKS.md)). Built for Claude Code, Codex and Gemini CLI, and not yet used in a live session. Antigravity waits: its transcript's line format is documented nowhere and it has no session-end hook. The delay each prompt adds is not measured yet; `scripts/measure-prompt-hook.py` measures it and needs a built `aive`.
- **Owner.** Consolidating those banks on GitHub needs the command line published as an archive (`:cliApp:distTar`), with its address and SHA-256 as repository variables, and the seed as a secret. One seed serves every project, so whoever can change a workflow in one of those repositories can open the memory of all of them; accept that or ask for a seed each.
- **Open, later.** Sync across devices through a private repository in the keeper's own GitHub, encrypted on the device. `MemoryBackupCrypto` and `MemoryBackupDestination` exist, with a local file as the only destination. The questions to settle first are in section 11.

## 3. World and controls
New controls need the keeper's agreement first.

- **Owner.** Account sign-in for Hugging Face and Pollinations needs each site's public client ID, given to the build as `aive.huggingfaceOAuthClientId` and `aive.pollinationsOAuthClientId`. Until then only OpenRouter offers it. The desktop has no account sign-in.
- **Open.** Surfaces that still follow only the swarm on show: the phone's remote bridge and background service, the Messages badge and questions, and the command line's `follow`. A swarm in the background that waits for you shows in past hives, the control API and chat, not in Messages.
- **Owner.** Two of the queen's suggestions still say "Keeper's room" (`strings.xml`). That place is now Settings and Evolve; choose the words.
- **Owner.** One event in the ecology ledger is not drawn: capillaries need a design from you ([ecology](Ecology-and-the-Swarm.md), "The ledger").

## 4. Providers, agents and integrations
- **Owner.** Finish the Claude connector. The Worker is deployed, but `GOOGLE_CLIENT_ID` is empty in `connector/wrangler.toml`, so nobody can sign in. Create the Google OAuth client, set the id, add `GOOGLE_CLIENT_SECRET` and `CONNECTOR_KEK` to `HereLiesAz/workflows`, then submit it to the directory ([steps](../connector/README.md)).
- **Owner.** Set the relay secret `REPORTS_OWNER_TOKEN`. Until then the reports people share cannot be read.
- **Owner.** Google sign-in in the app, on the owner's Google Cloud client. GitHub sign-in is done.
- **Owner.** Publish the Bisociation seed pack and a lexicon package to the Store, signed. The app can read both, and neither has been published.
- **Partly.** Role kits and plugins ([local agents](Local-CLI-Agents.md)). Left: the scripts and other files a plugin bundles. No kit or plugin has been loaded in a real vendor CLI, and the phone's plugin fetch has not been run on a device.
- **Owner.** ChatGPT can use the plugin through `aive-mcp --http` on a public https address of your own, with a token you set ([how](MCP.md#a-public-address-for-chatgpt)). Its sign-in was built from OpenAI's documentation and not tried against ChatGPT.
- **Owner.** Remote access in the Play build needs a foreground service declaration in the Play Console, with a video.
- **Open.** On Android, a swarm that was working when its screen was destroyed, or when Android ended the process, stands still until the app is opened or another launch arrives ([platform parity](Platform-Parity.md)).
- **Open.** The desktop app cannot start swarms with its window closed; it would have to stay in the tray. `aive serve` does this.
- **Owner.** Google Play's version has neither Remote access nor the agent server until the `specialUse` foreground service is declared in the Console.

## 5. Security
- **Partly.** Shared compute: a signed approval proves that the paired device recorded it, not that a person pressed the button. Steps that start GitHub Actions stay on the device they came from ([design](architecture/COMPUTE_RELAY_E2E.md)).
- **Owner.** Set `AIVE_RELAY_OWNER_TOKEN` where the compute relay runs, different from the pool token: it no longer starts without one. Update every device and the relay together.
- **Owner.** Put the store's real public key in the repository. Until then a device trusts the keys the store names the first time it asks.
- **Open, in the controller.** Not audited: the Play build steps in `HereLiesAz/workflows`.
- **Owner.** Protect `main`: it has no branch protection. Require `unit-tests` and `build`.
- **Owner.** Add `gradle/verification-metadata.xml`, so Gradle checks its dependencies. It is written by one Gradle run on a computer with the Android SDK: `./gradlew --write-verification-metadata sha256 :androidApp:assembleDebug :desktopApp:assemble`. A dependency that only another system or task downloads must be added from a run there, or CI refuses it.
- **Open, in the controller.** Play publishing does not wait for this repository's CI to pass.

## 6. Collective intelligence and learning
The target is in [collective cognition](architecture/COLLECTIVE_COGNITION.md). The engine parts are built; these are what is left.

- **Owner.** Train a small model on accepted and rejected steps (`tools/refinement_training`). It needs about 200 kept examples, at least 40 of them turned back, and a GPU.
- **Watch.** xAI's newer models stay out of paid peer advice until their reasoning can be capped or switched off. `grok-4.3` can be chosen.
- **Owner.** Run `aive eval --go` on real Sources ([collective evaluation](Collective-Evaluation.md)); it costs money. World models and active inference wait for the result.

## 7. Models and training
None of this blocks 1.0.

- **Owner.** Publish the eight language model packages in `docs/azphalt-packages` (Qwen3 0.6B, 1.7B, 4B and 8B and gpt-oss-20b for llama.cpp; Qwen3 0.6B, 1.7B and 4B for LiteRT-LM). `npm install && npm run build` at the root makes unsigned `build/azp/<slug>-1.0.0.azp` files; `azp-sign-release` in the workflows repository signs them once they are in a release. Until then the Store's list is empty.
- **Watch.** The memory the LiteRT-LM packages ask for (Qwen3 0.6B and 4B) is an estimate. The first run on a phone (section 10) gives the real number.
- **Owner.** Release a small specialist model. The release step is built (`package_model.py`), but no model has been trained or has passed. Prompts 12 to 18 of [the orchestration layer](Orchestration_layer.md) were never run.
- **Owner.** Keep BITCOS, or delete it? Its converter, decoder and dot product are built and ship in the app. Its fast kernels, tokenizer and model runner are not, and no model uses it ([BITCOS](architecture/BITCOS.md)). llama.cpp already has ternary formats of its own, and the app now runs GGUF models with it. *Proposed:* delete BITCOS, and publish a ternary GGUF model in the Store if one proves good.
- **Watch.** The BitNet comparison waits for BitNet models trained for the same tasks. None exist.

## 8. Rust
- **Owner.** Send MCP over HTTP through Rust (`MCP_HTTP_CARRIER` in `NativeMcpHttp.kt`)? It is built and off. It would carry MCP tokens through a cryptography library nobody has audited, trust only the root certificates it ships with, ignore a system proxy, and need a processor with AES instructions ([runtime design](RUST-RUNTIME-DESIGN.md)). One-shot model calls stay in Kotlin.
- **Watch.** UTF-16 rules that exist only to match live Kotlin go when that Kotlin goes; none can go yet ([list](RUST-DE-JAVA.md)).
- **Watch.** The embedder's two reference files come from the app's Kotlin now. Drop this line when `RustFixtureTest` has passed on `main`.
- **Watch.** The speed of the Rust run loop on a phone is not measured. It needs a phone (section 10).

## 9. Platforms
Desktop reaches 1.0 after Android.

- **Owner.** An Apple Developer ID to sign and notarize the .dmg, and a certificate to sign the .msi. The signing steps in CI follow.
- **Watch.** After 1.0, drop `includeAllModules = true` in `desktopApp/build.gradle.kts`; it makes the installers larger.

## 10. Built but never tried for real
Each needs one real run. Write the result in the changelog and delete the line.

**On a phone**
- A hive of ten or more creatures: is the force-close gone, and do the lighter creatures and water look right?
- "Run on this device" for a Store model, on a phone and on a computer ([local GGUF](Local-GGUF.md)).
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
- Should banks outside every project (imported chats, role lessons, conversations with no run) reach other prompts? They reach only their own lineage.
- May the unused files of the `memory-layer-epoch8` release be deleted? All 54 files are still published.
- Habits ([list](architecture/HABITS_AS_MEMORY.md), section 10): is an operation named by its server's id or name; how strength, fading and overrides weigh; how many flags are shown; must a model have been offered a habit; do habits cross projects.
- For sync: where the passphrase comes from (never the GitHub token, never the repository), whether keys sync, and how two devices' changes merge.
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
- What counts as a stalled handoff? The card now appears after three round trips of notes between two specialists while neither finishes a task or settles the matter ([Memory Web](Memory-Web.md)). Three is a guess.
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
