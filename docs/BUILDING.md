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
- `rust/` — the Rust workspace: `aive-core`, `aive-memory`, `aive-rules`, `aive-runtime`, `aive-ascii`, `aive-cli`, and `aive-ffi`, the library the Kotlin code calls ([Native libraries](NATIVE-LIBRARIES.md), [`../rust/README.md`](../rust/README.md))
- `relay/` — Cloudflare Worker that forwards end-to-end-sealed frames between The Aive and its paired clients ([Remote API](Remote-API.md#relay))
- `connector/` — Cloudflare Worker: a read-only remote MCP server that lets Claude read a paired device's state ([Connector](Connector.md))
- `plugins/` — plugins that connect other agent programs to The Aive ([`../plugins/README.md`](../plugins/README.md))
- `browser-extension/` — hands your own browser's sign-in for one chat site to the desktop app ([Web sessions](Web-Sessions.md))
- `site/` — the GitHub Pages site: the intro page, the apps page (`apps/`), `legal_pages.py` (builds `/privacy/` and `/terms/` from `docs/PRIVACY.md` and `docs/TERMS_OF_SERVICE.md`) and `stage.sh`, which stages them all for `deploy-pages`
- `buildSrc/` — Gradle build logic for brand assets and the native Rust libraries
- `native/` — Rust native code: `bitcos/` (BITCOS ternary-weight runtime) and `djl-tokenizer/` (16 KB-aligned Android build of DJL's tokenizer JNI library)
- `tools/` — offline tooling: Azphalt package builder (`azp/`), BitNet benchmark, the orchestration, decision, refinement and app-integration training pipelines, specialist optimization, the memory lexicon builder, optics render, host plugin tooling (`hosts/`), the navigation check (`navigation/`), Google Play asset generator
- `scripts/` — the documentation link check, the FFI binding generator and other repository scripts
- `fastlane/` — the "What's new" text for Google Play
- `store-assets/` — Google Play listing assets and the data-safety answers
- `docs/` — product documentation, indexed in [`README.md`](README.md), the [roadmap](roadmap.md), the privacy policy and the terms
- `docs/azphalt-packages/` — source for the Azphalt swarm/role packages packed by `tools/azp`
- `tasks/` — working notes and lessons
- `orchestration_layer_epoch8.ipynb` — the Kaggle notebook that trained and exported the `orchestration-layer-epoch8` release (the desktop planner, which is switched off)
- `aive_orchestration_specialists.ipynb`, `aive_refinement_levels.ipynb`: training notebooks written by `tools/orchestration_training` and `tools/refinement_training`
- `branding/` — locked source brand and icon assets

## Building and testing

Requirements: JDK 21, the Android SDK (the project reads `local.properties` or `ANDROID_HOME`), and a Rust toolchain, because the build compiles `native/` and `rust/crates/aive-ffi`. Android builds also need `cargo-ndk` and the targets `aarch64-linux-android` and `x86_64-linux-android`. Desktop builds and the desktop tests use the host's `cargo`.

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

H2G2 and Conveyance resolve from public JitPack without credentials. Change `conveyance-h2g2` in the `[versions]` section of `gradle/libs.versions.toml` to a release whose complete multiplatform Maven publication is available. The catalog controls the dependency version; no vendor checkout is required.

What is pinned or held back, and why, is in [DEPENDENCIES](DEPENDENCIES.md).
