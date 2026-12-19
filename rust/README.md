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

`aive-core` modules: `arena`, `lifecycle`, `snapshot`, `ring`, `rng`, `hash`, `sim` (pure step), `synth` (seeded `hygiene_cascade` generator), `replay` (`.aive-replay.jsonl` write, read, verify, rewind, fork). `aive-runtime` has `supervisor` (cancellable, process-group, bounded-output subprocess runs), `executor` (`EffectExecutor`, `WorkerExecutor`) and `runtime_loop` (`RuntimeLoop`, the single owner of `State`); design in `docs/RUST-RUNTIME-DESIGN.md`. The other crates are compiling stubs.

## Build and test

```sh
cd rust
cargo fmt --check
cargo clippy --workspace --all-targets -- -D warnings
cargo test --workspace
```

CI runs the same three commands (`.github/workflows/rust.yml`). `rust-version` is 1.85: `cargo build --workspace` is checked on 1.85, but the tests need 1.88 (dev-only `proptest`).

## Termux / Android

The pure crates build on Termux with the stock `rust` package. Notes for the
terminal renderer are in `docs/FULL-UI-CLI.md`. Cross-compiling to
`aarch64-linux-android` is not wired yet (see the TODO in the workflow).
