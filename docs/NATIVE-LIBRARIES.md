# Native libraries: `aive-ffi` and how Kotlin calls Rust

**Status: current.** Step 4 of [`RUST-CENTRIC-BLUEPRINT.md`](RUST-CENTRIC-BLUEPRINT.md), second slice. Ten functions cross the boundary today; the rest of the step (snapshot streaming, switching the apps to snapshot consumers) is not built. [`../rust/README.md`](../rust/README.md) has the crate map.

## What crosses

`rust/crates/aive-ffi` exports, through UniFFI proc-macros (no UDL file):

| Export | What it is |
|---|---|
| `advance_echo_balances(balances, steps)` | A whole run's Echo steps applied to the role balances in **one call**: `aive_core::hygiene::advance_echo`. Records and strings in, records out. |
| `drawn_memory_indices(spores, associations, focus, max_spores, max_associations)` | The whole memory network in, **indices** out: which spores and links the 3D world draws (`aive_core::memory_draw::drawn_memory`, Kotlin `drawnMemory` in `SpatialMemoryDraw.kt`). It runs every time the world builds a render frame, over tens of thousands of notes (two sorts, a distance sort and a filter, with boxed comparators in Kotlin). One crossing in and out; Kotlin keeps its own objects and maps the indices back. |
| `build_mycelium_mesh(points, point_counts, widths, blur_scales, cinematic, keep_every)` | The memory network's strands (up to 3,000 a world, all translucent) built in one call (`aive_core::mesh::mycelium`, Kotlin `SpatialMeshBuilder.mycelium`), about 110 to 170 MB of vertices. The result is a `MeshChunks` object that **stays in native memory**; Kotlin reads it a 4 MB chunk at a time (`chunk_bytes`, little-endian floats) into the builder's translucent range and destroys it, so the vertices are never one buffer on the Java heap. Kotlin keeps `SpatialMeshBuilder.cord` as the oracle and for the browser; the parity rule is `RUST-FLOAT-PARITY.md`. |
| `build_mycelium_mesh_between(ends, seeds, widths, blur_scales, cinematic, keep_every)` | The same mesh for strands that run between two spores, which is every strand of the memory network: Kotlin sends each strand's two ends and the seed of its wave (`spatialHyphaSeed`) and Rust makes the thirteen points (`aive_core::mesh::hypha` and `kotlin_random`, ports of `spatialHyphaPoints` and Kotlin's `Random(seed)`), so the points are neither worked out in Kotlin nor sent. Kotlin keeps `LazyHyphaPoints` as the oracle and for the browser. |
| `build_antagonist_mesh(x, y, z, radius, seed, blur_scale, keep_every)` | The Antagonist's body, built in one call (`aive_core::mesh::antagonist`, Kotlin `SpatialMeshBuilder.antagonist`): opaque vertices, kept in native memory and read as `MeshChunks`, like the mycelium. The first of the creature builders; the rest follow one per change. |
| `validate_workflow_graph(tasks)` | A workflow definition's whole graph validated in **one call**: flat per-task facts in, every finding out, in Kotlin's order (`aive_core::workflow::graph`, Kotlin `WorkflowGraphValidator.validate`). Kotlin derives the facts that depend on its policy and domain objects (is the step effectful, is it a mutating repository operation or a chat post once placement is unwrapped, does it carry a plan gate, which task each input is bound to) and Rust does the graph: duplicate ids, missing dependencies and condition targets, self dependency, unbound inputs, the unconditional-approval-ancestor rule (one pass from the approvals outward, so a 5,000-task chain costs about 9 ms where the Kotlin search is quadratic), and cycles. Kotlin keeps `WorkflowGraphValidator.validateInKotlin` as the web build's validator and the oracle. |
| `settle_task_readiness(tasks)` | The dependency half of `WorkflowRunFactory.refreshReadiness` in **one call per dispatch cycle**: the run's tasks (each with its `TaskRun` state if the run has one and its definition if the workflow has one) in, a settlement for every blocked task out — may run (and whether a human-approval task upstream was actually granted), can never run (skip it), or still waiting (`aive_core::workflow::readiness`). Kotlin derives the facts (status, the `blockingReason` code reduced to the five cases the settling reads, whether the task is an undecided failure, `dependsOn`, the condition and its target, human approval) and applies the answer: the missing-input text, the check-work refusal, the policy decisions that cancel an unapproved mutation (with their messages) and building the new `TaskRun` stay in Kotlin. The approval-ancestor question is answered for every task in one pass, as in the validator. Top-level `expect`/`actual` `settleDependencies`; Kotlin keeps `WorkflowRunFactory.settleInKotlin` as the web build's rule and the oracle. |
| `derive_workflow_status(current, tasks)` | What a run is, given what its tasks are, in **one call**: the run's status and each task's status (with whether it is an optional creature set aside for good) in, the run's new status out (`aive_core::workflow::status`, Kotlin `deriveWorkflowStatus`, asked after every state change of a live run). A run that ended stays as it is; all cancelled is cancelled; all completed or cancelled is completed; anyone awaiting approval or escalated is awaiting a human; any failure is failed; else running. Top-level `expect`/`actual` `deriveWorkflowStatus`; Kotlin keeps `deriveWorkflowStatusInKotlin` as the web build's rule and the oracle. |
| `tasks_downstream_of(tasks, failed)` | Every task that depends on a failed one, directly or through others, in **one call**: each task's id and `dependsOn` in, the ids out in the order Kotlin finds them (wave by wave outwards, within a wave in the definition's order; `aive_core::workflow::downstream`, Kotlin `downstreamOf`, asked when a failure cancels what was waiting on it). Rust walks the reverse edges once where Kotlin re-scans every task for every wave. Top-level `expect`/`actual` `downstreamOf`; Kotlin keeps `downstreamOfInKotlin` as the web build's rule and the oracle. |
| `cancelled_task_flags(run, tasks)` | What a run is once cancelled, in **one call**: the run's status and each task's status in, which tasks become Cancelled out (one flag per task), or nothing when the run already ended (`aive_core::workflow::cancel`, Kotlin `cancelledRunView`). A task that completed or failed keeps its status; every other task is Cancelled. Kotlin applies the flags and stamps the time; `cancelWorkflow` and the rerun preview ask it. Top-level `expect`/`actual` `cancelledRunView`; Kotlin keeps `cancelledRunViewInKotlin` as the web build's rule and the oracle. |
| `retry_backoff_millis(attempt, seed)` | How long a creature waits before retrying a provider failure (`aive_core::workflow::backoff`, Kotlin `retryBackoffMillis`): 5 s doubling to 60 s with up to 20% jitter from the seed (Java's `String.hashCode` over the UTF-16 units, 32-bit wrapping kept exactly, so any attempt including a wrapping one gives Kotlin's answer). A scalar call, one per retry decision. Top-level `expect`/`actual` `retryBackoffMillis`; Kotlin keeps `retryBackoffMillisInKotlin` as the web build's rule and the oracle. |
| `build_tardigrade_mesh(x, y, z, radius, seed, blur_scale, collecting, keep_every)` | The memory clerk's body (`aive_core::mesh::tardigrade`, Kotlin `SpatialMeshBuilder.tardigrade`: stretched gel spheres, six legs, eyes, about 2,700 hairs), opaque, kept in native memory and read as `MeshChunks`. It lives in `aive-ffi/src/creatures.rs`, where the smaller creature builders go. |
| `build_queen_mesh(x, y, z, radius, seed, blur_scale, keep_every)` | The queen's starburst (`aive_core::mesh::queen`, Kotlin `SpatialMeshBuilder.queen`): a `LayeredMesh` of two `MeshChunks`, the opaque core, hairs and beads and the translucent halo, petals and rays, which Kotlin appends to the builder's opaque and translucent ranges. |
| `build_agent_mesh(x, y, z, radius, seed, blur_scale, has_genome, body_seed, arbor_seed, tail_seed, pigment, accent, cinematic, keep_every)` | An agent of any of the nine models, built in one call (`aive_core::mesh::agent`, Kotlin `SpatialMeshBuilder.agent` and `plumedAgent`): a `LayeredMesh` of two `MeshChunks`, the opaque body and the translucent veils, glass and rims, which Kotlin appends to the builder's opaque and translucent ranges (`appendOpaque`, `appendGlass`). One creature is 1.5 to 14.7 MB (the bench in `rust.yml`), so the vertices stay in native memory and are read in 4 MB chunks. `pigment` and `accent` are the ordinals of `SpatialCellSignal` (`accent` is `-1` for none). |
| `build_marker_mesh(x, y, z, radius, blur_scale, keep_every)` and `build_spore_bead_mesh(x, y, z, radius, blur_scale, red, green, blue)` | The selection marker (three crossed rings) and a spore bead (opaque bead, translucent halo as a `LayeredMesh`) (`aive_core::mesh::beads`, Kotlin `marker` and `sporeBead`). |
| `abi_version()` | Checked by Kotlin right after the library loads. |

