# Memory layer in Rust: the cost-benefit analysis

> **Archive.** The analysis that recommended staying in Kotlin. The owner ruled for Rust, for the app too, on the same day (2026-12-20). Kept as history; it is not maintained and names much that is gone.

Status: **design / analysis**, written 2026-12-20. Nothing here was compiled or run; the numbers are those measured for [`HEADLESS_MEMORY_ENGINE.md`](../architecture/HEADLESS_MEMORY_ENGINE.md) and counts taken from the source tree. It is the analysis the owner asked for after the headless JVM engine, and it **supersedes the recommendation** of [`RUST_MEMORY_LAYER_DECISION.md`](RUST_MEMORY_LAYER_DECISION.md); that paper's facts stand.

**Scope (the owner, 2026-12-20).** Git banks, installable workflows, the shared key, the standalone engine and any Rust port are for the **LLM plugin only**. The app keeps its in-process Kotlin layer. App and plugin share one **bank format**, nothing more. "Staying in Kotlin is an acceptable outcome."

## Short answer

**Stay in Kotlin (option A).** Ship the JVM engine, make its packaging lean, and fix the costs that are not about language. Do not start a port now. The measured costs that hurt (a 142 MB bank for a 200 KB chat, 44 s to bank it, about 900 MB to read it) come from the layer's data and algorithms, which a port would copy. The cost a port would remove (a JVM on the user's machine) is not yet shown to be too high. The one decision that most changes this: **may the plugin require or bundle a Java 21 runtime?** If no, the case for C opens. The cheapest test is in the last section.

## What the layer is made of

Counts are from the tree (lines of Kotlin; file groups are by file name, so read them as approximate).

| Part | Size | Pure logic? | Touches |
| --- | --- | --- | --- |
| `memory/` package | 22,621 lines, 93 files | mostly | see below |
| `memory/procedural/` (habits, procedure archives) | 3,816 lines | yes | its own SQLite schema (`Procedure.sq`) |
| Memory files at the source root (`Memory*`, `SettingsMemory*`: bank logic, import, panels) | 2,396 lines, 19 files | partly | the app's UI |
| Tests named for memory under `shared/src` | 17,038 lines, 135 files | | |
| Platform ONNX runtimes (desktop 447, Android 417) | 864 lines | no | ONNX Runtime (C++) |

Inside `memory/`, by file name:

- **Recall, text analysis, the model and the bank graph** (`MemoryTool`, `MemoryTextAnalyzer`, `MemoryLexicalSemantics`, `MemoryTagKeywords`, `MemoryAttention`, `MemoryModels`, `MemoryBanks`, `MemoryLineage`, `MemoryStore`, `MemoryConsolidation`, `ProgrammaticMemoryClerks`, `MemoryProgrammaticAssociations`, `MemorySectioning`, `MemorySummaryChain`, `MemorySummaryTree`, `MemoryContrast`, `WordNetLexicon`, `PerceptronPosTagger`, `MemoryVectorStore`): about 9,900 lines. These are the engine proper. They are deterministic by design, and they use `kotlinx.serialization`, coroutines and a few app packages (`vector` 25 imports, `orchestration` 9, `providers` 8, `persistence` 7, `inference` 6 across the package).
- **App wiring** (`MemoryLayerController` 2,814 lines, `MemorySessionObserver`, `MemoryRuntimeBridge`, `MemoryCueWatcher`, `MemoryLayerSettings`, `MemoryWeb*`, `MemoryPanelLogic`, `MemoryStatusLine`, `MemoryInspection`, `MemoryEpoch8*`, `OrtWeb`, the embedders): about 5,300 lines. The headless engine runs the controller itself, so a port would have to replace or reimplement it.
- **The rest** (micro-agents, rewrite, mechanism proposals, backup and crypto, and so on): about 7,400 lines.

What does not port cleanly:

- **Embeddings.** The default is the built-in hashing embedder (384 dimensions; pure arithmetic). MiniLM is the optional second stage and runs on ONNX Runtime, a C++ library the Rust plan's "no C++ in the core" rule excludes. The headless engine does not use MiniLM. Whether a pure-Rust runtime can run the model is **not verified**.
- **Storage.** A bank is a SQLite file (nine tables, 211-line schema, three migrations). Rust would use SQLite through a C library, or a different format.
- **The lexicon.** `aive-wordnet-v1.txt.gz` is 2.3 MB compressed; the earlier paper put it at about 19 MB of heap. Loading it is portable; matching Kotlin's behaviour over it is the work.
- **The sidecar, settings and UI.** Controller, settings store and panels are tied to the app's events and Compose. They stay in Kotlin for the app whatever happens.

