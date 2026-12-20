# The Aive: Rust workspace

A Cargo workspace that will own The Aive's simulation truth and terminal
rendering, per [`docs/RUST-CENTRIC-BLUEPRINT.md`](../docs/RUST-CENTRIC-BLUEPRINT.md)
and [`docs/FULL-UI-CLI.md`](../docs/FULL-UI-CLI.md). It sits beside the older
standalone crates in `native/` (`bitcos`, `djl-tokenizer`), which are unchanged,
and is **not** part of the Gradle build.

## Crate map

| Crate | Role | `unsafe` |
|---|---|---|
| `aive-core` | Pure deterministic state: generational arena, lifecycle, `RenderSnapshot`, event ring, `DetRng`, canonical hashing. No async, network or terminal. | forbidden |
| `aive-ascii` | 3D ASCII SDF renderer; depends only on `RenderSnapshot`. | forbidden |
| `aive-runtime` | Executes `DomainEffect`s, feeds typed events back to the core. | forbidden |
| `aive-cli` | Native CLI binary (`aive-cli`). | forbidden |
| `aive-ffi` | The one boundary crate for Kotlin (UniFFI later). | allowed here only |

`aive-core` modules: `arena`, `lifecycle`, `snapshot`, `ring`, `rng`, `hash`, `sim` (pure step), `synth` (seeded `hygiene_cascade` generator), `replay` (`.aive-replay.jsonl` write, read, verify, rewind, fork). `aive-runtime` has `mcp` (stdio MCP client and its JSON-RPC, command-line and bounded line-reader pieces), `llm` (streaming decoders and failure rules), `supervisor` (cancellable, process-group, bounded-output subprocess runs), `executor` (`EffectExecutor`, `WorkerExecutor`) and `runtime_loop` (`RuntimeLoop`, the single owner of `State`); design in `docs/RUST-RUNTIME-DESIGN.md`. The other crates are compiling stubs.
`aive-core` and `aive-cli` have content (see `crates/aive-cli/README.md`); the others are compiling stubs.

## Build and test

```sh
cd rust
cargo fmt --check
cargo clippy --workspace --all-targets -- -D warnings
cargo test --workspace
```

CI runs the same three commands (`.github/workflows/rust.yml`). `rust-toolchain.toml` pins `stable` with rustfmt, clippy and the `aarch64-linux-android` target; `rust-version` is 1.97, the stable the code is tested on (the owner prefers the latest stable that Android can handle).

## Termux / Android

The pure crates build on Termux with the stock `rust` package. Notes for the
terminal renderer are in `docs/FULL-UI-CLI.md`. `cargo check --target aarch64-linux-android` passes for `aive-core`, `aive-ascii`, `aive-cli` and `aive-runtime` with no NDK (CI job `android-check`); linking for Android would need the NDK linker and is not tested.
