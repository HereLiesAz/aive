# The Aive: Rust workspace

A Cargo workspace that will own The Aive's simulation truth and terminal
rendering, per [`docs/RUST-CENTRIC-BLUEPRINT.md`](../docs/RUST-CENTRIC-BLUEPRINT.md)
and [`docs/FULL-UI-CLI.md`](../docs/FULL-UI-CLI.md). It sits beside the older
standalone crates in `native/` (`bitcos`, `djl-tokenizer`), which are unchanged,
and is **not** part of the Gradle build, except `aive-ffi`, which `shared` and `androidApp` build for Kotlin (`docs/NATIVE-LIBRARIES.md`).

## Crate map

| Crate | Role | `unsafe` |
|---|---|---|
| `aive-core` | Pure deterministic state: generational arena, lifecycle, `RenderSnapshot`, event ring, `DetRng`, canonical hashing. No async, network or terminal. | forbidden |
| `aive-ascii` | 3D ASCII SDF renderer; depends only on `RenderSnapshot`. | forbidden |
| `aive-runtime` | Executes `DomainEffect`s, feeds typed events back to the core. | forbidden |
| `aive-cli` | Native CLI binary (`aive-cli`). | forbidden |
| `aive-memory` | The memory layer: bank format and store, recall, consolidation (`consolidate`: contrast, claim signature, condensation clusters, bridge fold, size-budget fold, salience, contrast step and variant register, the action fold with its `kotlinx.serialization` JSON element, the summary, category and condensation clerks with their work packet types, sectioning, the Sectioner and Salience clerks, the technical lexicon, MinHash and tag similarity, the text analyzer with the noun, verb and phrase clerks, the association linker, recollection linking, the semantic associator, the HNSW graph index, the hashing embedder, the MiniLM embedder (`ModelTextEmbedder`, the install layout and pooling; the ONNX Runtime session behind the `minilm` feature), the summarizer chain and the pair summaries (written at recall when recall is given a summarizer), the rewrite-shrink commit guard, the bank adapter), habits and macros, and the workflow observers that turn a run into habit receipts (`habits::observers`, reading `aive_core::workflow` statuses). Each pass is tested against the Kotlin one (a Java transcription, the real JSON library, or the real Kotlin jar wrote the fixtures); the Kotlin code and its tests stay the oracle. Not in the Gradle build. | forbidden |
| `aive-ffi` | The one boundary crate for Kotlin: UniFFI proc-macros, `cdylib` + `rlib`; exports Echo advancement, the world's memory selection, the memory network's mesh, the failure classifier (the first call into `aive-runtime`), read-only bank recall, the native procedure store and the habit observers' event call (`habits.rs`) and an ABI version (`docs/NATIVE-LIBRARIES.md`). | forbidden in its own code; UniFFI's generated glue carries the `unsafe` |

