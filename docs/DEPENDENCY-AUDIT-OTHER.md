# Dependency audit: everything outside Gradle and `rust/` (2026-12-19)

Standing rule: the latest **stable** version of every library, module, dependency and toolchain that Android can handle (as with Kotlin). Never alpha, beta, RC or nightly unless nothing stable exists. For Rust crates "can handle" means the crate still builds for the app's Android targets (pure Rust or a C build the NDK handles, rustls not openssl). The Gradle dependencies and the `rust/` workspace are audited elsewhere.

Latest versions were read on 2026-12-19: GitHub releases and tags for actions, npm and crates.io registries, PyPI, and nodejs.org for LTS lines.

## GitHub Actions (`.github/workflows`, `.github/actions`)

Pinning style is unchanged: a full commit SHA with a version comment wherever the repository already pinned a SHA. The tag-pinned uses (`checkout@v4`, `rust-cache@v2`, `android-emulator-runner@v2`) are now SHA pins, the style of every other action here.

| Item | Current | Latest stable | Decision | Reason |
| --- | --- | --- | --- | --- |
| actions/checkout | v7.0.1 (SHA); `rust.yml` was `@v4` | v7.0.1 | Moved `rust.yml` v4 to the v7.0.1 SHA | Same pin as every other workflow. |
| actions/upload-artifact | v7.0.2 | v7.0.2 | Stays | Already latest. |
| actions/download-artifact | v8 (SHA is v8.0.2) | v8.0.2 | Stays; comment unchanged | The SHA is the latest release. |
| actions/setup-java | v6.3.0 | v6.3.0 | Stays | Already latest. |
| actions/setup-node | v7.2.0 | v7.2.0 | Stays | Already latest. |
| actions/github-script | v9 (SHA is v9.0.0) | v9.0.0 | Stays | Already latest. |
| actions/upload-pages-artifact | v5 (older SHA) | v5.0.1 | Moved to v5.0.1 SHA | A patch release was out. |
| actions/deploy-pages | v5 (SHA is v5.0.1) | v5.0.1 | Stays | Already latest. |
| actions/configure-pages | v6 (SHA is v6.0.0) | v6.0.0 | Stays | Already latest. |
| gradle/actions (setup-gradle, dependency-submission) | v6 (SHA is v6.5.0) | v6.5.0 | Stays; comment now says v6.5.0 | The SHA is the latest release. |
| taiki-e/install-action | v2 (older SHA) | v2.91.5 | Moved to v2.91.5 SHA | Newer release. |
| reactivecircus/android-emulator-runner | `@v2` tag | v2.38.0 | Pinned to the v2.38.0 commit | The file's own note asked for a SHA pin on the next dependency pass. |
| Swatinem/rust-cache | `@v2` tag | v2.9.3 | Pinned to the v2.9.3 commit | Same. |
| dtolnay/rust-toolchain | `@stable` / SHA of `v1`; `toolchain: stable` in every workflow | stable | Stays | The toolchain input is `stable` everywhere. |
| HereLiesAz/workflows (`@main`) | `@main` | not versioned | Stays | The owner's own reusable actions; they have no releases. |
| Runner images | `ubuntu-latest`, `windows-latest`, `macos-latest` | the same labels | Stays | The `-latest` labels follow the newest image. |
| Node in `connector-tests` | 22 | 26 (LTS since 2026-10) | Moved to 26 | Connector and relay tests pass on Node 24 and 26 here (below). |
| JDK in the Gradle jobs | 21 | 25 (LTS) | Stays | Not checked: it changes the Gradle, AGP and Kotlin toolchain, which another audit owns and which could not be built here. |
| Android emulator API level | 34 | not audited | Stays | Gradle side; not touched. |

## npm

