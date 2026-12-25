# The Aive documentation

The index to everything under `docs/`. Each entry is marked:

- **current**: describes what is built on `main`. Where a part is built but has no control in the world yet, or is planned, the document says so near the top.
- **design**: a target, a specification or a plan that is built in part or not yet. Read it for intent; check the code for what exists.
- **archive**: history or background kept for reference, in [`archive/`](archive). It is not maintained and may name things that are gone.

The browser build of the app (the `webApp` module and the Kotlin/Wasm target) was removed on 2026-12-20; where an older document still names it, the document is history.

Open work is in one list, [`roadmap.md`](roadmap.md). What shipped, by date, is in [`../CHANGELOG.md`](../CHANGELOG.md). Start with the [README](../README.md) for what The Aive is, and [BUILDING](BUILDING.md) for how to build it.

## Product model

The Aive is a governed workflow operating surface. A workflow is a dependency graph of work. A node is not inherently an AI agent: it can be staffed by a role, executed by a provider, run by automation, wait on a person, or represent another concrete unit of execution.

The one screen is a 3D world of living creatures, one per node, drawn from the runtime's state. It is a projection of runtime truth, not a second state machine. There are no other screens: the keeper is asked, and decides, inside the world.

## The world and what the keeper does in it

- [`Keepers-Room.md`](Keepers-Room.md) (**current**): the keeper's decisions. The HUD (wordmark, view button, mailbox), the bottom rail of places (Swarm, Train, Memory, Evolve, then Settings), the log, Asks, place panels, the creature card, Settings, the camera, and what is not built yet. Includes the HUD concept plates.
- [`Navigation-Map.md`](Navigation-Map.md) and [`nav-graph.json`](nav-graph.json) (**current**): the map of the world's surfaces, checked by `tools/navigation/check_navigation.py`.
- [`UI-Conventions.md`](UI-Conventions.md) (**current**): text size, item separation and the look of tappable controls.
- [`Vocabulary.md`](Vocabulary.md) (**current**): the words the world shows, and the terms the code and technical docs use for them.
- [`Platform-Parity.md`](Platform-Parity.md) (**current**): what each platform has and lacks.
- [`Agent-UI.md`](Agent-UI.md) (**current**): how an agent asks the keeper a question richer than text.
- [`LOCALIZATION.md`](LOCALIZATION.md) (**current**): how user-facing strings are stored, how to add a language, what is not localized.
- [`BRANDING.md`](BRANDING.md) (**current**): the brand source assets in `branding/`, the generated icons and loaders, and the HUD's glass, ink and type.
- [`references/README.md`](references/README.md) (**current**): the HUD concept images and what each shows.

## Creatures, ecology and swarms

- [`Node-Creatures.md`](Node-Creatures.md) (**current**): what a creature is, its states and its verbs.
- [`Node-Creature-Genome.md`](Node-Creature-Genome.md) (**current**): genomes, breeds, the Antagonist, what the keeper has to act with.
- [`Creature-Art-Spec.md`](Creature-Art-Spec.md) (**current**): the art specification, as built in `SpatialHiveMesh.kt`.
- [`Ecology-and-the-Swarm.md`](Ecology-and-the-Swarm.md) (**current**): the swarm as an ecology: trophic state, Echo, reserve, pruning.
- [`Swarm-OS.md`](Swarm-OS.md) (**design**): what was built of the swarm-as-operating-system design, and what was overtaken.
- [`Short-Film.md`](Short-Film.md) (**current**): the short-film swarm.
- [`When-a-Second-Agent-Helps.md`](When-a-Second-Agent-Helps.md) (**design**): when an extra agent, reviewer or gate earns its cost; written from outside research, not measurements of The Aive.
- [`swarm-terrarium/README.md`](swarm-terrarium/README.md) (**design**): the terrarium design brief and character art. [`archive/PUPPET_RIG_FORMAT.md`](archive/PUPPET_RIG_FORMAT.md) (**archive**): the rig format.

## Architecture