`aive-core` modules: `arena`, `kotlin_random` (Kotlin's `Random(seed)`), `lifecycle`, `memory_draw` (which memory spores and links the world draws), `mesh` (vertex format, tube and speck primitives, the memory network's mycelium built from them, the near biosphere's layout, the deep water's cells and the bokeh (`substrate`) and the tissue cords (`cords`); parity rule in `docs/RUST-FLOAT-PARITY.md`), `snapshot`, `ring`, `rng`, `hash`, `workflow` (the workflow engine's pure kernel; `graph` is `WorkflowGraphValidator` and `readiness` is the dependency half of `WorkflowRunFactory.refreshReadiness`, `status` is `deriveWorkflowStatus`, `downstream` is `downstreamOf`, `cancel` is `cancelledRunView`, `backoff` is `retryBackoffMillis`, `chain` is `EventChain.fold` (the one `aive-core` module with a dependency beyond serde: `sha2`); each tested against a Java transcription of the Kotlin rule), `sim` (pure step), `synth` (seeded `hygiene_cascade` generator), `replay` (`.aive-replay.jsonl` write, read, verify, rewind, fork). `aive-runtime` has `mcp` (stdio MCP client and its JSON-RPC, command-line and bounded line-reader pieces), `llm` (streaming decoders and failure rules), `supervisor` (cancellable, process-group, bounded-output subprocess runs), `executor` (`EffectExecutor`, `WorkerExecutor`) and `runtime_loop` (`RuntimeLoop`, the single owner of `State`); design in `docs/RUST-RUNTIME-DESIGN.md`. `aive-ffi` has real exports (`advance_echo_balances`, `drawn_memory_indices`, `build_mycelium_mesh`, `build_mycelium_mesh_between`, `validate_workflow_graph`, `settle_task_readiness`, `derive_workflow_status`, `tasks_downstream_of`, `cancelled_task_flags`, `retry_backoff_millis`, `fold_event_chain`) and is the only crate Gradle builds; the rest of `rust/` is still not part of the Gradle build.
`aive-core` modules: `arena`, `kotlin_random` (Kotlin's `Random(seed)`), `lifecycle`, `memory_draw` (which memory spores and links the world draws), `frame` (the world's render frame: Kotlin `SpatialHiveScene.renderFrame`), `mesh` (vertex format, tube and speck primitives, the memory network's mycelium built from them, and the near biosphere's layout, the deep water's cells and the bokeh (`substrate`); parity rule in `docs/RUST-FLOAT-PARITY.md`), `snapshot`, `ring`, `rng`, `hash`, `workflow` (the workflow engine's pure kernel; `graph` is `WorkflowGraphValidator` and `readiness` is the dependency half of `WorkflowRunFactory.refreshReadiness`, `status` is `deriveWorkflowStatus`, `downstream` is `downstreamOf`, `cancel` is `cancelledRunView`, `backoff` is `retryBackoffMillis`, `chain` is `EventChain.fold` (the one `aive-core` module with a dependency beyond serde: `sha2`); each tested against a Java transcription of the Kotlin rule), `sim` (pure step), `synth` (seeded `hygiene_cascade` generator), `replay` (`.aive-replay.jsonl` write, read, verify, rewind, fork). `aive-runtime` has `mcp` (stdio MCP client and its JSON-RPC, command-line and bounded line-reader pieces), `llm` (streaming decoders and failure rules), `supervisor` (cancellable, process-group, bounded-output subprocess runs), `executor` (`EffectExecutor`, `WorkerExecutor`) and `runtime_loop` (`RuntimeLoop`, the single owner of `State`); design in `docs/RUST-RUNTIME-DESIGN.md`. `aive-ffi` has real exports (`advance_echo_balances`, `drawn_memory_indices`, `build_render_frame`, `build_mycelium_mesh`, `build_mycelium_mesh_between`, `validate_workflow_graph`, `settle_task_readiness`, `derive_workflow_status`, `tasks_downstream_of`, `cancelled_task_flags`, `retry_backoff_millis`, `fold_event_chain`) and is the only crate Gradle builds; the rest of `rust/` is still not part of the Gradle build.

## Build and test

```sh
cd rust
cargo fmt --check
cargo clippy --workspace --all-targets -- -D warnings
cargo test --workspace
```

CI runs the same three commands plus a check that the committed Kotlin bindings of `aive-ffi` are current (`scripts/generate-ffi-bindings.sh --check`) and a `cargo ndk` link of it (`.github/workflows/rust.yml`). `rust-toolchain.toml` pins `stable` with rustfmt, clippy and the `aarch64-linux-android` and `x86_64-linux-android` targets; `rust-version` is 1.97, the stable the code is tested on (the owner prefers the latest stable that Android can handle).

## Termux / Android

The pure crates build on Termux with the stock `rust` package. Notes for the
terminal renderer are in `docs/FULL-UI-CLI.md`. `cargo check --target aarch64-linux-android` passes for `aive-core`, `aive-ascii`, `aive-cli` and `aive-runtime` with no NDK (CI job `android-check`); linking for Android would need the NDK linker and is not tested.
