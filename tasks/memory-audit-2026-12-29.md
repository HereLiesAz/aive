# Memory layer audit, 2026-12-29

The reports of the Glee auditors as they gave them. Findings are claims to check, not rulings.

## Pass 1: recall, banks, controller

**Memory layer audit of `/home/user/aive` (container copy, HEAD 201858647).**

**The job you set is not finished.** You asked for every memory-layer file read in full, and I read about 21,000 lines, far short of all of it. The unread areas are listed at the end. Treat every area not listed as read as unaudited.

Nothing was changed, built or run. Every finding comes from reading source. "CONFIRMED" means I traced the code path, not that I reproduced it.

In short paths below:
- `R/` = `/home/user/aive/rust/crates/aive-memory/src/`
- `F/` = `/home/user/aive/rust/crates/aive-ffi/src/`
- `K/` = `/home/user/aive/shared/src/commonMain/kotlin/com/hereliesaz/geministrator/memory/`
- `D/` = `/home/user/aive/docs/`

#### BROKEN

**1. Meaning-based recall cannot see ancestor banks when a model embedder is used.** `R/recall/engine.rs:544`
- Failure: Kotlin saves each ancestor's missing vectors into that ancestor's own file. Rust loads saved vectors only from the run's own bank. A child run's semantic search therefore has no vectors for anything it inherited.
- Evidence: `K/NativeBackedMemoryTool.kt:129-139` saves through `bank.store.vectors` per physical bank. `engine.rs:544` is `self.own().load_vectors`. The shortlist re-score (`:637-640`) and second-stage re-rank (`:663-665`) are also own-bank only. Rust cannot run the model to make the missing ones.
- CONFIRMED.

**2. "A shared bank is never written, not even a cache" is false.** `K/MemoryLayerController.kt:945-946`
- Failure: the wrapper overrides `vectors` to null, but uses `MemoryStore by store`, so `physicalBanks()` delegates to the inner store. That returns `PhysicalBank(this, this)` (`K/MemoryStore.kt:174`) with the real vector store. `saveMissingVectors` then writes into other runs' banks.
- Also false: `K/NativeBackedMemoryTool.kt:120-121` ("a shared bank ... recalls by words"), and `K/MemoryLineage.kt:19` ("nothing is ever written into an ancestor's bank").
- CONFIRMED.

**3. Superseded memories are hidden from recall, against your rule.** `R/consolidate/rewrite.rs:557`
- Failure: condensation writes a `Supersedes` link to every source. The sources then drop out of the active set, BM25, the semantic index, clustering and bridge folds.
- Evidence: `R/bank/model.rs:351`, `R/recall/index.rs:173-175` and `:184`, `R/recall/engine.rs:555-567`, `R/consolidate/condense.rs:93` and `:316-330`.
- The docs endorse it: `D/Memory-layer.md:101-103` and `D/Memory-for-agents.md:47-ish` ("superseded memories fade from default recall").
- CONFIRMED.

**4. The salience clerk deletes content and deduplicates.** `R/consolidate/text_clerks.rs:283`
- Failure: non-prompt, non-action sections are dropped if they are under 12 characters (`:170`), an acknowledgement, under 30% letters or digits (`:180`), tool noise, or "few words". So a reply of "yes" or "use v2" makes no memory.
- Exact-key duplicates (`:292`) and near duplicates at Jaccard 0.8 (`:304`) are dropped. Two sentences differing in one value can be that similar.
- `.take(MAX_MUTATIONS)` (`:360`) silently discards every kept section past the cap.
- `collapse_repeated_lines` (`:279`) removes lines from the text, user prompts included, because it runs before the prompt exemption.
- The owner design says "no deduplication" (`D/Memory-Layer-Owner-Design.md:58`).
- CONFIRMED.

**5. Recall trims by relevance everywhere, against your rule.**
- `R/recall/engine.rs:38` and `:649`: meaning matches under cosine 0.45 are discarded. I found no measurement behind 0.45 or the fusion weights (`:29-44`).
- `engine.rs:815` and `:849` truncate seeds; `:1188` takes `max_results`.
- `R/recall/index.rs:24`: hub members past a window of 32 are not expanded.
- `K/MemoryLayerController.kt:2773` and `:2831`: 6 hits.
- `:3205-3206`: stopword and common-word filtering, 12 cue words.
- `K/MemoryGist.kt:64`: a 6,000-character block that drops whole hits.
- CONFIRMED.

**6. Importance verdicts decide ranking and how much of a memory is shown.** `K/MemoryGist.kt:26-28`
- Failure: at Detail depth, the number of characters shown is `size × f(salience, confidence, strength)`. A low-scored memory is cut to 400 characters.
- Salience is invented per source type (`R/consolidate/salience.rs:163-214`, for example AgentNote 0.8 over UserPrompt 0.75 at `:177-178`).
- Recall also fuses by salience, confidence and recency (`engine.rs:286-293`, `:1065-1079`).
- The design says "no per-memory trust or importance verdicts" (`D/...Owner-Design.md:59`).
- CONFIRMED.

**7. Cue words are ASCII only and at least four characters.** `K/MemoryLayerController.kt:3492`
- Failure: `[a-z][a-z0-9_-]{3,}` means "fix the CI bug in the API" never seeds a word search for "fix", "bug", "API" or "CI". Non-Latin text seeds nothing, and accented words are split.
- The keyword trigger table is a separate path and only catches phrases already registered.
- CONFIRMED.

#### RAM and storage (your size rule)

**8. Both memory budgets count only nodes.** `R/bank/budget.rs:87-88` and `K/BankSnapshotBudget.kt:53`
- Failure: the episodes holding full chat text, plus sections and edges, are free. A bank of long chats not yet consolidated has 0 nodes and is never evicted.
- `trim` also never evicts the current bank (`budget.rs:92-94`).
- CONFIRMED.

**9. A bank is decoded twice, and the comments say once.** `K/MemoryBanks.kt:248-249`
- Failure: Kotlin holds a decoded snapshot under a 60,000-node budget, and Rust holds its own under 250,000.
- The comment "The same object is what recall's index of the bank holds, so a bank is in memory once" is false. So is `K/MemoryLineage.kt:422` ("shared with recall's index"). `BankSnapshotBudget.kt:12` says recall is Rust's.
- CONFIRMED.

**10. Rust eviction can free nothing, and lineages repeat the same ancestor.** `R/recall/engine.rs:256` and `:486-507`
- Failure: the recall view holds `Arc`s to the snapshots the budget "drops". `F/memory.rs:189` keeps 16 lineages, each building its own `BankRecall`, so a common ancestor can be indexed up to 16 times.
- This contradicts "one recall index per physical bank ... shared by every lineage view" (`D/architecture/BOUNDED_MEMORY.md:98`).
- CONFIRMED.

**11. Nothing in the paths I read uses representatives to keep memories out of RAM.**
- Recall decodes and indexes every memory of every bank it searches.
- The drain calls `layerFor(workflow).store.read()`, a whole-bank decode, for every bank with work, just to pick the next queue entry (`K/MemoryLayerController.kt:1397`; `K/MemoryShortTerm.kt:9`). `queueEntries` by key already exists.
- Every Rust consolidation call also decodes the whole bank (`F/consolidate.rs:195-199`).
- The selected lineage's merged snapshot is pinned in `published` (`Controller:321-325`).
- A missing pair summary makes recall read the whole lineage once per edge (`K/NativeBackedMemoryTool.kt:196-199`).
- CONFIRMED for these paths.

**12. Hashing vectors are never persisted through the FFI.** `R/recall/engine.rs:599`
- Failure: recall opens banks read-only (`F/memory.rs:403`), so `let _ = self.own().save_vectors(...)` fails silently. Every cold open re-embeds everything.
- The comment says a failure "only costs the next start the work", but it fails every time on this path.
- CONFIRMED.

#### Literal-text rules

**13. Tags are not literal chat keywords.** `R/consolidate/analyzer.rs:897-967`
- It adds broader WordNet terms.
- It derives verbs (`:1084`, `:1218-1259`) and implied tags such as "commit", "gradle task" and language names (`:973-1041`, `:1371-1444`).
- It expands acronyms (`:793-817`), replaces text with lexicon canonical forms (`:745-749`) and makes "not X" tags (`:1193-1198`).
- `R/consolidate/clerks.rs:497-577` adds category labels that need not appear in the chat.
- CONFIRMED.

**14. Summaries and gists are rewritten text.**
- `R/consolidate/clerks.rs:456-474` joins phrases with "; ", capitalizes and adds a period. Phrases that do not fit are left out.
- `R/consolidate/pair_summary.rs:31-33` inserts "A: ", "B: " and "Same question, different answers:".
- `R/consolidate/rewrite.rs:266-281` deletes function words and `:363-372` rejoins clauses; `:25-58` shrinks memories toward 20%.
- CONFIRMED.

#### UNSOUND

**15. The bank revision check is outside the write transaction.** `R/bank/store.rs:1039-1054`
- Failure: two connections both read revision N, both pass, and both write N+1. A reader already at N+1 then treats the bank as unchanged and misses the second writer's rows.
- PLAUSIBLE: I did not establish that two writers share a bank in a shipped setup.

**16. One failing pair summary can block all of them.** `F/consolidate.rs:331-343`
- Failure: `summary_for(..).map_err(refused)?` aborts the batch, and `pending()` is oldest first. The same edge fails again each pass.
- The abort is CONFIRMED. That a real edge can fail validation is PLAUSIBLE; I have no concrete input.

**17. A parent only finds a child's memories through a shared project or repository.** `K/MemoryLineage.kt:203-212`
- Failure: with no project, `heredityOf` is empty and a parent run never searches its child.
- PLAUSIBLE as a violation: the design says "available to all of its ancestors and children" (`D/...Owner-Design.md:28-29`), and "ancestors" may mean the run/project/repository levels.

#### ROT and UNSUPPORTED

All CONFIRMED.

- `D/Memory-for-agents.md:5` says memory has no off switch. `:47` says it can be turned off through `MemoryLayerSettings.enabled` in Settings. `MemoryLayerSettings` has no such field.
- `D/Memory-for-agents.md:47` caps summaries at 400 characters at the deepest level. The code allows 1,500 (`K/MemoryGist.kt:14`, `:28`).
- `D/Memory-layer.md:1081` says imported chats are "redacted before storage". I found no redaction in the import path or parser. `K/MemorySessionObserver.kt:426` states the opposite policy for sessions.
- `K/MemoryLineage.kt:27` says nothing is "cut to a limit (storage is never the concern)". `:268` caps habit neighbours at 12, and your rule makes storage a concern.
- `R/consolidate.rs:52` says "nothing is superseded in place, deleted or deduplicated". Findings 3 and 4 show otherwise.
- `F/memory.rs:1-10` still says Kotlin writes `Memory.sq` and that the Kotlin recall tool is the oracle. `R/bank.rs:1-6` says the same about the schema. `BOUNDED_MEMORY.md:7` says both were removed.
- `R/recall/engine.rs:317-318`: a doc comment sits on the wrong method.

#### Dead or unreachable (PLAUSIBLE; callers not exhaustively searched)

- `with_summarizer` (`engine.rs:332`) has no caller in `aive-ffi` or `aive-memory/src`, so Rust's recall-time pair-summary fallback does not run in the app.
- The HNSW branch looks unreachable from recall, because `engine.rs:534` always passes `has_saved_vectors = true` to `new_index`.

#### Checked, nothing to report

- `R/bank/index_file.rs` writes by atomic rename (it does not fsync).
- Incremental `read_since` prefix logic holds with a single writer.
- `LineageMemoryStore.commit` refuses other runs' episodes and checks referenced ancestor nodes exist.
- `bankKeeperMemory` and `importChatArchives` add only and replace nothing.

#### Files read, with line counts

**Docs**
- `D/Memory-Layer-Owner-Design.md` 69
- `D/architecture/BOUNDED_MEMORY.md` 159
- `D/Memory-for-agents.md` 80

**Rust, under `R/`, all read in full**
- `bank.rs` 19
- `bank/budget.rs` 124, `index_file.rs` 203, `terms.rs` 236, `store.rs` 1368, `model.rs` 633, `lineage.rs` 556
- `consolidate/condense.rs` 615, `analyzer.rs` 1847, `clerks.rs` 828, `rewrite.rs` 572, `salience.rs` 329, `pair_summary.rs` 364, `text_clerks.rs` 797
- `recall/engine.rs` 1264, `index.rs` 915, `bank_recall.rs` 273, `vectors.rs` 499, `assoc.rs` 99, `bm25.rs` 255, `hnsw.rs` 463

**FFI, under `F/`**
- `memory.rs` 1105, `bank.rs` 991
- `consolidate.rs`: **partial**, lines 1-900 of 1268

**Kotlin, under `K/`, all read in full**
- `MemoryLayerController.kt` 3595, `NativeBackedMemoryTool.kt` 212, `NativeMemoryRecall.kt` 96, `MemoryLineage.kt` 623
- `MemoryGist.kt` 88, `MemoryShortTerm.kt` 46, `BankSnapshotBudget.kt` 82, `MemoryBanks.kt` 362

#### Not read (grep hits or single lines do not count)

- **Kotlin common memory:** 103 of 111 files, about 16,700 lines, including `MemoryConsolidation.kt`, `MemorySummaryTree.kt`, `MemorySessionObserver.kt` and `MemoryModels.kt`.
- **Kotlin procedural:** all of `K/procedural/` (28 files, 3,344 lines).
- **Platform code:** the Android, desktop and CLI memory files.
- **Rust:** all of `habits/`, the rest of `aive-memory/src` (including `bank/codec.rs`, `consolidate.rs` apart from single lines, the other consolidate modules and the embedders), the other FFI memory files, and all Rust tests, benches and fixtures.
- **Kotlin tests:** all of them.
- **Docs:** `Memory-layer.md` (1,081 lines; only searched lines), `RUST-MEMORY-SWITCHOVER.md`, `Memory-Web.md`, the other architecture memory docs, the archive, roadmap and changelog.
- **Tools:** training tools, notebooks, scripts and plugin code.

I therefore make no claim about test quality. To meet your parameter, a further pass has to read the list above. The memory-note tool was not available to me; I used only the index line about your size rule, and have nothing new to save.

**Verdict:** the parts I read break your rules on hiding, deduplication, trimming, judging, literal text and RAM bounds, and the audit is incomplete.

## Batch 1: FFI, consolidation, runtimes

Audit of batch01. I read all 36 listed files in full, changed nothing, ran no Gradle, cargo or tests, and worked on the container copy. "V" means traced in the code. "I" means inferred. Some findings lean on excerpts from files outside the batch, named where used. M = rust/crates/aive-memory/src/consolidate, F = rust/crates/aive-ffi/src.

**Owner-rule violations**
1. V. `F/consolidate.rs:595-596` (M/rewrite.rs:493-496, outside batch): condensation writes `Supersedes` from the version to every source. The test at :1238-1244 asserts three. `F/consolidate.rs:51` says "nothing is superseded in place".
2. V. Superseded memories are excluded from later work: `M/action.rs:527-553`, `M/lexical_assoc.rs:305-312`, `M/programmatic_assoc.rs:1063-1075`. M/condense.rs:93 (outside batch) does the same for clusters. `lexical_assoc.rs:113-126` and `programmatic_assoc.rs:380-402` retire them from the indexes.
3. V for the code, I for the arithmetic. The Salience clerk (`F/consolidate.rs:230`, M/text_clerks.rs:37 and 292-308, excerpt) drops exact and near duplicates at Jaccard 0.8. With word 3-shingles, two sections of 29 or more words that differ in one interior word score at least 0.8. So a later "port 9090" version of an earlier "port 8080" paragraph gets no memory. Text that counts as "technical" uses character 5-grams, with a different threshold length. `F/consolidate.rs:68` advertises the duplicate drop; `M/consolidate.rs:4` says repeats are not deduplicated. The Kotlin clerk is the stated oracle and is probably the same (not read).
4. V. `M/contrast.rs:547-577` `settles`: the newer memory wins and the older folds into it. Exposed as `newest_settles` at `F/consolidate.rs:446-475`. This is judging.
5. V. `providers/llm/.../TextGenerationMemoryManagerAgent.kt:134-143`: the model authors node text and tag text freely, assigns salience and confidence, and its `metadata` passes through unfiltered. Nothing checks that tags, summaries or gists are literal chat text, and nothing enforces the Condensation "CondensedFrom to every source" instruction (:210-213) here.
6. V. Other non-literal text: `M/pair_summary.rs` (excerpt) accepts model-engine summaries and adds labels. `M/lexicon.rs:1-2` turns synonyms and broader terms into tags. `M/code_semantics.rs:72-105` rewrites verbs ("remove" to "delete", "verify" to "test").
7. V. Relevance trimming:
   - `M/recollection.rs:231-242` links only the 3 most salient memories of a session; :174 caps co-recall links at 4.
   - `M/lexical_assoc.rs:144,161` and `M/programmatic_assoc.rs:1018-1023` drop "stop" groups; `lexical_assoc.rs:50` drops weights under 0.5.
   - `M/code_semantics.rs:23,204` caps hints at 64.
   - `rust/crates/aive-core/src/memory_draw.rs:70-134` hides spores over budget. This is display only.
