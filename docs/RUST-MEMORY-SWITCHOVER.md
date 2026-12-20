# Switching the memory layer over to Rust

**Status: design, slices 1 and 6 built.** Slice 1 (read-only recall over a bank file) and slice 6 (the native procedure store and the observer call, below) are built; the rest is a plan, and slices 2 to 4 are in other hands. Every default below is stated so the owner can overrule it; none needs an answer to proceed.

## The ruling this follows

The owner (2026-12-20): the memory layer, the habits and the macro maker are being ported to Rust because Gradle-tested Kotlin is too slow to work in. Kotlin stays as the **parity oracle** until Rust replaces it. There is no backwards compatibility (pre-1.0, no users): a Kotlin class is deleted when it is **superseded and replaced**, never because nothing calls it. The earlier ruling that the app keeps its in-process Kotlin memory layer, and the cost-benefit paper's answer to stay in Kotlin ([`architecture/RUST_MEMORY_COST_BENEFIT.md`](architecture/RUST_MEMORY_COST_BENEFIT.md)), are superseded by it.

The app memory rulings are untouched and the Rust layer must keep them: nothing is deleted or forgotten, no deduplication, the whole chat is banked unscrubbed, memory is not a tool, sleep is not a memory state, no new UI for the layer.

## Where things stand

`rust/crates/aive-memory` has the bank format and store (`bank`), recall (`recall`: BM25F, tags, the HNSW graph, the hashing embedder, WordNet base forms), every consolidation pass (`consolidate`), and the habits and macro-maker logic and workflow observers (`habits`). Each is parity-tested against the Kotlin jar or the real Kotlin tool (`rust/crates/aive-memory/tests/`). Until slice 1, nothing in Kotlin called it and `aive-ffi` exported nothing from it.

## The seam

Kotlin's memory layer is already cut along interfaces. The switchover replaces what stands behind them, one at a time, and leaves the callers alone.