- [`RUST-CENTRIC-BLUEPRINT.md`](RUST-CENTRIC-BLUEPRINT.md) (**design**): the Rust-first architecture (`rust/` workspace, `aive-core` arena, `RenderSnapshot`, replay format); built in part, see [`../rust/README.md`](../rust/README.md).
- [`RUST-MEMORY-SWITCHOVER.md`](RUST-MEMORY-SWITCHOVER.md) (**design**): how the memory layer, habits and macro maker move from Kotlin to Rust: the seam, the FFI surface, who owns the bank file, the slice order, what stays Kotlin. Slices 1 (read-only recall over a bank file), 2 (recall in the app), 3 (whole-bank reads), 4 (the Rust-owned store; not the lineage and bank registry), 5 (the consolidation entry points) and 6 (the native procedure store and the observer call) are built.
- [`RUST-ENGINE-RUNLOOP.md`](RUST-ENGINE-RUNLOOP.md) (**design**): moving the workflow run loop into Rust (roadmap item 7(f)): crossings per run counted from the call sites, the Kotlin loop as it is, the target state machine (inputs, events, deltas, effects as data), data ownership, the nine slices with a Kotlin oracle parity harness, what stays Kotlin, and measurable criteria. Nothing built.
- [`FULL-UI-CLI.md`](FULL-UI-CLI.md) (**design**): `aive-ascii` edge detection and terminal notes.
- [`RUST-RUNTIME-DESIGN.md`](RUST-RUNTIME-DESIGN.md) (**design**): what the Kotlin side does for process supervision, MCP and streaming today, and the tokio task-tree design for `aive-runtime`.
- [`architecture/RUST_MEMORY_LAYER_DECISION.md`](architecture/RUST_MEMORY_LAYER_DECISION.md) (**design**): should the memory layer move to Rust? What the Rust plan says (nothing about memory), the case for and against, three options and a recommendation (staged: specify now, port the standalone process, move the app last). A decision paper for the owner; its recommendation is superseded by the cost-benefit analysis below.
- [`architecture/RUST_MEMORY_COST_BENEFIT.md`](architecture/RUST_MEMORY_COST_BENEFIT.md) (**design**): the measured cost-benefit analysis of moving the memory layer to Rust, for the LLM plugin only. What the layer is made of, what a port must reproduce to share banks with the app, four options, and a recommendation (stay in Kotlin for now; the deciding question is whether the plugin may require or bundle a Java 21 runtime). Nothing was compiled or run.
- [`architecture/REWARD_LEARNING.md`](architecture/REWARD_LEARNING.md) (**design**): how the Queen and the app are to be scored and learn from it; the open question of how far recall reaches.
- [`NATIVE-LIBRARIES.md`](NATIVE-LIBRARIES.md) (**current**): `aive-ffi`, the UniFFI boundary Kotlin calls into: what crosses (Echo advancement, the memory selection, the memory network's mesh), the build for Android (cargo-ndk, arm64-v8a and x86_64) and the desktop JVM, the committed bindings, the `-Paive.native` rule, and why there is no fallback.
- [`RUST-FLOAT-PARITY.md`](RUST-FLOAT-PARITY.md) (**current**): how far Rust's `sin`/`cos` and `substrateNoise` may sit from the JVM's (measured), and the tolerance rule the Rust-against-Kotlin parity tests follow.
- [`RUST-HYGIENE-RULES.md`](RUST-HYGIENE-RULES.md) (**current**): which Kotlin Echo, trophic and retirement rules `aive-core` ports, with file and line, and what differs.
- [`RUST-DE-JAVA.md`](RUST-DE-JAVA.md) (**current**): where the Rust ports dropped Java/Kotlin emulation (hash-map order, ...), the golden-test rule, and before/after benchmarks.
- [`architecture/ARCHITECTURE.md`](architecture/ARCHITECTURE.md) (**current**): product boundaries, modules, runtime, executors, the world, providers, delivery.
- [`architecture/PERSISTENCE.md`](architecture/PERSISTENCE.md), [`architecture/STORAGE_SCALE.md`](architecture/STORAGE_SCALE.md) (**current**): what survives restarts, where, and when to migrate.
- [`architecture/ROLE_EXECUTION_SOURCES.md`](architecture/ROLE_EXECUTION_SOURCES.md) (**current**): a role's execution source kept apart from its identity.
- [`architecture/WORKFLOW_COMPOSITION.md`](architecture/WORKFLOW_COMPOSITION.md) (**current**): roles and workflows as nested graphs.
- [`Step-Templates.md`](Step-Templates.md) (**current**): step templates and revisions.
- [`architecture/POLICY.md`](architecture/POLICY.md) (**current**): the policy decision point and its audit event.
- [`architecture/OBSERVABILITY.md`](architecture/OBSERVABILITY.md), [`architecture/PROMPT_CACHING.md`](architecture/PROMPT_CACHING.md) (**current**): tracing and prompt reuse. [`architecture/LIVE_RUNTIME_ACCEPTANCE.md`](architecture/LIVE_RUNTIME_ACCEPTANCE.md) (**current**): the end-to-end acceptance gate.
- [`architecture/ADDONS.md`](architecture/ADDONS.md) and [`Azphalt-Templates.md`](Azphalt-Templates.md) (**current**): Azphalt workflow and role packages, and the Store (Evolve) that installs them.
- [`architecture/DISTRIBUTED_COMPUTE.md`](architecture/DISTRIBUTED_COMPUTE.md) (**current**): `TaskExecutor.Distributed`, the relay, leases, `MeshCrypto`.
- [`architecture/SELF_IMPROVEMENT.md`](architecture/SELF_IMPROVEMENT.md) (**design**): improvement proposals, adopted from the Evolve dialog.
- [`architecture/COLLECTIVE_COGNITION.md`](architecture/COLLECTIVE_COGNITION.md), [`architecture/COMPOUND_INFERENCE.md`](architecture/COMPOUND_INFERENCE.md), [`architecture/GENEALOGY_GOVERNANCE.md`](architecture/GENEALOGY_GOVERNANCE.md) (**design**): collective cognition, compound inference, and the genealogy trust layer.
- [`architecture/AGENT_DIRECTORY.md`](architecture/AGENT_DIRECTORY.md) (**current**): the agent directory (engine built, no surface in the world yet).
- [`architecture/BITCOS.md`](architecture/BITCOS.md) (**design**): the ternary-weight runtime. [`architecture/BITNET_B1_58_ADOPTION_BENCHMARK.md`](architecture/BITNET_B1_58_ADOPTION_BENCHMARK.md) (**design**): its benchmark. [`Liquid-LFM3.md`](Liquid-LFM3.md) (**current**): the on-device LiteRT-LM model. [`Local-GGUF.md`](Local-GGUF.md) (**current**): running a Store GGUF model on a phone through llama.cpp.

## Memory

- [`Memory-Layer-Owner-Design.md`](Memory-Layer-Owner-Design.md) (**design**): the owner's own words on what the memory layer is. It governs: where any other memory document or code disagrees with it, that is what is wrong.
- [`architecture/MEMORY_GIT_BANKS.md`](architecture/MEMORY_GIT_BANKS.md) (**design**): the owner's proposal of 2026-12-19 for banks as encrypted commits on a separate memory branch, processed by installable workflows, with what it reuses and what is still open. Nothing built.
- [`architecture/HEADLESS_MEMORY_ENGINE.md`](architecture/HEADLESS_MEMORY_ENGINE.md) (**current**): `aive memory bank|cues|drain`, the app's own memory layer run headless over a directory of bank files (the LLM plugin's engine, first slice: no git or encryption yet). Commands, the chat line schema, the bank layout, exit codes, and the measured cost (start, memory, bank size, distribution) that feeds the Rust decision.
- [`model-research.md`](model-research.md) (**design**): research (2026-12-21) on better on-device models and methods for the memory clerks and the embedder: candidate small models, encoders per task, quantisation that loads, grammar-guided decoding, embedding alternatives, a per-stage recommendation and an offline benchmark plan. A recommendation, not a decision; nothing was changed.
- [`Memory-layer.md`](Memory-layer.md) (**current**): the memory model (banks, lineage, merge, consolidation) and the clerk model family's training and deployment contract.
- [`Memory-Web.md`](Memory-Web.md) (**current**): the memory network in the world and its note panel.
- [`Bisociation.md`](Bisociation.md) (**current**): unlinked memory pairs that share a hub, and the plan rule that makes writing steps pick one.
- [`Memory-for-agents.md`](Memory-for-agents.md) (**current**): memory for agents, what an agent sees (memory is not a tool, for hosts either).
- [`architecture/MEMORY_BANKING_AND_ATTENTION.md`](architecture/MEMORY_BANKING_AND_ATTENTION.md) (**design**, normative), [`architecture/GRIP.md`](architecture/GRIP.md), [`architecture/MEMORY_DETERMINISTIC_SEMANTICS.md`](architecture/MEMORY_DETERMINISTIC_SEMANTICS.md), [`architecture/MEMORY_LOCAL_INFERENCE.md`](architecture/MEMORY_LOCAL_INFERENCE.md), [`architecture/TEMPORAL_MEMORY_AND_PROGRAMMATIC_ASSOCIATIONS.md`](architecture/TEMPORAL_MEMORY_AND_PROGRAMMATIC_ASSOCIATIONS.md) (**design**); [`architecture/VECTOR_STORES.md`](architecture/VECTOR_STORES.md) (**current**: vector indexes are held in memory, not stored in SQLite).
- [`architecture/RECONSOLIDATION.md`](architecture/RECONSOLIDATION.md) (**design**): the owner's model of recall: remembering is part of the memory, strengthens it, and can lose specificity as an effect, not a rule. Replaces the passages that say surfacing writes nothing.
- [`architecture/BOUNDED_MEMORY.md`](architecture/BOUNDED_MEMORY.md) (**current** at the top, then the design record): what bounds the memory layer's RAM, and why no memory pass may read the whole bank.
- [`architecture/SLEEP.md`](architecture/SLEEP.md) (**design**): short-term memory while the app is open, heavy consolidation while it sleeps (a background job on a charging, idle device); the owner's proposal, not built.
- [`architecture/COMPUTE_RELAY_E2E.md`](architecture/COMPUTE_RELAY_E2E.md) (**current**): how computeRelay leases, progress and results are sealed, device pairing, and what the relay still sees.
- [`architecture/ADAPTIVE_RESOURCES.md`](architecture/ADAPTIVE_RESOURCES.md) (**design**, partly built): the app turns its heavy options down and back up by what the device needs (battery, heat, memory); the keeper's settings are the most it ever uses.
- [`architecture/SCHEDULING.md`](architecture/SCHEDULING.md) (**design**, built for the memory layer): the most urgent small unit of work runs next across every bank; whole-bank upkeep waits for a quiet queue and stops between chunks.
- Procedural memory (reflexes and habits; partly built, no world surface) (**design**): [`architecture/PROCEDURAL_MEMORY.md`](architecture/PROCEDURAL_MEMORY.md), [`architecture/PROCEDURAL_MEMORY_IMPLEMENTATION_PLAN.md`](architecture/PROCEDURAL_MEMORY_IMPLEMENTATION_PLAN.md), [`architecture/HABITS_AS_MEMORY.md`](architecture/HABITS_AS_MEMORY.md).
- [`Orchestration_layer.md`](Orchestration_layer.md) (**design**): the orchestration model family: the original training specification, then what shipped.

