# Native libraries: `aive-ffi` and how Kotlin calls Rust

**Status: current.** Kotlin calls Rust through one library, `aive-ffi`. The app's workflow runs, memory layer, habits and drawn world are decided there. [`../rust/README.md`](../rust/README.md) has the crate map and [`RUST-CENTRIC-BLUEPRINT.md`](RUST-CENTRIC-BLUEPRINT.md) the rules between the crates.

## What crosses

`rust/crates/aive-ffi` exports through UniFFI proc-macros (no UDL file). Three rules hold for every export:

- **One crossing carries the whole batch**: a run's steps, a world's strands, a bank's question. Never one call per element or per creature.
- **Kotlin calls; Rust answers.** Rust does not push to Kotlin. The one call back is `HabitRefProposer`, during `observe_event`.
- **Records cross as flat records or as the JSON bodies the banks export.** Large meshes stay in native memory (see "Mesh lease").

The signatures are in the source files; this is what each is for.

### Runs (`run_machine.rs`, `workflow.rs`, `lib.rs`)

| Export | What it does |
|---|---|
| `NativeRunMachine` (`open`, `step`, `step_passes`, `snapshot`) | One object per live run: inputs in, changes, journal entries and effects out. [`RUST-ENGINE-RUNLOOP.md`](RUST-ENGINE-RUNLOOP.md) describes it. |
| `handle_task_failure`, `route_task_failure`, `task_transition_allowed` | One task failure decided: retry, escalate, reassign or fail, with its journal entries and the waiting tasks it cancels. |
| `validate_workflow_graph` | A definition's whole graph checked, every finding in order. Kotlin works out the facts that depend on its policy. |
| `settle_task_readiness`, `derive_workflow_status`, `cancelled_task_flags` | Which blocked tasks may run, what a run is given its tasks, and what cancelling leaves. |
| `tasks_downstream_of`, `retry_backoff_millis` | What depends on a failed task, and how long a retry waits (5 s doubling to 60 s, up to 20% jitter). |
| `fold_event_chain` | A stored journal folded to its hash-chain tip. Appending one event stays in Kotlin. |
| `encode_ui_record`, `decode_ui_record`, `replay_run_at`, `run_activity`, `check_fork` | The timeline: UI records, the run as it stood at a tick, the activity bars, the fork check. |
| `advance_echo_balances` | A run's Echo steps applied to the role balances ([`RUST-HYGIENE-RULES.md`](RUST-HYGIENE-RULES.md)). |

### The world (`frame.rs`, `lights.rs`, `signals.rs`, `creatures.rs`, `lib.rs`)

| Export | What it does |
|---|---|
| `build_render_frame` | What the world is built from, once per build: each body's radius, the drawn memories, every cord in drawing order. |
| `NativeLiveSwarm` (`open`, `step`) | The per-frame state, once per frame: beat clocks, motion phase, glow of used memories, and at most 48 lights. It keeps the clocks. |
| `read_run_signals` | What a run's records say to the light, once per change of the run. No artifact or memory text crosses. Its delivery rule has a twin in Kotlin, `artifactDelivered`; `NativeRunSignalsTest` holds the two together. |
| `drawn_memory_indices` | Which memories and links are drawn. `build_render_frame` includes this rule, so the app does not call it alone. |
| `build_mycelium`, `build_mycelium_between` | The memory network's strands as instances of small templates, not vertices. |
| `build_agent_mesh`, `build_antagonist_mesh`, `build_queen_mesh`, `build_tardigrade_mesh`, `build_marker_mesh`, `build_spore_bead_mesh`, `build_tissue_cords_mesh` | The bodies, the selection marker and the tissue between bodies. |
| `build_substrate_layout`, `build_substrate_deep_layout`, `build_substrate_bokeh` | The near biosphere (at most 68 cells), the far water (180) and the bokeh (110). |

### Memory (`memory.rs`, `bank.rs`, `consolidate.rs`, `lexical.rs`, `assoc_web.rs`)

