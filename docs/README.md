# The Aive documentation

The index to everything under `docs/`. Each entry is marked:

- **current**: describes what is built on `main`. Where a part is built but has no control in the world yet, or is planned, the document says so near the top.
- **design**: a target, a specification or a plan that is built in part or not yet. Read it for intent; check the code for what exists.

There is no archive folder. A plan that was carried out, a report or an old note is deleted, and stays in git history.

Open work is in one list, [`roadmap.md`](roadmap.md). What shipped, by date, is in [`../CHANGELOG.md`](../CHANGELOG.md). Start with the [README](../README.md) for what The Aive is, and [BUILDING](BUILDING.md) for how to build it.

## Product model

The Aive is a governed workflow operating surface. A workflow is a dependency graph of work. A node is not inherently an AI agent: it can be staffed by a role, executed by a provider, run by automation, wait on a person, or represent another concrete unit of execution.

The one screen is a 3D world of living creatures, one per node, drawn from the runtime's state. It is a projection of runtime truth, not a second state machine. There are no other screens: the keeper is asked, and decides, inside the world.

## The world and what the keeper does in it

- [`Keepers-Room.md`](Keepers-Room.md) (**current**): the keeper's decisions. The HUD (wordmark, view button, mailbox), the bottom rail of places (Swarm, Train, Memory, Evolve, then Settings), the log, Asks, place panels, the creature card, Settings, the camera, and what is not built yet. Includes the HUD concept plates.
- [`Navigation-Map.md`](Navigation-Map.md) and [`nav-graph.json`](nav-graph.json) (**current**): the map of the world's surfaces, checked by `tools/navigation/check_navigation.py`.
- [`UI-Conventions.md`](UI-Conventions.md) (**current**): text size, item separation, dialog and panel widths, and the look of tappable controls.
- [`Vocabulary.md`](Vocabulary.md) (**current**): the words the world shows, and the terms the code and technical docs use for them.
- [`Platform-Parity.md`](Platform-Parity.md) (**current**): what each platform has and lacks.
- [`Agent-UI.md`](Agent-UI.md) (**current**): how an agent asks the keeper a question richer than text.
- [`LOCALIZATION.md`](LOCALIZATION.md) (**current**): how user-facing strings are stored, how to add a language, what is not localized.
- [`BRANDING.md`](BRANDING.md) (**current**): the brand source assets in `branding/`, the generated icons and loaders, and the HUD's glass, ink and type.
- [`references/README.md`](references/README.md) (**current**): the HUD concept images and what each shows.

## Creatures, ecology and swarms

- [`Node-Creatures.md`](Node-Creatures.md) (**current**): what a creature is, its states and its verbs.
- [`Node-Creature-Genome.md`](Node-Creature-Genome.md) (**current**): genomes, birth, the Antagonist, what the keeper has to act with.
- [`Creature-Art-Spec.md`](Creature-Art-Spec.md) (**current**): the art specification, as built in `rust/crates/aive-core/src/mesh` and drawn by `SpatialHiveMesh.kt`.
- [`Ecology-and-the-Swarm.md`](Ecology-and-the-Swarm.md) (**current**): the swarm as an ecology: Resonance, Echo, pruning.
- [`Procedural-Ecosystem.md`](Procedural-Ecosystem.md) (**design**): what The Aive is for, and the blueprint for a hive that learns in generated conditions: scores that stay open because the work goes on, agents that play no parts and engage by argument, an ecology that only arranges them, places reached by several lines, and the changes the code needs. Parts are built, each marked where it is described; evolution and the return are built in part.
- [`Short-Film.md`](Short-Film.md) (**current**): the short-film swarm.
- [`When-a-Second-Agent-Helps.md`](When-a-Second-Agent-Helps.md) (**design**): when an extra agent, reviewer or gate earns its cost; written from outside research, not measurements of The Aive.
- [`Collective-Evaluation.md`](Collective-Evaluation.md) (**current**): `aive eval`, the same tasks done by separate models, with one deciding, and together, at equal budgets; how to run it and read the result. Not yet run on live models.

## Architecture