Kotlin's one call site is `EchoHistory.advance` (`shared/.../CreatureNeeds.kt`), through `applyEchoSteps` (`EchoBalances.kt`). It was chosen because it is pure, the blueprint (step 2) already moved its rules into `aive-core`, `docs/RUST-HYGIENE-RULES.md` names the Kotlin source line for line, and a run applies hundreds of steps in one go, so one crossing carries the whole batch. The Kotlin loop it replaced is kept as `applyEchoStepsInKotlin` (and `drawnMemoryInKotlin` for the second function) (the web build uses it, see below, and `NativeCoreParityTest` uses it as the oracle). Every `WorkflowGraphValidator.validate` call (authoring edits, imports, launches, run extension) is the second call site: the validator is a top-level `expect`/`actual` (`validateWorkflowGraph`), so the web build alone runs the Kotlin rule. Every `WorkflowRunFactory.refreshReadiness` (each dispatch cycle of a live run) is the third: the settling is a top-level `expect`/`actual` (`settleDependencies`), same split. Every state change of a live run (`deriveWorkflowStatus`) is the fourth, and cancelling what waits on a failed task (`downstreamOf`) the fifth, and cancelling a whole run (`cancelledRunView`, from `cancelWorkflow` and the rerun preview) the sixth, and each provider-failure retry (`retryBackoffMillis`) the seventh. `aive-runtime`'s MCP client is not the first crossing: it is async and process-bound.