## Integrations and interfaces

- [`architecture/MCP_HOST.md`](architecture/MCP_HOST.md) (**current**): the MCP host and consent (Evolve › Tools). [`MCP.md`](MCP.md) (**current**): the standalone MCP bridge and control API. [`architecture/DUPLEX_MCP.md`](architecture/DUPLEX_MCP.md) (**current**): the opt-in duplex MCP peer.
- [`A2A.md`](A2A.md) (**current**): Agent2Agent support and the desktop A2A server (Settings, This device).
- [`Host-Plugins.md`](Host-Plugins.md) (**current**): skills, plugins and MCP config generated for Claude Code, Codex, Antigravity and Gemini CLI from one catalog, and why ChatGPT cannot use them yet.
- [`CLI.md`](CLI.md) (**current**): the independent headless engine. [`Local-CLI-Agents.md`](Local-CLI-Agents.md) (**current**): local CLI agents as providers. [`Web-Sessions.md`](Web-Sessions.md) (**current**): Claude, ChatGPT and Gemini through the keeper's own signed-in account.
- [`Remote-API.md`](Remote-API.md) (**current**): the Android remote API and the relay. [`Connector.md`](Connector.md) (**current**): the Claude connector (`connector/`).
- [`Repository-Services.md`](Repository-Services.md), [`Local-Git-Repository-Operations.md`](Local-Git-Repository-Operations.md), [`Entire.md`](Entire.md) (**current**): repository sources, their operations, Entire checkpoints. [`REPOSITORY_AND_COMPANY_CUSTOMIZATION.md`](REPOSITORY_AND_COMPANY_CUSTOMIZATION.md) (**design**): what remains of company customization.
- [`Chat-Bots.md`](Chat-Bots.md) (**current**): the Telegram and Discord bots. [`Scheduled-Workflows.md`](Scheduled-Workflows.md) (**current**): schedules. [`Coding-Workflows.md`](Coding-Workflows.md), [`Chunked-Prompts.md`](Chunked-Prompts.md), [`Artifact-Folders.md`](Artifact-Folders.md) (**current**).

