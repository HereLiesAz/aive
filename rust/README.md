# The Aive: Rust workspace

The Cargo workspace that holds what The Aive's Kotlin app calls for its runs, memory and world, and the terminal
client. The rules it follows are in [`docs/RUST-CENTRIC-BLUEPRINT.md`](../docs/RUST-CENTRIC-BLUEPRINT.md). Gradle builds
one crate of it, `aive-ffi`, for `shared` and `androidApp` ([`docs/NATIVE-LIBRARIES.md`](../docs/NATIVE-LIBRARIES.md)).
The standalone crates in `native/` (`bitcos`, `djl-tokenizer`) are not part of it.

## Crate map

| Crate | Role | `unsafe` |
|---|---|---|
| `aive-core` | Pure and deterministic. The run machine (`workflow`), the live world's state, light and meshes, and the swarm simulation. No async, network or terminal. | forbidden |
| `aive-memory` | The memory layer: bank, recall, consolidation, habits and macros, the [graph of tags](../docs/architecture/GRAPH_OF_TAGS.md). See [its README](crates/aive-memory/README.md). | forbidden |
| `aive-queen` | The queen's decisions, prompts and reply parsers: one operation per call, JSON in and JSON out. Being filled ([RUST-ENGINE-RUNLOOP](../docs/RUST-ENGINE-RUNLOOP.md)). | forbidden |
| `aive-rules` | The pure rules for provider failures, pacing, generation, reasoning and prompt-injection scanning. No dependencies. | forbidden |
| `aive-runtime` | Subprocesses, MCP (client and server) and model streams on tokio. See [`docs/RUST-RUNTIME-DESIGN.md`](../docs/RUST-RUNTIME-DESIGN.md). | forbidden |
| `aive-ffi` | The one boundary crate for Kotlin (UniFFI, `cdylib` and `rlib`). | forbidden; UniFFI's generated glue carries it |
| `aive-ascii` | The ASCII renderer. Depends only on `RenderSnapshot`. | forbidden |
| `aive-cli` | The terminal client for the simulation, and `aive-cli mcp`, which serves the app to an MCP client. | forbidden |

`aive-core` modules:

- **Runs:** `workflow` (`run` is the run machine, [`docs/RUST-ENGINE-RUNLOOP.md`](../docs/RUST-ENGINE-RUNLOOP.md); beside it the graph validator, readiness, status, failure, backoff, cancelling, the journal's hash chain and the timeline).
- **The world:** `frame` (what is drawn), `live` (the per-frame state), `signals` (what a run's records say to the light), `lights`, `memory_draw` (which memories are drawn), `mesh` (bodies, mycelium, cords, biosphere; [`docs/RUST-FLOAT-PARITY.md`](../docs/RUST-FLOAT-PARITY.md)), `kotlin_random` (Kotlin's `Random(seed)`).
- **The Antagonists:** `antagonist` (how many, when they look, who may put a case for a takeover, what one brings).
- **The simulation:** `arena`, `lifecycle`, `hygiene` ([`docs/RUST-HYGIENE-RULES.md`](../docs/RUST-HYGIENE-RULES.md)), `sim`, `synth`, `replay`, `snapshot`, `ring`, `rng`, `hash`.

Where a crate replaced Kotlin, the `jvm_*_parity` tests hold the JVM's answers as frozen fixtures. The rule for changing one is in [`docs/RUST-DE-JAVA.md`](../docs/RUST-DE-JAVA.md).

## Build and test

~~~sh
cd rust
cargo fmt --check
cargo clippy --workspace --all-targets -- -D warnings
cargo test --workspace
~~~

The central Rust workflow (`.github/workflows/rust.yml` hands off to it) runs the same three commands, checks that the committed Kotlin bindings of `aive-ffi` are current (`scripts/generate-ffi-bindings.sh --check`) and links it with `cargo ndk`. `rust-toolchain.toml` pins `stable` with rustfmt, clippy and the `aarch64-linux-android` and `x86_64-linux-android` targets; `rust-version` is 1.97.

## Termux / Android

The pure crates build on Termux with the stock `rust` package. Notes for the
terminal renderer are in [`docs/FULL-UI-CLI.md`](../docs/FULL-UI-CLI.md). `cargo check --target aarch64-linux-android` passes for `aive-core`, `aive-ascii`, `aive-cli` and `aive-runtime` with no NDK. Only `aive-ffi` is linked for Android, by `cargo ndk`.
