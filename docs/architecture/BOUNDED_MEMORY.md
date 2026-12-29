# Bounded memory: no pass reads the whole bank

**Status: current for "What bounds RAM now"; the rest is the design record of the Kotlin layer that was replaced.**

## What bounds RAM now

Every app bank is a Rust-owned SQLite file (`aive_memory::bank::store::SqlMemoryStore`, held by Kotlin as `RustMemoryBank`). The Kotlin `SqlMemoryStore` and `Memory.sq` are removed, and so are the Kotlin recall indexes (`GraphMemoryTool`, `MemoryRecallIndex`, `BankRecall`, the subgraph path, the generations reach, `RecallIndexBudget`'s index half) with the tests that only measured or compared them.

- **The decoded copy of a bank in Kotlin** (what the screen's snapshot, exports and habit formation read) is held once per physical bank under `BankSnapshotBudget` (60,000 memories by default), advanced by the rows added since (`MemoryStore.readSince`) and dropped least recently used first. `MemoryBankSnapshotHeldOnceTest` covers it.
- **Recall reads the bank from disk** (`recall::index::Lineage`): the memories a question reaches, their words, tags, links and vectors, by key, for that question, and lets them go. Between questions a lineage keeps only the graph of vectors (`consolidate::context`, 0.3 MB for a 751-memory chat); at most 16 lineage and option combinations are open (`MAX_LINEAGES`, `rust/crates/aive-ffi/src/memory.rs`). Measured on that chat (172 KB of text, 73 questions): 0.3 MB held where a snapshot and its structures held 11.8 MB, 43 ms a question where it was 54 ms, the same 92% answered.
- **The vector model** is in RAM only while something is being embedded (`TextEmbedder.whileLoaded`, `HeldWhileUsed`): one question loads it and lets it go, and a run of batches holds it until the run is done. Loading it takes about 160 ms on a desktop processor and it takes about 55 MB while loaded, measured outside the app.
- **Keyed reads** are used where this paper says (episode nodes, the memories a merge may take, related candidates, the words of a question, a tag's links and holders, revision and episode ids).
- **Which memories hold a word** is read from the bank's word table for the words of the question; no word index is held in RAM.
- **No link between memories is stored** but what one was consolidated from and what it diverges from ([The graph of tags](GRAPH_OF_TAGS.md)).
- **Bisociation and the planner's pairs** read the seed, its categories and what hangs from them, by key.
- **Banking and consolidating a chat** read by key (`MemoryStore`): the revision, the queue entries not yet done, the last queue number, the one chat, its sections and its memories. A commit against that revision fails if anything was written since, and the step is read again. `MemoryKeyedConsolidationTest` runs both over a bank that refuses to be read whole.
- **A chat's words are looked up in the bank's word index** (`MemoryStore.tagsByWords`), so no table of tags is held for the cues.
- **Who wrote a memory** is read for the memories a run's requests carried, not for the whole bank.
- Still whole: Rust's contrast step, similarity merge and word links (read, used and let go inside the pass), a merge's contrast marking, a mirror of a bank with no file (tests), the screen's snapshot, and export and restore.

Dropping a held copy or index deletes nothing. Everything below is history where it names the removed Kotlin classes or tests; its figures were measured on them.

## The rule

The docs say "No clerk should require the whole memory graph" ([`Memory-layer.md`](../Memory-layer.md)). The store used to break it: `SqlMemoryStore.loadUnlocked` read every row of a bank into one `MemorySnapshot`, kept it for the life of the process, and every reader received that snapshot, so a bank that grows without bound grew the heap without bound, outside any budget. The store now keeps no copy (fourth slice below); consolidation and the screen still read a bank whole, but through the one copy the budget holds, advanced by the rows added since. The Android heap is capped at 512 MB.

## Already bounded

- Pair summaries: 32 per pass, and the contributor index is built once per pass (#1316).
- Recall tools per bank are cached; the similarity index is kept and updated in place (#1314, #1320).
- Vectors are saved (`memory_vector`), held as int8 codes between 5,000 and 250,000 memories, and as HNSW beyond (#1325, #1326).
- A step with nothing to do exits before scanning (#1318). The bridge fold's search leaves at once when the episode being condensed holds no Context, Phrase or Summary memory, and otherwise reads each marker once.
- `SqlMemoryStore.commit` on a bank that is not held in memory reads the revision and only the rows the mutation names: which of its episode, section, node and edge ids already exist, the queue entries it collides with, and, for a rewrite, the superseded memories with their links. It runs the same `applyMutation` over that slice, so every rule is unchanged (revision check, no duplicate ids, references resolve, rewrites never grow, queue sequence immutable) and the bank is not loaded or cached by it. A commit on a bank already loaded still validates against the held snapshot. `SqlMemoryStoreKeyedCommitTest` counts the queries and proves no whole-table read.
- `publish()` reads only the selected bank; per-bank totals come from per-bank summaries.

## Not bounded (the work)

| Reader | Whole-bank cost | Bounded form |
| --- | --- | --- |
| `SqlMemoryStore.loadUnlocked` | every node, edge, episode, section | **Built (fourth slice):** the store holds no copy; `read()` decodes, `readSince(previous)` decodes only the rows added since; the one decoded copy of a bank is held under `RecallIndexBudget`. The consolidators still read their own bank whole through that copy until their passes are windowed |
| Caches keyed on `snapshot ===` | rebuilt whenever a snapshot is re-read | **Built (fourth slice):** the only identity-keyed merge cache (`LineageMemoryStore`) is gone; recall keys on bank identity and revision |
| Lexical and programmatic associators (`limit = Int.MAX_VALUE`) | not pairwise: they group memories by shared feature through an inverted index and chain each group, so one pass is linear in memories × features. The cost is that every revision change re-groups the whole bank | derive only from memories added since the associator's settled revision, joined to the existing groups through a persisted feature index |
| Associators with `Int.MAX_VALUE` limits | compare every memory to every other | candidate sets from the keyword table and the vector index, top-K per memory |
| `episodeNodes` | scanned all nodes and edges | **Built (fifth slice):** `memory_node_episode` join table, `MemoryStore.nodesInEpisode` and `supersededAmong`; the stage reads the episode's own memories and the links that replace them |
| `condensationClusters` | scanned all nodes and edges | **Built (fifth slice):** reads the `SimilarTo` link rows and, for the memories they join, their `Supersedes`, `CondensedFrom` and `Diverges` links, the memories and the episodes; same clusters as the whole-bank pass (`condensationClustersWhole`, the test's reference), not windowed by episode |
| `relatedNeighborhood` | scans all nodes and edges | **Built (sixth slice):** `MemoryStore.relatedCandidates` (the word index's superset of the text-word candidates, plus the similarity hits, in bank order) then the same exact filter and ranking; the whole-bank reference and its equality test are deleted (owner ruling 2026-12-21). `candidatesByTerms` is not used: its limit and its different ranking would drop candidates |
| Memory Web | laid out every node (drawing was already capped by camera focus) | **Built:** the largest 6,000 nodes are laid out (`SPATIAL_MEMORY_NODE_LIMIT`); next, rank by the focus before layout |
| Lineage view | merges every ancestor's lists on each read | read ancestors through the same indexed reads. **Built for** `nodeForHost`, hit provenance and `condensedFrom` (keyed: `nodesByIds`, `edgesTouching`, `episodesByIds`); the selected-bank publish reuses the layer's cached merge. **Fourth slice:** as-of recall composes the banks' own indexes and links (no merged lineage), `roleLessons` reads the lineage's episodes by key, the screen's snapshot is merged from the banks' shared copies and kept while no bank's revision moves, a lineage view's `revision`, queue, first memory and episode ids are keyed, and a commit through a lineage view reads only what the mutation names. **Still whole:** `markMergeContrasts` (a merge compares every claim of the married ancestries, once per merge), `bisociate` and the planner's pairs (an explicit action, one lineage at a time), the screen's own snapshot (it shows the lineage), export and restore |

## The store contract this needs

`MemoryStore` keeps `read()` for small banks and tools that truly need everything (export, restore). It gains reads that return only what was asked for:

~~~
suspend fun header(): MemoryHeader                       // revision, counts
suspend fun nodes(ids: Collection<MemoryNodeId>): List<MemoryNode>
suspend fun neighbours(id: MemoryNodeId, relations: Set<MemoryRelationKind>, limit: Int): List<MemoryEdge>
suspend fun nodesSince(revision: Long, limit: Int): List<MemoryNode>
~~~

Add-only storage makes this safe: a row, once written, never changes, so a cache entry is valid for the life of the bank, and "what is new since revision r" is a plain range read. The two rows that are updated in place (queue entries, the revision row) are read fresh.

## Entry points: where recall starts without reading the bank

The vector index is already one: a similarity search needs no scan. The word index is the other: `memory_term(term, node_id)` is filled as clerk-made memories are written, and `MemoryStore.candidatesByTerms` answers "which memories hold most of these words". From a candidate, the graph is reached by key: `nodesByIds`, `edgesTouching`, `episodesByIds`. Recall can then work on a small subgraph (the candidates and their neighbourhood) instead of an index over every memory. **Built:** the word index, the keyed reads and the store methods, on every wrapper and on the lineage view (each bank asked in turn, never merged). **Not built:** switching `GraphMemoryTool` from whole-snapshot indexes (`MemoryRecallIndex`: `nodesById`, `bm25`, the supersession set, links, conflicts) to a subgraph built from these entry points. That switch comes after a build has run the new schema.

## Narrow reads built since

`MemoryStore.revision()` (one row, or the cache), `episodeIds()` (one column) and `episodesBySource(source)` (indexed by `memory_episode.source_session_id`, written with each episode) replace whole-bank `read()` calls that only wanted a revision, the episode ids of an import, or the executor "already recorded" check. A keyed read that cannot decode a row throws `MemoryStoreCorruptionException`. **Still whole-bank:** `SqlMemoryStore.read()` and a commit on a bank already loaded into memory; the legacy `MemoryRecallIndex` (built once per snapshot off the caller's thread, tokenizing every memory) is bypassed only by the subgraph path above, which is behind a flag; the cue recall asks `banks.known()` and reads each bank once per cue. The index's BM25 tokenizing now runs in yielding chunks of 200 (`MemoryBm25Index.build`) on the index dispatcher. The per-cue bank fan-out has no result-preserving prefilter: the semantic grip can return a tag that shares no word with the cue, so skipping banks by `memory_term` would change recall; it stays open as a recall-quality decision.

## Recall indexes: one budget, and what is measured (the owner, 2026-12-20)

The owner's rules: storage is never the problem, RAM is; the hereditary search must not cache the same bank twice; no pass reads a whole bank or merges a whole lineage when keyed reads exist; every retained bank still takes part in recall; nothing is deleted, capped or deduplicated. The later "generations reach" (a setting that bounds the cache, off by default) is not built here and nothing here makes it harder: it only reads fewer banks, and the budget below counts whatever is read.

**What holds the RAM.** A recall index (`MemoryRecallIndex`: nodes, episodes, BM25 postings, supersession set, graphs, plus a similarity index) is a derived cache of one snapshot. The app holds one per workflow layer, over that workflow's *lineage view*, so an ancestor bank is indexed again in every descendant, and one per other bank for read-only recall. Before this change the read-only ones were capped at four, so a recall that reached more than four banks rebuilt every index on every recall; the layers' indexes were not capped at all.

**Measured** (`MemoryIndexMeasurementTest`, desktop; deterministic counts, not time): an 8-bank chain plus 8 unrelated banks, 1,500 memories each, every chain workflow recalling twice. "Bank-equivalents" is memories indexed divided by 1,500; the least possible is 16.

| Count | Before | After (no budget) | After (budget 20,000) |
| --- | --- | --- | --- |
| (a) recall-index builds | 192 | 23 | 200 |
| (a) memories indexed, in bank-equivalents | 220.0 | 51.0 | 256.0 |
| (a) builds covering one unrelated bank | 16 each | 1 each | 16 each |
| (a) builds covering one chain bank | 8 to 15 | 2 to 8 | 16 each |
| (b) index instances alive at once (peak) | 12 | 23 | 13 |
| (b) bank-equivalents alive at once (peak) | 40.0 | 51.0 | 13.0 |
| (b) instances covering one chain bank at once (peak) | 1 to 8 | 2 to 8 | 0 to 1 |
| (c) whole-bank reads, 16 recalls (per recall) | 334 (18 to 24) | 262 (16 to 17) | 262 (16 to 17) |
| (c) whole-bank reads, `nodeForHost` x3 | 24 | 0 | 0 |
| (c) whole-bank reads, selected-bank publish x3 | 72 | 72 | 72 |
| Heap delta after GC (information only, one run) | 157 MB | 210 MB | 40 MB |
| Recall results (checksum of every hit id and score) | -1218827189 | -1218827189 | -1218827189 |

How to read it. Without a budget the old four-tool cap's thrashing is gone (192 builds became 23, one per tool), but it is replaced by holding all of them, so the peak alive count rises: the *same chain bank is still indexed once per descendant layer* (up to 8 times), which is the duplication the owner objects to, and it is **not fixed**. With a budget of 20,000 memories the heap is bounded (peak held 19,500 memories) and the results are identical, but a working set larger than the budget thrashes (200 builds), so the budget is a bound on RAM that trades CPU, not a fix for duplication. The default is 60,000 memories (`RecallIndexBudget.DEFAULT_MAX_MEMORIES`).

**Built**

- `RecallIndexBudget`: one least-recently-used budget over every recall index, the layers' and the read-only banks'. Past the limit it drops whole tools' indexes (never the one in use). A dropped index is a derived cache: nothing is deleted, the next recall builds it again, and recall results are unchanged (the test compares a checksum). Replaces "at most four read-only tools" (now a cap of 64 tool objects, which are light). A settings change drops them all.
- The term-frequency path (`collectiveFrequencies`) used a second read-only tool per bank, without an embedder, so each bank was indexed twice; it now uses the one tool recall uses.
- Keyed reads instead of merging the lineage: `nodeForHost` (`nodesByIds`), hit provenance (`episodesByIds`, and only for a hit that does not say which workflow made it), `condensedFrom` (`edgesTouching`, `nodesByIds`).
- The selected-bank publish reuses the layer's cached lineage merge instead of merging every ancestor again each time.

**Built in the second slice (draft PR; measured by CI, not locally)**

- **One recall index per physical bank** (`BankRecall`, keyed by the bank's identity and revision, held once by `RecallIndexBudget` and shared by every lineage view and read-only reader). A lineage view (`MemoryRecallIndex`) holds no copy of a bank: it composes at query time. Memories and episodes are found in the first bank that holds them; a memory is superseded when a link in any bank says so; BM25 document counts, field-length totals and per-word frequencies are the banks' sums less the masked memories (superseded, or shadowed by an earlier bank's copy), scored by the same arithmetic as before (`Bm25Scoring`); links, divergences, deliberations, pair summaries, summary trees, hubs, keyword tags and valid-until are read from each bank's own tables in lineage order. The per-view copy of every memory's lowercased text is gone (it is computed per recall).
- Proof: `MemoryComposedRecallEqualityTest` compares every view of randomised multi-bank chains (all node kinds, cross-bank supersession and divergence, hub groups, deliberations, summary trees, pair summaries, records and links held by two banks) with one index over the merged lineage: hits and scores for free-text, tag, expand, scoped and as-of queries, and word frequencies; each bank is built once. `MemoryIndexMeasurementTest` keeps the recall checksum (-1218827189) and now asserts one build per bank, one instance alive per bank, and no whole-bank read beyond the one that builds each index.
- Freshness is one `revision()` read per bank, not a whole-snapshot read. Publish summaries (`summarize`) read the revision, the episode-id column, only the episodes added since the last summary, the unfinished queue entries and the first node id; the selected lineage's UI snapshot is reused while no bank's revision has moved.
- Keyword triggers: one table per physical bank (since replaced by the word index: `MemoryStore.tagsByWords`).

Expected counts (8-bank chain + 8 lone banks, 1,500 each, no budget): builds 23 -> 16, bank-units indexed 51 -> 16, peak bank-units alive 51 -> 16, instances covering one chain bank 2..8 -> 1, whole-bank reads over the 16 recalls 262 -> 16, selected-bank publish x3 72 -> at most 8. These are the test's assertions; the numbers were not run locally (the owner's rule: CI builds and tests), so the table above still shows the first slice's measurements.

**Built in the third slice (2026-12-20; not compiled or run locally, Gradle runs only in CI)**

- `history` reads by key (`historyOfKeyed`: `edgesTouching`, `nodesByIds`) instead of merging the lineage; `MemoryHistoryKeyedEqualityTest` compares it with `historyOf` over the merged snapshot.
- `webSourceForRun` reads the layer's cached lineage merge instead of building a new one per call (the hive's episodes and queue); the web itself is Rust's, read from the lineage's files (`web_hive`).
- The planner's bisociation candidates read one lineage at a time (`BisociateAction.plannerPairsOf`), never every bank's snapshot together.
- The per-workflow maps (`layers`, `lineageViews`, `recollectionLinkers`, `bankSummaries`) keep the 64 most recently used workflows (`RecentlyUsedMap`). They are derived caches: a dropped entry is rebuilt on demand and no result changes; nothing in them is memory.
- `summarize` reads only the episode ids after the ones already counted (`MemoryStore.episodeIdsAfter`, a position read in SQL), not the whole id column.

**Decision: the vector index (the owner's design, stated as an overrulable default).** `Memory-Layer-Owner-Design.md` says "included by heredity" means searched, never copied or written into another bank, every retained bank takes part, and `VECTOR_STORES.md` fixes the index kinds by size with exact re-rank. A composition of per-bank approximate indexes would not rank as one index over the lineage does, and results must not change, so: **one similarity index per lineage view, built from the saved per-bank vectors; no vector is ever written into an ancestor's bank.** Today `LineageMemoryStore.vectors` saves into the reading workflow's own bank (a cache of work, `VectorStores.md`), never an ancestor's; storage is never the concern. The index is a derived cache held under `RecallIndexBudget`, so RAM stays bounded by the budget, not by the lineage's size.

**Built in the fourth slice (2026-12-20)**

- **The store holds no copy of a bank.** `SqlMemoryStore.read()` decodes the bank from the database every time; `commit` was already keyed and now is the only commit path (no held-snapshot branch). New `MemoryStore.readSince(previous)` returns `previous` when the revision is unchanged, else `previous` plus the rows added after it: the add-only tables are read by rowid range (`WHERE rowid > count`, valid because rows are never deleted, so the Nth row has rowid N; each table's last held row is checked to still be where it was, else the bank is read whole), the queue and declined clusters, which change in place, are read fresh. Records already held are shared, not decoded again.
- **One decoded copy per bank, under the one budget.** `RecallIndexBudget.bankSnapshot` holds the latest snapshot read of each physical bank, advanced with `readSince`, counted once with the held indexes (a bank a held index reads is not counted twice) and dropped least recently used first when the budget needs the room, never the one just read. `WorkflowBankStore.read()` (every reader of a bank reaches it there: the consolidators' short-term view, the lineage view, recall's per-bank index, read-only recall, the screen) returns that copy. `MemoryLayerController` points `MemoryBanks.snapshotBudget` at its budget; without a controller each read decodes, as a bare store does.
- **Revision, not identity.** `LineageMemoryStore` no longer keeps a merged snapshot keyed on its parts' identity (it pinned every merged bank past the budget, once per workflow); it merges on demand from the banks' shared copies. Everything recall caches already keyed on bank identity and revision.
- **Keyed reads on a lineage view:** `revision` (the own bank's), `queueEntries` (the own queue), `firstNodeId`, `episodeIds`, `episodesBySource`, `sectionsByIds`; `commit` reads the revision, the own episodes the mutation names, and the ancestors for a cited memory, all by key, and the own bank's store checks every other rule when it writes. `MemoryBanks.stamp` and the three associators' settled-revision checks read the revision, not the bank. The short-term view forwards the same two.
- **As-of recall** composes the same per-bank indexes as current recall and decides validity from each bank's own links (`MemoryRecallIndex.validAtIn`); a bank no held view reads is indexed for the call and let go. No merged copy of the lineage is made.
- **Bank summaries are O(new).** `episodeIdsAfter` is a rowid range, so a changed bank costs its new episodes; the summaries of all banks are kept (a few numbers each: bounding them by 64 made every publish count the banks past 64 again from their first episode).
- **Measured / proved:** `SqlMemoryStoreReadSinceTest` (random commit sequences: `readSince` equals `read`; no whole table read to add one memory; the store keeps nothing), `MemoryBankSnapshotHeldOnceTest` (the held copy, its budget, keyed lineage commit with the same refusals, keyed view reads equal the merged view's), `MemoryComposedRecallEqualityTest` (as-of at four times, composed vs one index over the merged lineage), `MemoryIndexMeasurementTest` (now also bank snapshots held: at most one copy per bank, and within the budget) and `MemorySqlBankReadMeasurementTest` (SQLite banks: each decoded whole once over eight recalls of a four-bank chain, advanced by its new rows after a write, recall results equal the same banks held in memory).

Counts, whole-bank node reads of one SQLite bank over its lineage's recalls and one write: before, one per process (the held copy never left memory, whatever the budget said); after, one, then the rows added. What changed is who holds the copy: before, `SqlMemoryStore` held every bank it had read for the life of the process in addition to the index (which shared the object), so heap grew with the banks touched; after, the budget does, and it can drop it. The new tests assert the after counts; they were not run locally (Gradle runs in CI), so no figures from a run are recorded here.

**Decision (an overrulable default): the consolidators still read their own bank whole.** Dropping the store's copy without a replacement would have made every consolidation step decode its bank from the database (each step reads it several times). The budget's copy, advanced by the new rows, keeps a step at the cost of its new records plus a copy of the reference arrays; the passes themselves (`condensationClusters`, the associators' candidate sets) still read the whole bank and are Order 2 to 4 below.

**Still not built**

1. The consolidators' own passes read their bank whole (through the shared copy): windowing them is Order 2 and 4.
2. A bank whose revision moves is advanced, not indexed again whole: `BankRecall.advanced` shares the old maps' rows and tokenizes only the new memories (`BankRecallAdvancedEqualityTest`). The lazily derived tables (links by end, hub groups, pair summaries, keyword tags, outline leaves) are still derived whole when first asked for after a change.
3. The remaining whole-bank reads, each checked for a keyed form that gives the same results (2026-12-20), and left whole for these reasons:
   - `markMergeContrasts` (`MemoryVariantRegister.mergeMutationFor`) compares every claim of one married side with every claim of the others, by shared content words (`MemoryContrast.tokens`, a third term definition, neither `memory_term`'s nor `memoryTerms`'s) and, for repeated actions, through `ActionFold` over the episodes' sections. Every claim is a candidate by definition, so a keyed read is the whole claim set anyway unless a new index of content words is kept in the database and proved equal on random lineages; it runs once per merge, not per recall or packet. Left whole.
   - `bisociate` and the planner's pairs: an explicit action on one lineage at a time (`BisociateAction.plannerPairsOf`), pairing memories across the whole lineage by design.
   - Export and restore: their purpose is the whole bank; a restore replaces it. They are the `read()` that stays.
4. The "generations reach" setting is built (see "Derived answers" 3): it counts banks nearest first in the lineage's own order, so it needs no generation depth in `MemoryLineage`.
5. Not tried on a device.

## Derived answers for the passes still to be keyed (overrulable defaults, 2026-12-20)

The previous work stopped on three questions the owner's rulings answer; these are the answers, stated so they can be overruled:

1. **`condensationClusters` is not scoped to the episode being processed**: it takes the largest `SimilarTo` component anywhere in the bank. Its results must not change, so it is not windowed by episode. It is read by key instead: the `SimilarTo`, `Supersedes`, `CondensedFrom` and `Diverges` edge rows (the `memory_edge_relation` index), and the nodes and episodes those edges touch, never the whole node table.
2. **The stages need a node-by-episode lookup and `memory_node` had no episode column.** Added directly to the schema (no migration; no users) as the join table `memory_node_episode`, because a memory has a *set* of source episodes. Used by `episodeNodes` (built). `relatedNeighborhood` ranks across all candidates and `candidatesByTerms` uses a different term definition from `memoryTerms`, so neither changes results: candidates are read from a keyed term index only where it is proved (property tests against the whole-bank pass) to give the same candidate set; a pass it cannot be proved for stays whole, and the reason is written here.
3. **Generations reach** (a setting, default 0 = unlimited) bounds only the RAM cache: the nearest N banks' indexes and snapshots are held under `RecallIndexBudget`; farther ancestors are indexed per call and let go, as as-of recall already does (`bankIndexForOneCall`), so results are identical. The similarity index covers the composed lineage; for banks beyond the reach their vectors are read per call from the store and re-scored exactly, keeping the ranking. No UI beyond the existing memory settings row pattern. **Built (sixth slice):** `GraphMemoryTool.generationsReach` from `MemoryLayerSettings.generationsReach`, one switch row in the existing memory settings (reach 4 or unlimited), proved by `MemoryGenerationsReachEqualityTest`. The held similarity index covers the nearest banks; far banks' memories are scored exactly from vectors fetched per call (`fetchHashed`, 256 at a time) and merged top-k, so results equal an unlimited reach wherever the near index is exact (up to 5,000 active memories in the near banks).
4. The before/after counts of `MemoryIndexMeasurementTest` are recorded here once a PR's CI run prints them (not yet).

## Order

1. Revision token and incremental derived indexes (replaces `snapshot ===`). **Token built (fourth slice); incremental index update not.**
2. Bounded associator candidates. **Built in Rust and called by the app** (`associate_lexical`, `associate_programmatic`): `aive_memory::consolidate::{lexical_assoc, programmatic_assoc}` keep a keyed index of light records and read only a focus's groups, with a per-memory bound; Java-driven parity with the Kotlin passes. The Kotlin associators remain the oracle and run for a store with no file.
3. Memory Web top-K before layout. **Built in Rust and called by sleep's spatial graph and every layout** (`web_graph`, `web_layout`): `aive_memory::web::graph(source, Some(limit))` reads every item's id and size, keeps the largest, and builds only those and the edges among them; `web_layout::layout` is the force layout, bit equal to Kotlin on the fixture. A limited web's titles are unique among its own nodes.
4. Indexed reads in the store behind the new methods, with the whole read kept for export and restore. **Built in the Rust store; the Kotlin store is removed. The passes that still want the whole bank are the rest of this step.**
5. Lineage reads through the same methods.

Each step ships with a test that runs the pass against a bank larger than the pass's window and checks the work done, not only the result (the `MemoryStepScanSavingsTest` pattern), and the desktop heap test (`desktopBoundedMemoryTest`) is the ratchet.

Superseded by nothing; nothing is removed by this plan.