8. V. Habits keep a judgment status: "Superseded" outcome (`F/habits_macros.rs:88`), `retired` override (`F/habits_formation.rs:111`), `superseded` stat (`F/habits_values.rs:236`).

**Bugs**
9. V. **Unreadable replay ledger fails open.** `F/habits_values.rs:155-158`, `F/habits_replay.rs:183-187` and `F/habits_macros.rs:311-312` use `unwrap_or_default()`. A corrupt ledger becomes an empty one, so the keeper's `operation_bounds` vanish and `eligible` (habits/replay.rs:1435) proposes a forbidden operation. `habits_replay.rs:4-6` promises the unreadable ledger is handed back; these three paths drop it.
10. V. **Test that cannot fail.** `F/habits_values.rs:374-380` passes `allowedExecutors`, but the field is `allowedExecutorKinds`. It then asserts only `.len() == 1`, which holds whether or not the bound works.
11. V. `M/programmatic_assoc.rs:94-99,127-139`: the "commit" regex matches any 7 to 40 hex characters, including "1234567", "10485760" and "defaced" (regex run). The "path" regex matches "and/or" and "24/7". These become "exact-identifier" links at weight 0.98.
12. V. `M/lexical.rs:25-42` vs :43-85: "saved", "saves" and "saving" map to `persist`, but "save" stays `save`. "removed" maps to `delete`, but "remove" stays `remove`. The same action gets different keys. It also disagrees with `code_semantics.rs:92` ("verified" gives `test`, here `verify`).
13. V. `M/claim.rs:80-90`: apostrophes count as quotes, so "it's fine, that's all" yields the "value" `'s fine, that'`. This feeds condensation and summary claim checks.
14. V for the mismatch. Model removal leaves staging files behind. `AndroidMemoryLayerRuntime.kt:142` stages under `destination.name` (the shared-base id for adapter bundles), but `:125` deletes `.staging/<tag>/<role>`. Desktop has the same mismatch (`DesktopMemoryLocalModels.kt:79` vs :133). A failed install of an adapter model can keep hundreds of MB forever. Old release-tag directories are also never removed (I).
15. I. `AndroidMemoryLayerRuntime.kt:153,157-159,223-227`: only adapter bases get the `.installed-sha256` marker. The embedder and summary model are non-adapter. Process death during the `copyRecursively` fallback leaves a partial `model.onnx` that is accepted as installed. Desktop marks all of them.
16. V. `AndroidMemoryLayerRuntime.kt:271-275` and :295: `isAvailable`, and every generate and embed call, go through `ensureInstalled`, which downloads the model. So an availability query or inference can start a large download. Desktop explicitly never does (`DesktopMemoryLocalModels.kt:47-49`).
17. I (the UI dispatcher comes from MemoryModelsPanel.kt:228, which uses `NonCancellable` without changing thread). `DesktopMemoryLocalModels.kt:346-365` calls `summaryEngines.engine()` (model load) and `refresh()` (file walk) on the caller thread. Android wraps the same work in `Dispatchers.IO` at :593 for exactly this freeze.
18. V. `MemoryCommand.kt:162-171`: staged shards are keyed by run, not session. Shards staged with `--session A` are banked into the next bank call, including one with `--session B`.
19. I. `HeadlessMemoryEngine.kt:60-68`: read-only `cues` copies the live database and then its WAL without the lock. A checkpoint between the two copies can lose committed rows or give a corrupt copy.
20. I. `F/consolidate.rs:330-343`: pair summaries go oldest first and one failing link aborts the whole batch. That link stays at the head, so every later pass fails on it and no later link gets a summary.
21. V. `F/consolidate.rs:491` uses `Policy::default()` for condensation plans and ignores the keeper's policy. Its caller is test-only.
22. V. `AndroidMemoryLayerRuntime.kt:814-818` and `DesktopMemoryLocalModels.kt:199`: cached LoRA tensors (about 35 MB each, up to 3, per the comment) are never closed on runtime close or model removal. Minor: tensors leak on an unsupported embedding input (`Android:494-511`).

**Unbounded**
23. V. `F/consolidate.rs:195-199`: every pass except `consolidate_clerk` loads the whole bank into RAM. `pair_summary_texts` and then `consolidate_pair_summaries` each load it. `HeadlessMemoryEngine.kt:128` does the same, per bank. This breaks "representatives aid lookup".
24. I. `M/programmatic_assoc.rs:464-472`: "latest" evidence puts the weight's bits in the edge id, so each strength change adds an edge and keeps the old one. Temporal and valid-time buckets add further parallel edges per pair.

**False or stale claims**
25. V. `M/language.rs:1-4` says the Rust port does not load WordNet. `F/consolidate.rs:236-243` uses the loaded one.
26. V. `M/consolidate.rs:8-9` says the bank types have not landed and the adapter is "a From impl away". `adapter.rs` exists with plain functions.
27. V. `F/consolidate.rs:9-11` and `F/habits.rs:7` say slice 4 has not landed. `HeadlessMemoryEngine.kt:75` says every bank is Rust's (slice 7).
28. V. `M/action.rs:16` says the fold "judges nothing and removes nothing", but it filters out superseded and folded memories (finding 2).

**Uncalled code and duplication** (report only, nothing to delete on this basis)
29. V by grep. No non-test caller: `consolidateClerkNatively`, `consolidateCondensationPlansNatively`; Rust `LexicalIndex`, `ProgrammaticIndex`, `RecollectionLinker`, `ClerkSummarizer`. The app still runs the Kotlin versions, so there are two implementations of each.
30. V. Duplicated helpers:
    - Java string hash, UTF-16 compare and FNV: `bank/codec.rs:9,19,113` and `M/kt.rs:13,99,109`.
    - Negation lists: `claim.rs:103` and `contrast.rs:70` (they differ by "nor").
    - Three stopword lists: `bridge.rs:100`, `lexical.rs:125`, `contrast.rs:76`.
    - Model installer, LoRA adapter cache and embedding pooling: copied between the Android and desktop files.
31. V. Dead statements: `microagent.rs:276` (`let _ = object`) and `programmatic_assoc.rs:962-965`.

**Checked, nothing worth reporting:** `Cargo.toml`, the three benches (the bank bench does model its links as `Supersedes`), `kt.rs`, `minhash.rs`, `epoch8.rs`, `model.rs`, `adapter.rs` mappings, `bridge.rs` (read-only), and the `habits.rs` store boundary.

**Verdict:** the layer still writes and honours `Supersedes`, drops near-duplicates and lets models author memory text, all against the owner's rules, and the replay ledger fails open.

**Files read in full (36), under /home/user/aive:**
- `androidApp/src/main/kotlin/com/hereliesaz/aive/AndroidMemoryLayerRuntime.kt`
- `cliApp/src/main/kotlin/com/hereliesaz/geministrator/cli/`: `HeadlessMemoryEngine.kt`, `MemoryCommand.kt`
- `desktopApp/src/main/kotlin/com/hereliesaz/geministrator/DesktopMemoryLocalModels.kt`
- `providers/llm/src/commonMain/kotlin/com/hereliesaz/geministrator/providers/llm/TextGenerationMemoryManagerAgent.kt`
- `rust/crates/aive-core/src/memory_draw.rs`
- `rust/crates/aive-ffi/src/`: `consolidate.rs`, `habits.rs`, `habits_formation.rs`, `habits_macros.rs`, `habits_replay.rs`, `habits_values.rs`
- `rust/crates/aive-memory/`: `Cargo.toml`, `benches/{bank,hash_order,utf8_hash}.rs`
- `rust/crates/aive-memory/src/`: `bank/codec.rs`, `bridge.rs`, `consolidate.rs`
- `rust/crates/aive-memory/src/consolidate/`: `action`, `adapter`, `claim`, `code_semantics`, `contrast`, `epoch8`, `kt`, `language`, `lexical`, `lexical_assoc`, `lexicon`, `microagent`, `minhash`, `model`, `programmatic_assoc`, `recollection` (all `.rs`)

Nothing new for memory.

## Batch 2: consolidation, habits (Rust)

All 45 files in batch02 read in full, from the container copy. Nothing changed. No cargo or Gradle run, so every finding comes from reading the code; caller claims come from grep. Paths are under `/home/user/aive/rust/crates/aive-memory/src/`. "Verified" means traced in the code, "inferred" means reasoned but not executed. Glee was had.

#### Owner-rule violations

1. **[BROKEN] `consolidate/variant.rs:144-154` hides superseded memories.** `claims_of` drops every `Supersedes` target from both contrast passes. A superseded claim never gets a divergence or variant again. The module doc (line 7) says nothing "removes, edits or hides a memory". Verified.

2. **[BROKEN] `habits/formation.rs:434-443` lets a model's line retire history.** `HABIT-DECISION: <op> | supersedes | why` in any role agent's output (`decisions.rs:48`, `observers.rs:417-449`) drops all earlier uses from counts, slot values, contrasts and environments. The habit stops being offered. That is a clerk judging, plus replacement status (`version`, `earlier_uses`). Untrusted-input tasks are excluded, ordinary ones are not. Verified.

3. **[BROKEN] `habits/replay.rs:1432` makes an "informs only" override block.** `formation.rs:106` says "It informs; it never blocks". An active override makes `eligible()` false, so event recall and replay skip the habit. A model writes the override. The test "not hidden or blocked" (`formation/tests.rs:623-624`) only asserts `offered()`. Verified.

4. **[BROKEN] `habits/formation.rs:573-590` retires an override on failed runs.** `alternative_uses` counts every use of the alternative, including failures. Three failed runs of the alternative set `retired`, which makes the original habit eligible again. `offers.rs:314-323` then drops the "Instead" text. Verified.

5. **[BROKEN] `habits/formation.rs:361` trims to the 64 most-used habits.** Every distinct MCP call is its own operation (content hash). With 64 habits at 3 or more uses, a new 3-use habit that loses the name tie, or any 2-use fold member, is cut and can never be recalled. Verified.
   - Other trims: 8 slot values (`formation.rs:644`; the test at `formation/tests.rs:133` claims a register of "every value"), 4 contrasts, 8 environments, 3 offers and 1500 chars (`offers.rs:12-13`), 2 sequences (`offers.rs:142`), 5 catalogue entries (`replay.rs:1472`), 3 cautions, 16 queued cue choices silently dropped (`cues.rs:254, 264`), 48 contrast candidates (`variant.rs:267`), 3 semantic neighbours.

6. **[BROKEN] Storage and RAM grow without bound.**
   - `replay.rs:1092-1097` rewrites the whole ledger JSON on every change. It holds every source run (inputs plus up to 8000 chars of output), every `seen` key and every template version, and it ignores save errors. `has_seen` is a linear scan (1099-1101).
   - `macros.rs:241-243, 340-342` writes a new sidecar artifact for each new event-filled value, even if nothing is ever run or used.
   - `macros.rs:602-633` reads the whole procedure store for each recorded action.
   - `observers.rs:753` `replayed` is never evicted.
   - `summary_chain.rs:696` builds a dense n×n matrix with no cap on n (10k paragraphs is about 800 MB; inferred arithmetic).
   - `variant.rs:230-236` tokenizes every claim into RAM for each episode.

7. **[BROKEN] Grouping and condensing use lexical similarity, not graph and vectors.**
   - `synthesis.rs:663-708` picks the condensation representative by tf-idf plus trigrams.
   - `similarity.rs:22-45` groups tags by key, alias or Jaro-Winkler, and `clerks.rs:745` calls it.
   - `similarity.rs:39-41` merges distinct names: "release-v1" and "release-v2" score 0.96 (hand-computed), over both 0.92 and the clerk's 0.75. Verified.
   - The vector associator `semantic.rs` has no non-test caller.

8. **[BROKEN] Tags, sections and summaries are not literal text.**
   - `tagging.rs:142-154` emits lemmas ("broke" becomes "break"), lowercased.
   - `synthesis.rs:310-326` assigns lexicon category labels that the chat never said.
   - `section.rs:325-327` joins sentences with a space, then splits, so paragraph and newline structure is lost in oversized prose, code indentation at line starts included.
   - `synthesis.rs:265-281` deletes clauses and appends "…".
   - `summary_chain.rs:407-425` still accepts model-written summaries.
   - `variant.rs:323` invents the node text "(nothing in this slot)".

#### Other bugs

9. **[BROKEN] `consolidate/synthesis.rs:727-734` condensation drops sentences that are not covered.** A sentence counts as covered if its content words are a subset of a kept sentence's, ignoring order. A sentence with no content words ("Is it up?") is vacuously covered and disappears. Verified.

10. **[BROKEN] `consolidate/section.rs:413-421` exceeds the limit by one.** `merge_small` tests `a+b <= max` but pushes a space. With max 200 and min 160, sentences of 150 and 50 split in the packer, then re-merge to 201. The module doc says the split "guarantees the limit". Verified.

11. **[ROT] `consolidate/section.rs:259` "at most `max_chars` (fences excepted)" is false.** A single long log, table or list line is never split. Diff hunks can reach about 2×max (line 299). Verified.

12. **[BROKEN] `consolidate/section.rs:344-349` corrupts text.** `chunked` cuts UTF-16 units and decodes lossily, so an emoji on the boundary of an unbroken run becomes U+FFFD. Verified.

13. **[BROKEN] `habits/observers.rs:264-272` clears the whole dedupe set past 4096.** "Each outcome is reported once" becomes false. The next observe of a live run repeats `decline` (`declines += 1`) and `record_miss`, which are not idempotent. Verified.

14. **[BROKEN] `habits/replay.rs:1468-1470` states the wrong count.** Action habits are eligible on `uses_since_decline`, but the catalogue prints `verified_uses`. An eligible action habit shows "0 reviewed and approved uses". Verified.

15. **[BROKEN] `habits/caution.rs:123-125` discards warnings.** `!hit(calm, s)` rejects any sentence containing "passed" or "succeeded". "The deploy step passed only after I edited the config by hand" is neither recognized nor sent to the clerk. Line 117 says only calm-only sentences are excluded. The `kblank` test beside it is redundant. Verified.

16. **[UNSOUND] `habits/replay.rs:856-875` can widen permissions.** Narrowing {A} by {B} gives an empty set, and empty means unrestricted (line 849). `bound` and `bound_operation` reject that case only because the result differs from the request. Verified.

17. **[UNSOUND] `habits/archives.rs:175` leaves imported evidence pointing at the old task run.** Traces get the prefix (145), evidence `task_run_id` does not. The test never checks it. Verified. Separately, importing one document three times counts as three uses and can make an ungated habit replayable (follows from the prefixing; inferred).

18. **[ROT] `consolidate/synthesis.rs:5-6` says WordNet is pinned off and adds no synonyms.** Lines 385-402 add them, and `clerks.rs:508` passes the WordNet in. Line 764 repeats the stale claim. Verified.

19. **[ROT] `consolidate/synthesis.rs:143` "up to `max_chars`" is not guaranteed.** `trim_summary` keeps the long text whenever a cut changes the claim signature. `replay.rs:636` also hardcodes "40%" although the share is configurable. Verified.

20. **[ROT] `habits.rs:8` "nothing is deduplicated and nothing is deleted" is false.** Receipts are deduplicated (`formation.rs:246-251`), as are cautions and refs, and cue queues and seen keys are dropped (`cues.rs:216-220`). Verified.

#### Smaller

- `time.rs:153-177` derives a validity end from `Supersedes`, which is replacement status, and has no caller anywhere. Verified.
- `time.rs:69-72`: any ISO date mentioned in the text replaces the memory's real time, including a future due date. Verified.
- `time.rs:73-74` rebuilds the episode map for every node. Verified.
- `semantic.rs:118-121` takes the top 3 before filtering unknown ids, so fewer links than available. `173-178` drops edges silently after 3 failed commits. Verified.
- `summary_chain.rs:437-439` diffs a shared counter, so concurrent calls miscount. Past 4096 cache entries a request can evict its own vectors (341-345). Inferred.
- `action.rs:274`: the regex matches "key", "auth" and "cert" inside names, so `author` or `keywords` arguments can never be replayed. Verified.
- `wordnet.rs` loads the whole lexicon into hash maps, RAM outside the "chats plus graph and weights" bound if that bound covers lexicons. Inferred.

