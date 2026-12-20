# Switching the memory layer over to Rust

**Status: design, slices 1, 2, 3, 5 and 6 built.** Slice 1 (read-only recall over a bank file), slice 3 (whole-bank reads: `bank_read`, `bank_read_since`), slice 2 (recall in the app: lineages, tags, expand, term frequency, the hashing embedder, WordNet, a model's query vector; the layer is handed the native tool on Android and the desktop), slice 5 (the consolidation entry points, below) and slice 6 (the native procedure store and the observer call, below) are built; the rest is a plan, and slice 4 is next. Every default below is stated so the owner can overrule it; none needs an answer to proceed.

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
| `recall_bank(path, query)` | Read-only `GraphRecall::grip` over one bank file: a query record in, a list of hit records out. Superseded by `recall_lineage` (one path is a lineage of one) and replaced in slice 2. | 1 |
| `recall_lineage(paths, query, options)`, `recall_lineage_tags`, `expand_lineage_node`, `lineage_term_frequency`, `load_word_net` | The `MemoryTool` methods over a lineage of bank files, own bank first (the names say lineage, not bank, where the plan said bank: one path is a lineage of one). `options` carries the embedder (none, the hashing embedder made in Rust with or without WordNet concepts, or a query vector Kotlin made with a model in the space whose memory vectors Kotlin has saved), the second stage's query vector, whether WordNet matching is on, and Kotlin's vectors epoch. A recall index is kept per lineage and options in a process-wide cache (sixteen at most, least recently used dropped) under one `BankBudget`; a commit by Kotlin is seen by the next call by the banks' revisions, a file replaced by another by its identity. | 2 |
| `bank_read(path)` / `bank_read_since(path, position)` | A bank's rows as the stored JSON bodies (episodes, sections, memories, links, the whole queue, the declined clusters), read in one transaction, for the screens and exports that read whole. `position` is where Kotlin's last read stopped (the revision, and the count and last id of each add-only table): the answer is nothing (the bank has not moved), only the rows added since, or, when that read is no longer a prefix of the bank (a restore replaced it) or is ahead of it, the whole bank. Kotlin decodes the bodies with the serializers it has, so a record it cannot decode is still a corrupt bank. | 3 |
| `bank_open(path)`, `bank_commit(handle, expected_revision, mutation)`, `bank_revision`, keyed reads, `bank_vectors_load/save`, `bank_close` | The Rust-owned store. `commit` takes the mutation records and answers whether the revision matched. | 4 |
| `memory_banks_*` (`register_workflow`, `parents_of`, `project_workflows`, the registry) | Lineage and the bank registry. | 4 |
| `consolidate_clerk`, `consolidate_contrast`, `consolidate_pair_summaries`, `consolidate_condensation_plans`, `consolidate_fit_condensation` | One export per consolidation pass family (`aive-ffi/src/consolidate.rs`): the clerks (packet in, batch out), contrast and variants, pair summaries, the condensation folds (bridge, action, cluster) and the size-budget fit. Each reads the bank through a read-only connection per call and returns the add-only result as the bank's JSON record bodies for Kotlin to commit. Kotlin supplies a model clerk's text as a second call (`consolidate_fit_condensation`). A single `consolidate_step(handle, pass, options)` waits for slice 4. | 5 (built) |
| `NativeProcedureStore` (`open`, `read`, `trace_operations`, `traces_for`, `artifact`, `commit`) and `NativeHabitObservers::observe_event` (`aive-ffi/src/habits.rs`) | The native procedure store (one workflow bank per object, in the file Kotlin chose) and one call per workflow event through the verification, decision, flag and replay observers. The rest of the habit logic (`fold`, `offers`, `replay_template`, `decide`) has no export yet: it reads what the store and the observers already hand over. | 6 (built) |

The ABI version is bumped in every slice that changes an export; bindings are regenerated last with `scripts/generate-ffi-bindings.sh`.

## The per-slice order

Each slice ships Rust, the Kotlin `expect`/`actual`, a `NativeCoreParityTest` case that runs Rust and the Kotlin oracle over the same data, and the CHANGELOG entry saying what ran.

1. **Read-only recall over an existing bank** (built): `recall_bank` (now `recall_lineage`), `NativeMemoryRecall`, parity over a bank file. Lexical and tag recall, no embedder, no WordNet. Nothing writes, nothing in the app switches yet: the native recall is reachable and tested, and the app's `GraphMemoryTool` is still what `MemoryLayerController` calls.
2. **Recall in the app** (built): the other `MemoryTool` methods, lineages, the hashing embedder and WordNet; the layer (`AgentMemoryLayer.create`) and the controller's read-only tools are handed `NativeBackedMemoryTool` on Android and desktop, which falls back to `GraphMemoryTool` only for a store with no file behind it (in memory, settings) and for the browser. Default: the hashing embedder is the only embedder Rust knows; when the keeper has the MiniLM catalog model, Kotlin embeds the query, makes and saves the memories' vectors (Rust makes none), and the cross call carries the query vector and a vectors epoch.
3. **Whole-bank reads** (built) for the Memory Web, inspection and export: `SqlMemoryStore.read` and `readSince` call Rust on Android and desktop whenever the store has a file (Kotlin keeps `readInKotlin` and `readSinceInKotlin` as the oracle, and the browser and every store with no file keep reading through their own driver). Default: the bodies cross as JSON text, not as typed records, so Kotlin still pays to decode them; typed records would move that cost into Rust and need a mapping for every model class, which I judged not worth it until slice 4 makes Rust the owner. Rust holds no copy between calls.
4. **The Rust-owned store and lineage**: Kotlin stops opening the bank on native targets. This is the slice that needs a migration-free cut (no backwards compatibility: the file format is unchanged, so there is nothing to migrate).
5. **Consolidation** (built): one entry point per pass family, pure, read-only, returning batches Kotlin commits. Not yet ported to Rust, so not exported: the recollection linker (it keeps a cursor across calls), the semantic associator (it needs the vectors Kotlin holds), the episode summary tree (`MemorySummaryTree`, no Rust port) and the model-backed clerks. The app's `MemoryConsolidator` is not yet handed the native entry points, as slice 1's recall is not yet handed to `MemoryLayerController`.
6. **Habits and the macro maker** (built for the store and the observers): `NativeProcedureStore` owns a workflow's procedure bank outright, since a procedure bank is a file of its own that Kotlin shares no connection to (the rule is the one slice 4 gives the memory banks: a file opened here is not opened by `SqlProcedureStore` at the same time); `observe_event` is one call per workflow event and records nothing: it returns the receipts for the host's opt-in sink, the story notes, the executor-habit choices and the replay ledger's new text. The app's `MemoryLayerController` is not yet handed either, as slice 1's recall is not yet handed to it. Not exported yet: the formation, offers, replay-template and decision logic as calls of their own, the macro maker, and the model-backed caution clerk (stays Kotlin; the flag observer runs without it).
7. **Delete what is superseded and replaced**, per target, only after the Rust path has run green in CI.

## Defaults the owner may overrule

- Rust opens a read-only connection per call until slice 4 rather than sharing Kotlin's connection (a shared connection would need the JDBC handle across the boundary, which SQLDelight does not expose).
- No ONNX Runtime in Rust; embeddings that need a model are computed in Kotlin.
- Recall results return ids, kind, text and scores, not the whole node graph.
- The web keeps the Kotlin layer; no wasm32 binding is planned for this work.
- Keyed subgraph recall (`subgraphRecall`, off in Kotlin, never tried on a device) is not ported; the Rust recall reads the bank through the budgeted snapshot. The pair summary Kotlin writes at recall when consolidation has not yet is not written by Rust recall (a recall does not write); `NativeBackedMemoryTool` fills it on the Kotlin side exactly as `GraphMemoryTool` did (a counted violation, written to the own bank, or computed for the call where the bank cannot take it).
- On Android and the desktop the `subgraphRecall` setting does not change which recall runs: the native tool recalls through the budgeted snapshot whatever it says. The generations reach and the Kotlin `RecallIndexBudget` bound the Kotlin tool only; Rust holds one process-wide budget (250 000 memories) and at most sixteen lineages' indexes.
- Rust never saves vectors (its connection is read-only). The hashing embedder makes a memory's vector again in Rust when the index is built; a model's vectors are made and saved by Kotlin before the recall.
- Slice 5 writes nothing from Rust: until slice 4 gives Rust the connection, every consolidation entry point returns its batch and Kotlin commits it under its own revision check. A pass whose commit loses a race is Kotlin's to redo; the passes are deterministic over a snapshot.
- Rust does not call Kotlin back yet. The doc's callback (Rust asking a model-backed clerk through the provider path) needs Rust to drive the queue, which is slice 4 and later; until then Kotlin drives, calls the model clerk itself and hands the text to `consolidate_fit_condensation`.
- The noun and verb taggers and the salience filter run without the language resources (the rule-based path Kotlin takes when they are not loaded), and the condensation cluster search runs without WordNet's contrast lexicon, as slice 1's recall runs without WordNet; the parity test leaves those clerks out for that reason.
- The declines after a fold is fitted (a fitted claim that no longer restates its sources, a bridge that lost a side, an action that lost its frame) read plan state Kotlin holds and stay Kotlin.
- Slice 6: the procedure store is Rust-owned from the first call rather than waiting for slice 4, because its file is separate from the memory bank and nothing in Kotlin shares a connection to it. Kotlin must not open a file the native store has open.
- Slice 6: the observers' replay ledger stays Kotlin's to persist: its text goes in and the new text comes out, so the keeper's settings and the `Settings` store are untouched. The effect-habit question (is a reference proposable now) is asked back through the foreign trait `HabitRefProposer`, the one Rust-to-Kotlin callback this work has, because the answer reads Kotlin's formed habits.
- Slice 6: a `Distributed` placement is carried as a flag on the executor it wraps (one level, as `Distributed` itself allows); an invalid write to a procedure bank is `FfiError::ProcedureInvalid` (Kotlin's `IllegalArgumentException`), everything else the same `NativeCoreUnavailable` as every native call.
