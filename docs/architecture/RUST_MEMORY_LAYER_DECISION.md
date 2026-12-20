# Should the memory layer move to Rust?

Status: **decision paper**, written 2026-12-20 for the owner. Nothing here is built. It reads what the Rust plan says, sets that against what the memory layer is now and what it is about to become (a plugin for LLM hosts, with banks committed to git), and recommends. The owner decides.

## What the Rust plan says

Read in full: [`RUST-CENTRIC-BLUEPRINT.md`](../RUST-CENTRIC-BLUEPRINT.md), [`RUST-RUNTIME-DESIGN.md`](../RUST-RUNTIME-DESIGN.md), [`FULL-UI-CLI.md`](../FULL-UI-CLI.md) and the layout of `rust/`.

- **The idea.** Invert ownership: Rust owns state, invariants, scheduling and terminal rendering; Kotlin owns platform lifecycle and UI composition (Blueprint section 1).
- **What it names.** Swarm graph, trust and culling (`aive-core`); the 3D ASCII renderer and CLI (`aive-ascii`, `aive-cli`); the MCP bridge, tool subprocesses and LLM streaming (`aive-runtime`); a UniFFI boundary to Kotlin (`aive-ffi`). Android and desktop UI stay thin Kotlin.
- **Migration order (section 6).** 1) core, renderer and CLI on a synthetic swarm; 2) hygiene, trust and culling rules; 3) MCP bridge and tool supervision; 4) UniFFI and thin Kotlin consumers.
- **The memory layer is in none of it.** It is not in the ownership table, not in the crate list and not in the migration order. It is neither assigned to Rust nor kept in Kotlin. The runtime design says Kotlin "remains the behavior of record".
- **Where it stands.** Five crates, about 14,500 lines of Rust (core, ascii, cli, runtime with LLM streaming in four wire formats, ffi). The memory layer is about 26,000 lines of Kotlin in 114 files, plus about 15,000 lines of tests.
- **Rules the plan sets that bear on this.** Pure state machines with deterministic replay (no hash-map iteration order); `forbid(unsafe_code)`; no C++ in the core; rustls with a pure-Rust provider so no C compiler is needed (`rustls-graviola`, pinned); native binaries that start without a JVM, including under Termux.

## What changed since the plan was written

The owner's design makes the memory layer a separate process, reached by a plugin that does two things: send a finished chat in, and receive supplied cues out. Banks are committed to a memory branch in git, clerks run in a workflow, and the on-device part is "minimal and efficient". That is a different shape from an in-app Kotlin controller, and it is the shape the Rust plan was made for.

## For moving it

1. **No JVM to install.** A plugin for Claude Code, Codex, Gemini CLI and Antigravity runs on the user's machine. A native binary needs nothing else. A JVM engine means asking every user to install a Java runtime.
2. **The workflow.** A CI job that decrypts, processes, encrypts and commits should start in milliseconds and use little memory, not warm a JVM on every commit.
3. **RAM is the stated concern.** The Kotlin layer's hazards are whole-bank reads, merged lineages and duplicated caches. A new process can be built with keyed reads and one cache per bank from the start.
4. **Determinism.** The programmatic clerks are deterministic by design, which is the property the Rust plan builds on.
5. **Git without the Android API trap.** The app's JGit is pinned at 5.13.5 because newer versions call APIs above minSdk 26. Rust has pure-Rust git (gitoxide).
6. **Termux and Android.** A native `aarch64` binary already has a plan.

## Against moving it

1. **Size and drift.** 26,000 lines and 15,000 lines of tests is a large port, and two implementations that disagree is exactly the problem the owner keeps correcting. Every rule decided on 2026-12-19 and 2026-12-20 is written down and tested in Kotlin; a Rust copy must be proven equal, not trusted.
2. **Parts that do not port cleanly.** The contrast step's lexicon (WordNet, about 19 MB of heap), MiniLM embeddings (the usual Rust route, ONNX Runtime, is C++, against "no C++ in the core"; a pure-Rust runtime is unverified here), and SQLite (a C library, against the plan's no-C-compiler choice of TLS provider).
3. **The app is Kotlin.** The session observer, the cue pipeline, the attention gate and the Settings panels are wired into app events. Either the app calls the Rust layer through `aive-ffi` (not yet used by the app), or two layers exist for a while.
4. **Unplanned scope.** The blueprint has no memory crate, no schema and no parity plan; none of the five crates would host it.
5. **Unverified in the app.** `aive-ffi` is not yet consumed by the Android or desktop app, and the Windows path has never run.

## Options

| Option | What it means | Cost | Risk |
|---|---|---|---|
| A. Kotlin only | The plugin ships a headless JVM engine and the workflow runs it | Lowest now | A Java requirement for every user; slow, heavy CI; a second headless engine to maintain |
| B. Port everything now | A full Rust `aive-memory`; the app switches through `aive-ffi` | Highest | Drift during the port; blocks the plugin on a large rewrite |
| C. Staged (recommended) | Specify now, port the standalone process, keep the app on Kotlin until the two agree | Medium, spread out | Two implementations for a time, held equal by shared fixtures |

## Recommendation: C, in this order

1. **Now, in Kotlin.** Finish the behavior (in flight) and write the language-neutral contract: the bank and rememory-bank encodings, the git branch layout, the encryption and key scheme, the commit cursor and the conduit's two calls. Publish them with test vectors. This is needed for the plugin whatever the language is, and it is the spec a Rust version is checked against.
2. **Then, a new crate `aive-memory`** that implements the new design directly: read and write banks in that format, the programmatic clerks, the weighted fold, search by the hereditary index, encryption and git. It does not translate the Kotlin controller. The plugin and the workflow run this binary.
3. **Parity.** Both implementations run the same fixtures: banked chats in, the same memories and the same cues out. A difference is a bug in one of them.
4. **Last, the app.** When parity holds, the app calls the Rust layer through `aive-ffi` and the Kotlin controller is retired, one piece at a time, only after what replaces it works.

Format choice is open and matters: SQLite files (what Kotlin uses) make Rust depend on a C library; segment files of immutable records suit git and need no C. That choice belongs to the contract in step 1.

## Revisit this if

- the Rust runtime does not reach the app (`aive-ffi` unused) in a reasonable time: then A is the pragmatic plugin path;
- no pure-Rust route for embeddings works: clerks run programmatically (the default) and embeddings stay optional;
- the contract in step 1 turns out to be too large to keep two implementations equal.

## What this paper did not settle

- The cost in time of the port; there is no basis here for an estimate.
- Whether the embedding model can run without C++.
- Whether the owner wants the app to move to the Rust layer at all, or only the plugin and the workflow.
