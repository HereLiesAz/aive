<p align="center"><img src="branding/aive_banner.png" alt="The Aive: living swarm orchestration" width="100%"></p>

# The Aive

Back when ChatGPT hit the stage, before it was something OpenAI offered themselves, curious about hacking an LLM to get it to do things it wasn't supposed to, I remember being amazed by all the pseudo-GPTs and what they were able to do. Gemini popped out shortly after, having been called Bard, and it's what I had access to. Google's Agent Development Kit wasn't even heard of back then, and this project started as a way to get LLMs to legitimately talk to themselves. And with those pseudo-GPTs in mind, the idea of chaining them together to follow a production workflow came out. 

This project was abandoned until TMux Orchestrator hit the scene, and I realized I'd missed out on bringing that idea to life. Then the ADK hit (weirdly softly) and I picked it up again, under the name Geministrator. And Google released Jules, so I assumed there wasn't much need for this idea, turning it into what became IDEaz. But I guess I'm just slow, because immediately after I restarted, all sorts of apps like IDEaz came out, so that was abandoned too. 

Come to find out, both are now entire markets of their own, with very valuable companies in both. Shoulda stuck with it. So I've begun again--no time like the present and all--first building Geministrator into The Aive, and later I'll pick up IDEaz again.

## What it is

The Aive is an AI swarm orchestration manager featuring living swarms: a 3D world of neuron creatures, one per node of real work, whose state comes from the runtime, and in which the keeper watches, is asked, and decides.

Swarm nodes may be performed by AI sources such as specialized model agents, LLMs, coordinated sub-swarm roles, by people, or by systems like GitHub Actions, test runners, and deployment jobs. Progress belongs to the task run, not to a particular kind of worker.

## What you see

One screen: a living hive of neuron creatures (see [Node creatures](docs/Node-Creatures.md)), drawn as a 3D world. There are no other screens, and no flowchart. A HUD of frosted glass floats over the world: the wordmark, a button for the camera's controls, a bell for whoever is waiting on you, the gear, and a rail of places along the bottom edge (Colony, Train, Memory, Evolve). A place is on the rail only when there is something to do in it. What the keeper decides is asked in the world as a stack of cards, beside what it is about; the selected creature has a card of its own (its state, what it measured, its role, its steps); Settings (Sources and spend caps, Tools, Repositories, This device, Other devices, Store) is behind the gear. See [The keeper's decisions](docs/Keepers-Room.md). Where the device cannot draw the world, a live hive says so in plain words.