| Export | What it does |
|---|---|
| `NativeBank` | The one connection to a bank's file, with its commits and keyed reads. `commit` answers `false` on a stale revision; a broken rule is `MemoryInvalid`, an unreadable record `MemoryCorrupt`. The file is bank schema 6 ([`RUST-DE-JAVA.md`](RUST-DE-JAVA.md), "Rust-native bank layout"). |
| `bank_read` | A whole bank in one transaction, for exports. |
| `recall_lineage`, `recall_lineage_tags`, `expand_lineage_node`, `lineage_term_frequency` | Recall over the banks of a lineage, own bank first, on read-only connections. An index is kept for each lineage and its options, sixteen at most. |
| `load_word_net`, `load_pos_tagger`, `embed_built_in` | The language resources, handed over once, and the built-in embedder. |
| `consolidate_clerk`, `consolidate_contrast`, `consolidate_merge_contrast`, `consolidate_similar`, `consolidate_lineage`, `text_blocks` | The consolidation passes. Each returns what it would add and commits nothing. |
| `lexical_terms_of`, `text_names`, `verb_synonyms` | Lexical rules Kotlin asks for on their own. |
| `web_graph`, `web_hive`, `web_layout`, `web_note`, `web_search`, `web_titles`, `web_note_files`, `web_bridges`, `pin_hold`, `pin_resolve` | The Memory Web ([`Memory-Web.md`](Memory-Web.md)). |

### Habits and macros (`habits.rs`, `habits_formation.rs`, `habits_replay.rs`, `habits_macros.rs`, `habits_values.rs`)

| Export | What it does |
|---|---|
| `NativeProcedureStore` | A workflow's receipts, with keyed reads and checked commits. `add_missing` adds what the bank does not hold, without reading it. |
| `NativeHabitObservers.observe_event` | One workflow event read for receipts, story notes and executor-habit choices. It writes only the replay ledger. |
| `habits_form`, `habit_sequences_form`, `habit_slotted_sequences_form`, `habit_offer_text`, `habit_descriptions` | Habits and sequences formed from receipts, and the offer's text. A decline restarts the count; it never rules a habit out for good. |
| `NativeReplayLedger`, `replay_generalize`, `replay_eligible_habits`, `replay_catalogue`, `replay_invoke_refs` | Replay: the ledger and its edits, templates, and which executor habits may be offered. A ledger file that cannot be read does not open and is left as it is. |
| `habit_decisions_parse`, `action_body_of`, `action_body_parse`, `action_body_fields`, `action_fold`, `habit_refs_recall`, `event_cue_text`, `event_words`, `event_cue_words`, `event_cue_matches`, `codex_call_of_line` | Decisions, action bodies, slotted macros and the cues that recall them. A CLI agent's own call and the script sandbox make no body. A body says whether its call was gated and whether it handled something that looks like a credential. |
| `habit_values_*`, `caution_recognize`, `caution_candidates` | Eligibility, selection and counts over formed habits, and the sentences that warn about the work. |

### Providers, text and the async runtime (`runtime.rs`, `pacing.rs`, `injection.rs`, `async_runtime.rs`)

| Export | What it does |
|---|---|
| `classify_failure`, `failure_should_fail_over`, `failure_is_conclusive`, `failure_cooldown_millis`, `backoff_delay_millis`, `retry_after_header_millis` | What a provider's failure means and what to do about it (`aive-rules`). The app's own `NativeCore` error has no Rust kind; Kotlin decides it first. |
| `source_rate_limit`, `NativeSourcePacer` (`open`, `has_room`, `record`, `take_turn`) | The request limit each keyless Source states, the count of what it was given, and whose turn it is. Kotlin's `KeylessPacer` holds the clock and `KeylessPacing` does the waiting. |
| `generation_*` | Billed tokens on a failure, and the memory-interrupt restart. |
| `scan_for_injection` | The prompt-injection scan of the artifacts a task is given. |
| `NativeRuntime`, `NativeLlmStream`, `NativeMcpServer`, `NativeLineProcess` | Async work: local MCP servers and command-line agents (live on the desktop) and hosted-model streams and MCP over HTTP (used only when `HOSTED_STREAM_TRANSPORT` and `MCP_HTTP_CARRIER` are `Native`; both are `Ktor`). [`RUST-RUNTIME-DESIGN.md`](RUST-RUNTIME-DESIGN.md), section 3b. |