## Security, privacy, releases

- [`THREAT_MODEL.md`](THREAT_MODEL.md) (**current**): trust boundaries, actors, invariants (numbered 1 to 17) and accepted risks. Its open items are in the roadmap.
- [`PRIVACY.md`](PRIVACY.md) and [`TERMS_OF_SERVICE.md`](TERMS_OF_SERVICE.md) (**current**): published at `/privacy/` and `/terms/` of the Pages site, generated from these files by `site/legal_pages.py` at deploy time.
- [`BUILDING.md`](BUILDING.md) (**current**): the repository map, building and testing, release signing, updating H2G2.
- [`RELEASE-CHECKLIST.md`](RELEASE-CHECKLIST.md) (**current**): the owner-only steps to ship Android 1.0 on Google Play, in order, and the open store-policy risks. The store text, Data safety, content rating and permission audit are in [`../store-assets/google-play/`](../store-assets/google-play).
- [`DEPENDENCY-AUDIT.md`](DEPENDENCY-AUDIT.md) (**current**): every Gradle-resolved version against the latest stable release, what moved, what stayed and why (including the JGit / Android API 26 evidence).
- [`CI.md`](CI.md) (**current**): run concurrency on the default branch, the informational Kotlin parity-oracle test step, installer legs.
- [`VERSIONING.md`](VERSIONING.md) (**current**): build identity, tags, grouped releases, Google Play version codes.