- **The Antagonist** is a required agent beside the queen. While a swarm is live it reviews each settled step unasked, arguing that a role is not capable until its work shows otherwise. It may plead for one takeover of a role per swarm; the queen decides whether the case is hers or yours, and if it is yours it waits under the world with **Let it take over** and **No**. The takeover lasts that swarm only. It is not drawn until it starts attacking a connecting tissue. See [The Antagonist](docs/Node-Creature-Genome.md#the-antagonist).
- **Memory** is a network of spores and hyphae over the hive. Small tardigrade clerks tend it: they walk slowly up and down the strands, and fetch the spores of a creature that has just finished.

## Targets

- Android — application ID `com.hereliesaz.aive`, for both the Google Play and the GitHub-release builds.
- Desktop JVM
- Independent headless JVM (CLI and daemon)
- Web — WebAssembly (`webApp/`)

## Repository map

- `shared/` — domain, orchestration, persistence, policies, runtime projection, shared Compose UI
- `providers/` — provider adapters: `llm/` (native OpenAI, Anthropic, Gemini, and xAI adapters, OpenAI-compatible hosted providers, GitLab workspace agent)
- `androidApp/` — Android launcher
- `desktopApp/` — Desktop launcher
- `cliApp/` — independent The Aive headless engine and command-line interface (no desktop process)
- `webApp/` — browser launcher (includes `mesh-crypto.js`, the Web Crypto AES-GCM backend for `MeshCrypto` on Wasm)
- `computeRelay/` — Ktor WebSocket relay server for [distributed compute](docs/architecture/DISTRIBUTED_COMPUTE.md)
- `mcpBridge/` — the standalone MCP bridge: an external agent reads and authors through the desktop control API ([MCP](docs/MCP.md))
- `relay/` — Cloudflare Worker that forwards end-to-end-sealed frames between The Aive and its paired clients ([Remote API](docs/Remote-API.md#relay))
- `connector/` — Cloudflare Worker: a read-only remote MCP server that lets Claude read a paired device's state ([Connector](docs/Connector.md))
- `site/` — the GitHub Pages site: the intro page, the apps page (`apps/`) and `stage.sh`, which stages them with the privacy page for `deploy-pages`
- `buildSrc/` — Gradle build logic for generating and verifying brand assets
- `native/` — Rust native code: `bitcos/` (BITCOS ternary-weight runtime) and `djl-tokenizer/` (16 KB-aligned Android build of DJL's tokenizer JNI library)
- `tools/` — offline tooling: Azphalt package builder (`azp/`), BitNet benchmark, the memory, orchestration, decision and refinement training pipelines, creature-genome and puppet-rig tools, the navigation check (`navigation/`), Google Play asset generator
- `store-assets/` — Google Play listing assets and the data-safety answers
- H2G2 and its Conveyance dependencies resolve from public JitPack without package credentials. The H2G2 version is in `gradle/libs.versions.toml`; Conveyance is its transitive dependency.
- `docs/` — current product documentation and privacy policy
- `docs/azphalt-packages/` — source for the Azphalt swarm/role packages packed by `tools/azp`
- `docs/swarm-terrarium/` — terrarium node-creature design brief, character art and manifests
- `tasks/` — working notes: `consolidation-plan.md` (the world's surfaces, phase by phase), `todo.md` (what is open), `lessons.md`
- `memory_and_orchestration_layers.ipynb` — Colab/Kaggle notebook for training the memory-clerk specialist models
- `branding/` — locked source brand and icon assets

## Building

Requirements: JDK 21, the Android SDK (the project reads `local.properties` or `ANDROID_HOME`), and for the Android and desktop builds a Rust toolchain with `cargo-ndk` (Android targets `aarch64-linux-android`, `armv7-linux-androideabi`, `x86_64-linux-android`) because `native/` is compiled during the build.

~~~
./gradlew test                              # unit tests, all targets that run on the host
./gradlew :androidApp:assemblePlayDebug     # or assembleGithubDebug
./gradlew :desktopApp:run                   # desktop app
./gradlew :cliApp:installDist               # headless engine: cliApp/build/install/aive/bin/aive
npm --prefix relay test                     # relay Worker tests (Node 20+, no install step)
node tools/puppet-rig/test/rig-core.mjs     # puppet-rig editor tests
~~~

### Release signing

The sideloaded GitHub-flavor APK is built and signed by `multiplatform.yml` on every non-PR run: the `./.github/actions/android-keystore` action rebuilds and verifies the keystore from the repository's signing settings, exports `AIVE_KEYSTORE_PATH` and `AIVE_KEYSTORE_TYPE`, and the `release` job publishes the APK as `TheAive-<version>-android.apk` in the grouped GitHub release (the in-app update feed looks for that name). It also builds the signed Play bundle and uploads it, with the R8 mapping, as workflow artifacts. Publishing to Google Play tracks is done only by the central `HereLiesAz/workflows` `android-play-release` run (the repo's `android-play-release.yml` is a hand-off stub), which writes its key to `app/keystore.jks` and exports `KEYSTORE_FILE`, `KEYSTORE_PASSWORD`, `KEY_ALIAS` and `KEY_PASSWORD`. `androidApp/build.gradle.kts` signs the release build with whichever keystore it finds (`AIVE_KEYSTORE_PATH`, `KEYSTORE_FILE` or `app/keystore.jks`) and leaves it unsigned when none exists (local builds, pull requests).

### Updating H2G2

Change `conveyance-h2g2` in the `[versions]` section of `gradle/libs.versions.toml` to a release whose complete multiplatform Maven publication is available. The catalog controls the dependency version; no vendor checkout is required.

The shared `HereLiesAz/workflows` actions (version, release and CI report) are still referenced at `@main`: that repository is owner-controlled, so repinning them is the owner's call. Third-party actions are pinned to full commit SHAs with the tag in a trailing comment; Dependabot (`github-actions`) updates both.

## Documentation

Start with [`docs/README.md`](docs/README.md).

- [Every document, by subject](docs/README.md)
- [The keeper's decisions: the world and its HUD](docs/Keepers-Room.md)
- [Architecture](docs/architecture/ARCHITECTURE.md)
- [Persistence](docs/architecture/PERSISTENCE.md)
- [Distributed compute](docs/architecture/DISTRIBUTED_COMPUTE.md)
- [Versioning and grouped releases](docs/VERSIONING.md)
- [Swarm add-ons / Azphalt](docs/architecture/ADDONS.md)
- [Live runtime acceptance](docs/architecture/LIVE_RUNTIME_ACCEPTANCE.md)
- [Prompt caching](docs/architecture/PROMPT_CACHING.md)
- [Remote API (Android)](docs/Remote-API.md)
- [A2A (Agent2Agent)](docs/A2A.md)
- [MCP server (bridge and control API)](docs/MCP.md)
- [The Aive CLI](docs/CLI.md)
- [Branding](docs/BRANDING.md)
- [Privacy policy](docs/PRIVACY.md)

## License

Open source under the [Apache License, Version 2.0](LICENSE), commercial use included. Path-by-path layout: [LICENSING](LICENSING). Third-party notices: [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