`abi_version()` is checked right after the library loads. When a signature changes, raise `ABI_VERSION` in `aive-ffi/src/lib.rs` and `EXPECTED_ABI_VERSION` in `NativeCore.kt` together.

An exported method must not be named `close`: the generated Kotlin object has its own.

### The Kotlin side

A call site is a top-level `expect`/`actual`: the `actual` in `shared/src/jvmNativeMain` calls Rust. For some rules a Kotlin version named `...InKotlin` is still in `commonMain`. It is the oracle of a parity test (`NativeCoreParityTest`, `NativeFrameParityTest`, `NativeMeshParityTest`) and the app never falls back to it. The memory layer and the habits have no Kotlin version.

## No fallback

On Android and the desktop JVM the Rust function is the only implementation. If the library is missing, built for another CPU, or from another API version, `NativeCore.require()` throws `NativeCoreUnavailable("Aive native core unavailable: ...")` with the reason, and `classifyError` reads it as `ErrorKind.NativeCore`, whose plain message (`error_native_core`) says what the keeper can do. UniFFI also checks its contract version and each function's checksum while loading, and `abi_version()` guards the rest.

The world is built in composition, so its call is caught where the frame is built (`renderFrameOrNativeFailure`): the world is not drawn, the named reason goes to the same notice as the Echo failure, and an empty memory never crosses. The light is asked for every frame after that (`stepOrNativeFailure`) and a failure there goes to the same notice.

**Mesh lease.** A built mesh (`MeshChunks`) stays in native memory and is leased, not copied: `chunk_address(index)` says where a chunk's native-endian `f32`s are and `chunk_float_count(index)` how many. Rust owns the buffers and frees them when the object is dropped.

- `SpatialWorldMesh` is a list of segments in drawing order: Kotlin-built vertices, and native chunks that hold their `MeshChunks` alive. Both renderers upload a native segment straight from its own memory, so Kotlin copies none of its vertices.
- Never keep an address longer than its `MeshChunks`. A world is not released by hand while a renderer may hold it: the cleaner frees it once it is unreachable, so an old world's native memory lingers until the collector runs. What that costs on a device was not measured.
- `SpatialWorldMesh.vertices` is the one-array copy for tests and `CreatureBodyView`.
- `rust/crates/aive-ffi/tests/mesh_lease.rs` holds the Rust side to 0 bytes allocated for handing over a cinematic agent (5,910,528 bytes of vertices).

The mesh is built later, off the main thread (`rememberSpatialMesh`), so its call cannot be caught at the frame. It does not need to be: a strand to build exists only if the frame had associations, which exist only if `build_render_frame` crossed (and verified the library). A library that loads for one call and then refuses the next batch (`FfiError::BadMeshBatch`) is a mismatch between Kotlin and Rust, and is thrown as `NativeCoreUnavailable` with that reason.

## Targets and loading