- [`RUST-CENTRIC-BLUEPRINT.md`](RUST-CENTRIC-BLUEPRINT.md) (**current**): the rules of the `rust/` workspace: who owns what, which crate may depend on which, and what keeps the simulation deterministic. The crate map is in [`../rust/README.md`](../rust/README.md).
- [`RUST-ENGINE-RUNLOOP.md`](RUST-ENGINE-RUNLOOP.md) (**current**): the run machine: one Rust state machine per live run decides, and Kotlin carries it out.
- [`FULL-UI-CLI.md`](FULL-UI-CLI.md) (**current**): how `aive-cli` picks its characters, and its rules for terminals and Termux.
- [`RUST-RUNTIME-DESIGN.md`](RUST-RUNTIME-DESIGN.md) (**current**): `aive-runtime`: processes, MCP servers and model streams, and which of them the app uses.
- [`architecture/REWARD_LEARNING.md`](architecture/REWARD_LEARNING.md) (**current**): how the Queen and the app are scored and learn from it, and what is missing.
- [`NATIVE-LIBRARIES.md`](NATIVE-LIBRARIES.md) (**current**): `aive-ffi`, the boundary between Kotlin and Rust: what crosses it, the build, the committed bindings, and why there is no fallback.
- [`RUST-FLOAT-PARITY.md`](RUST-FLOAT-PARITY.md) (**current**): how far Rust's `sin`/`cos` and `substrateNoise` may sit from the JVM's (measured), and the tolerance rule the parity tests follow.
- [`RUST-HYGIENE-RULES.md`](RUST-HYGIENE-RULES.md) (**current**): the Echo, Resonance and retirement rules `aive-core` holds.
- [`RUST-DE-JAVA.md`](RUST-DE-JAVA.md) (**current**): the rule for changing a frozen fixture, and what still imitates the JVM.
- [`architecture/ARCHITECTURE.md`](architecture/ARCHITECTURE.md) (**current**): product boundaries, modules, runtime, executors, the world, providers, delivery.
- [`architecture/PERSISTENCE.md`](architecture/PERSISTENCE.md) (**current**): what survives restarts, where, and why it is SQL.
- [`architecture/ROLE_EXECUTION_SOURCES.md`](architecture/ROLE_EXECUTION_SOURCES.md) (**current**): a role's execution source kept apart from its identity.
- [`architecture/WORKFLOW_COMPOSITION.md`](architecture/WORKFLOW_COMPOSITION.md) (**current**): roles and workflows as nested graphs.
- [`Step-Templates.md`](Step-Templates.md) (**current**): step templates and revisions.
- [`architecture/POLICY.md`](architecture/POLICY.md) (**current**): the policy decision point and its audit event.
- [`architecture/OBSERVABILITY.md`](architecture/OBSERVABILITY.md), [`architecture/PROMPT_CACHING.md`](architecture/PROMPT_CACHING.md) (**current**): tracing and prompt reuse. [`architecture/LIVE_RUNTIME_ACCEPTANCE.md`](architecture/LIVE_RUNTIME_ACCEPTANCE.md) (**current**): the end-to-end acceptance gate.
- [`architecture/ADDONS.md`](architecture/ADDONS.md) and [`Azphalt-Templates.md`](Azphalt-Templates.md) (**current**): Azphalt workflow and role packages, and the Store (Evolve) that installs them.
- [`architecture/DISTRIBUTED_COMPUTE.md`](architecture/DISTRIBUTED_COMPUTE.md) (**current**): `TaskExecutor.Distributed`, the relay, leases, `MeshCrypto`.
- [`architecture/SELF_IMPROVEMENT.md`](architecture/SELF_IMPROVEMENT.md) (**current**): improvement proposals, adopted from the Evolve dialog.
- [`architecture/COLLECTIVE_COGNITION.md`](architecture/COLLECTIVE_COGNITION.md), [`architecture/COMPOUND_INFERENCE.md`](architecture/COMPOUND_INFERENCE.md), [`architecture/GENEALOGY_GOVERNANCE.md`](architecture/GENEALOGY_GOVERNANCE.md) (**design**, partly built; each says which parts run): collective cognition, compound inference, and the genealogy trust layer.
- [`architecture/AGENT_DIRECTORY.md`](architecture/AGENT_DIRECTORY.md) (**current**): the agent directory, in Evolve › Remote agents.
- [`architecture/BITCOS.md`](architecture/BITCOS.md) (**current**, experimental): the ternary-weight runtime. [`Liquid-LFM3.md`](Liquid-LFM3.md) (**current**): the on-device LiteRT-LM models, LFM3 and Qwen3. [`Local-GGUF.md`](Local-GGUF.md) (**current**): running a Store GGUF model on a phone or a computer through llama.cpp.