## No fallback

On Android and the desktop JVM the Rust function is the only implementation. If the library is missing, built for another CPU, or from another API version, `NativeCore.require()` throws `NativeCoreUnavailable("Aive native core unavailable: ...")` with the reason, and `classifyError` reads it as `ErrorKind.NativeCore`, whose plain message (`error_native_core`) says what the keeper can do. UniFFI also checks its contract version and each function's checksum while loading, and `abi_version()` guards the rest.

**The web build has no native library** (a browser cannot load one, and `aive-ffi` has no wasm32 binding; the blueprint lists that as optional and later). There `applyEchoSteps` is the Kotlin rule. That is a platform split, not a fallback, but it means two implementations exist until a wasm32 binding does; `NativeCoreParityTest` keeps them equal.

The world is built in composition, so its call is caught where the frame is built (`renderFrameOrNativeFailure`): the world is not drawn, the named reason goes to the same notice as the Echo failure, and an empty memory never crosses.

The mesh is built later, off the main thread (`rememberSpatialMesh`), so its call cannot be caught at the frame. It does not need to be: a strand to build exists only if the frame had associations, which exist only if `drawnMemory` crossed (and verified the library) when that frame was built. A library that loads for one call and then refuses the next batch (`FfiError::BadMeshBatch`) is a mismatch between Kotlin and Rust, and is thrown as `NativeCoreUnavailable` with that reason.

## Targets and loading

- **Android**: `cargo ndk` builds `libaive_ffi.so` for **arm64-v8a and x86_64 only** (no 32-bit ABIs) into `androidApp/build/generated/aive-ffi/jniLibs`, which the APK packages (`buildAndroidAiveFfiNative` in `androidApp/build.gradle.kts`, 16 KB aligned). The bindings use JNA; the app takes JNA's AAR, which carries `libjnidispatch.so`. R8 keeps `com.sun.jna.**` and `uniffi.**`.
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
./gradlew :shared:benchAiveFfi            # Rust against Kotlin on this JVM
```

`-Paive.native=` decides what a missing toolchain does:

| Value | Desktop and tests (`buildAiveFfiHost`) | Android (`buildAndroidAiveFfiNative`) |
|---|---|---|
| `auto` | default: build when `cargo` is on PATH, else skip with a named warning | skip with a named warning |
| `require` | fail the build when `cargo` is missing | default: fail when `cargo` or `cargo-ndk` is missing |
| `skip` | never build | never build |

A skipped build is not a silent one: the library is absent and the call sites fail with "Aive native core". Any CI job that runs `:shared:desktopTest` needs Rust installed (`android-ci.yml`, `multiplatform.yml`, `bitcos-engine.yml` do). The `cargo-ndk` and Rust installs in the workflows retry once after a failed download (`continue-on-error` on the first attempt), because that download is the flaky part.

## Checks in CI

`.github/workflows/rust.yml`: fmt, clippy `-D warnings`, tests and the bindings check (job `rust`); `cargo check --target aarch64-linux-android` including `aive-ffi` (`android-check`); a real `cargo ndk` link of `aive-ffi` for arm64-v8a and x86_64 with a 16 KB alignment check (`android-ffi`). `multiplatform.yml` re-checks the built libraries inside the APK build.