| Kotlin seam | Today | After the switchover |
|---|---|---|
| `MemoryTool` (`grip`, `termFrequency`, `expand`; `bank` is the queue's) | `GraphMemoryTool` over a `MemoryStore` | `expect`/`actual` **`NativeMemoryRecall`**: on Android and desktop it calls `aive-ffi`; a `MemoryTool` adapter over it is what the layer is handed. `GraphMemoryTool` stays for the web and as the oracle. |
| `MemoryStore` / `ClosableMemoryStore` (the bank: `read`, `readSince`, `commit`, keyed reads, `vectors`) | `SqlMemoryStore` over SQLDelight (`MemoryDatabase`) | Slice 4: a Rust-owned store handle (`MemoryBankHandle`) behind the same interface. `SqlMemoryStore` stays for the web and as the oracle. |
| `MemoryBanks` / `MemoryBankRegistry` (one bank per workflow run, lineage, `memory-index.json`) | Kotlin | Slice 4: `aive_memory::bank::{lineage,index_file}` behind a native `MemoryBanks`. |
| `MemoryConsolidationQueue` and the clerks (`MemoryConsolidation.kt`, `Memory*` passes) | Kotlin | Slice 5: one entry point per pass family (below). The model-backed clerks stay Kotlin; Rust calls them back through the existing provider path, not the other way round. |
| `ProcedureStore`, the habit logic (`procedural/*`), the workflow observers | Kotlin | Slice 6: a native `ProcedureStore` and one call per observer event. |

The platform split is the one `docs/NATIVE-LIBRARIES.md` already uses: `commonMain` declares `expect`, `jvmNativeMain` (Android and desktop) has the `actual` that calls Rust and throws `NativeCoreUnavailable` if the library is missing, built for another CPU or from another ABI (no fallback on those targets), and `wasmJsMain` has the `actual` that is the Kotlin rule. The Kotlin implementation keeps an `…InKotlin` name and `NativeCoreParityTest` keeps the two equal.

## What stays Kotlin

- **The web build** (no native library; `aive-ffi` has no wasm32 binding). Two implementations exist until a wasm32 binding does.
- **The oracle**: `GraphMemoryTool`, `SqlMemoryStore`, the consolidation passes and the habit code stay while Rust is unproven in CI, listed in `.github/parity-oracle-tests.txt`. They are deleted only when Rust has replaced them on every target that has one, and the web is the reason most will stay.
- **Anything that needs a model**: the MiniLM embedder (ONNX Runtime from a downloaded catalog model; no weights in the repo) and the model-backed clerks. Default: they stay Kotlin and cross to Rust as already-computed vectors or text, so no ONNX dependency enters the Rust crates. The built-in hashing embedder is Rust.
- **UI, settings, the world**: unchanged. The memory screens read through the same Kotlin interfaces.

## Data ownership across the boundary

- **The SQLite file is the contract.** `Memory.sq`'s schema, the JSON record bodies and the vector codec are the format; both sides read and write the same file (proved both ways by `bank_parity.rs` and `RustBankFixtureTest`).
- **Path:** Kotlin decides where a bank lives (`~/.aive/memory/banks/<stem>.db` on desktop, `aive-memory-<stem>.db` in the app's database directory on Android) and passes the path string. Rust never chooses a location, and `memory-index.json` stays next to the banks.
- **Who holds the connection:** *slice 1 to 3*, Kotlin still holds its own connection and writes; Rust opens a **separate read-only connection per call** on the file (SQLite lets many readers coexist with one writer; a reader sees a committed revision). Slice 1 caches nothing across calls (each call reads the bank under a fresh budget); from slice 2 a process-wide budget keyed by path and revision holds the snapshot, so a commit by Kotlin is seen on the next call. *From slice 4*, Rust holds the single connection per bank (one instance per database per process, as the Kotlin store's mutex assumes) and Kotlin holds only a handle; the Kotlin driver for that bank is not opened on native targets.
- **Records cross as flat UniFFI records** (ids, kinds, text, scores), never as an object graph, one crossing per operation and never one per memory (the `NATIVE-LIBRARIES.md` rule). A result returns ids plus the fields a caller reads; Kotlin looks up the rest through its own store while it still has one.
- **Errors:** a bank that cannot be read comes back as `FfiError::Memory { reason }`; Kotlin raises `NativeCoreUnavailable("the native core refused the call: …")`, the same as every other native call.

## The FFI surface needed (whole plan)

Each row is one export family. Names are the plan; the first row is slice 1.

| Export | What it is | Slice |
|---|---|---|
| `recall_bank(path, query)` | Read-only `GraphRecall::grip` over one bank file: a query record in, a list of hit records out. | 1 |
| `recall_bank_tags`, `expand_bank_node`, `bank_term_frequency` | The other `MemoryTool` methods over the same open. | 2 |
| `recall_lineage(paths, query, options)` | Recall over a lineage of banks (own first), with the embedder choice (none, hashing) and WordNet on. Adds the semantic signals. | 2 |
| `bank_read(path)` / `bank_read_since(path, revision)` | A bank snapshot as flat records, for the screens and exports that read whole. | 3 |
| `bank_open(path)`, `bank_commit(handle, expected_revision, mutation)`, `bank_revision`, keyed reads, `bank_vectors_load/save`, `bank_close` | The Rust-owned store. `commit` takes the mutation records and answers whether the revision matched. | 4 |
| `memory_banks_*` (`register_workflow`, `parents_of`, `project_workflows`, the registry) | Lineage and the bank registry. | 4 |
| `consolidate_step(handle, pass, options)` | One consolidation pass family per call (sectioning and tags, condensation, contrast and variants, associations, recollection, the size-budget and action folds); Rust reads the bank, Kotlin supplies any model output it asks for as a second call. | 5 |
| `NativeProcedureStore` (`open`, `read`, `trace_operations`, `traces_for`, `artifact`, `commit`) and `NativeHabitObservers::observe_event` (`aive-ffi/src/habits.rs`) | The native procedure store (one workflow bank per object, in the file Kotlin chose) and one call per workflow event through the verification, decision, flag and replay observers. The rest of the habit logic (`fold`, `offers`, `replay_template`, `decide`) has no export yet: it reads what the store and the observers already hand over. | 6 (built) |

The ABI version is bumped in every slice that changes an export; bindings are regenerated last with `scripts/generate-ffi-bindings.sh`.

## The per-slice order

Each slice ships Rust, the Kotlin `expect`/`actual`, a `NativeCoreParityTest` case that runs Rust and the Kotlin oracle over the same data, and the CHANGELOG entry saying what ran.

1. **Read-only recall over an existing bank** (built with this document): `recall_bank`, `NativeMemoryRecall`, parity over a bank file. Lexical and tag recall, no embedder, no WordNet. Nothing writes, nothing in the app switches yet: the native recall is reachable and tested, and the app's `GraphMemoryTool` is still what `MemoryLayerController` calls.
2. **Recall in the app**: the other `MemoryTool` methods, lineages, the hashing embedder and WordNet; `MemoryLayerController` is handed the native tool on Android and desktop. Default: the hashing embedder is the only embedder Rust knows; when the keeper has the MiniLM catalog model, Kotlin embeds the query and the cross call carries the query vector.
3. **Whole-bank reads** for the Memory Web, inspection and export.
4. **The Rust-owned store and lineage**: Kotlin stops opening the bank on native targets. This is the slice that needs a migration-free cut (no backwards compatibility: the file format is unchanged, so there is nothing to migrate).
5. **Consolidation** in the order the Rust passes were built.
6. **Habits and the macro maker** (built for the store and the observers): `NativeProcedureStore` owns a workflow's procedure bank outright, since a procedure bank is a file of its own that Kotlin shares no connection to (the rule is the one slice 4 gives the memory banks: a file opened here is not opened by `SqlProcedureStore` at the same time); `observe_event` is one call per workflow event and records nothing: it returns the receipts for the host's opt-in sink, the story notes, the executor-habit choices and the replay ledger's new text. The app's `MemoryLayerController` is not yet handed either, as slice 1's recall is not yet handed to it. Not exported yet: the formation, offers, replay-template and decision logic as calls of their own, the macro maker, and the model-backed caution clerk (stays Kotlin; the flag observer runs without it).
7. **Delete what is superseded and replaced**, per target, only after the Rust path has run green in CI.

## Defaults the owner may overrule

- Rust opens a read-only connection per call until slice 4 rather than sharing Kotlin's connection (a shared connection would need the JDBC handle across the boundary, which SQLDelight does not expose).
- No ONNX Runtime in Rust; embeddings that need a model are computed in Kotlin.
- Recall results return ids, kind, text and scores, not the whole node graph.
- The web keeps the Kotlin layer; no wasm32 binding is planned for this work.
- Keyed subgraph recall (`subgraphRecall`, off in Kotlin, never tried on a device) is not ported; the Rust recall reads the bank through the budgeted snapshot. The pair summary Kotlin writes at recall when consolidation has not yet is not written by Rust recall (a recall does not write); the consolidation caller fills it.
- Slice 6: the procedure store is Rust-owned from the first call rather than waiting for slice 4, because its file is separate from the memory bank and nothing in Kotlin shares a connection to it. Kotlin must not open a file the native store has open.
- Slice 6: the observers' replay ledger stays Kotlin's to persist: its text goes in and the new text comes out, so the keeper's settings and the `Settings` store are untouched. The effect-habit question (is a reference proposable now) is asked back through the foreign trait `HabitRefProposer`, the one Rust-to-Kotlin callback this work has, because the answer reads Kotlin's formed habits.
- Slice 6: a `Distributed` placement is carried as a flag on the executor it wraps (one level, as `Distributed` itself allows); an invalid write to a procedure bank is `FfiError::ProcedureInvalid` (Kotlin's `IllegalArgumentException`), everything else the same `NativeCoreUnavailable` as every native call.