## Memory

- [`Memory-Layer-Owner-Design.md`](Memory-Layer-Owner-Design.md) (**design**): the owner's own words on what the memory layer is. It governs: where any other memory document or code disagrees with it, that is what is wrong.
- [`architecture/MEMORY_GIT_BANKS.md`](architecture/MEMORY_GIT_BANKS.md) (**current**): the LLM plugin's memory as encrypted commits on a separate branch: the owner's design, what is built and what is still open.
- [`architecture/HEADLESS_MEMORY_ENGINE.md`](architecture/HEADLESS_MEMORY_ENGINE.md) (**current**): `aive memory bank|cues|drain`, the app's own memory layer run without a screen over a directory of bank files.
- [`Memory-layer.md`](Memory-layer.md) (**current**): the memory model (banks, lineage, merge, consolidation) and the clerks.
- [`Memory-Web.md`](Memory-Web.md) (**current**): the memory network in the world and its note panel.
- [`Bisociation.md`](Bisociation.md) (**current**): unlinked memory pairs that share a hub, and the plan rule that makes writing steps pick one.
- [`Memory-for-agents.md`](Memory-for-agents.md) (**current**): memory for agents, what an agent sees (memory is not a tool, for hosts either).
- [`architecture/GRAPH_OF_TAGS.md`](architecture/GRAPH_OF_TAGS.md) (**current**): what memory is linked by: each tag once, linked to the tags nearest it in meaning, and the memories that hold it.
- [`architecture/MEMORY_BANKING_AND_ATTENTION.md`](architecture/MEMORY_BANKING_AND_ATTENTION.md), [`architecture/GRIP.md`](architecture/GRIP.md), [`architecture/MEMORY_DETERMINISTIC_SEMANTICS.md`](architecture/MEMORY_DETERMINISTIC_SEMANTICS.md), [`architecture/MEMORY_LOCAL_INFERENCE.md`](architecture/MEMORY_LOCAL_INFERENCE.md), [`architecture/VECTOR_STORES.md`](architecture/VECTOR_STORES.md) (**current**): banking and attention, grip, the word rules, the one memory model, and where vectors are kept.
- [`architecture/RECONSOLIDATION.md`](architecture/RECONSOLIDATION.md) (**current**): the owner's model of recall: remembering is part of the memory, strengthens it, and can lose specificity as an effect, not a rule.
- [`architecture/BOUNDED_MEMORY.md`](architecture/BOUNDED_MEMORY.md) (**current**): what bounds the memory layer's RAM, and why no memory pass may read the whole bank.
- [`architecture/SLEEP.md`](architecture/SLEEP.md) (**current**): short-term memory while the app is open, heavy consolidation while it sleeps.
- [`architecture/COMPUTE_RELAY_E2E.md`](architecture/COMPUTE_RELAY_E2E.md) (**current**): how computeRelay leases, progress and results are sealed, device pairing, and what the relay still sees.
- [`architecture/ADAPTIVE_RESOURCES.md`](architecture/ADAPTIVE_RESOURCES.md) (**current**): the app turns its heavy options down and back up by what the device needs (battery, heat, memory); the keeper's settings are the most it ever uses.
- [`architecture/SCHEDULING.md`](architecture/SCHEDULING.md) (**current**): the most urgent small unit of work runs next across every bank; whole-bank upkeep waits for a quiet queue and stops between chunks.
- [`architecture/PROCEDURAL_MEMORY.md`](architecture/PROCEDURAL_MEMORY.md), [`architecture/HABITS_AS_MEMORY.md`](architecture/HABITS_AS_MEMORY.md) (**current**): habits: how they form, when they replay, and [which steps wait for an approval](architecture/HABITS_AS_MEMORY.md#approval-of-a-proposed-or-replayed-step).
- [`passive-memory-tag-audit.md`](passive-memory-tag-audit.md) (**current**): every agent turn that reaches a model, and whether it carries memory tags. `PassiveMemoryCallSiteScanTest` checks the same call sites in the source.
- [`Orchestration_layer.md`](Orchestration_layer.md) (**current**): how the app decides what context a step gets, who does it, whether it is finished, and how a plan is made and changed.

## Integrations and interfaces

- [`architecture/MCP_HOST.md`](architecture/MCP_HOST.md) (**current**): the MCP host, consent, and [secrets](architecture/MCP_HOST.md#secrets) (Evolve › Tools). [`MCP.md`](MCP.md) (**current**): the standalone MCP bridge and control API. [`architecture/DUPLEX_MCP.md`](architecture/DUPLEX_MCP.md) (**current**): the opt-in duplex MCP peer.
- [`A2A.md`](A2A.md) (**current**): Agent2Agent support and the A2A server of the desktop app and the Android GitHub build (Settings, This device) and of `aive serve`.
- [`Host-Plugins.md`](Host-Plugins.md) (**current**): skills, plugins and MCP config generated for Claude Code, Codex, Antigravity and Gemini CLI from one catalog, and why ChatGPT cannot use them yet.
- [`CLI.md`](CLI.md) (**current**): the independent headless engine. [`Local-CLI-Agents.md`](Local-CLI-Agents.md) (**current**): local CLI agents as providers. [`Commands.md`](Commands.md) (**current**): how an agent runs a command, and what you are asked. [`Web-Sessions.md`](Web-Sessions.md) (**current**): Claude, ChatGPT and Gemini through the keeper's own signed-in account.
- [`Remote-API.md`](Remote-API.md) (**current**): the Android remote API, and the relay (Android and `aive serve`). [`Connector.md`](Connector.md) (**current**): the Claude connector (`connector/`).
- [`Repository-Services.md`](Repository-Services.md), [`Local-Git-Repository-Operations.md`](Local-Git-Repository-Operations.md), [`Entire.md`](Entire.md) (**current**): repository sources, their operations, Entire checkpoints.
- [`Chat-Bots.md`](Chat-Bots.md) (**current**): the Telegram and Discord bots. [`Scheduled-Workflows.md`](Scheduled-Workflows.md) (**current**): schedules. [`Coding-Workflows.md`](Coding-Workflows.md), [`Chunked-Prompts.md`](Chunked-Prompts.md), [`Artifact-Folders.md`](Artifact-Folders.md) (**current**). [`Private-Repository.md`](Private-Repository.md) (**current**): what goes to your private GitHub repository, and memory sync through it. [`Google-Drive.md`](Google-Drive.md) (**current**): Google sign-in, backups and memory sync through your Drive, and what to set up in Google Cloud.

## Security, privacy, releases

- [`THREAT_MODEL.md`](THREAT_MODEL.md) (**current**): trust boundaries, actors, invariants (numbered 1 to 17) and accepted risks. Its open items are in the roadmap.
- [`PRIVACY.md`](PRIVACY.md) and [`TERMS_OF_SERVICE.md`](TERMS_OF_SERVICE.md) (**current**): published at `/privacy/` and `/terms/` of the Pages site, generated from these files by `site/legal_pages.py` at deploy time.
- [`BUILDING.md`](BUILDING.md) (**current**): the repository map, building and testing, release signing, updating H2G2.
- [`RELEASE-CHECKLIST.md`](RELEASE-CHECKLIST.md) (**current**): the owner-only steps to ship Android 1.0 on Google Play, in order, and the open store-policy risks. The store text, Data safety, content rating and permission audit are in [`../store-assets/google-play/`](../store-assets/google-play).
- [`DEPENDENCIES.md`](DEPENDENCIES.md) (**current**): what is pinned or held back, and why.
- [`CI.md`](CI.md) (**current**): run concurrency on the default branch, installer legs.
- [`VERSIONING.md`](VERSIONING.md) (**current**): build identity, tags, grouped releases, Google Play version codes.

## Open work

- [`roadmap.md`](roadmap.md) (**current**): the one list of open work, with the owner's open decisions and rulings.

## Examples and packages

[`examples/`](examples) holds the example GitHub runner workflow for role scripts; [`azphalt-packages/`](azphalt-packages) is the source for the Azphalt packages packed by `tools/azp`.

## Naming

The product name is **The Aive**. The Android application ID is `com.hereliesaz.aive` for both the Google Play and GitHub-release builds.