- **Android**: `cargo ndk` builds `libaive_ffi.so` for **arm64-v8a and x86_64 only** (no 32-bit ABIs) into `androidApp/build/generated/aive-ffi/jniLibs`, which the APK packages (`buildAndroidAiveFfiNative` in `androidApp/build.gradle.kts`, 16 KB aligned). The bindings use JNA; the app takes JNA's AAR, which carries `libjnidispatch.so`. R8 keeps `com.sun.jna.**` and `uniffi.**`. The device test of `:providers:llm` is an APK of its own and takes the same library (`stageAndroidNativeCore` in `providers/llm/build.gradle.kts`).
- **Desktop JVM**: `cargo build --release` builds the host library, which `:shared:buildAiveFfiHost` stages as a classpath resource under JNA's own platform folder (`linux-x86-64/libaive_ffi.so`, `darwin-aarch64/libaive_ffi.dylib`, `win32-x86-64/aive_ffi.dll`). JNA extracts and loads it from the jar, so desktop tests and the packaged app find it the same way. Each desktop installer is built on its own OS and carries its own library.
- **Why JNA**: it is what UniFFI 0.33 (current stable) generates for Kotlin, and it is the only generated Kotlin binding that runs on both Android and the desktop JVM.

## The bindings are committed

`shared/src/jvmNativeMain/kotlin/uniffi/aive_ffi/aive_ffi.kt` is generated and checked in, so Kotlin compiles without Rust. Change an exported Rust signature and run:

```sh
scripts/generate-ffi-bindings.sh          # regenerate
scripts/generate-ffi-bindings.sh --check  # fail if the committed file is stale (CI runs this)
```

## Building locally

```sh
rustup target add aarch64-linux-android x86_64-linux-android
cargo install cargo-ndk                   # Android only; ANDROID_NDK_HOME must name an NDK
./gradlew :shared:desktopTest             # builds the host library first
./gradlew :androidApp:buildAndroidAiveFfiNative
./gradlew :shared:benchAiveFfi            # Rust against Kotlin on this JVM (starts no test)
```

### Measured: Rust against Kotlin, and JSON between them

2026-12-30, a cloud Linux machine, JDK 21, medians. A phone was not measured.

| What | Kotlin | Rust, crossing included |
|---|---|---|
| World's memory strands, crowded / Lean / Balanced | 65 / 33 / 33 ms | 23 / 21 / 26 ms |
| Memory selection as its own call, 1,000 / 10,000 / 50,000 memories | 0.5 / 5 / 30 ms | 1.4 / 18 / 116 ms |
| Echo balances, 10 / 1,000 / 10,000 steps | 0.001 / 0.1 / 3 ms | 0.02 / 0.7 / 7 ms |

Rust wins where the work is large next to what crosses. A small rule over a long list loses to the crossing.

| Call | Whole | Kotlin's JSON share |
|---|---|---|
| Read a bank of 20,000 memories whole | 294 ms | 49 ms |
| 50 memories by id, from that bank | 0.8 ms | 0.06 ms |
| Save 50 memories to it | 22 ms | 0.04 ms |
| Read the receipts of 100 habits (706) | 6.7 ms | 2.6 ms |
| Make the habit offer from them | 8.8 ms | 1.0 ms |

**The records stay JSON.** Typed records would take 21 ms off a 290 ms read of 20,000 memories, and less than a tenth of a millisecond off the everyday calls.

`-Paive.native=` decides what a missing toolchain does:

| Value | Desktop and tests (`buildAiveFfiHost`) | Android (`buildAndroidAiveFfiNative`) |
|---|---|---|
| `auto` | default: build when `cargo` is on PATH, else skip with a named warning | skip with a named warning |
| `require` | fail the build when `cargo` is missing | default: fail when `cargo` or `cargo-ndk` is missing |
| `skip` | never build | never build |

A skipped build is not a silent one: the library is absent and the call sites fail with "Aive native core". Any CI job that runs `:shared:desktopTest` needs Rust installed (`android-ci.yml`, `multiplatform.yml`, `bitcos-engine.yml` do). The `cargo-ndk` and Rust installs in the workflows retry once after a failed download.

## Checks in CI

`.github/workflows/rust.yml`: fmt, clippy `-D warnings`, tests and the bindings check (job `rust`); `cargo check --target aarch64-linux-android` including `aive-ffi` (`android-check`); a real `cargo ndk` link of `aive-ffi` for arm64-v8a and x86_64 with a 16 KB alignment check (`android-ffi`). `multiplatform.yml` re-checks the built libraries inside the APK build.
