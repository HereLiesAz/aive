# The Rust workspace: ownership, rules and the ASCII engine

**Status: current.** The rules that govern `rust/`: who owns what, which crate may depend on which, and what keeps the simulation deterministic. The crate map is in [`../rust/README.md`](../rust/README.md); the boundary with Kotlin is in [`NATIVE-LIBRARIES.md`](NATIVE-LIBRARIES.md).

## 1. Who owns what

Rust owns state, invariants and scheduling. Kotlin owns platform lifecycle and UI composition. There is no C++ in the stack.

| Subsystem | Owner | Why |
|---|---|---|
| Live workflow run, memory layer, habits, the world's frame and meshes | Rust (`aive-core`, `aive-memory`), reached through `aive-ffi` | One implementation on Android and desktop |
| Swarm simulation: graph, trust, culling | Rust (`aive-core`), shown by `aive-cli` | Generational ids remove dangling references; replay is exact |
| Terminal rendering | Rust (`aive-ascii`, `aive-cli`) | No JVM start-up, no garbage-collection pauses |
| Subprocesses, local MCP servers, model streams | Rust (`aive-runtime`), in part: see [`RUST-RUNTIME-DESIGN.md`](RUST-RUNTIME-DESIGN.md) | Structured cancellation; no leaked child processes |
| Android and desktop UI | Kotlin | Lifecycle, permissions, accessibility, Compose |

The app does not run on the swarm simulation. Its live swarm is `aive_core::live`, and its runs are `aive_core::workflow::run`.

## 2. Dependency rules

1. `aive-core` has no async, network or terminal dependency. A simulation step is a pure transition: state and inputs in, state and `DomainEffect`s out.
2. `aive-runtime` carries out `DomainEffect`s and feeds typed events back. No background task changes graph state itself.
3. `aive-ascii` depends only on `aive-core`'s read-only `RenderSnapshot`. It never touches tokio, HTTP, stdin or stdout, so a frame can be tested as text.
4. `aive-cli` links its crates in-process and has nothing to do with `aive-ffi`.
5. `aive-ffi` is the only crate that makes boundary glue, through UniFFI.
6. No crate has `unsafe` of its own. `aive-memory` and `aive-rules` do not yet declare `#![forbid(unsafe_code)]`; the others do.

## 3. `aive-core` invariants

- **Generational ids.** Nodes and filaments live in flat arenas. When a pruned node's slot is reused its generation goes up, so an old `NodeId` fails its lookup instead of reaching an unrelated node. The drop is logged.
- **One door for lifecycle changes.** `Spawning`, `Active`, `Flagged { reason }`, `Culling { progress }`, `Pruned`. Every change goes through one transition function that can refuse. A pruned node never becomes active again.
- **Bounded history.** Commands, flags and transitions go into a fixed-capacity ring.
- **One immutable frame.** `RenderSnapshot` is a structure of arrays published at the end of each tick. Derived values are in it; nothing reads the state behind it.

### Replay

A replay (`.aive-replay.jsonl`) is one header line, one line per tick and a checkpoint every 40 ticks.

- Record inputs, never derived state.
- No unseeded random numbers and no hash-map iteration anywhere in `aive-core` or the generator. `DetRng` is SplitMix64; arenas are walked in slot order.
- Every tick carries a hash of the state, with `-0.0` read as `+0.0`. Verifying a replay names the first tick that differs.
- A checkpoint holds the whole state, so a replay can be rewound and forked. The fork's header names its parent's tick and hash.

`hygiene_cascade` is the one scenario: 240 ticks at 20 a second.

| Ticks | Phase |
|---|---|
| 0 to 60 | a root and six buds |
| 60 to 115 | nodes 2, 3 and 4 form a closed loop, trust falls, and they are flagged |
| 115 to 165 | an immunity wave spreads from them |
| 165 to 220 | they are culled and pruned |
| 220 to 240 | a slot is reused, and an input for its old generation is dropped |

## 4. The ASCII engine (`aive-ascii`)

A signed distance field suits an organism that buds, fuses and decays, and keeps silhouettes clean at 80 by 24 characters, where triangle meshes do not.

| Element | Shape | Drawn as |
|---|---|---|
| Node | a sphere, joined to its neighbours by a smooth minimum | the ramp ` .,:;i1tfLCG08@`, by diffuse, specular and rim light |
| Filament | a tapered capsule with a travelling pulse | `/`, `\`, `\|`, `-`, by its slope on screen, so a thin strand stays unbroken |
| Immunity wave | a thin expanding shell | `*`, `+`, `:` |
| Culling | noise taken off the radius | Bayer 4x4 dithering, so a node dissolves instead of popping out |

Rules that keep a frame's time flat:

- The grid is cut into tiles of 8 by 4 cells. A cell is tested only against what its tile lists, and an empty tile is not marched.
- At most 96 nodes and 160 filaments are drawn; older idle nodes become spores.
- A ray takes at most 28 steps by default. A normal costs four field evaluations, not six.
- Rows are independent, so they may be marched in parallel with the same result.
- Only changed cells are written, one cursor jump per run of them, in one buffer flushed once a frame.

How an edge becomes a character is in [`FULL-UI-CLI.md`](FULL-UI-CLI.md). The modules are in [`../rust/crates/aive-ascii/README.md`](../rust/crates/aive-ascii/README.md).
