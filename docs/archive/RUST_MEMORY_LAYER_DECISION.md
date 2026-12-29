# Should the memory layer move to Rust?

> **Archive.** The first paper on moving the memory layer to Rust. The owner ruled for Rust, for the app too (2026-12-20). Kept as history; it is not maintained and names much that is gone.

Status: **decision paper**, written 2026-12-20 for the owner; its recommendation is **superseded** by the owner's ruling (below) and by [`RUST_MEMORY_COST_BENEFIT.md`](RUST_MEMORY_COST_BENEFIT.md), which recommends staying in Kotlin for now. The facts in this paper stand; the options table and the recommendation are kept as history. Nothing here is built. **Scope (the owner, 2026-12-20): this concerns the LLM plugin's engine only.** Git-committed banks and the workflow are for the plugin; the app keeps its own in-process Kotlin memory layer and is not divorced from it to become a client of the plugin. The app may take up anything here only if it truly benefits the app. The app and the plugin should be able to use each other's results (a shared bank format), nothing more. It reads what the Rust plan says, sets that against what the memory layer is now and what it is about to become (a plugin for LLM hosts, with banks committed to git), and recommends. The owner decides.

## Decision (the owner, 2026-12-20)

"Headless JVM first, built from the app's code, since it shouldn't need much to get that. Then we'll look at the cost benefit analysis of moving the memory layer to rust. Since not everything is moving to rust anyway, it's acceptable to find things are better with the memory layer in kotlin. But I want that cost-benefit analysis for deciding that."

So:

1. **Now:** build the headless JVM memory engine from the app's own code ([`HEADLESS_MEMORY_ENGINE.md`](../architecture/HEADLESS_MEMORY_ENGINE.md), in progress). It is option A below, and it is the plugin's engine.
2. **Then:** a cost-benefit analysis of moving the memory layer to Rust, written from what step 1 measures (cold start, peak memory, time to bank and drain a chat, size of the distributable, the JVM version a user would need), not from estimates. It weighs those numbers against the cost of a port: the size of the layer, the parts that do not port cleanly (embeddings, SQLite, the contrast lexicon) and two implementations to keep equal.
3. **The outcome is open.** Staying in Kotlin is an acceptable result: not everything is moving to Rust. Rust is chosen only if the analysis shows the memory layer is better there.

The recommendation further down is superseded by this decision: A first, then the analysis, then, only if the analysis supports it, C.

## What the Rust plan says

Read in full: [`RUST-CENTRIC-BLUEPRINT.md`](../RUST-CENTRIC-BLUEPRINT.md), [`RUST-RUNTIME-DESIGN.md`](../RUST-RUNTIME-DESIGN.md), [`FULL-UI-CLI.md`](../FULL-UI-CLI.md) and the layout of `rust/`.

- **The idea.** Invert ownership: Rust owns state, invariants, scheduling and terminal rendering; Kotlin owns platform lifecycle and UI composition (Blueprint section 1).
- **What it names.** Swarm graph, trust and culling (`aive-core`); the 3D ASCII renderer and CLI (`aive-ascii`, `aive-cli`); the MCP bridge, tool subprocesses and LLM streaming (`aive-runtime`); a UniFFI boundary to Kotlin (`aive-ffi`). Android and desktop UI stay thin Kotlin.
- **Migration order (section 6).** 1) core, renderer and CLI on a synthetic swarm; 2) hygiene, trust and culling rules; 3) MCP bridge and tool supervision; 4) UniFFI and thin Kotlin consumers.
- **The memory layer is in none of it.** It is not in the ownership table, not in the crate list and not in the migration order. It is neither assigned to Rust nor kept in Kotlin. The runtime design says Kotlin "remains the behavior of record".
- **Where it stands.** Five crates, about 14,500 lines of Rust (core, ascii, cli, runtime with LLM streaming in four wire formats, ffi). The memory layer is about 26,000 lines of Kotlin in 114 files, plus about 15,000 lines of tests.
- **Rules the plan sets that bear on this.** Pure state machines with deterministic replay (no hash-map iteration order); `forbid(unsafe_code)`; no C++ in the core; rustls with a pure-Rust provider so no C compiler is needed (`rustls-graviola`, pinned); native binaries that start without a JVM, including under Termux.

## What changed since the plan was written

For the plugin, the owner's design is a layer that is separate from the agents and sessions it serves, reached by a plugin that does two things: send a finished chat in, and receive supplied cues out. Banks are committed to a memory branch in git, clerks run in a workflow, and the on-device part is "minimal and efficient". That plugin engine is a different shape from the app's in-process Kotlin controller, and it is the shape the Rust plan was made for. The app's own layer does not change shape. The owner has also said the plugin should be built "directly from the Aive's already-written code", which favors reusing the Kotlin engine (option A) over a rewrite (options B and C); the paper weighs that against the costs of a JVM.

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
| A. Kotlin only | The plugin ships a headless JVM engine built from the app's existing code and the workflow runs it | Lowest now; matches "directly from the already-written code" | A Java requirement for every user; slow, heavy CI |
| B. Port everything now | A full Rust `aive-memory` for the plugin; the app is not touched | High | Drift against the app's layer; blocks the plugin on a large rewrite |
| C. Staged | Specify now, build the plugin's standalone engine in Rust, keep the app on Kotlin | Medium, spread out | Two implementations, held equal by shared fixtures |

## Recommendation (for the plugin only): A first, C if the JVM cost proves too high

1. **Now, in Kotlin.** Finish the behavior (in flight) and write the language-neutral contract: the bank and rememory-bank encodings, the git branch layout, the encryption and key scheme, the commit cursor and the conduit's two calls, plus how the app and the plugin read each other's banks. Publish them with test vectors. The plugin needs this whatever the language is, and it is the spec any second implementation is checked against.
2. **Build the plugin's engine from the app's code (option A).** A headless packaging of the existing Kotlin layer, as the owner asked. Measure its real cost: JVM start time in the workflow, memory, and the Java requirement for users.
3. **If those costs are too high, build a Rust `aive-memory` for the plugin (option C)** that implements the contract directly rather than translating the controller, and run both implementations on the same fixtures: banked chats in, the same memories and cues out. A difference is a bug in one of them.
4. **The app is not moved.** It keeps its in-process layer. It adopts the Rust engine only if that truly benefits it.

Format choice is open and matters: SQLite files (what Kotlin uses) make Rust depend on a C library; segment files of immutable records suit git and need no C. That choice belongs to the contract in step 1.

## Revisit this if

- the Rust runtime does not reach the app (`aive-ffi` unused) in a reasonable time: then A is the pragmatic plugin path;
- no pure-Rust route for embeddings works: clerks run programmatically (the default) and embeddings stay optional;
- the contract in step 1 turns out to be too large to keep two implementations equal;
- the app and the plugin cannot share results through the contract without changes to the app's layer that do not benefit the app.

## What this paper did not settle

- The cost in time of the port; there is no basis here for an estimate.
- Whether the embedding model can run without C++.
- Whether the plugin's JVM costs are in fact too high to accept; that needs a measurement of option A.