| Package | Current | Latest stable | Decision | Reason |
| --- | --- | --- | --- | --- |
| `@azphalt/azp` (root, `package.json`) | ^0.1.0, locked 0.1.1 | 0.7.0 | Moved to ^0.5.0 (locked 0.5.0) | 0.7.0 refuses all 78 package manifests (a stricter manifest schema: `kind: workflow` and `role` may not declare entry, capabilities, assets and similar blocks), so `npm run build` builds none. 0.6.0 is not on the registry. 0.5.0 builds all 78 and the `.azp` files are byte-identical to the 0.1.1 output. Moving to 0.7.0 means rewriting the manifests and checking the app's Kotlin verifier against the new format. |
| `@sqlite.org/sqlite-wasm` (`shared/memory-worker`) | 3.53.4-build1 | 3.55.0-build1 | Moved to 3.55.0-build1 | In Node the module loads and `oo1.DB` exec and bind behave the same as 3.53.4; OPFS (what the worker really uses) cannot run in Node. |
| `connector`, `relay` | no dependencies | | Nothing to move | Their tests pass on Node 22.23.5, 24.24.0 and 26.15.1. |

## Cargo (`native/`, built for Android through `cargo ndk` in `androidApp/build.gradle.kts`)

| Crate | Current | Latest stable | Decision | Reason |
| --- | --- | --- | --- | --- |
| `jni` | 0.22.4 | 0.22.5 | Moved (both crates) | Patch release; tests and builds pass. |
| `serde`, `serde_json` and all transitive crates | locked | newest compatible | `cargo update` in both crates | Lockfiles only. |
| `tokenizers` (djl-tokenizer) | 0.23.2 | 1.0.0 | Stays | 1.0.0 is a redesign: 30 compile errors in `src/lib.rs` (`tk::tokenizer`, `InputSequence`, `with_padding`, `with_truncation`, `encode_char_offsets`, `Tokenizer::from_file` and more are gone or private). The crate mirrors DJL's JNI contract and has no tests, so a port could not be checked here. This is open work. |
| Rust edition | 2021 | 2024 | Stays | 2024 makes `#[no_mangle]` an `unsafe` attribute and the JNI exports use it; changing the exported symbols cannot be checked without a device. Open work. |
| `rust/` workspace | | | Not touched, except `aive-ffi` | Another change owns it; it is now covered by Dependabot. `aive-ffi` added `uniffi` 0.33.0, the latest stable on crates.io (read 2026-12-20), and its lockfile entries; its CI uses `cargo-ndk` 4.1.2 through the pinned `taiki-e/install-action`. |

## Python and other tooling

| Item | Current | Latest stable | Decision | Reason |
| --- | --- | --- | --- | --- |
| `dspy` (`tools/specialist_optimization/requirements.txt`) | `dspy==3.3.1\n` (a literal backslash-n, so pip could not read it) | 3.5.1 | Moved to `dspy==3.5.1` on its own line | `test_pipeline.py` passes on 3.5.1 (5 tests). |
| `pyrightconfig.json` | no versions | | Nothing to move | |
| Notebook `%pip install` lines (`tools/*/make_notebook.py`) | `transformers<4.58`, `peft>=0.13`, and so on | | Stays | The ceilings are deliberate for the Kaggle/Colab training runs, which need a GPU and were not run here. Open work. |

## What ran

- Every workflow and action YAML parses (`python3 -I` with PyYAML).
- Root: `npm ci`, `npm run build` (78 of 78), `npm test` (verified 78 of 78), on 0.1.1, 0.2.0 to 0.5.0 and 0.7.0.
- `node --test` in `connector` (51 pass) and `relay` (17 pass) on Node 22, 24 and 26; `tools/azp/verify.mjs` on 24 and 26.
- `native/bitcos`: `cargo test` (7 pass), `cargo build --release`, `cargo check --target aarch64-linux-android` (passes, no NDK linker needed).
- `native/djl-tokenizer`: `cargo test` (0 tests), `cargo build` and `cargo build --release` on the host.
- `pytest tools/specialist_optimization` on dspy 3.5.1 (5 pass).

## Not verified

- `cargo check --target aarch64-linux-android` for djl-tokenizer: it needs the NDK's clang for `onig_sys`, so it cannot run here (the same before this change). The `cargo ndk` build runs in the Gradle build, which was not run.
- The sqlite-wasm bump in a browser (OPFS), and the Gradle wasm bundle that picks it up.
- The workflows themselves (they run on GitHub): the new SHAs were read from each repository's tags, not exercised. Node 26 in `connector-tests` is only run locally.