## What a port must reproduce to share banks with the app

The app reads and writes these files now; the plugin and the app must keep doing so.

1. **SQLite file and schema.** Table and column names, indexes and the migration level. Rows are append-only except queue entries and the revision. Row order is insertion order and the snapshot depends on it.
2. **Row bodies are JSON.** Each node, edge, episode, section and queue entry stores its complete record as `kotlinx.serialization` JSON in `body`. A port needs the same field names, defaults, enum spellings and unknown-field handling for every model class, or reads will fail or silently differ.
3. **Vector bytes.** `memory_vector.bytes` is one tag byte (1 = float32, 3 = int8) then little-endian components; int8 is a float scale then one byte per dimension. This part is small and well-specified. The vectors' *values* come from the embedder, so a Rust embedder must produce the same floats (hashing embedder) or a compatible space (MiniLM).
4. **`text_hash`.** It is Java's `String.hashCode()` (UTF-16, 31-polynomial). Episode ids also embed it (`episode-<closedAt>-<hex hash>`), and packet keys use it. Cheap to copy, easy to forget.
5. **`memory-index.json`.** The lineage log and bank registry, a key/value file. Bank file names carry a hash of the run id, so ids are recoverable only from this file.
6. **Ordering and determinism.** The Kotlin code relies on stable sorts and comparators (`memorySeedComparator`, `thenBy { index }`). The measured gap: equal-score cue tags reordered between runs of the same text on the same bank, and a cloud can repeat a tag. Any port must choose a total order for ties. Matching the Kotlin output byte for byte is impossible while Kotlin itself is not stable between runs, so the parity test has to compare sets and scores, not strings, unless the Kotlin side is fixed first. The cause was not found here.
7. **The git bank.** Not built yet (no memory branch, commits, key or encryption). It is new work in either language and is the best place to avoid a second format: specify it language-neutral first.

## What each option costs

| | A. Stay Kotlin, ship the JVM engine | B. Rust port of the whole layer | C. Rust only for the hot path or the format reader/writer | D. Native image (GraalVM or similar) |
| --- | --- | --- | --- | --- |
| Lines to write | 0 for the engine; packaging work | about 26,000 lines of logic plus about 3,800 procedural, to match | Reader/writer: small (schema, JSON bodies, vector codec, `hashCode`, index file). Hot path (recall, BM25, vector search): the recall code in `MemoryTool` and its indexes, part of the 9,900 | Not sized |
| Tests to port | none | about 17,000 lines | the tests for what moves, plus a cross-check on shared fixtures | none, but the native binary needs its own run |
| Two implementations | no for the plugin (the app and plugin share one code base) | yes, for the whole layer, for as long as the app stays Kotlin | yes, for the part that moves | no |
| Drift risk | none | highest: every rule decided 2026-12-19 and -20 is in Kotlin and tested; a copy must be proven equal | contained to the moved part, if it is pure and has fixtures | none |
| Who maintains | the existing code owners | a second language and its toolchain, forever | same, for less code | build config |
| Plugin users need | Java 21, or a bundled runtime | nothing | nothing, if the whole plugin path moves; else the JVM too | nothing |

### Benefits, measured and not

What the headless engine measured (4 vCPU, 16 GB, Java 21; single runs, about ±20%):

| Measure | Result | What it says about Rust |
| --- | --- | --- |
| JVM start | 0.17 s | Native start would save at most this. Small. |
| `cues`, tiny bank | 1.2 to 1.3 s, about 300 MB | The 1 s above JVM start was not profiled. It is bank open plus the cue search, so it may be class loading, SQLite, or the app's classes; unknown. |
| `cues`, 200 KB-chat bank | 3.3 to 4.8 s, about 900 MB | Scales with bank size, not with the JVM. `BOUNDED_MEMORY.md` says the store no longer caches the bank (the budget holds one decoded copy and advances it by the rows added), the consolidators still read it whole through that copy, and the keyed recall path is behind a flag, off by default. A port that copied the whole-bank read would keep this; one built on keyed reads would not, but neither is measured. |
| bank + drain, 200 KB chat | 44 s, 681 MB, 6,988 memories, 142 MB bank (about 700 times the chat) | Mostly consolidation work and bank growth. Whether Rust would be faster is **not measured**. The 142 MB size is a property of the data model and is the same in any language. |
| second drain | 6,988 to 7,006 memories | A behaviour of the layer (idle upkeep adds memories). A port must decide to copy or fix it. |
| distribution zip | 537 MB; `onnxruntime_gpu` 380 MB, Skiko 42 MB, `shared-desktop` 35 MB, `sqlite-jdbc` 11 MB | Almost all of it is not the engine. The same `cues` ran in the same 1.2 s on a classpath of 86 MB of jars without ONNX, Skiko, JOGL and gluegen. A lean jar or jlink image is not built, so its real size is **not measured**; the HEADLESS doc estimates "a few tens of MB plus a JRE", which is an estimate. |
| JVM needed | Java 21 | The cost option C or D removes. |

