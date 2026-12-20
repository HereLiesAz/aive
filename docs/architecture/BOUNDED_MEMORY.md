# Bounded memory: no pass reads the whole bank

Status: **design**. Records what already holds, what does not, and the order the rest is built in.

## The rule

The docs say "No clerk should require the whole memory graph" ([`Memory-layer.md`](../Memory-layer.md)). The store still breaks it: `SqlMemoryStore.loadUnlocked` reads every row of a bank into one `MemorySnapshot`, and every reader receives that snapshot. A bank that grows without bound therefore grows the heap without bound. The Android heap is capped at 512 MB.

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
| `SqlMemoryStore.loadUnlocked` | every node, edge, episode, section | read by id set and by neighbourhood; keep a small header (revision, counts) in memory |
| Caches keyed on `snapshot ===` | rebuilt whenever a snapshot is re-read | key on a revision token; derive incrementally from the commit's own additions |
| Lexical and programmatic associators (`limit = Int.MAX_VALUE`) | not pairwise: they group memories by shared feature through an inverted index and chain each group, so one pass is linear in memories × features. The cost is that every revision change re-groups the whole bank | derive only from memories added since the associator's settled revision, joined to the existing groups through a persisted feature index |
| Associators with `Int.MAX_VALUE` limits | compare every memory to every other | candidate sets from the keyword table and the vector index, top-K per memory |
| `condensationClusters`, `episodeNodes`, `relatedNeighborhood` | scan all nodes and edges | per-pass window over unprocessed episodes plus their neighbourhood |
| Memory Web | laid out every node (drawing was already capped by camera focus) | **Built:** the largest 6,000 nodes are laid out (`SPATIAL_MEMORY_NODE_LIMIT`); next, rank by the focus before layout |
| Lineage view | merges every ancestor's lists on each read | read ancestors through the same indexed reads |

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

The vector index is already one: a similarity search needs no scan. The word index is the other: `memory_term(term, node_id)` is filled as clerk-made memories are written (and once, in pages, for a bank made before it existed), and `MemoryStore.candidatesByTerms` answers "which memories hold most of these words". From a candidate, the graph is reached by key: `nodesByIds`, `edgesTouching`, `episodesByIds`. Recall can then work on a small subgraph (the candidates and their neighbourhood) instead of an index over every memory. **Built:** the word index, the keyed reads and the store methods, on every wrapper and on the lineage view (each bank asked in turn, never merged). **Built behind a flag (off by default, `MemoryLayerSettings.subgraphRecall`):** `GraphMemoryTool.grip(MemoryQuery)` and `termFrequency` start from the vector index and `candidatesByTerms`, read the entries' links, neighbours, episodes and pair summaries by key, and run the existing scoring on that subgraph (`subgraphIndex`); the similarity index is made from the saved vectors and topped up a batch per recall (`subgraphSemantic`), and the term frequency comes from `memory_term`. The flag needs a store that answers keyed reads (`supportsKeyedRecall`). Differences from the whole-bank path, by design: BM25's word rarity is measured over the subgraph, not the bank; tag recall (`grip(MemoryTagQuery)`), `expand` and as-of-a-time recall still build the whole-snapshot index. Not yet tried on a device.
The vector index is already one: a similarity search needs no scan. The word index is the other: `memory_term(term, node_id)` is filled as clerk-made memories are written (and once, in pages, for a bank made before it existed), and `MemoryStore.candidatesByTerms` answers "which memories hold most of these words". From a candidate, the graph is reached by key: `nodesByIds`, `edgesTouching`, `episodesByIds`. Recall can then work on a small subgraph (the candidates and their neighbourhood) instead of an index over every memory. **Built:** the word index, the keyed reads and the store methods, on every wrapper and on the lineage view (each bank asked in turn, never merged). **Not built:** switching `GraphMemoryTool` from whole-snapshot indexes (`MemoryRecallIndex`: `nodesById`, `bm25`, the supersession set, links, conflicts) to a subgraph built from these entry points. That switch comes after a build has run the new schema.

## Narrow reads built since

`MemoryStore.revision()` (one row, or the cache), `episodeIds()` (one column) and `episodesBySource(source)` (indexed by `memory_episode.source_session_id`, added by migration `3.sqm` and filled lazily in pages for older banks) replace whole-bank `read()` calls that only wanted a revision, the episode ids of an import, or the executor "already recorded" check. A keyed read that cannot decode a row throws `MemoryStoreCorruptionException`. **Still whole-bank:** `SqlMemoryStore.read()` and a commit on a bank already loaded into memory; the legacy `MemoryRecallIndex` (built once per snapshot off the caller's thread, tokenizing every memory) is bypassed only by the subgraph path above, which is behind a flag; the cue recall asks `banks.known()` and reads each bank once per cue. The index's BM25 tokenizing now runs in yielding chunks of 200 (`MemoryBm25Index.build`) on the index dispatcher. The per-cue bank fan-out has no result-preserving prefilter: the semantic grip can return a tag that shares no word with the cue, so skipping banks by `memory_term` would change recall; it stays open as a recall-quality decision.

## Order

1. Revision token and incremental derived indexes (replaces `snapshot ===`).
2. Bounded associator candidates.
3. Memory Web top-K before layout.
4. Indexed `SqlMemoryStore` reads behind the new methods; `loadUnlocked` kept for export and restore.
5. Lineage reads through the same methods.

Each step ships with a test that runs the pass against a bank larger than the pass's window and checks the work done, not only the result (the `MemoryStepScanSavingsTest` pattern), and the desktop heap test (`desktopBoundedMemoryTest`) is the ratchet.

Superseded by nothing; nothing is removed by this plan.
