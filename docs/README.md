# The Aive documentation

These documents describe the current product on `main`. They are not a migration diary and not a record of earlier Geministrator-era experiments. Where a document describes something that is built but has no control in the world yet, or something planned, it says so near the top.

## Product model

The Aive is a governed workflow operating surface. A workflow is a dependency graph of work. A node is not inherently an AI agent: it can be staffed by a role, executed by a provider, run by automation, wait on a person, or represent another concrete unit of execution.

The one screen is a 3D world of living creatures, one per node, drawn from the runtime's state. It is a projection of runtime truth, not a second state machine. There are no other screens: the keeper is asked, and decides, inside the world.

## The world and what the keeper does in it

- [`Keepers-Room.md`](Keepers-Room.md): the keeper's decisions. The HUD, the bottom rail of places, the log, Asks, place panels, the creature card, Settings, the camera and its controls, and what is not built yet. Includes the HUD concept plates.
- [`Navigation-Map.md`](Navigation-Map.md) and [`nav-graph.json`](nav-graph.json): the map of the world's surfaces, checked by `tools/navigation/check_navigation.py`.
- [`Vocabulary.md`](Vocabulary.md): the words the world shows, and the terms the code and technical docs use for them.
- [`Platform-Parity.md`](Platform-Parity.md): what each platform has and lacks.
- [`Agent-UI.md`](Agent-UI.md): how an agent asks the keeper a question richer than text.
- [`LOCALIZATION.md`](LOCALIZATION.md): how user-facing strings are stored, how to add a language, what is not localized.
- [`BRANDING.md`](BRANDING.md): the brand source assets in `branding/`, the generated icons and loaders, and the HUD's glass, ink and type.
- [`references/README.md`](references/README.md): the HUD concept images and what each shows.

## Creatures, ecology and swarms

- [`Node-Creatures.md`](Node-Creatures.md): what a creature is, its states and its verbs.
- [`Node-Creature-Genome.md`](Node-Creature-Genome.md): genomes, breeds, the Antagonist, what the keeper has to act with.
- [`Creature-Art-Spec.md`](Creature-Art-Spec.md): the art specification, as built in `SpatialHiveMesh.kt`.
- [`Ecology-and-the-Swarm.md`](Ecology-and-the-Swarm.md): the colony as an ecology: trophic state, Echo, reserve, pruning.
- [`Swarm-OS.md`](Swarm-OS.md): what was built of the swarm-as-operating-system design, and what was overtaken.
- [`Short-Film.md`](Short-Film.md): the short-film swarm.
- [`swarm-terrarium/README.md`](swarm-terrarium/README.md): the terrarium design brief and character art; [`architecture/PUPPET_RIG_FORMAT.md`](architecture/PUPPET_RIG_FORMAT.md): the rig format.

## Architecture

