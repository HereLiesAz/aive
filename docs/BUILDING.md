# Building and releasing

How to build The Aive, where things live in the repository, and how a release is signed. The commands are under [Building and testing](#building-and-testing).

## Repository map

- `shared/` — domain, orchestration, persistence, policies, runtime projection, shared Compose UI
- `providers/` — provider adapters: `llm/` (native OpenAI, Anthropic, Gemini, and xAI adapters, OpenAI-compatible hosted providers, GitLab workspace agent)
- `androidApp/` — Android launcher
- `desktopApp/` — Desktop launcher
- `cliApp/` — independent The Aive headless engine and command-line interface (no desktop process)
- `computeRelay/` — Ktor WebSocket relay server for [distributed compute](architecture/DISTRIBUTED_COMPUTE.md)
- `mcpBridge/` — the standalone MCP bridge: an external agent reads and authors through the desktop control API ([MCP](MCP.md))
- `relay/` — Cloudflare Worker that forwards end-to-end-sealed frames between The Aive and its paired clients ([Remote API](Remote-API.md#relay))
- `connector/` — Cloudflare Worker: a read-only remote MCP server that lets Claude read a paired device's state ([Connector](Connector.md))
- `site/` — the GitHub Pages site: the intro page, the apps page (`apps/`), `legal_pages.py` (builds `/privacy/` and `/terms/` from `docs/PRIVACY.md` and `docs/TERMS_OF_SERVICE.md`) and `stage.sh`, which stages them all for `deploy-pages`
- `buildSrc/` — Gradle build logic for generating and verifying brand assets
- `native/` — Rust native code: `bitcos/` (BITCOS ternary-weight runtime) and `djl-tokenizer/` (16 KB-aligned Android build of DJL's tokenizer JNI library)
- `tools/` — offline tooling: Azphalt package builder (`azp/`), BitNet benchmark, the orchestration, decision and refinement training pipelines, creature-genome tools, the navigation check (`navigation/`), Google Play asset generator
- `store-assets/` — Google Play listing assets and the data-safety answers
- H2G2 and its Conveyance dependencies resolve from public JitPack without package credentials. The H2G2 version is in `gradle/libs.versions.toml`; Conveyance is its transitive dependency.
- `docs/` — product documentation, indexed in [`README.md`](README.md), the [roadmap](roadmap.md), the privacy policy and the terms
- `docs/azphalt-packages/` — source for the Azphalt swarm/role packages packed by `tools/azp`
- `docs/swarm-terrarium/` — terrarium node-creature design brief, character art and manifests
- `tasks/` — `lessons.md`, the working agreement's lessons, and `breed-names-proposal.md`
- `orchestration_layer_epoch8.ipynb` — the Kaggle notebook that trained and exported the `orchestration-layer-epoch8` release (the desktop planner)
- `branding/` — locked source brand and icon assets

## Building and testing

Requirements: JDK 21, the Android SDK (the project reads `local.properties` or `ANDROID_HOME`), and for the Android and desktop builds a Rust toolchain with `cargo-ndk` (Android targets `aarch64-linux-android`, `armv7-linux-androideabi`, `x86_64-linux-android`) because `native/` is compiled during the build.

~~~sh
./gradlew :androidApp:assembleGithubDebug :androidApp:assemblePlayDebug   # Android APKs
./gradlew :desktopApp:run                                                 # run the desktop app
./gradlew :cliApp:installDist                                             # the `aive` command line
./gradlew :mcpBridge:installDist                                          # the MCP bridge
./gradlew :shared:desktopTest :providers:llm:desktopTest                  # multiplatform tests
./gradlew :desktopApp:test :cliApp:test :mcpBridge:test :computeRelay:test
~~~

Documentation links are checked with `python3 scripts/check_doc_links.py` (every relative link in `README.md` and `docs/**/*.md` must resolve). The Pages site's generator is tested with `python3 -m unittest discover -s site -p "test_*.py"`; `site/stage.sh OUT` stages the site locally.

## Release signing

The sideloaded GitHub-flavor APK is built and signed by `multiplatform.yml` on every non-PR run: the `./.github/actions/android-keystore` action rebuilds and verifies the keystore from the repository's signing settings, exports `AIVE_KEYSTORE_PATH` and `AIVE_KEYSTORE_TYPE`, and the `release` job publishes the APK as `TheAive-<version>-android.apk` in the grouped GitHub release (the in-app update feed looks for that name). It also builds the signed Play bundle and uploads it, with the R8 mapping, as workflow artifacts. Publishing to Google Play tracks is done only by the central `HereLiesAz/workflows` `android-play-release` run (the repo's `android-play-release.yml` is a hand-off stub), which writes its key to `app/keystore.jks` and exports `KEYSTORE_FILE`, `KEYSTORE_PASSWORD`, `KEY_ALIAS` and `KEY_PASSWORD`. `androidApp/build.gradle.kts` signs the release build with whichever keystore it finds (`AIVE_KEYSTORE_PATH`, `KEYSTORE_FILE` or `app/keystore.jks`) and leaves it unsigned when none exists (local builds, pull requests).

## Updating H2G2

Change `conveyance-h2g2` in the `[versions]` section of `gradle/libs.versions.toml` to a release whose complete multiplatform Maven publication is available. The catalog controls the dependency version; no vendor checkout is required.

The shared `HereLiesAz/workflows` actions (version, release and CI report) are still referenced at `@main`: that repository is owner-controlled, so repinning them is the owner's call. Third-party actions are pinned to full commit SHAs with the tag in a trailing comment; Dependabot (`github-actions`) updates both.