#### Duplication and uncalled code (reported, not a case for deletion)

- **Duplicates:**
  - `TAG_ALIASES`: `similarity.rs:9` and `tagging.rs:242`.
  - `stated_date`: `time.rs:31` and `variant.rs:37`.
  - The secret-name regex: `action.rs:274` and `redactor.rs:144`.
  - `HabitChoice`: `cues.rs:175` and `observers.rs:640`.
  - The id sanitizer: `cues.rs:157-169` and `macros.rs:637-647`.
- **No non-test Rust or FFI caller:**
  - `variant::merge_mutation_for`, `time::valid_until_by_node`, `SemanticAssociator`.
  - `executor::dispatch`, `archives`, `log::entries`, `codex::actions_of`.
  - `macros::{add_proposed_tasks, plan_launch, record_action, habit_ref_task, habit_sequence_tasks}`.
  - The FFI header (`aive-ffi/src/habits_macros.rs:14-15`) says some of these stay in Kotlin, so they are two implementations.

#### Sound on reading
`strength.rs` arithmetic, apart from its `latest` policy, which counts only the newest edge. `temporal.rs` roll-up. `sentences.rs` indexing. `json.rs`. `kotlin.rs`. `redact.rs` keyed-scan advance. `executor.rs` journals before the call.

**Verdict:** the rules on hiding, replacement status, trimming, literal text and bounded size are each broken in this batch, and several of the code's own comments say otherwise.

#### Files read in full
- **`consolidate/`:** section, semantic, sentences, similarity, strength, summary_chain, synthesis, tagging, temporal, time, variant, wordnet (all `.rs`).
- **`habits.rs` and `habits/`:** action, action/tests, archives, archives/tests, caution, caution/tests, codex, codex/tests, cues, decisions, executor, executor/tests, formation, formation/tests, invocation, invocation/tests, json, kotlin, log, log/tests, macros, macros/tests, observers, offers, offers/tests, redact, redactor, replay (all `.rs`).

Outside the batch I only grepped or excerpted `clerks.rs`, `store.rs` and the FFI files to check callers. `replay/tests.rs` is not in the batch and was not read.

## Batch 3: habits store, UI, small memory files

Glee batch03. All 63 listed files read in full. Nothing changed, no Gradle, no tests run. V = traced in source, I = inferred. KT = shared/src/commonMain/kotlin/com/hereliesaz/geministrator; RS = rust/crates/aive-memory/src.

**Owner-rule violations**
1. V RS/habits/formation.rs:435-443 (variant at habits/trace.rs:49-53, button at KT/MemoryHabitsPanel.kt:253). "Replace" writes a `Superseded` deliberation, and every use at or before it is then filtered out of the habit's counts (declines too, :462-465). That is supersession status plus hiding.
2. V KT/memory/BisociationSource.kt:38-40. Any memory with an incoming `Supersedes` edge is dropped from pair search. BisociationSourceTest.kt:53 asserts the hiding.
3. V RS/recall.rs:1,13 and RS/recall/index.rs:173-175,218-224. Recall excludes superseded memories (`is_active` / `!is_superseded`). index.rs is outside the batch; I read only that region.
4. V RS/consolidate/epoch8.rs:115-123 (rust/crates/aive-ffi/src/summary_engine.rs:67, RS/specialist.rs:484). Summaries are Qwen-generated text, not literal chat text. Output is also silently cut at 768 new tokens (specialist.rs:27,317-327).
5. V KT/memory/DirectChatMemory.kt:111-126,168-178. Banks a composed "projection" of planner and reviewer output ("Returned initial plan (unverified proposal)", "Step …") instead of the chat text, omitting template inputs.
6. V KT/memory/BisociationSource.kt:29,41-42. Only the top 400 concepts by salience are considered. :113-125 then cuts each memory to 110 chars and strips characters before it reaches the planner.
7. V KT/memory/AttentionGatedRecall.kt:124-146. Recall is withheld below a similarity threshold, and on an interval and novelty window. This is relevance gating; docs/Memory-Layer-Owner-Design.md:59 says the layer does none.
8. V KT/SettingsMemoryPages.kt:45-49, with KT/memory/MemorySortPlanner.kt (outside batch). Idle creatures judge how relevant each memory is and reorder tied hits. Clerks are meant never to judge. The weights are capped at 2048 with the oldest dropped.
9. V Deletion: KT/memory/MechanismProposals.kt:36 drops the oldest proposal past 24; :31 cuts the note to 160 chars. KT/memory/DirectAttentionStore.kt:27-28,58,62 drops checkpoints past 64 or 7 days (advisory metadata, no memory text).
10. V Hidden from the user with no way to page:
    - KT/memory/MemoryInspection.kt:77-80, via SettingsMemoryInspect.kt:58: only the newest 24 memories can be opened at all.
    - KT/MemoryWebViewLogic.kt:84,145: links past 24 are unreachable, although the header shows the full count. :135 shows 6 sources. :154-159 returns 8 search hits, ranked by size.
    - RS/web.rs:260-271,937-949: keeps only the largest N nodes.
    - KT/SpatialMemoryDraw.kt:41-53: draw budget (rendering only).
11. V RS/habits/sequences.rs:24,191 truncates to 16 sequences. RS/habits/store.rs:814 truncates to MAX_HABITS.

**Unbounded (size/RAM rule)**
12. V RS/habits/store.rs:644 → 605-627 → 444-454. Every commit loads and validates the whole bank, then clones all four vectors to append one receipt. Cost and RAM grow with all history.
13. V Kept forever with no bound: receipts (store.rs:7-9,396-412 in tests), replay sources/seen (habits/replay/tests.rs:542-570), attempt journal (store.rs:847-849). store.rs:834-839 also loads every operation's executions into one Vec.
14. V KT/memory/AgentMemoryLayer.kt:53,56,72,75,103,113 and DeferredMemoryStore.kt:10: whole-bank `read()`, up to twice per packet. KT/memory/MemoryBackup.kt:18-21 holds every bank in one payload.

**Bugs**
15. V KT/memory/EmbeddingAssociationLinkerMicroAgent.kt:154-165. A cache hit computed before `putCached` can be evicted by the same call's inserts (FIFO, hits not refreshed, :168-175). `embeddingCache.getValue(key)` then throws. It happens once the 4096-entry cache is full and the hit is oldest. `process()` has the same fault at :73/:87/:92 (`requireNotNull`).
16. V KT/memory/MemoryAdditiveImport.kt:19,58 against ActionFold.kt:157 (Rust twin consolidate/action.rs:296). Import or restore prefixes every id (`imp-…:action:…`), but folded actions are recognised only by `startsWith("action:")`. After any import, folded memories stop being steps and never fold again. The folded text has no RESULT line, so the fallback parse fails too.
17. V KT/MemoryHabitOffers.kt:46-57 and MemoryHabitsPanel.kt:195-197,352. Read failures become empty lists, so the screen says "No habit is waiting" / no habits.
18. V RS/habits/store.rs:767,778,786 swallow an unreadable bank, so habits are silently computed from partial data. The module header (:5-6) says unreadable banks are not silently filtered; the struct doc (:755-756) says they are.
19. V KT/MemoryWebExport.kt:6-8 versus :16-31. The folder stamp is minute-resolution, so two exports within a minute share a folder, contradicting "a second export never numbers a file" (the numbering consequence is I).
20. I RS/recall/minilm_ort.rs:80-83. The tokenizer's own truncation applies and nothing chunks here, so grouping by vector would see only the head of a long text. I did not read tokenizer.json.

**False comments and docs**
21. V KT/MemoryHabitsPanel.kt:357-359 says approval is "for that version only" and each step still waits for its own approval task. MemoryHabitsPanelLogic.kt:34-35 approves per operation and adds reruns with no approval task; replay/tests.rs:698-699 agrees.
22. V KT/MemoryHabitsPanel.kt:131-132 says nothing here hides or blocks a habit. :397 revokes replay, and #1's button hides uses.
23. V KT/memory/AttentionGatedRecall.kt:9-31. The class KDoc is stranded above `AttentionCheckpoint`, which has its own KDoc at :32.
24. V KT/memory/MemoryAssociationStrength.kt:31 has two garbled sentences. :62-68 lets the newest "latest" edge replace older evidence, another supersession path (set at RS/consolidate/programmatic_assoc.rs:726,945,1007).
25. V docs/Memory-Layer-Owner-Design.md:65-66 says restore and import "both replace a bank's contents". MemoryAdditiveImport.kt:4-6 adds only.

**Dead code, duplication, weak tests**
26. V No production callers: AgentMemoryLayer.kt:80,91,95 (`refresh*Associations`) and :113 (`pendingEpisodes`). MemoryLayerController.kt:617 `episodesAround` has no dotted caller. `MemoryImportOutcome.Replaced` (MemoryImportLogic.kt:9) is never produced. Strings `memctl_export_choose` and `habitoffers_title` are unused.
27. V Kotlin and Rust copies of the same rules: ActionFold, MemoryAssociationStrength, drawnMemory (`drawnMemoryInKotlin` kept in commonMain as a test oracle).
28. V replay/tests.rs:607-615: the "window" case asserts only `sources.len() == 5`, so it passes if the window is ignored. :735: the name claims revocation is not deletion, but only "not approved" is asserted.
29. V store/tests.rs:431-436,510-543 use 4 operations, so the 16-sequence truncation and probably the habit cap are never exercised.

**Checked, nothing found:** pin.rs (wired through FFI), web_layout.rs, embedder.rs hashing, pooling, LoRA parsing bounds, ActionFrameText round-trip, EventCues bounds, Android bank and procedure store openers, additive restore keeping existing records.

**Files read in full:** the 63 in batch03.txt:
- rust/crates/aive-memory/src/: habits/{replay/tests, sequences, sequences/tests, store, store/tests, testkit, trace}.rs; lib.rs; ort_env.rs; pin.rs; recall.rs; recall/{embedder, minilm, minilm_ort, model_embedder}.rs; specialist.rs; web.rs; web_layout.rs
- shared/release-assets/memory-layer-epoch8.txt
- shared/src/androidMain/.../memory/: AndroidOrtInferenceRuntimes, AndroidOrtMemoryRuntime, AndroidSqlMemoryStore, procedural/AndroidSqlProcedureStore
- shared/src/commonMain/composeResources/values/strings_memory_controls.xml
- KT/: MemoryBankLogic, MemoryFlights, MemoryHabitOffers, MemoryHabitsPanel, MemoryHabitsPanelLogic, MemoryHabitsSectionLogic, MemoryImportLogic, MemoryInspectLogic, MemoryModelsPanel, MemoryProvenance, MemoryQueueLogic, MemoryWebExport, MemoryWebViewLogic, SettingsMemory, SettingsMemory{Banks, Import, Inspect, Pages, Queue, Responsibilities, Write}, SpatialMemoryDraw
- KT/memory/: ActionFold, ActionFrameText, AgentMemoryLayer, AttentionGatedRecall, BisociateAction, BisociationSeedPack, BisociationSource, ChatArchiveParser, DeferredMemoryStore, DirectAttentionStore, DirectChatMemory, EmbeddingAssociationLinkerMicroAgent, EventCues, LexicalMemoryTool, MechanismProposals, MemoryAdditiveImport, MemoryAssociationStrength, MemoryAttention, MemoryBackup

I also read docs/Memory-Layer-Owner-Design.md in full. Other docs were not in this batch and were not read.