Where a native build would plausibly gain, labelled as inference and not measured: no JVM install; lower base memory (the 281 to 323 MB tiny-bank peak is mostly JVM and loaded classes, probably); a smaller download. Where it would not: the bank size, the drain's algorithmic work, and the time the layer spends in SQLite (the C library either way).

ONNX Runtime options, from the docs: the app's runtime is ONNX Runtime, with the GPU build on desktop. The headless engine does not need it. For a Rust plugin the options are (1) skip MiniLM and use the hashing embedder only, as the headless engine already does; (2) bind ONNX Runtime from Rust (C++ again, and the Rust plan forbids it in the core); (3) a pure-Rust model runtime, **not evaluated**. The first option costs nothing and is what runs today.

### Option D

The repository's docs do not mention GraalVM, native-image or similar, and the engine depends on JNI libraries (`sqlite-jdbc`, ONNX Runtime) and on reflection-style loading in the app's classes that nobody has checked. D cannot be supported from the docs. It is listed so it is not forgotten; it would need its own spike (build the `cues` command as a native image and run the same fixtures), and the first thing to check is whether `sqlite-jdbc` and the app's startup wiring build at all.

## Recommendation

1. **Option A now.** Keep the plugin on the JVM engine. It is the same code as the app, so there is no drift, and its measured start cost (0.17 s JVM start, about 1.2 s for a first `cues`) is small next to a chat turn.
2. **Spend the effort on the costs a port would not fix**, in this order: build the lean packaging (it removes the 380 MB ONNX runtime from the plugin download); read the bank by key in `cues` (the flagged subgraph recall in `BOUNDED_MEMORY.md`) and measure RAM again; make cue ties deterministic; decide what a second drain should do.
3. **Write the bank format as a language-neutral contract with test vectors** (schema, JSON bodies, vector bytes, `hashCode`, index file, git layout). It costs little, the plugin needs it anyway, and it is what makes C possible later without a rewrite.
4. **Reopen C** (a Rust reader/writer and recall path for the plugin, banks cross-checked on shared fixtures) only if the decision below goes against a bundled JVM, or if the lean packaging still leaves the plugin too heavy. B is not recommended: it is the largest cost and the drift risk is total, for benefits the numbers do not yet show.

**The decision that most changes this:** may the plugin require or bundle a Java 21 runtime? If yes, A holds. If the plugin must be a single small native file with nothing to install (the Rust plan's Termux and no-JVM goal), A cannot meet it and C becomes the question.

## The cheapest measurement that would settle it

Two throwaway steps, each a day or less, neither committed to the product:

1. **Lean Kotlin baseline.** Build the lean jar or jlink image of the `cues` classpath (the 86 MB set) and record its size, start time and peak RSS on the same tiny and 200 KB-chat banks. This tells whether the JVM cost is acceptable once the 380 MB is gone, which is most of the question.
2. **Rust recall prototype.** Export the 142 MB bank's nodes and vectors, and write a throwaway Rust program (BM25 over node text plus brute-force or int8 vector search, hashing embedder, `rusqlite`) that answers the same cue and prints time and peak RSS. Compare it with step 1 on the same bank and the same cue text, comparing hit sets and scores, not strings. If it is not clearly better on RAM and time once the Kotlin side reads by key, the port is not worth it. If it is, the same prototype is the start of option C's reader.

A third check, for option D: build `cues` as a native image and see whether it runs at all.

## Not settled here

- What a Rust version would cost in time and RAM: not measured, no estimate offered.
- Where the first second of `cues` goes: not profiled.
- Why equal-score tags reorder between runs.
- Whether a pure-Rust runtime can run MiniLM.
- The git bank, key and encryption design in either language.