- [`architecture/ARCHITECTURE.md`](architecture/ARCHITECTURE.md): product boundaries, modules, runtime, executors, the world, providers, delivery.
- [`architecture/PERSISTENCE.md`](architecture/PERSISTENCE.md), [`architecture/STORAGE_SCALE.md`](architecture/STORAGE_SCALE.md): what survives restarts, where, and when to migrate.
- [`architecture/ROLE_EXECUTION_SOURCES.md`](architecture/ROLE_EXECUTION_SOURCES.md): a role's execution source kept apart from its identity.
- [`architecture/WORKFLOW_COMPOSITION.md`](architecture/WORKFLOW_COMPOSITION.md): roles and workflows as nested graphs.
- [`Step-Templates.md`](Step-Templates.md): step templates and revisions.
- [`architecture/POLICY.md`](architecture/POLICY.md): the policy decision point and its audit event.
- [`architecture/OBSERVABILITY.md`](architecture/OBSERVABILITY.md), [`architecture/PROMPT_CACHING.md`](architecture/PROMPT_CACHING.md), [`architecture/LIVE_RUNTIME_ACCEPTANCE.md`](architecture/LIVE_RUNTIME_ACCEPTANCE.md): tracing, prompt reuse, the end-to-end acceptance gate.
- [`architecture/ADDONS.md`](architecture/ADDONS.md) and [`Azphalt-Templates.md`](Azphalt-Templates.md): Azphalt workflow and role packages (the store's panel is planned).
- [`architecture/DISTRIBUTED_COMPUTE.md`](architecture/DISTRIBUTED_COMPUTE.md): `TaskExecutor.Distributed`, the relay, leases, `MeshCrypto`.
- [`architecture/SELF_IMPROVEMENT.md`](architecture/SELF_IMPROVEMENT.md): improvement proposals; only the queen's suggestion path is live.
- [`architecture/COLLECTIVE_COGNITION.md`](architecture/COLLECTIVE_COGNITION.md), [`architecture/COMPOUND_INFERENCE.md`](architecture/COMPOUND_INFERENCE.md), [`architecture/GENEALOGY_GOVERNANCE.md`](architecture/GENEALOGY_GOVERNANCE.md): collective cognition, compound inference, and the genealogy trust layer.
- [`architecture/AGENT_DIRECTORY.md`](architecture/AGENT_DIRECTORY.md): the agent directory (no surface in the world yet).
- [`architecture/BITCOS.md`](architecture/BITCOS.md), [`architecture/BITNET_B1_58_ADOPTION_BENCHMARK.md`](architecture/BITNET_B1_58_ADOPTION_BENCHMARK.md), [`Liquid-LFM3.md`](Liquid-LFM3.md): ternary-weight runtime, its benchmark, and the on-device LiteRT-LM model. [`Local-GGUF.md`](Local-GGUF.md): running a Store GGUF model on a phone through llama.cpp.

## Memory

- [`Memory-layer.md`](Memory-layer.md): the memory model (banks, lineage, merge, consolidation) and the clerk model family's training and deployment contract.
- [`Memory-Web.md`](Memory-Web.md): the memory network in the world and its note panel.
- [`Bisociation.md`](Bisociation.md): unlinked memory pairs that share a hub, and the plan rule that makes writing steps pick one.
- [`Memory-for-agents.md`](Memory-for-agents.md), [`Memory-model-gap.md`](Memory-model-gap.md): memory for agents, and the audit of the model against the code.
- [`architecture/MEMORY_BANKING_AND_ATTENTION.md`](architecture/MEMORY_BANKING_AND_ATTENTION.md) (normative), [`architecture/GRIP.md`](architecture/GRIP.md), [`architecture/MEMORY_DETERMINISTIC_SEMANTICS.md`](architecture/MEMORY_DETERMINISTIC_SEMANTICS.md), [`architecture/MEMORY_LOCAL_INFERENCE.md`](architecture/MEMORY_LOCAL_INFERENCE.md), [`architecture/TEMPORAL_MEMORY_AND_PROGRAMMATIC_ASSOCIATIONS.md`](architecture/TEMPORAL_MEMORY_AND_PROGRAMMATIC_ASSOCIATIONS.md), [`architecture/VECTOR_STORES.md`](architecture/VECTOR_STORES.md).
- Procedural memory (reflexes and habits; partly built, no world surface): [`architecture/PROCEDURAL_MEMORY.md`](architecture/PROCEDURAL_MEMORY.md), [`architecture/PROCEDURAL_MEMORY_IMPLEMENTATION_PLAN.md`](architecture/PROCEDURAL_MEMORY_IMPLEMENTATION_PLAN.md), [`architecture/HABITS_AS_MEMORY.md`](architecture/HABITS_AS_MEMORY.md).
- [`Orchestration_layer.md`](Orchestration_layer.md): the orchestration model family and its status.

## Integrations and interfaces

- [`architecture/MCP_HOST.md`](architecture/MCP_HOST.md): the MCP host and consent (Settings, Tools). [`MCP.md`](MCP.md): the standalone MCP bridge and control API. [`architecture/DUPLEX_MCP.md`](architecture/DUPLEX_MCP.md): the opt-in duplex MCP peer.
- [`A2A.md`](A2A.md): Agent2Agent support and the desktop A2A server (Settings, This device).
- [`CLI.md`](CLI.md): the independent headless engine. [`Local-CLI-Agents.md`](Local-CLI-Agents.md): local CLI agents as providers. [`Web-Sessions.md`](Web-Sessions.md): Claude, ChatGPT and Gemini through the keeper's own signed-in account.
- [`Remote-API.md`](Remote-API.md): the Android remote API and the relay. [`Connector.md`](Connector.md): the Claude connector (`connector/`).
- [`Repository-Services.md`](Repository-Services.md), [`Local-Git-Repository-Operations.md`](Local-Git-Repository-Operations.md), [`Entire.md`](Entire.md), [`REPOSITORY_AND_COMPANY_CUSTOMIZATION.md`](REPOSITORY_AND_COMPANY_CUSTOMIZATION.md): repository sources, their operations, Entire checkpoints, and what remains of company customization.
- [`Chat-Bots.md`](Chat-Bots.md): the Telegram and Discord bots. [`Scheduled-Workflows.md`](Scheduled-Workflows.md): schedules. [`Coding-Workflows.md`](Coding-Workflows.md), [`Chunked-Prompts.md`](Chunked-Prompts.md), [`Artifact-Folders.md`](Artifact-Folders.md).

## Security, privacy, releases

- [`THREAT_MODEL.md`](THREAT_MODEL.md): trust boundaries, actors, invariants and open items.
- [`PRIVACY.md`](PRIVACY.md) and [`TERMS_OF_SERVICE.md`](TERMS_OF_SERVICE.md).
- [`VERSIONING.md`](VERSIONING.md): build identity, tags, grouped releases, Google Play version codes.

## Research background

[`Agentic Memory System Research.md`](Agentic%20Memory%20System%20Research.md), [`Composite Frontier Model Architectures.md`](Composite%20Frontier%20Model%20Architectures.md) and [`Agent Models in Collective Cognition.md`](Agent%20Models%20in%20Collective%20Cognition.md) are background reports. They are not product specifications.

## Examples and packages

[`examples/`](examples) holds the example GitHub runner workflow for role scripts; [`azphalt-packages/`](azphalt-packages) is the source for the Azphalt packages packed by `tools/azp`.

## Naming

The product name is **The Aive**. The Android application ID is `com.hereliesaz.aive` for both the Google Play and GitHub-release builds.