Verdict: supersession and hiding are still live, summaries are model-written, and there are real crash and import bugs (#15, #16).

## Batch 4: consolidation, capture, summaries (Kotlin)

Batch 04 audit, on this session's checkout (/home/user/aive). Nothing changed, Gradle not run, no tests run. "Verified" means traced in source.

Paths are under /home/user/aive/shared/src/commonMain/kotlin/com/hereliesaz/geministrator/memory/ unless absolute. Short names drop the `Memory` prefix and `.kt` (so `Consolidation` = MemoryConsolidation.kt).

#### Broken: owner-rule violations

1. **Memories are marked superseded and hidden.** Verified.
   - Every condensation writes `Supersedes` from the new version to every source (/home/user/aive/rust/crates/aive-ffi/src/consolidate.rs:552; its test asserts 3 links for 3 sources).
   - Hidden at Consolidation:1292-1293, 1322-1345, 1452, 1548; TagKeywords:277-279, 346; History:5-6 ("never surfaces in default recall"); Store:96-101.
   - Models:185-193 says the source is superseded only on "genuine coverage" of every sentence, and that "sources stay active unless covered". Both are false.
   - `declinedCondensations` is a second persisted mark (Consolidation:531; Models:315).

2. **Condensation drops distinct sentences, then hides the source.** Verified. Synthesis:346-349.
   - A sentence counts as covered if its content words are a subset of a kept one. "A calls B" covers "B calls A".
   - Sentences past the cap (the larger of 1,200 and the base length) are also dropped.
   - The source is then superseded (item 1).

3. **The "settled" fold lets recency adjudicate.** Verified in Kotlin. Consolidation:608-621.
   - The newest wording becomes the version and the older, differing values are superseded.
   - This is a judgment about which claim stands.

4. **Lines with different values are deleted as "repeats".** Verified. SalienceFeatures:89-110, called from ProgrammaticMemoryClerks.kt:145.
   - `port 80 open`, `port 22 open`, `port 443 open`, plus any fourth line, share the template `port <n> open`. The 22 line is dropped.
   - Quoted values and paths are masked the same way.

5. **Clerks judge what to keep.** Verified.
   - Consolidation:1573 says "omit ... bookkeeping noise and transient chatter".
   - ProgrammaticMemoryClerks.kt:147 omits sections as noise.
   - SessionObserver:259 claims "Nothing the session says is judged away".
   - SortPlanner:63-70 asks a model to rate relevance.

6. **The same text is stored many times, far past the size rule.** Verified.
   - A bank request stores `userPrompt = text` and also chunks of `text` (Consolidation:1159-1179).
   - A session stores `userPrompt` on every episode and again as chunk 0 (Consolidation:1118, 1148). The comment at 1117 says it goes in once.
   - That prompt is a copy of the "Workflow objective" block or the task objective, which is banked again as a part (SessionObserver:159-183). That makes three copies.
   - Sections copy the chunks. Summary-tree leaves copy paragraphs verbatim (SummaryTree:76-83), with summaries at every level above.
   - Every link also gets a pair-summary node (SummaryTree:204-225).

7. **Summaries are not literal chat text.** Verified.
   - Rewrite:199-204 deletes "the/a/an/of/that/which/very/just/really" and cuts at a word.
   - Rewrite:194 joins clauses with "; ". The clauses it drops from the best sentence are not spilled (196).
   - Synthesis:73-88 deletes parentheticals and clauses and appends "…".
   - SummaryChain:204-215 puts an abstractive model first.
   - SummaryTree:281-313 adds "A:", "B:" and "Same question, different answers:".
   - Rewrite:8-41 is designed, progressive shrinkage of every rewrite.

8. **Tags are not literal keywords.** Verified.
   - TagKeywords:53-108 adds synonyms, hypernyms, hyponyms and siblings ("Noise is deliberate", line 14).
   - TechnicalLexicon:4-8 specifies canonical names, aliases and implied broader tags (its consumer is outside this batch, so that part is inferred).
   - MicroAgents:377 tells the noun clerk to "normalize, split ... or supplement".

9. **Grouping is not by graph and vectors alone.** Verified.
   - A fixed keyword taxonomy: MicroAgents:384-386; Synthesis:219-235.
   - Time buckets with per-level caps: TemporalIndex:11-20 (used only by `episodesAround`).

10. **Relevance trimming.** Verified.
    - CueWatcher:79, 91 stop common words from firing a recall.
    - TagKeywords:43-48 is gated by the attention dial; 81 caps at 64 keywords.
    - RecollectionLinker:99-102 links only the 3 most salient memories of a session.
    - SemanticAssociator:15-16, 43 uses threshold 0.75 and 3 links per memory. Neither number has a source.

11. **Records are deleted or overwritten.** Verified.
    - SortPlanner:116 `takeLast(2048)` evicts old role weights.
    - SortPlanner:108-116: an undecodable store reads as empty, and the next `record` overwrites everything.
    - CaptureJournal:94 has one `.corrupt` slot, so a second corruption overwrites the first.

12. **RAM is not bounded as ruled.** Verified in source, not measured.
    - `store.read()` materialises the whole bank on each consolidation step and upkeep pass: Consolidation:257, 375; RecollectionLinker:34; SemanticAssociator:37; SummaryTree:356, 399.
    - RecollectionLinker:24 `pairCounts` grows with the square of the ids and is never evicted.
    - Consolidation:232 caches up to 200,000 term sets.
    - DeliveryLedger:121, 156-199 adds one record per delivery forever. `all()` loads them all.

#### Broken: ordinary bugs

13. **Sharded chat text can silently drop out of memory.** Verified path; the trigger is a journal fault. SessionObserver:370-382.
    - After a shard is stored, its text leaves the capture (348).
    - If `journal.pending()` then returns empty (CaptureJournal:71-85 does so on any read or decode failure), the tail is enqueued without the shards and `shards = 0`.
    - `storedShards.size` is never compared with `capture.shards`.

14. **A transient journal read error wipes the journal.** Verified. CaptureJournal:71-75 returns empty, and 56-64 then writes back only the new changes over every pending session and shard.

15. **Sharding does not bound RAM.** Verified. CaptureJournal:56-64 decodes and rewrites the whole map, every shard included, on each write (about every 2 s per session). SessionObserver:479-483 claims the opposite.

16. **Backup file names keep backslashes.** Verified. BackupCrypto:191 builds the regex `[\/:...]`, where `\/` means only `/`. `a\b` becomes `a\b.aive-memory`.

17. **Ordinary prose is read as HTTP.** Verified. CodeSemantics:157 with 67-70 is case-insensitive: "delete all" adds "all" as a noun hint, and "put it" adds "it".

18. **Raw usage double-counts.** Verified. RawUsage:6 sums `userPrompt` and chunks, so a banked note reads as twice its size.

19. **Chunking can split a surrogate pair.** Inferred. Consolidation:1191-1197 cuts at a hard index and trims; lines 1367 and 1230 cut similarly. An emoji on the boundary would be corrupted.

20. **Contradiction guard sees only the first 512 tokens.** Inferred effect. Contrast:49-51. A differing filler later in a long memory is not detected as a contrast; the separate claim-signature check still applies.

#### Duplication and dead code (verified by `git grep`)

- CoRecall:17: the whole class is used only by a test. It duplicates RecollectionLinker, including the `co-recall:a|b:n` edge ids.
- ProgrammaticAssociations:61 `commitEdgesInChunks`: test-only, a twin of line 88.
- SummaryChain:43 `ClerkAbstractiveSummarizer`: no reference at all.
- TagKeywords:172 `MemoryKeywordIndex`: no reference.
- History:8 `historyOf` and Contrast:147 `bridges`: test-only.
- Per the owner's rule, delete only what was superseded. CoRecall and `commitEdgesInChunks` appear to be; I did not establish it for the others.

#### False doc and comment claims (verified)

- ModelsLogic:31-32: "MemoryClerkCatalog.RELEASED is empty". It holds the summary synthesizer (ClerkCatalog:26).
- LayerSettings:141-147: two pasted, contradictory docs. "No platform offers one now" is false: /home/user/aive/desktopApp/src/main/kotlin/com/hereliesaz/geministrator/DesktopMemoryLocalModels.kt:427 does.
- Rewrite:55: cites `MemoryRewrite.spillFor`, which does not exist.
- Rewrite:52: "refuses any rewrite over its limit". The Rust guard checks only mutations carrying `Supersedes` edges (/home/user/aive/rust/crates/aive-memory/src/consolidate/adapter.rs:257-264).
- Consolidation:1585: "the sources stay in memory" omits that they are superseded and hidden.

#### Checked, nothing found

- Backup crypto: envelope, AAD, KDF parameters.
- Model catalog SHA-256 strings in Epoch8LocalModelLibrary and ClerkCatalog: all 64 hex.
- Rewrite worked example: the limit comes to 453, consistent with "at most".
- MinHash probabilities (93%, 42%, 2%).
- "Four links reach 0.76".
- Shard recovery after restart (LayerController:562-590): shards and tail are recombined into one envelope.

#### Read in full (all 53 files in batch04.txt)

BackupCrypto, Bridges, CaptureJournal, ClerkCatalog, CoRecall, CodeSemantics, CompactTables, Compute, ComputeLane, Consolidation, Contrast, CueWatcher, DeliveryLedger, Dwell, Epoch8LocalModelLibrary, Epoch8ModelCatalog, History, HistoryKeyed, Inspection, LanguageResources, LayerSettings, LexicalAssociations, LexicalPairEvidence, LexicalSemantics, LogText, MergePlan, MicroAgentDeployment, MicroAgents, Models, ModelsLogic, PanelLogic, ProgrammaticAssociations, RawUsage, RecollectionLinker, Reembedder, RemindMeCommand, Responsibilities, Rewrite, RuntimeBridge, SalienceFeatures, Sectioning, SemanticAssociator, SemanticSweep, SessionObserver, SortPlanner, StatusLine, Store, SummaryChain, SummaryTree, Synthesis, TagKeywords, TechnicalLexicon, TemporalIndex.

Files outside the batch (AgentMemoryLayer, LayerController, ProgrammaticMemoryClerks, Rust, desktop) were only excerpted or searched.

Verdict: the layer in this batch hides, rewrites, trims and duplicates memory in direct breach of the owner's rules, and has a real silent-loss path in the capture journal.

## Batch 5: clerks, procedural (Kotlin)

Audit of the 85 files in batch05, on the container copy at /home/user/aive. Nothing changed and no Gradle. The only thing I executed was a plain-Java check of three regexes (e.g./accented tokens, acknowledgement). "V" means traced in code, "I" means inferred.

Paths: C = shared/src/commonMain/kotlin/com/hereliesaz/geministrator, M = C/memory, P = M/procedural, W = C/workflow.

#### Memory lost or altered (owner rules)
1. BROKEN, V. M/ProgrammaticMemoryClerks.kt:145. `collapseRepeatedLines` runs on every section, user prompts and actions included, before the exemption at :147. A prompt of three "open port N" lines keeps the first and last; the middle port is gone from the memory (MemorySalienceFeatures.kt:89-106, threshold 3). The raw episode remains.
2. BROKEN, V. M/ProgrammaticMemoryClerks.kt:147-158 drops contexts outright: under 12 chars, "noise", few dictionary words, or Jaccard >= 0.8 near-duplicates.
   - `ACKNOWLEDGEMENT` (:767) matches any period-free "let me check ..." note. "let me check: the failure is the missing gradle_key env var on the runner" matches (run in Java).
   - A long non-prompt correction differing by one "not" can be dropped as a near-duplicate (I).
   - Non-English prose can fail the dictionary test (I).
3. BROKEN, V. This Kotlin clerk set is what runs (M/MemoryLayerSettings.kt:185). The Rust port `consolidateClerkNatively` (M/NativeConsolidation.kt:32) has no production caller, only NativeCoreParityTest. So there are two clerk implementations, and the doc at :29 reads as if the native one serves.
4. Violation, V. Tags are not literal chat keywords:
   - lemma, canonical or WordNet text (MemoryTextAnalyzer.kt:350, 386-401);
   - invented broader terms, "command-line option", "gradle task", "not X" (:425, :465, :469, :578);
   - related-word keywords attached to tags (M/MemoryConsolidation.kt:362).
5. Violation, V. Gists are not literal:
   - phrases are composed "verb noun" (ProgrammaticMemoryClerks.kt:389);
   - the fallback summary joins, capitalises and drops past MAX_CHARS (:495-507);
   - model clerks' free text is stored as written, with model-supplied metadata merged in (M/StructuredMemoryMicroAgent.kt:154, 160). A model can therefore set keys such as `timeFrom`.
6. Violation, V. Superseded status exists and hides:
   - M/MemoryValidTime.kt:19-40 ends a memory's validity;
   - M/MemoryVariantRegister.kt:47-48 excludes superseded memories from contrast, although :22 says nothing hides;
   - P/RoleInstructionProposals.kt:76, 369, 422 has a `Superseded` status.
7. Violation, V. Deletion by cap:
   - RoleInstructionProposals.kt:346 (500 observations), :448 (200 decided proposals), :451 (800 dismissals, after which a dismissed line can be proposed again).
   - P/ProcedureStore.kt:226 keeps only 64 habits.
   - ProgrammaticMemoryClerks.kt:279, 390, 455, 532 silently drop tags, phrases, summaries and whole categories past budget.
8. Violation, V. Relevance trimming: top 4/6 links and thresholds (ProgrammaticMemoryClerks.kt:625, 646-649), semantic floor 0.45 (M/MemoryTool.kt:46), `maxResults = 12` (:37), 48 contrast candidates (VariantRegister:30, 94).
9. Violation, V. Grouping and judging beyond graph and vectors:
   - regex category taxonomy (ProgrammaticMemoryClerks.kt:565-581);
   - spelling, synonym and tf-idf linking (:622);
   - clerks declining to condense on numbers or negation (:683, 727);
   - salience scoring (:162), "is this a caution" (P/CautionRecognizer.kt:49), "is this a correction" (RoleInstructionProposals.kt:194).

#### Unbounded or whole-bank RAM
10. V. M/NativeBankRead.kt:44 decodes a whole bank into `MemorySnapshot`. The budget is a count of 60,000 (BankSnapshotBudget.kt:80), not "longest few chats". M/NativeBankMirror.kt:16, 22, 46 holds a second whole snapshot plus a file copy (file-less stores only, per its doc).
11. V. P/HabitReplay.kt:52-60, 110-115: the replay ledger keeps every source run with full inputs and output, plus every seen key. It is one string in settings, decoded again in RAM and passed across FFI on each edit. Comment :59 says "(bounded)" while :110 says nothing is dropped.
12. V. ProcedureStore.kt:19 says receipts are "Bounded", :39 says "Nothing is capped". `habitTraces` loads all of them.

#### Other bugs
13. BROKEN, V by code (interleaving not executed). W/NativeWorkflowHabitObservers.kt:66 reads the ledger text, :73 onward suspends, and :97 `adopt` overwrites it with no compare-and-set (HabitReplay.kt:161-162). A keeper revoke or decline made in that window is lost and the habit resumes replaying. `perform` uses CAS for exactly this.
14. BROKEN, V. M/ProgrammaticSemanticTaggerMicroAgent.kt:55-60 has no mutation budget: up to 64 tags per item at 2 mutations each, against a shared limit of 96 (MemoryMicroAgents.kt:176-177, `require`). A technical packet with more than 48 candidates throws. It only wraps model-backed taggers. The effect on the queue entry is I. Its tags also lack `conceptKey`, so phrases fall back to co-occurrence.
15. BROKEN, V (regex run). MemoryTextAnalyzer.kt:776: "e.g." and "i.e." are read as code tokens, then as paths (:480), so they become entity tags `p:e.g` and mark the text technical.
16. BROKEN, V on desktop JVM, I on Android. MemoryTextAnalyzer.kt:778-780: ASCII-only word classes split "café" into "caf" + "é".
17. BROKEN, V. P/CautionRecognizer.kt:31-34, 79: "The tests have not passed yet." has "passed" stripped as calm, matches no cue, and is also excluded from the clerk's candidates.
18. V. W/HabitFlagObserver.kt:74 reads only the first 4,000 chars, so closing warnings are lost; :138 cuts at 400. CautionRecognizer scrubs and keeps at most 3 sentences of at most 200 chars.
19. V. W/EventHabitCues.kt:53-57 and 82-84 mark an event seen before checking the 16-slot queue, so an overflowed habit cue is never retried. `requeue` (:104) can also drop, contrary to its "never dropped" doc.
20. UNSOUND, V by code. M/MycelialLayoutCache.kt:36 takes the radius from an arbitrary saved row, and rows for nodes no longer in the web are never rewritten, so it can be stale.
21. UNSOUND, V. M/MemoryTimeRange.kt:28-31 treats the first ISO date in the text as when the memory happened. "cert expires 2027-05-01" is dated 2027. MemoryValidTime uses a different time rule.
22. INCOMPLETE, V. `unreadableLedger` (P/NativeProcedure.kt:47) is returned by Rust and never read by the observer. Partly mitigated: the Kotlin ledger keeps the unreadable text at load.
23. V, edge case. P/ProcedureArchives.kt:66, 72: `(prefix + id).takeLast(n)` cuts off the uniquifying prefix on long ids, so a second import can collide.
24. V. shared/src/jvmArchiveMain/kotlin/com/hereliesaz/geministrator/memory/ChatArchiveFiles.kt:40: ZIP members not named conversation, chat, history or transcript are skipped silently whenever any other member matches.

#### Dead code (no production caller, V)
- `consolidateClerkNatively`
- `readBankNatively`, `readBankSinceNatively` (NativeBankRead.kt:27, 30)
- `generalizeReplayNatively` (tests only)
- `ContextualProcedureCatalog` (tests only)
- `memoryQueryTerms` (tests only)
- `EDGE_GROUP` (MemoryTool.kt:52, tests only)
- `memoryCategoriesOf`, `String.keyphrases`
- `validUntilOf`, `validAt` (tests only or none)

#### Duplication (V)
- Three copies of the id-slug function and of the source-id parsing across the clerk, tagger and structured agents.
- Two ISO-date regexes (MemoryTimeRange.kt:78, MemoryVariantRegister).
- Clerks in both Kotlin and Rust (finding 3).

#### Stale docs (V)
- P/ProcedureModels.kt:8, 136 speak of promotion and "no invoker exists"; P/ProcedureLifecycle.kt:7 says promotion was retired, and replay invokes.
- HabitReplay.kt:128 says a rollback needs fresh Keeper approval; :219 says replay asks for none (Rust behaviour not checked).

Not checked: tests, the Rust implementations (only spot-grepped), and whether the docs match beyond the in-code comments and BOUNDED_MEMORY.md's opening.

Verdict: the Kotlin clerk path still drops, rewrites and supersedes memory, against the owner's rules.

#### Files read in full (all 85 in batch05.txt)
- M: MemoryTextAnalyzer, MemoryTimeRange, MemoryTool, MemoryValidTime, MemoryVariantRegister, MemoryVectorEmbedder, MemoryVectorStore, MemoryWeb, MemoryWebLayout, MemoryWorkPlanner, ModelTextEmbedder, MycelialLayoutCache, NativeAssociation, NativeBankMirror, NativeBankRead, NativeConsolidation, NativeLexical, NativeMemoryBank, NativePin, NativeSummaryEngine, PerceptronPosTagger, PhysicalBank, ProcedureReview, ProgrammaticMemoryClerks, ProgrammaticSemanticTaggerMicroAgent, RecentlyUsedMap, RoleLessonBank, SecondModelEmbedder, SleepState, StructuredMemoryMicroAgent, WordNetLexicon
- P: ActionBody, CautionRecognizer, ContextualProcedureCatalog, HabitDecisions, HabitFormation, HabitInvocation, HabitLog, HabitOffers, HabitReplay, HabitSequences, NativeHabitFormation, NativeHabitMacros, NativeHabitReplay, NativeHabitValues, NativeProcedure, ProcedureArchives, ProcedureArtifact, ProcedureCandidateExtractor, ProcedureCandidateProposalService, ProcedureLifecycle, ProcedureModels, ProcedureParameterizer, ProcedureStore, ProcedureTrace, ProcedureTraceRedactor, ReplayTemplate, RoleInstructionProposals, SlottedActionBody
- C: persistence/InMemorySettings, persistence/InMemoryWorkflowPersistence, providers/HabitReplayAgentProvider
- W: EventHabitCues, HabitFlagObserver, HabitLaunching, HabitLiveFiring, NativeWorkflowHabitObservers
- desktopMain: DesktopOrtInferenceRuntimes, DesktopOrtMemoryRuntime, DesktopSqlMemoryStore, procedural/DesktopSqlProcedureStore
- jvmArchiveMain: ChatArchiveFiles
- jvmNativeMain: SpatialMemoryDraw.jvm; NativeAssociation, NativeBankRead, NativeConsolidation, NativeLexical, NativeMemoryBank, NativeMemoryRecall, NativeSummaryEngine; procedural NativeHabitFormation, NativeHabitMacros, NativeHabitReplay, NativeHabitValues, NativeProcedure (all .jvm.kt)

## Docs

GLEE: memory-layer docs, batch 09. All of this is from this session's copy (HEAD 201858647). Nothing changed, nothing built or run. V = I checked it in code or in both docs. I = inferred.

#### A. Against your rules (worst first)

1. **[BROKEN] Condensation hides every source, and three docs say it doesn't.** V
   - `rust/crates/aive-memory/src/consolidate/rewrite.rs:496-570` and `aive-ffi/src/consolidate.rs:596` add `Supersedes` to every source.
   - `rust/crates/aive-memory/src/recall/index.rs:217-227` then drops superseded memories from the recallable set.
   - `docs/Memory-layer.md:936`, `MEMORY_DETERMINISTIC_SEMANTICS.md:101` and `MEMORY_BANKING_AND_ATTENTION.md:327` say a source is superseded only if every sentence of it survives.
   - Failure: a sentence cut by the size fit disappears with its superseded source.
   - `Memory-layer.md:100-104` states the true behaviour, so it contradicts its own line 936.
   - `Memory-layer.md:105` and `TEMPORAL_MEMORY…:208` call this "fades from default recall". It is exclusion, not fading.
   - All of it breaks "no superseded status, nothing hidden". `Memory-layer.md:72-77` says nothing here hides or drops a memory, which is false.
2. **[BROKEN] The engine judges by recency.** `Memory-layer.md:258-270`: the newest member's wording wins and the older members become history. Code: `MemoryConsolidation.kt:608`, `condense.rs:77`. "No side is judged" (267) is not true of this. V
3. **[BROKEN] Size has no bound; the docs say the opposite of your rule.** `Memory-layer.md:391,537-542`, `MEMORY_GIT_BANKS.md:51`, `HABITS_AS_MEMORY.md:137` say storage is never a concern and raw history is kept for good. Condensing only adds (version, detail spill, tree, pair summaries, register). `HEADLESS_MEMORY_ENGINE.md:114,123` measured 142 MB for a 200 KB chat, about 700 times. No doc states your cap. V (docs); the growth is I from the add-only code.
4. **[BROKEN] Relevance trimming is designed in throughout.** V (docs)
   - Attention dial and novelty suppression: `BANKING:228-235`, `GRIP:152-160`.
   - Common-word and feature skipping: `GRIP:99,175`.
   - Habits read only the newest 12 banks: `Memory-layer.md:373-374`.
   - Salience drops noise and near-duplicates: `DETERMINISTIC:92`, code `ProgrammaticMemoryClerks.kt:151-156`, `text_clerks.rs:304`. This also contradicts `Memory-Layer-Owner-Design.md:58-60` ("no deduplication… no relevance gating").
   - The Web draws the top 1,200 notes (`Memory-Web.md:9`), then says "none held back" (14).
5. **[BROKEN] Summaries and gists are not literal chat text.** `DETERMINISTIC:98,120` drop function words and cut at a word. `Memory-layer.md:197-199` gives a 240-character gist. `RUST-MEMORY-SWITCHOVER.md:61,74` shows the released model writing its own sentences. V
6. **[BROKEN] Tags are not literal keywords.** `DETERMINISTIC:147-149` folds synonyms, adds implied tags and writes `not remove`. Code: `ProgrammaticMemoryClerks.kt:312-314`. `Memory-layer.md:803` adds WordNet trigger words (they are not tags, but they fire them). V
7. **[UNSOUND] Grouping is not by graph and vectors alone.** It uses lexicons, WordNet synonyms and siblings, claim signatures, text diff, time buckets and session scopes (`Memory-layer.md:90-95,130-136`, `DETERMINISTIC:99-100`, `TEMPORAL:66-134`). Representatives do not aid lookup either: tree nodes are never walked (`Memory-layer.md:646`, `GRIP:81`). V (docs)
8. **[UNSOUND] Marking and judging leftovers.**
   - `MemoryLayerController.kt:1472-1476` `discard` marks a queue entry Complete/"Discarded", so an unprocessed episode never becomes memory (exposed per `Memory-layer.md:726`). V for the code, I for the effect.
   - `passive-memory-tag-audit.md:23` has a model weighting notes by relevance (opt-in).

#### B. False claims about code (all V)

9. `PROCEDURAL_MEMORY_IMPLEMENTATION_PLAN.md:87`: `forgetEpisode` does physical deletion, "tests cover". No such function exists in `commonMain` or the Rust habit store. Line 75's procedure-store `clear` is not there either.
10. `HEADLESS_MEMORY_ENGINE.md:43`: cues search every retained bank. `MemoryLayerController.kt:936-941` stops at heredity unless `everyBank`. A plugin author would expect cross-project cues and get none. Line 138's own test description says the opposite of line 43.
11. `Memory-layer.md:1081`: imported chat "is redacted before storage". `importChatArchives` (`MemoryLayerController.kt:706-745`) passes `message.text` straight through. Line 568 says unscrubbed. Secrets in an imported archive are stored verbatim.
12. `SLEEP.md:76,85`: `allowsLongTerm` "nothing reads it". It is read at `MemoryLayerController.kt:1137,1453`.
13. `MEMORY_BANKING_AND_ATTENTION.md:1`: agent thinking is not banked. `MemorySessionObserver.kt:254-259` banks it. `GRIP.md:184` "Kept live, nowhere else" is wrong for the same reason.
14. `tools/memory_training/README.md:155`: no generative clerk is released or installable. `MemoryClerkCatalog.kt:26` releases the Summary Synthesizer.
15. `HABITS_AS_MEMORY.md:190-191` cites `Memory-Layer-Owner-Design.md` lines 243-245 and 259-264. That file has 69 lines. These are fabricated or stale citations offered as the basis for two "settled rulings".
16. `PROCEDURAL_MEMORY.md:185` names `workflow/HabitReplayObserver.kt`, which does not exist. Line 7 names `tasks/consolidation-plan.md`, which does not exist (it is in `docs/archive/`).
17. `DETERMINISTIC:43,157`: `RuleBasedMemoryLexicon` is used by the associators. The class is gone (`SWITCHOVER:172`).
18. `VECTOR_STORES.md:17,27,40` and `SLEEP.md:58` still use `GraphMemoryTool`/`SqlMemoryStore`, both removed. `HEADLESS:90` too.
19. `COLLECTIVE_COGNITION.md:82,129,162`: forget/retention controls, "disabled memory", "memory-layer reset". `MemoryLayerSettings` has no `enabled`, and your rule and `Memory-layer.md:713` say there is no forgetting.
20. `archive/Agentic Memory System Research.md:8`: the correction note says raw history is pruned if a retention cap is set. No cap exists.

#### C. Docs contradicting each other (V)

- `Memory-layer.md:344` "Memories themselves are never rewritten" vs `:100` "Consolidation rewrites the current memory".
- `GRIP.md:1` says co-recall edges are no longer written; `GRIP:105` and `Memory-layer.md:193-196` say they are.
- `GRIP.md:193` "Nothing outside the project is accessible" vs repository banks at `Memory-layer.md:366-379`.
- Gist ceiling: 400 characters (`Memory-layer.md:197-198`) vs 1,500 (`RECONSOLIDATION.md:26`, matching `MemoryGist.kt:19-20`). `RECONSOLIDATION:3` also says "Status: design" above a table marked built.
- `SWITCHOVER`: line 25 (store and observers still Kotlin) vs 116/131; line 66 (model chain runs Kotlin) vs 74; lines 114-115 (`GraphMemoryTool` live) vs 21/135; lines 118/120 vs rows 126/128.
- `PROCEDURAL_MEMORY.md:70` (habits read the newest 1,000 receipts) vs `Memory-layer.md:566-567` (every receipt counts). `PROCEDURAL_MEMORY:85` (forgetting, raw purge) vs `:178` (no forgetting). `PLAN:39` capture always on vs `:126` "stays off".
- `HEADLESS:5` and both Rust decision papers say the app keeps its Kotlin layer; `SWITCHOVER:7` supersedes that and only the cost-benefit paper is named.
- `MEMORY_GIT_BANKS.md:34-35,53`: scrubbing, forget, purge and a retention setting, against `Memory-layer.md:537-568`.
- `Memory-Layer-Owner-Design.md:65-66` calls import/restore bank replacement open; imports are now additive (`Memory-layer.md:555-560`).

#### Verdict
The docs describe a different system from your rules: append-forever, supersede-and-exclude, lexicon-driven and relevance-trimmed. They also make several flatly false statements about the code.

#### Checked and sound
- The S-curve table (1000, 786, about 600, 201) and the 453-character worked example.
- The MinHash candidate rates (93%, 2%) and the 700-times ratio.
- `MemoryNeverDeletesTest`, `MemoryBridgeFoldTest`, `PassiveMemoryCallSiteScanTest` and `MemoryLanguageResourcesTest` exist (not run).

#### Not covered
- Code checks were targeted at the claims above, not at every claim in every doc.
- `Memory-for-agents.md`, which the banners treat as authoritative, was not in the batch and I did not read it.
- I used your rules as given in the task and read no memory notes. There is nothing new to save to memory.

#### Files read in full
All under `/home/user/aive/`:
- `docs/`: `Memory-Web.md`, `Memory-layer.md`, `RUST-MEMORY-SWITCHOVER.md`, `passive-memory-tag-audit.md`
- `docs/architecture/`: `COLLECTIVE_COGNITION.md`, `GRIP.md`, `HABITS_AS_MEMORY.md`, `HEADLESS_MEMORY_ENGINE.md`, `MEMORY_BANKING_AND_ATTENTION.md`, `MEMORY_DETERMINISTIC_SEMANTICS.md`, `MEMORY_GIT_BANKS.md`, `MEMORY_LOCAL_INFERENCE.md`, `PROCEDURAL_MEMORY.md`, `PROCEDURAL_MEMORY_IMPLEMENTATION_PLAN.md`, `RECONSOLIDATION.md`, `RUST_MEMORY_COST_BENEFIT.md`, `RUST_MEMORY_LAYER_DECISION.md`, `SLEEP.md`, `TEMPORAL_MEMORY_AND_PROGRAMMATIC_ASSOCIATIONS.md`, `VECTOR_STORES.md`
- `docs/archive/`: `Agentic Memory System Research.md`, `Memory-model-gap.md`, `consolidation-plan.md`
- `rust/crates/aive-memory/README.md`, `tools/memory_lexicon/README.md`, `tools/memory_training/README.md`
- Also, for reference: `docs/Memory-Layer-Owner-Design.md`

## Tests 13

Audit of the 89 memory-layer test files. Paths are under /home/user/aive. Nothing was run or changed. "V" means I read the code that proves it; "I" means inferred. Abbreviations: T = rust/crates/aive-memory/tests, S = rust/crates/aive-memory/src, K = shared/src/commonTest/kotlin/com/hereliesaz/geministrator, KM = K/memory.

**A. Tests that lock in violations of the owner's rules (worst first)**

1. BROKEN, V. Supersede hides memories.
   - T/recall_lineage.rs:92-95 asserts the superseded `m0` is not recalled. :115-119 asserts its validity ends.
   - T/bank_parity.rs:391-394 asserts `superseded_among`.
   - KM/BisociationSourceTest.kt:51-53 asserts a "covered" memory is left out.
   - T/jvm_lexical_parity.rs:212-222 and T/jvm_programmatic_parity.rs:280-295 filter superseded nodes out before linking.
   - T/jvm_guard_parity.rs:192-239, T/adapter_mapping.rs:40 and T/jvm_{condense,variant,rewrite,action}_parity.rs carry `Supersedes` as a first-class relation.
   - The production masking is at S/recall/index.rs:173-175 and :217-223.
2. BROKEN, V. Clerks judge and discard.
   - T/jvm_section_parity.rs:176-201 locks `salience_filter`. At S/consolidate/text_clerks.rs:280-309 text judged noise, tool noise or "few words" never becomes a memory. Near-duplicates are folded into a counter.
   - T/jvm_rewrite_parity.rs:222-228 locks `fit`, which keeps sentences by salience weight (S/consolidate/rewrite.rs:309-330). Dropped sentences move to a `detail:` node, so they are not deleted.
3. BROKEN, V. Tags need not be literal chat keywords.
   - T/jvm_analyzer_parity.rs:329-353 and :415-439 lock concepts with `implied_by`, aliases and WordNet sense. S/consolidate/text_clerks.rs:576-650 makes tag nodes from implied concepts.
   - Past the budget, concepts are skipped (text_clerks.rs:600-604).
   - T/jvm_section_parity.rs:105-123 locks canonical, synonym and broader terms.
   - providers/llm/src/commonTest/kotlin/com/hereliesaz/geministrator/providers/llm/TextGenerationMemoryManagerAgentTest.kt:27-29,57,71 accepts the model tag "deployment" for the text "Deploy through the production workflow". That word is not in the chat. Model salience and confidence are accepted as well.
4. BROKEN, V. Summaries are model-written rather than literal chat text.
   - T/jvm_clerk_parity.rs:57, T/jvm_chain_engines_parity.rs:135 (`model` engine), T/epoch8_run.rs and T/specialist_run.rs lock an abstractive summarizer.
   - T/jvm_chain_engines_parity.rs:88-89,144-149 locks a judging-word filter over summary text ("right", "wins", "should").
5. BROKEN, V. Grouping is not by graph and vectors alone.
   - T/lexical_lexicon_seam.rs:83-99 links by WordNet sense.
   - T/jvm_lexical_parity.rs, T/jvm_assoc_parity.rs:2-3 (tag sense, synonym, spelling, tf-idf, MinHash) and T/jvm_programmatic_parity.rs:2-4 (shared session, role, project, category) link by other signals.
   - T/jvm_clerks_parity.rs:194-219,265-268 groups by a category lexicon.
   - KM/EmbeddingAssociationLinkerMicroAgentTest.kt:37-61,76-99 asserts lexically related pairs get no vector link at all.
6. BROKEN, V. Relevance trimming at recall.
   - KM/AttentionGatedRecallTest.kt:21-40 asserts recall goes silent.
   - KM/MemoryRecallCharsTest.kt:19-55 asserts how much text is shown follows salience times confidence.
   - T/jvm_semantic_parity.rs:2-4 locks a per-memory shortlist trim.
   - T/recall_parity.rs:196 locks a `max_results` cut (S/recall/engine.rs:894, :1188).
7. BROKEN, V. Deletion of old items.
   - KM/MechanismProposalStoreTest.kt:33-37 asserts the list is capped and only checks its size. The code is `takeLast(24)` (shared/src/commonMain/kotlin/com/hereliesaz/geministrator/memory/MechanismProposals.kt:35), which silently drops the oldest proposals.

**B. Tests that cannot fail, or assert almost nothing**

8. V. T/recall_lineage.rs:167-195, `..._and_deletes_nothing`. After eviction, `small` is never read again. :180-183 builds a new `BankBudget`. Both banks hold identical ids and text, so losing either one still passes `!hits.is_empty()` and the no-duplicate check.
9. V. KM/EventCuesTest.kt:34, `assertFalse("5" == text.trim())`. The text already contains "task failed", so this is always true. "and not its numbers" is untested.
10. V. T/specialist_run.rs:28-73, `answers_through_the_chain`. Only the raw answer being non-empty is asserted (:65). The clerk outcome, chain engine and chain text are printed, never asserted. T/epoch8_run.rs:54-59 likewise prints the chain result.
11. V. Silent skips.
    - epoch8_run, specialist_run and four real-model tests in T/minilm_install.rs return as passed when env vars or weights are absent. :193 and :212 print nothing.
    - I found no local workflow that sets `AIVE_SPECIALIST_DIR` or `AIVE_LIVE_MEMORY_MODELS`. The central workflows were not inspected.
12. V. desktopApp/src/test/kotlin/com/hereliesaz/geministrator/DesktopMemoryLocalModelsLiveTest.kt:76-90. The linker's edges are printed and never asserted. :74 asserts nothing about the sectioner when it is unreleased.
13. V. K/MemoryProvenanceTest.kt:69-73, `usageIsCreditedOnlyWhen...`. It checks only a constructor default, not the gateway rule.
14. V. KM/MemoryWebLayoutTest.kt:43-48, "in reasonable time". There is no time bound.
15. V. KM/EmbeddingAssociationLinkerMicroAgentTest.kt:32-33. `.all {}` passes if the second run returns no edges.
16. V. T/regex_bench.rs:46-47 is `#[ignore]`. Its output assertions, advertised at :4-5 as the guard against a changed result, do not run by default.

**C. Names and comments that claim more than is asserted**

17. ROT, V. T/jvm_memory embedder test (T/jvm_embedder_parity.rs:33,144).
    - The name says "matches the Kotlin jar" and it prints "all bit-identical".
    - :142 asserts that 20 + 429 = 449 of 700 expected vectors were rewritten from Rust output.
    - For the 429 UTF-8 cases, the only Kotlin check is "differs, same width" (:80-85).
18. ROT, V. Parity goldens elsewhere were also edited to Rust's own output: the clerks, section and model-embedder fixtures, plus `jvm_habits_dejava.txt`. The `jvm_web_parity` habit text is patched at :383-393.
19. ROT/INCOMPLETE, V. T/minilm_install.rs:3-4 claims a test for "an entry that would land outside the directory". No such test exists in the file. The guard at S/recall/minilm_ort.rs:190-193 is untested.
20. V. K/MemoryHabitsPanelLogicTest.kt:78-82, "no rung or ladder is presented". It checks ledger fields, not the panel.

**D. Gaps**

21. INCOMPLETE, V for this file set. No test bounds RAM or storage to "longest few chats plus the graph and weights".
    - The only RAM test (T/recall_lineage.rs:167) counts memories, not bytes.
    - The default budget is 250,000 memories (S/bank/budget.rs:16).
    - Nothing tests storage size.
22. INCOMPLETE, V for this file set. No test of representatives keeping lookup off RAM. No test that a tag, summary or gist is a substring of the chat.
23. I. KM/MemoryBinaryShortlistTest.kt:9 claims "shortlist from bits, exact vectors from disk". The two halves are tested separately and never composed.

**E. Smaller bugs**

24. UNSOUND, V code / I effect. shared/.../memory/MemoryCaptureJournal (line 94) writes a corrupt journal to the single `.corrupt` key, so a second corruption overwrites the first kept copy. KM/MemoryCaptureJournalTest.kt:48-58 covers only one corruption.
25. UNSOUND, I. T/rust_fixture.rs:90 opens the committed fixture read-write. The writer path can create WAL files or, on a schema change, set the file aside (behaviour asserted at T/bank_parity.rs:92-94) in the source tree.

**Verdict:** the suite largely enforces the behaviour the owner's rules forbid, so fixing the code will turn many of these tests red. Several of the guarantees named above are not actually asserted.

**Not checked:** `ActionHabitTest`, the mcpBridge test and most parity fixtures were read as test code only. I did not diff the fixtures against their generators or audit the production code beyond the lines cited.

**Files read in full (all 89 in batch13.txt):**
- androidApp: MemoryBackupRulesTest
- cliApp: HeadlessMemoryEngineTest
- desktopApp: DesktopMemoryLocalModelsLiveTest
- mcpBridge: BridgeAgainstControlApiTest
- providers/llm: TextGenerationMemoryManagerAgentTest
- T (36 .rs files): adapter_mapping, bank_parity, epoch8_run, jvm_{action, analyzer, assoc, chain_engines, clerk, clerks, condense, contrast_lexicon, embedder, guard, habit_observers, habits, hnsw, lexical_features, lexical, model_embedder, pair_summary, programmatic, recollection, rewrite, section, semantic, variant, web, wordnet}_parity, lexical_lexicon_seam, minilm_install, recall_lineage, recall_parity, recall_wordnet, regex_bench, rust_fixture, specialist_run
- K (9 files): EchoEffects, MemoryFlights, MemoryHabitsPanelLogic, MemoryPanelLogic, MemoryProvenance, MemoryWebExport, SettingsSectionIndex, SpatialMemoryDraw, domain/HallMonitorReport
- KM (36 files): AttentionGatedRecall, BisociateAction, BisociationSeedPack, BisociationSource, EmbeddingAssociationLinkerMicroAgent, EventCues, LexicalMemoryTool, MechanismProposalStore, MemoryBinaryShortlist, MemoryCaptureJournal, MemoryComputeLane, MemoryCompute, MemoryConsistentGraph, MemoryContributorStatesSharedIndex, MemoryDwell, MemoryEpoch8ModelCatalog, MemoryGist, MemoryKeywordTriggersLineage, MemoryLineageNeverCut, MemoryLoadLine, MemoryMergePlan, MemoryMicroAgents, MemoryModelsLogic, MemoryRecallChars, MemoryReembedder, MemoryRemindMeCommand, MemoryResponsibilities, MemoryWebLayout, MemoryWorkPlanner, MycelialLayoutCache, NativeSummaryEngine, ProcedureReview, RecentlyUsedMap, RoleLessonBank, SleepState, StructuredMemoryMicroAgent
- KM/procedural (3 files): ActionBodyTestSupport, ActionHabit, CautionRecognizer

## Tests 14

Audit of batch14 (memory-layer tests), container checkout at 201858647. I changed nothing and ran no tests or Gradle. "Verified" means I read the lines cited. "Inferred" is marked. Severity order.

**A. Tests that lock in owner-rule violations**

1. [BROKEN, verified] `memory/ActionFoldTest.kt:93-96,109-111,132` requires `Supersedes` edges, and recall returns the fold alone, hiding the three source calls. `:65-68` defines "current" by filtering superseded nodes. Production does hide them: `rust/crates/aive-memory/src/recall/index.rs:219-245` (`is_active`, `active_list`). This is replacement status plus hiding. `NativeCoreParityTest.kt:1562-1565` requires the same edges.
2. [BROKEN, verified] `NativeCoreParityTest.kt:1551-1561` asserts a condensed version must shrink, with the "dropped detail" split into `detail:v`. That trims memory text to a size budget, so the gist is no longer literal chat text. `ActionFoldTest.kt:87-91` requires a synthetic `_`-slot text as the memory.
3. [BROKEN, verified] Relevance and size trimming of recall is required:
   - `providers/OnDeviceRecallRenderTest.kt:74-92` (2,400-char cut; later blocks dropped, per `OnDeviceTextAgentProvider.kt:347-365`).
   - `:112-123` and `OnDeviceMemoryProtocolTest.kt:75-85` (recall dropped entirely over the token limit).
4. [BROKEN, verified] `MemoryAssociationIntegrationTest.kt:44-64,181-197`: with `evidencePolicy=latest`, the older evidence is replaced and ignored (0.88 counts for nothing beside a newer 0.50). Rust does this at `recall/assoc.rs:61`.
5. [BROKEN, verified] `workflow/HabitFlagObserverTest.kt:212-228`: a clerk answers yes or no on whether a sentence is a caution. That is a judging clerk.
6. [UNSOUND, verified] Status marking:
   - `RoleInstructionProposalsTest.kt:236` requires `Superseded`.
   - `NativeCoreParityTest.kt:1841,1852-1854` requires a `supersedes` habit decision.
   - `RoleInstructionProposalsTest.kt:298-308` requires a new lesson to be silently not proposed because of a size cap.
7. [UNSOUND; how the size rule applies is my reading] Tests require unbounded verbatim growth:
   - `ChatArchiveTest.kt:105-113`: a re-import stores 2,048 episodes.
   - `ActionFoldTest.kt:152`: every chat stays whole.
   - `ProcedureTraceRetentionTest.kt:16-23`.
   - `ProcedureArchivesTest.kt:86-93`: a re-import duplicates records.

   This collides with "longest few chats plus graph and weights". "Nothing deleted" pulls the other way, so it needs the owner's call. No file in this batch tests the size bound at all.

**B. Gates and tests that cannot fail, or do not run as a gate**

8. [BROKEN, verified] Three `ActionFoldTest` tests are excluded from the gating run (`.github/parity-oracle-tests.txt`, `shared/build.gradle.kts:354-362`, `android-ci.yml:104-110`, `continue-on-error`). They include `repeatsWeighAndNothingIsDeduplicatedOrForgotten` (`:139-162`), the fold file's "nothing is forgotten" test. The list's stated reason is Kotlin code being ported; these run the real pipeline on `rustMemoryStore`. Whether they are currently red is unverified.
9. [BROKEN, verified] `memory/BoundedMemoryTest.kt:35-55` claims memory does not grow with bank size.
   - It loads the whole bank into `snapshot` and asserts all nodes are there (`:55`). That is the opposite of "not all in RAM".
   - It runs one size only, so growth is undetectable.
   - `hits` and `written` are printed and never asserted, so recall and summarising can do nothing and it passes.
10. [UNSUPPORTED, verified] `HabitDeclineRestartsCountTest.kt:191-196` `noQuarantineWithholdsAHabit`: the eligibility assert at `:195` uses only approved uses, with no decline. Permanent quarantine after a rejection would pass this test. `:96-108` does cover re-earning.
11. [UNSUPPORTED, verified] `ProcedureStoreTest.kt:69,210`: `executable` is hard-coded `get() = false` (`ProcedureModels.kt:141`).
12. [UNSUPPORTED, verified] `workflow/HabitLaunchingTest.kt:94-98`: `assertEquals(0, sent.size)`, but the integration is never invoked.
13. [UNSUPPORTED, verified] `NativeCoreParityTest.kt` compares native code with itself:
    - `:1785-1786`: `planner.decide` is `decideReplayNatively` (`HabitReplay.kt:227-228`).
    - `:1816-1817`: `HabitStepReplay.eligible` is `habitValuesEligibleNatively` (`HabitReplay.kt:236-237`).
    - `:1878-1880`: "AsTheKotlinBody" reads through `actionBodyReadNatively` (`ActionBody.kt:60`). Only `needsApproval` (`:1881`) is a real Kotlin comparison.
14. [UNSUPPORTED, verified] Names that claim more than the asserts check, same file:
    - `:1521-1549`: "contrast ... and condensation passes agree with the Kotlin ones". Only pair summaries are compared with Kotlin.
    - `:1696-1699`: "paint a fence" could be offered a habit and it still passes (`offered >= 2`).
    - `:1992-1995`: the `overlapOnly=true` result is never asserted.
    - `:1225-1231`: branches on `isEffectfulStep()`, so "escalates" passes either way.
15. [UNSUPPORTED] Smaller ones:
    - `MemoryAssociationStrengthTest.kt:187` has a negative assert with no positive control. Renaming the basis at `programmatic_assoc.rs:865` passes (verified).
    - `ProcedureLifecycleTest.kt:108-126` names "history record" and asserts none (verified).
    - `HabitReplayLedgerNativeTest.kt:11-19` "go through the native core" asserts nothing that tells native from Kotlin (verified).

**C. Gaps and drift**

16. [INCOMPLETE, verified] F6 training rows feed `Habits` as an artifact (`adapter/AppIntegrationDatasetGenerator.kt:196-201,947`). Production drops that block (`OnDeviceTextAgentProvider.kt:341-349`). The model trains on input it never receives, and the TODO's "pending redesign" wording looks stale (inferred).
17. [UNSOUND, verified] The same generator (`:713-732`) trains the model to declare a winner and a loser between conflicting memories. Whether "never judge" covers the answering model is the owner's call.
18. [INCOMPLETE, verified] `PassiveMemoryCallSiteScanTest.kt:52`: the regex only matches listed receiver names. A new `llm.answer(` call escapes the gate that says new sites fail.
19. [INCOMPLETE, verified] `ProcedureStore.kt:226` drops habits past `MAX_HABITS`. `HabitKeyedReadEqualityTest.kt:14` uses 4 operations, so the cut is never exercised.
20. [ROT, verified]
    - `ChatArchiveTest.kt:13` says "idempotent retry"; `:59-60` asserts the opposite.
    - `HabitReplayRoutingTest.kt:56,155`: the `approve` parameter is ignored.
    - `NativeCoreParityTest.kt:1303-1304,1571,1706-1707,1831` say "Not yet run", though CI's `desktopTest` includes the class. I did not check run logs.

**Sound enough**
- The `ActionFrameText` round-trip and forged-frame tests.
- The `ActionFold` property tests (`:247-291`).
- Decline counting in `HabitDeclineRestartsCountTest` and `ProcedureLifecycleTest`.
- Secret-shaped call rejection (`ActionHabitCaptureTest`).
- The approval gating runtime tests in `HabitProposalRuntimeTest`.
- The composed/decomposed passphrase strings in `SetupFileTest.kt:212-213` really differ.

**Verdict:** the tests actively require supersede-and-hide, recall trimming and a judging clerk, while the memory-bound and several "native parity" tests cannot detect what their names claim.

**Files read in full (44)**, relative to `/home/user/aive/shared/src/`:
- `commonTest/kotlin/com/hereliesaz/geministrator/memory/procedural/`: HabitDeclineRestartsCountTest, HabitKeyedReadEqualityTest, HabitLogTest, HabitReplayLedgerNativeTest, HabitReplayTest, HabitStepReplayTest, NativeHabitValuesTest, ProcedureArchivesTest, ProcedureLifecycleTest, ProcedureStoreTest, ProcedureTraceOperationTest, ProcedureTraceRetentionTest, RoleInstructionProposalsTest, SlottedActionBodyTest
- `commonTest/.../providers/`: OnDeviceMemoryProtocolTest, OnDeviceRecallRenderTest
- `commonTest/.../workflow/`: HabitContinuedUseCompositionTest, HabitFlagObserverTest, HabitLaunchingTest, HabitProposalRuntimeTest, HabitReplayRoutingTest, HallMonitorWorkflowFragmentFactoryTest, MemoryPromptInjectionTest, WorkflowPersistenceTest
- `desktopTest/kotlin/com/hereliesaz/geministrator/`: KeeperMemoryFixesTest, MemoryMenusTest, MemorySearchTest, NativeCoreParityTest, PassiveMemoryCallSiteScanTest, SettingsMemoryWriteTest, SettingsMoreTest, SetupFileTest, adapter/AppIntegrationDatasetGenerator
- `desktopTest/.../memory/`: ActionFoldTest, ActionFrameTextTest, ActionHabitCaptureTest, BoundedMemoryTest, ChatArchiveFilesTest, ChatArchiveTest, DeferredMemoryStoreTest, FirstSessionRepositoryRecallTest, IncrementalAssociationTest, MemoryAssociationIntegrationTest, MemoryAssociationStrengthTest

Production, Rust, build and CI files cited above were read only in excerpts.

## Tests 15 and 16

Audit of the 78 test files in batch15 and batch16, container copy at HEAD 201858647. Nothing changed, nothing run (no Gradle). "Verified" means traced in source. Paths are under /home/user/aive/shared/src/; T = desktopTest/kotlin/com/hereliesaz/geministrator/memory/, M = commonMain/kotlin/com/hereliesaz/geministrator/memory/. The tests are very proud of hiding things.

**BROKEN**

1. M/MemoryLayerController.kt:365 — `resetLayers()` calls `roleRelevance.clear()`, so every settings change (:1014), engine rebuild (:1033), restore (:1564) and import (:1599) erases all stored role weights. Verified.
   - Restore and import are documented as add-only.
   - T/MemoryLayerControllerTest.kt:67-86 is named "...SurviveChangesToSettings" and never changes a setting, so it cannot catch anything of this kind.

**Tests that lock in violations of the owner's rules**

2. Superseded status and hiding. Verified; recall really does drop them (rust/crates/aive-memory/src/recall/engine.rs:555).
   - T/MemoryBridgeFoldTest.kt:72, 85, 228.
   - T/MemoryContrastRegisterTest.kt:121-141 (deliberately hides a memory), :164-170.
   - T/MemoryValidTimeTest.kt:130-144 (`validUntil`, sources "superseded at 300").
   - T/MemoryLineageBanksTest.kt:343-348, 405-414.
   - T/MemoryHistoryKeyedEqualityTest.kt:26; T/RustBankFixtureTest.kt:48.
   - Procedural status: T/procedural/HabitDeliberationTest.kt:87-104 (Superseded closes a version), T/procedural/HabitOverrideTest.kt:74-93 (`retired`).

3. Deletion. Verified.
   - T/MemorySortPlannerTest.kt:57-70 requires replace-in-place, eviction past 2048 (2,100 writes become 2,048) and `clear()`. Production does all three (M/MemorySortPlanner.kt:113-125).
   - The same planner has a model judge relevance (:43-55), against "clerks never judge".

4. Trimming and size-based cutting. Verified.
   - T/MemoryLineageBanksTest.kt:360-398, 401-415 (forced shrink curve; the store rejects a rewrite that does not shrink), :418-423 (sentences dropped).
   - T/MemoryBridgeFoldTest.kt:141.
   - T/MemorySummaryTreeTest.kt:85-88 (cuts inside a paragraph).
   - T/ProgrammaticMemoryClerksTest.kt:191-192, 275 (the clerk drops content it judges to be noise or duplicate).
   - T/MemoryRecallFusionTest.kt:92-93, 110 (relevance threshold and rate limit withhold hits).

5. Tags that are not literal chat keywords. Verified: T/ProgrammaticMemoryClerksTest.kt:77, 100-108. It requires `decide` (text says "decided"), implied `repository` and `exception`, `not remove` (text says "Didn't delete") and `revert` (text says "Roll back").

6. Grouping by something other than graph and vectors. Verified.
   - T/MemoryCategoryAndValidTimeAssociationTest.kt:32-34 (keyword taxonomy), :44 (time).
   - T/MemoryTemporalProgrammaticTest.kt:129-132 (scope and identifier links).

7. Gists that are not literal chat text. Verified.
   - T/MemoryBridgeFoldTest.kt:195, 208 accepts a clerk-written "The pen is black, was blue.", which no source says.
   - T/MemorySummaryTreeTest.kt:35 makes the abstractive model the first-choice summarizer.

8. Inferred tension: T/MemoryBackendHardeningTest.kt:68 requires another project's memory to be hidden from tag grip. T/MemoryLineageBanksTest.kt:146-160 requires all projects to take part in recall.

**Tests that cannot fail**

9. T/MemoryBanksEvictionTest.kt:30-36, "aBankWithNoConnectionIsNeverDropped". Verified. It never writes to `a`. If `a` were dropped, the factory would make a fresh empty bank whose revision is also 0.

10. T/procedural/HabitOffersTest.kt:77 ("OnlyWhileCaptureIsOn") and T/procedural/HabitFormationTest.kt:160 ("FormsNothingWhileCaptureIsOff"). Verified. Capture is never turned off; the empty first result is only because no receipts exist yet.

11. T/MemoryCueRecallOffCallerThreadTest.kt:36 — `reader.none { ... }` with no check that `reader` is non-empty. The missing check is verified. Inferred vacuous today: only `read()` is recorded, and recall goes through keyed or native reads that delegate past the override.

12. T/MemoryNeverDeletesTest.kt:13-39. Verified. It only matches method names by regex.
    - `discard` (M/MemoryLayerController.kt:1474, marks an entry Complete) is not in the pattern.
    - `RoleRelevanceStore.clear` is in a class it never scans.
    - Finding 1 passes it.

13. Smaller ones, verified:
    - T/procedural/ProcedureTraceBankingTest.kt:65: no input contains "sensitive".
    - T/MemoryControllerCuePipelineTest.kt:570, 587: no production code emits "Role lessons" (grep), so the "does not repeat the pointer" check checks nothing.
    - T/MemoryLineageBanksTest.kt:305: `none {}` passes when nothing is sent. The test never inspects what a divergent hit teaches.
    - T/MemoryDatasetGeneratorTest.kt:116: returns early and passes unless the export variable is set.

**Names that claim more than is asserted** (verified)

14. T/MemoryCueWatcherTest.kt:108-145, "lingeringOnATagGoesDeeper": asserts only the first message and an unchanged store. Nothing checks depth.
15. T/MemoryBackendHardeningTest.kt:227-279, "RejectsEpistemicConflictEdges": any `Failed` passes; the reason is not checked.
16. T/MemoryConsolidationRecoveryTest.kt:186-189: after `Declined`, the `merged` filter is presumably empty, so the signature assertion never runs (inferred).

**ROT** (verified)

17. T/MemoryNeverDeletesTest.kt:27 says the catalog has "one cap (oldest execution receipts)". M/procedural/ProcedureStore.kt:39 says "Nothing is capped".
18. T/NativeConsolidatorWiringTest.kt:14 and /home/user/aive/shared/src/desktopTest/kotlin/com/hereliesaz/geministrator/workflow/NativeWorkflowHabitObserversTest.kt:30 still say "Not yet run", although CI runs `:shared:desktopTest`. I did not check any CI result.
19. T/procedural/ProcedureTraceBankingTest.kt:36 says "optIn", but there is no opt-in step. T/MemoryControllerCuePipelineTest.kt:798 has a truncated name ending "PassagesAnd".

**Gaps** (none of these is covered in the files read)

20. No test bounds RAM or storage to the longest few chats plus graph and weights. Several require unlimited raw retention and duplicate copies (T/MemoryLineageBanksTest.kt:450-461, T/MemoryKeeperControlsTest.kt:70-78, T/MemoryLayerControllerTest.kt:178-181). That does not fit the size rule unless something condenses, and nothing asserts that it does.
21. No test that lookup uses representatives so that not everything sits in RAM.
22. No test that tags, summaries or gists are literal chat text.
23. T/MemoryBackupFlowTest.kt:49-89 checks episodes only: no nodes, edges, vectors or role weights.

**Not reported as faults:** the backup crypto vectors are sound, and the composed/decomposed passphrase test really does use two different byte sequences. Other suites raised nothing beyond the above. Heredity-limited pre-prompt recall is described in the test as your 2026-12-25 ruling, so I did not flag it. The cap on neighbour banks inside it (T/MemoryLineageBanksTest.kt:81-92) may still count as trimming.

**Memory:** I used only the rules as you stated them; the memory read tool was not available to me. Nothing new to save.

**Verdict:** the suite actively defends superseding, trimming and eviction, and erasing role weights on a settings change slips straight past it.

**Files read in full (all 78; none unfinished)**
- T/: MemoryBackendHardeningTest, MemoryBackupCryptoTest, MemoryBackupFlowTest, MemoryBankFilePathTest, MemoryBankIsolationTest, MemoryBankSnapshotHeldOnceTest, MemoryBankingAttentionTest, MemoryBanksEvictionTest, MemoryBridgeFoldTest, MemoryCategoryAndValidTimeAssociationTest, MemoryConsolidationRecoveryTest, MemoryContrastRegisterTest, MemoryContrastWordNetTest, MemoryControllerCuePipelineTest, MemoryCueRecallOffCallerThreadTest, MemoryCueWatcherTest, MemoryDatasetGenerator, MemoryDatasetGeneratorTest, MemoryDeliveryLedgerTest, MemoryHistoryKeyedEqualityTest, MemoryIndexedReadsTest, MemoryInspectionTest, MemoryKeeperControlsTest, MemoryKeywordTriggersTest, MemoryLanguageResourcesTest, MemoryLayerBenchmarkTest, MemoryLayerControllerTest, MemoryLayerSettingsTest, MemoryLayerTest, MemoryLexicalSemanticsTest, MemoryLineageBanksTest, MemoryNeverDeletesTest, MemoryPacketBudgetTest, MemoryProgrammaticCrossProjectTest, MemoryRecallFusionTest, MemoryRecollectionLinkerTest, MemorySchedulingTest, MemorySemanticAssociatorTest, MemorySemanticSweepTest, MemorySessionObserverTest, MemorySettingsRebuildTest, MemoryShortTermViewTest, MemorySortPlannerTest, MemoryStatusLineTest, MemoryStepScanSavingsTest, MemorySummaryTreeTest, MemorySuppliedTextTest, MemoryTagKeywordsTest, MemoryTemporalProgrammaticTest, MemoryValidTimeTest, ModelTextEmbedderTest, NativeConsolidatorWiringTest, NativeContrastFixture, NativeSummaryEnginesTest, ProgrammaticAssociationTestSupport, ProgrammaticMemoryClerksTest, RustBankFixtureTest, RustTestBanks, WorkflowEventCuesToAgentTest (.kt each)
- T/procedural/: ContextualProcedureCatalogTest, HabitDeliberationTest, HabitEnvironmentTest, HabitFormationTest, HabitInvocationTest, HabitOffersTest, HabitOverrideTest, HabitSequencesTest, ProcedureCandidateExtractorTest, ProcedureControllerLifecycleTest, ProcedureTraceBankingTest
- desktopTest/kotlin/com/hereliesaz/geministrator/workflow/: HabitLiveFiringTest, NativeWorkflowHabitObserversTest, PeerConsultationGatewayTest

## Notebooks 17 and 21

**Audit of the two notebooks**
M = /home/user/aive/memory_and_orchestration_layers.ipynb. Q = /home/user/aive/tools/orchestration_training/notebooks/memory-query-composer.ipynb. Cells are 0-based. "V" means verified from source or stored output; "I" means inferred. Nothing was run or changed, and everything was read in this session's copy.

**The key fact:** the released epoch-8 memory adapters were trained by the templated generators in M cell 30, not by the hand-written clerks in cells 3-12. Cell 30 overwrites the adapter directories that cell 29 had filled from the old checkpoints (V code; /home/user/aive/rust/crates/aive-memory/src/consolidate/epoch8.rs:1-8 says the same).

#### BROKEN

1. **M30 `gen_summaries`: the one memory clerk in production writes non-literal summaries.** V.
   - The data is 1000 rows but only 8 distinct inputs and outputs (`DOMAINS` has 8 entries; only `source_id` varies). Every target is `"Setup {d1}, hit {d3}."`.
   - "Setup" and "hit" are not in the input, so the model is trained to invent wording. The held-out rows repeat the training rows.
   - `MemoryClerkCatalog.RELEASED` ships this adapter, and `epoch8.rs` feeds it real paragraphs.
   - `summary_chain.rs:351-386` checks only length, numbers, quoted strings, negation and judging words. Invented prose about paragraphs without numbers or quotes passes.
   - `tests/epoch8_run.rs` asserts only that the answers decode.

2. **M30 `gen_condensation`: trains to discard one side, chosen by row parity.** V.
   - Input is always `Config A: d0` / `Config B: d1`, a pair that differs.
   - Even rows answer `do_not_condense`. Odd rows answer `"{d0} init."`, which drops `d1`.
   - The only clue to the label is the parity of the digits in `source_id`.

3. **M30 `gen_sectioner`: replaces chat text with the word "log".** V.
   - Every target payload is `{"unit_type": c, "text": "log"}`.
   - `c` is random and independent of the text, so "Error: X" gets four different labels.
   - The op `create_unit` and type `observation` are not in cell 3's schema.

4. **M30 and M4 salience: trains dropping, against "nothing is deleted".** V.
   - Cell 30 emits `DROP` for "User: ok" and `CONDENSE` for "Log code 0".
   - Cell 4 does the same with retain/drop/condense and rewrites a traceback.
   - These adapters were published (M48-49). I found them in the library metadata, not in the released clerk catalog.

5. **M48 (also M42, M54 onward): published INT8 models do not load.** V.
   - Cell 48 "validates" with `onnx.checker` and `load_external_data=False`, never an inference session. Cell 50 shows 8 INT8 role models uploaded.
   - `MemoryEpoch8LocalModelLibrary.kt` records that the INT8 exports fail to load (float16 scale), which matches M61's stored traceback.

6. **M42/43: "shared base plus dynamic LoRA adapters" cannot work.** V code. The base is a plain `main_export` of Qwen with no LoRA inputs, so no adapter can be fed into it. Q cell 7 shows the fingerprint export that would be needed.

7. **M51/52: the orchestration adapters do not match production.** V.
   - Prompts and schemas differ from `OrchestrationSpecialistPrompts` and the Kotlin types.
   - The planner emits `nextSteps`; production expects `steps` with `roleId` and `objective`. `DesktopPlannerModelInstaller.kt:23-28` disables it for this reason.
   - The "900 train / 100 held out" split is duplicates. Distinct inputs are: handoff, execution state and plan repair 10 each; planner and verification planner 25; completion gate 50; tool router 75.
   - The held-out rows are never scored. The loss of 0.0 in M51's output is memorisation (I).

#### UNSUPPORTED (false claims)

8. **M13, M19 and M21 are fabricated release evidence.** V.
   - M13 hard-codes every adversarial result, including the linker's "10% leakage".
   - M19 hard-codes seven PASS lines and "RELEASE APPROVED".
   - M21 writes accuracy 1.0, latency 0.35/0.46 s and `sha256_mock_*`.
   - M20 then cites the invented 10% as an observed finding and replaces the linker because of it.
   - M18 is printed strings, not a pipeline run.

9. **M19 "validated across Android, DirectML, Browser" is false.** V. M17's "Android" profiles are thread counts on a Kaggle T4 host. M16's "browser" test is CUDA PyTorch.

10. **M15 benchmark numbers are wrong.** V.
    - "Base+LoRA 111.9 MB" comes from `get_dir_size_mb` on a Hub ID, which returns 0, so the figure is the checkpoint directory alone.
    - "INT8 Dynamic" is actually bitsandbytes 8-bit.

11. **M20/M29 "adapters about 17 MB" looks wrong.** M49 shows 33 MiB compressed archives. 8,798,208 parameters at fp32 is 35 MB (I, on the stored precision; V, on the archive sizes).

12. **M11: "ZERO EPISTEMIC LEAKAGE" and threshold 0.65.** The threshold has no provenance. All three test pairs associate (0.80, 0.77, 0.91), with no negative case (V).

#### Rule violations in the hand-written clerks (M3-12: stale, never matched production)

All V. Production clerks use sections/nodes/links, not `mutations` (`MemoryEpoch8ModelCatalog.kt`).

| Cell | What it trains |
|---|---|
| M3 | Paraphrased units, not literal text |
| M6 | Tags absent from the chat: lemmas "update" and "fetch", "Workflow", "user", "proves wrong" |
| M7 | Composed phrases that are not chat text ("migrate and replace SQLite with PostgreSQL") |
| M8 | Rewritten summaries, including a replacement status ("replacing SQLite") |
| M9 | Abstract category tags that are not chat keywords |
| M10 | An LLM grouping by its own score, not graph and vectors (M11 replaces it) |
| M12 | Contradiction judging (`DO_NOT_CONDENSE`) and non-literal merges |

- M30 also breaks the literal-tag rule: phrases output `d0`, which is not in the input.
- M4, M7 and M12 use ops outside cell 2's enum (V).
- Each of these cells has 2-4 distinct examples repeated 15-20 times. The "validation" split duplicates train and is never evaluated (`eval_strategy="no"`) (V).

#### Q (memory-query-composer)

The prompt matches production, the desktop chat template matches training, and the committed corpus prompt matches. I saw no change to the composer's functions since corpus commit `bcb5670`. Q trains nothing that writes or deletes memory.

13. **Q10: a released adapter is reused forever within v4.** V. `role_release` matches on specialist ID only. Local `trained` and `adapterGate` state is also kept when the corpus or prompt changes, since only `TRAIN_RECIPE` is checked.
14. **Production accepts invented query text.** V. The validator in `ModelBackedLocalOrchestrationUtilities.kt` checks count, non-blankness and `enoughEvidence`, not that query text comes from the input, although the prompt demands it.
15. **All 2007 rows have `enoughEvidence=false`**, so the field is never learned (V). Production also refuses `true`.
16. **`maxQueries` with rarest-first ordering trains dropping entities and symbols from recall.** V behaviour. Whether it counts as relevance trimming is the owner's call.
17. **The adversarial gate needs 7/7**, because 6/7 = 0.857 is below 0.9 (V).
18. **Stale material** (V): `ARTIFACT_ID` still says `utilities:v3`, class-balance comments are about memory clerks, the corpus fallback names an old `claude/` branch, and the corpus config carries unused GEPA/gpt-5 fields. `docs/roadmap.md:272` says the rule-based family is the product and no trained model is released.

#### ROT and duplication in M

- Exact or near duplicates: cells 37/39, 42/43, 44/45, 51/52 and 85/87.
- Cells 54, 61, 62, 64, 67, 69, 70, 75, 85, 87 and 91 are eleven versions of one export script. Cells 88 and 90 are two versions of one uploader.
- Cells 71-84 are hand patches to one planner graph.
- Cells 46, 48, 49, 61 onward upload with `--clobber` over assets the app pins by SHA (V code; breakage on rerun I).
- The repo rename rewrote the notebook: it now produces `aive-*` assets, while the app pins `haive-*` (V).
- M91's stored output has no "All seven ... uploaded" line (V).

#### Checked and sound
- `epoch8.rs` matches M30's summary system line, user JSON and schema.
- M2's collator and M30's collator mask the prompt as described.
- Q's LoRA-input export and feeding logic read as consistent.
- Q differs from the all-roles notebook only in cells 0, 2 (tag, roles, mode) and 11 (output path).

**Verdict:** not releasable. The released memory adapters were trained on templates that invent, discard or overwrite text, and the release evidence in M13-21 is hard-coded.

#### Coverage
- **Read in full, every line of cell source:**
  - M: 93 cells, 7,463 lines, 364,705 characters.
  - Q: 12 cells, 1,122 lines, 61,231 characters.
- **Outputs:** M has 86 stored outputs (157,803 bytes of JSON); Q has none. I read only selected parts, from cells 2, 3, 11, 13, 15, 17, 18, 26, 29, 31, 33, 48-53, 61, 90 and 91, several of them tails only. The rest was skipped. I saw no image attachments.
- **Not finished:**
  - I did not check the GitHub releases themselves or load any model.
  - I did not read the other notebooks. The nine copies of M under `.claude/worktrees/` have the same size but were not compared.
  - `docs/Memory-Layer-Owner-Design.md` was read only in part.
- **Noticed outside scope:** the production Kotlin Context Packer drops near-repeats (Jaccard 0.8 or higher) and omits evidence by budget. That sits badly with the owner doc's "no deduplication, no repeat detection".
- I used no memory notes and have nothing new to save.

## Fixture generators 18

Audit of the 24 generators, container copy at `201858647`. Nothing was changed, run or compiled. "Verified" means read in the source or counted in the fixture. Compile failures are read off the current signatures. Paths: `scripts/gen-jvm-<name>-fixture.java`, abbreviated to `<name>:line`.

#### Ranked

**1. BROKEN: most oracles cannot be rerun, so fixing a violation means hand-editing fixtures or dropping them.** Verified.
- All 16 jar-driven generators say to build from `memoryServer/build/install`. `memoryServer` no longer exists. These are assoc, clerk, clerks, contrast-lexicon, embedder, engines, guard, hnsw, lexical-features, lexical, model-embedder, pair, programmatic, recollection, semantic and web.
- Some could not compile even with a rebuilt jar:
  - `memory-guard:89` calls `requireRewritesShrink`, which survives in Kotlin only as a comment (`MemoryRewrite.kt:52`).
  - `memory-lexical:50,75,83` uses `InMemoryMemoryStore`, `lexicalAssociationCandidates(..lexicon..)` and `RuleBasedMemoryLexicon`, all removed.
  - `memory-lexical-features:40-51` uses the removed Kotlin analyzer.
  - `memory-recollection:47`, `memory-semantic:71`, `memory-web:123` and `memory-programmatic:115` use `InMemoryMemoryStore`, which is removed.
  - `memory-web:79`, `memory-recollection:71` and `memory-programmatic:61` pass 13 arguments to `MemoryEpisode`, which has 12 fields.
  - `memory-engines:125` calls a 3-argument `MemorySummarizerChain`. A 4th parameter `nativeEngine` came in `7dea662cd`, after the generator's last commit, and there is no `@JvmOverloads`.
- Only programmatic and web carry a FROZEN header. lexical-features has a passing note. lexical, guard, recollection, semantic and engines still give a run command as if it works.

**2. UNSUPPORTED: the transcribed generators now "match" deleted Kotlin.** Verified for the names listed. Each still runs standalone, but a rerun only compares Rust with a hand Java copy.
- `habit-observers:2-3` names four .kt files that are gone.
- condense transcribes cluster ordering that is now native (`MemoryConsolidation.kt:489-496`).
- analyzer transcribes `resolveVerb`, `generalVerbLemma` and `hints`, which no longer exist in Kotlin (`:198,210,178`).
- rewrite transcribes `fit`, `versionMetadata` and `engineEdges`, which I found no Kotlin definition for (`:257-284`).

**3. Owner-rule violations locked in: hiding and replacement status.** Verified.
- `memory-condense:186,263`, `memory-action:63,390` and `memory-variant:58` exclude every target of a `Supersedes` edge.
- `memory-rewrite:282` writes `Supersedes` edges with `validUntil`.
- `memory-guard:2,80` makes `Supersedes` the definition of a rewrite.
- `habit-observers:132` and `habits:211` emit a `Superseded` outcome.

**4. Gists and summaries that are not literal chat text.** Verified.
- `memory-rewrite:125,131` strips "the/a/an/of/that/which/very/just/really" from a gist.
- `memory-rewrite:155,160` glues clauses with "; ".
- clerk and engines lock in model-written abstractive Summary text (`engines:1-2`; `clerk:41-85`).
- `memory-analyzer:705` synthesizes "verb noun" phrases. The programmatic summary joins them with ";" (Kotlin `ProgrammaticMemoryClerks.kt:499`).

**5. Tags that are not literal keywords.** Verified.
- `memory-analyzer:492,497` adds broader concepts.
- `:508-512,525-526,532` adds "pull request", "commit", "command-line option", "gradle task", "exception" and language names.
- `:589` makes "not X" tags and `:597` derived verbs.
- `:432-435,475` replaces the chat word with a lemma or canonical term.
- The fixture holds 504 `Broader`, 115 `Identifier` and 79 `Language` concepts.

**6. Relevance trimming.** Verified.
- `memory-analyzer:675-681,705` drops ranked concepts and phrases over a budget. The fixture reaches the 48 cap exactly.
- `memory-rewrite:136-158` drops sentences by salience and spills them to `detail:` (`:348`).
- `memory-section:338-343` discards noise and near-duplicates. `:352` caps at 96.
- `memory-clerks:215-223` drops whole categories over budget. `:195,208` are built to trigger this.
- `memory-variant:84` and `memory-action:90` compare only the top 48. `action:399` takes only `batch`, `condense:233,248` likewise.

**7. Judging, and grouping by something other than graph and vectors.** Verified.
- `memory-condense:224-233` has "newest settles" the older statements.
- `:235-248` splits clusters by number, quote and negation signature and by contrast.
- `memory-clerks:212-229` groups by a built-in keyword taxonomy.
- `tasks/todo.md` already puts the signature refusal to the owner.

**8. BUG: two transcriptions of the decision parser disagree.** Verified.
- `habits:214` `continue`s past the 3-decision cap for Stands and Superseded lines. `habit-observers:135` and Rust `decisions.rs` cap at 3.
- No `D` case in the habits fixture has more than 1 decision, so the difference and the cap are both untested there.

**9. Coverage claimed or implied but not produced.** Verified.
- `memory-analyzer:777`: 26 of the 70 tagger cases are `TAGERR` (bad salience "5" or "-1") and check no tag output.
- `memory-section:352`: the 96 break never fires, since cases have at most 7 items (`:481`).
- `memory-model-embedder:55,60`: one width per call, so ragged widths within a batch are never generated. `:60` is a no-op `? d : d`. The header says the width grows "on the second use", but it grows on every use.

**10. ROT.**
- `memory-variant:3-4` says the action fold "is not ported yet". The action generator and `consolidate/action.rs` exist.
- `memory-web:145` has an unreachable "summary" branch, since no entry in `TEXTS` is blank.

**11. Duplicates.**
- The contrast tokenizer and detector is copied in full in condense, variant and action.
- `bridgeTerms` through `settles` is dead code in variant (`:207-240`) and action (`:214-247`).
- The text corpus is copied between assoc and clerks. `sentence()` there has two identical return paths (`assoc:45-46`, `clerks:49-50`).
- The scrub, decision and caution code is copied between habits and habit-observers, already diverged (item 8).

#### Read in full
All 24 listed in `batch18.txt`: habit-observers, habits, memory-action, analyzer, assoc, clerk, clerks, condense, contrast-lexicon, embedder, engines, guard, hnsw, lexical-features, lexical, model-embedder, pair, programmatic, recollection, rewrite, section, semantic, variant, web.

#### Not done
- Fixtures were not regenerated or diffed against generator output.
- The Rust parity tests were not read, apart from short excerpts.
- The transcribed logic was not compared line by line with whatever Kotlin or Rust remains.
- Nothing from the user's memory notes was used.

## Training tools 19 and 20

Audit of batch19 and batch20, in this session's copy (/home/user/aive). C = verified, I = inferred. `$M` = /home/user/aive/shared/src/commonMain/kotlin/com/hereliesaz/geministrator/memory, `$G` = .../shared/src/desktopTest/kotlin/com/hereliesaz/geministrator/memory/MemoryDatasetGenerator.kt, `$NB` = tools/memory_training/notebooks. "base cell N" means base.ipynb; cells 1, 3-9 and 11 are identical in all ten.

#### BROKEN

1. **C. A memory clerk can never be registered.** `tools/memory_training/register_catalog.py:20` calls the orchestration `register()`, which refuses every id that is not `orchestration:*` (`tools/orchestration_training/register_catalog.py`, the `foreign` check in `register`). I ran it on a scratch copy of the catalog: `refusing to register ['memory:noun-tagger']`, exit 1. The `memory:` check at lines 21-23 is never reached. The README step 3 and every role notebook's cell 0 tell the user to run this. CI has no test for it (`multiplatform.yml:186-192`).

2. **C. The whole committed corpus says the old name.** All 12,007 rows of `aive-memory-corpus.zip` open with "You are a local **Haive** memory micro-agent". Production sends "Aive" (`$M/StructuredMemoryMicroAgent.kt:273`, `rust/.../microagent.rs:89`). Its manifest commit is de3a366e4 (2026-10-05), older than the rename c999ff9bd. The notebooks download this zip from `main`.

3. **C. The app cuts answers the training requires.** Android and desktop cap clerk output at 768 new tokens (`AndroidMemoryLayerRuntime.kt:468`, `DesktopMemoryLocalModels.kt:232`). Counted with the real Qwen2.5 tokenizer, expected answers over 768:
   - noun-tagger: 826 of 878
   - verb-tagger: 529 of 1117
   - phrase-synthesizer: 325 of 3271 (only 618 rows write anything)
   - summary-synthesizer: 42 of 2541

   The gates allow `len(expected)+32` (base cell 5, `max_new_tokens`), so they never see the cap. A perfect clerk would return broken JSON in the app.

4. **C for the arithmetic, on reconstructed IDs. The router rejects answers the corpus teaches.** `enforceOutputBudget` (`$M/MemoryMicroAgents.kt:254-280`) counts IDs and inherited source IDs against 4000 characters. `$G:361` checks only the JSON length. About 175 noun-tagger rows and 42 verb-tagger rows come out over 4000.

5. **C from the code. "Adapters train at least this many optimizer steps" is false.** `SelectByGate.on_epoch_end` (base cell 4) replaces the best score only on a strictly higher one, with patience 2. If the worst class scores 0 for three epochs, training stops at epoch 3 and keeps epoch 1. For noun-tagger on two GPUs (607 rows, 32 per step) that is about 57 steps, not 400. Condensation would stop at about 21. The promise is in `train()`'s docstring and `ADAPTER_MIN_STEPS`.

6. **I. The 0.9 `json_exact` gates are probably unreachable for most roles.** The labels require the model to reproduce values such as:
   - edge weight `0.69953746`
   - `"score":"6.29583686600433"`
   - `salienceFeatures: "kind=0.5 decision=0.15 specificity=0.01 recency=0.05"`
   - WordNet synset numbers (`"sense":"wn:74472"`)

   The runtime decoder needs none of these. Nothing was trained, so this is not proven.

#### Trained behaviour that breaks your rules (all C, from the corpus)

7. **Summaries are trimmed and are not chat text.**
   - All 1,694 summary-chain rows omit at least one whole paragraph while citing every paragraph in `sourceIds`.
   - Chain labels include "Postpone memory" from "Postpone the memory queue." and "Remove backup" from "Remove the backup script.".
   - A chain answer of "lol yes\n\nthanks!" drops the facts and keeps the chatter.
   - All 1,049 Summaries-stage labels are not substrings of their inputs (for example "Gradle Migrate; build Migrate.").

8. **Tags are not literal chat keywords.**
   - 1,703 of 6,299 noun tags and 2,203 of 4,366 verb tags do not appear as words in their sources (lemmas such as "weekday", "say", "operate").
   - 2,643 noun tags carry WordNet "aliases" that were never said. The person "az" gets `aliases: azimuth`, "maya" gets `mayan`, "space" gets `infinite`.
   - Phrase texts are recombinations ("build Migrate"). Only 25 of 1,262 equal their `span`.

9. **Grouping is by keyword taxonomy, not graph and vectors.** The Category Classifier is taught a fixed 15-category keyword list (the instruction in every category row), and writes labels such as "deployment" that the chat may never contain.

10. **Clerks are taught to judge and to trim.**
    - The Condensation Rewriter learns to decline on changed values: 157 keep-apart rows, built at `$G:150-173`, including garbage such as "not note".
    - The Salience Filter instruction says to "omit … transient chatter" (`$M/MemoryConsolidation.kt`, `instructionFor`) and it learns salience scores. In practice the labels drop only 1 item in 3,044.

11. **Memories are still marked superseded.** `tools/memory_training/README.md:49-50` says the engine adds `Supersedes`, and it does: `rust/crates/aive-memory/src/consolidate/rewrite.rs:556-575` writes it to every condensed source.

#### Weak training data and gates (C)

12. **Condensation is a copy task.** In 155 of 157 condense rows all members are identical ("note", "note", "note"). Only 5 rows are Summary kind and 3 are Phrase. All 52 validation inputs and 48 of 54 test inputs also occur, by item text, in train. The adversarial split has 2 rows, below `min_class_rows` 5.

13. **Other splits leak too.** 25-45% of validation and test item texts appear in train for the sectioner, salience, tagger and phrase roles. The data comes from small template lists (`$G:464-500`).

14. **The Sectioner never learns to split.** 3,044 sections for 3,044 items, each the whole chunk, although the instruction says "granular".

15. **Over-long rows are dropped in training but still gated.** 98 phrase rows exceed `MAX_LENGTH` 3072: 74 are skipped from train, and the validation, test and adversarial ones stay.

#### Stale state and reuse in notebooks (C)

16. `REUSE_RELEASED` reuses any existing `memory-<role>-v1` release without checking the corpus, recipe or base (base cell 9 `role_release`; cell 10 of all and role notebooks). `write_catalog` records no corpus hash.

17. `role_release` returns None on any exception. A network blip retrains a released role, and `upload` then raises "different digest" and stops the run.

18. `find_dataset` prefers the cached `WORK/corpus` (on Drive under Colab), so a rebuilt corpus is never fetched again. A role already `trained` is not retrained when the corpus changes.

19. The fallback corpus branch `claude/memory-clerk-corpus` returned no head from `git ls-remote origin`.

20. With `UPLOAD` false on Colab, cell 11 writes the output to a hard-coded `/kaggle/working`, not Drive, so it is lost on disconnect.

#### False or stale claims (C)

21. `README.md` (memory_training), step 2 says training stops when validation loss improves less than 5%. The code selects by worst-class score.

22. The README's last paragraph says none of the clerks can be installed. `$M/MemoryClerkCatalog.kt` releases the epoch-8 summary-synthesizer. It also has the typo "would downloads".

23. Comments in every notebook's cell 2 are wrong:
    - "nine roles'" (there are eight)
    - "450 stops near that plateau" (the value is 400)
    - "batch 4 x 4 accumulation" (it is 1 x 16)
    - "~1400 rows" per role (train rows range from 206 to 2274)
    - the Agent Router evidence is from orchestration, so 400 has no memory-side source

24. The `ort_generate` docstring calls it "the same loop the app runs". The app adds the 768 cap.

25. `$M/MemoryConsolidation.kt:937` names `coverageSupersessions`, which exists nowhere in `shared/src`.

26. `scripts/gen-jvm-memory-wordnet-fixture.java:4-5` needs `memoryServer/build/install`. There is no `memoryServer` module, so the fixture behind `jvm_wordnet_parity.rs` cannot be regenerated as documented.

#### Licensing, reproducibility, process

27. **C.** `THIRD_PARTY_NOTICES.md` and `LICENSING` have no mention of the UD English-EWT CC BY-SA 4.0 weights that ship. `pos_tagger_golden.tsv` reproduces 200 EWT test sentences with no notice.

28. **C.** `build_wordnet_lexicon.py:37` and `train_pos_tagger.py:42` download from moving branches with no checksum, so the lexicon README's "Output is deterministic" holds only while upstream is unchanged.

29. **C.** `build_kaggle_dataset.sh:17` runs Gradle locally. Your memory index says never to do that (index line only; memory read tools were unavailable to me).

30. **I.** The only corpus generator is a Kotlin test (`$G`). The memory index says the Kotlin memory layer is being removed, and I saw no Rust replacement among the files I looked at.

31. **C, duplicate material.** The ten notebooks are generated copies. I did not run `make_notebook.py` to check they match it.

32. **C, unsupported.** `PerceptronPosTagger.kt:6` says "~94%". I found no recorded measurement in what I read.

#### Checked and sound
- The corpus system prompts and Qwen chat template match `chatPrompt`.
- Instructions other than the name match current source; I did not compare the interpolated noun and verb hint lines.
- No label writes `Supersedes`.
- Condensation, salience and sectioner texts are literal source text.
- Kotlin and Python tagger features and morphy rules match, apart from possible Unicode digit and surrogate edge cases.
- The golden file has 200 aligned rows and its test can fail.
- The "~18 MB adapter" figure recomputes to 17.6 MB.
- The README's 157/157 keep-apart count matches.
- I found no defect in the WordNet packer's parsing.

#### Coverage
- **Read in full:** all 19 files in batch19 and batch20.
  - Notebooks: every unique cell of the ten. Identical cells proven by SHA-256. The other seven role notebooks' cells 0 and 2 differ from category-classifier only in the role name, shown by diff.
  - Stored outputs: none exist in any notebook, so nothing was skipped.
  - `pos_tagger_golden.tsv`: all 200 lines.
- **Outside the list:** the corpus zip was analysed by script with a few sampled rows, not read through. Production files were read only where needed.
- **Not run:** no training code, no Gradle, no tagger or lexicon build.
- **Side effects:** my registration check created a `__pycache__` under `tools/orchestration_training`, which I deleted. An untracked `tasks/memory-audit-2026-12-29.md` is in the tree; I did not create or touch it.
- **Scratch work:** /tmp/claude-0/s/627744687416/scratchpad/scr, /tmp/claude-0/s/627744687416/scratchpad/nb2 (extracted cells) and /tmp/claude-0/s/627744687416/scratchpad/corpus.

Verdict: these clerks cannot be registered, train on the wrong product name, and are taught to trim, rephrase and judge against your rules.