## Open work

- [`DEPENDENCY-AUDIT-OTHER.md`](DEPENDENCY-AUDIT-OTHER.md) (**current**): the 2026-12-19 dependency audit outside Gradle and `rust/`: actions, npm, the native crates and Python tooling, with what moved, what stayed and why.
- [`roadmap.md`](roadmap.md) (**current**): the one list of open work: the product roadmap, the working list, the 1.0 readiness plan and the security open items.

## Examples and packages

[`examples/`](examples) holds the example GitHub runner workflow for role scripts; [`azphalt-packages/`](azphalt-packages) is the source for the Azphalt packages packed by `tools/azp`.

## Archive

History and background, in [`archive/`](archive). None of it is maintained.

- [`archive/consolidation-plan.md`](archive/consolidation-plan.md): the plan that turned the app into one world with three forms (built).
- [`archive/hive-redesign.md`](archive/hive-redesign.md): the redesign checkpoints and the keeper's rulings on the world.
- [`archive/completed-work-items.md`](archive/completed-work-items.md): the closed items of the old TODO, working list and readiness plan.
- [`archive/project-history.md`](archive/project-history.md): how the project began, moved out of the README.
- [`archive/PUPPET_RIG_FORMAT.md`](archive/PUPPET_RIG_FORMAT.md): the puppet-rig file format (the editor was removed).
- [`archive/Memory-model-gap.md`](archive/Memory-model-gap.md): the audit of the memory model against the code, as of 2026-12-02.
- [`archive/Agentic Memory System Research.md`](<archive/Agentic Memory System Research.md>), [`archive/Composite Frontier Model Architectures.md`](<archive/Composite Frontier Model Architectures.md>) and [`archive/Agent Models in Collective Cognition.md`](<archive/Agent Models in Collective Cognition.md>): background research reports. They are not product specifications.

## Naming

The product name is **The Aive**. The Android application ID is `com.hereliesaz.aive` for both the Google Play and GitHub-release builds.
