# Mobile vector stores

On-device similarity search for the memory layer and the workflow agents. Pure Kotlin in `shared/src/commonMain/kotlin/com/hereliesaz/geministrator/vector/`, so Android and desktop run the same code with no native libraries.

## Indexes

All implement `VectorIndex` (`upsert`, `remove`, `search(query, k, filter)`), store L2-normalized vectors and score by cosine similarity.

| Index | Storage per 384-dim vector | Search | Use |
|---|---|---|---|
| `FlatVectorIndex` | 1.5 KB (float32) | exact, linear | reference; small sets (roles, tools, one bank's recent memories) |
| `QuantizedVectorIndex` | 388 B (int8 + scale) + optional floats for re-rank | linear on bytes, exact re-rank | medium banks where memory matters; **recall holds it, without the float copy, from 5,000 to 250,000 memories** |
| `BinaryVectorIndex` | 48 B (1 bit/dim); floats stay on disk | Hamming shortlist (`shortlist`), exact re-rank from the saved vectors | **recall holds it past 250,000 memories when the bank saves its vectors**: ten candidates per hit are fetched by id (`MemoryVectorStore.fetch`) and re-scored by exact cosine |
| `HnswVectorIndex` | floats + graph links | approximate, roughly logarithmic | large banks and repository chunks; recall uses it past 250,000 memories only when the bank saves no vectors to re-rank from (and the flat index holds a bank up to 5,000) |

Indexes live in memory. The vectors recall makes are saved in the bank (table `memory_vector`: memory id, embedding space, a hash of the text, and the vector as `VectorCodec` float32 bytes) and read back a page at a time when recall first needs them, so a restart embeds only memories that are new or whose text changed, not every memory again. The saved vectors are a cache of work, not memory: one made in another space, or for text that has since changed under the same id, is ignored, and the table is emptied with the bank. The recall tool keeps one index across commits and adds to it (`GraphMemoryTool`). HNSW is seeded, so the same vectors inserted in the same order give the same graph and the same results; removal marks nodes deleted and `compact()` rebuilds without them.

`VectorIndexTest` asserts recall@10 against the exact index on clustered data: HNSW ≥ 0.95, int8 ≥ 0.98, binary ≥ 0.80 (with re-rank).

## Embedders

Two embedders feed the indexes:

- **Built-in (always available).** Pure Kotlin, deterministic, no download: hashed word and character n-gram features, expanded through the shipped WordNet synonym groups, projected to a fixed dimension. Closer to concept-aware keyword matching than to a neural model, but it works on every platform from first launch.
- **MiniLM (optional).** The AssociationLinker's int8 sentence-embedding ONNX model, installed as a SHA-verified release asset through `MemoryLocalModelManager`. Settings → Memory → On-device models installs and removes it (`MemoryModelsPanel.kt`); installing sets the AssociationLinker stage to the local model, so the neural space is used. It is run through the desktop and Android ONNX runtimes, which tokenize with its `tokenizer.json` and mean-pool. `AgentMemoryLayer.createWithMicroAgents` wraps it as `ModelTextEmbedder` (`memory/ModelTextEmbedder.kt`) for recall and associations. There is no browser adapter yet, so the web keeps the built-in space.

Each embedder is its own vector space, named by `TextEmbedder.space` (id, version, dimension). `ModelTextEmbedder` reports the model's space while the model answers and the built-in space when it cannot (not installed, removed, runtime failure), retrying the model every five minutes so one installed mid-session is picked up. The recall index (`GraphMemoryTool`) and the association index (`MemoryConsolidator`) compare the space before and after embedding and re-embed from scratch whenever it changes, so spaces never mix.

## Where they plug in

| Use | Seam | Change |
|---|---|---|
| Memory recall | Rust recall (`aive-memory::recall`; `GraphMemoryTool.grip` / `fusedOrder` were removed 2026-12-21) | Union semantic nearest neighbours into the seed set and add a semantic signal to the reciprocal-rank fusion beside relevance, scope, salience, confidence, recency and keywords. |
| Memory associations | `MemoryConsolidator.semanticNeighbours` → `relatedNeighborhood` (`memory/MemoryConsolidation.kt`) | Done: with an embedder (on by default via `AgentMemoryLayer.create`), the association packet's neighbourhood adds memories from anywhere in the bank at cosine ≥ 0.45, fused with shared-word overlap by reciprocal rank; same-kind still first. The index is persistent per consolidator (each node embedded once), HNSW past 5,000 memories. |
| Agent retrieval | `ProviderBackedManagedSessionGateway.withRecalledMemory`, `retrieval/` | Done: `SimilarityContextRetriever` ranks chunks (`chunkText`: paragraphs packed to 1,200 chars) by similarity to the task's objective and acceptance criteria. Sources: `ArtifactChunkSource` (upstream artifacts' text, always) and `GitHubRepositoryChunkSource` (with a linked GitHub account: the tree, refreshed every 5 minutes; up to 24 text files whose paths share words with the task, plus READMEs; chunks cached by blob SHA; build, vendor and generated paths skipped). The best 8 at cosine ≥ 0.2 go to the Context Packer as `ContextEvidence` below memory, within their own 1,500-token budget; text already in the prompt is never repeated. Also `GitLabRepositoryChunkSource` (with a linked GitLab account, gitlab.com only: up to 50 tree pages, the same file choice and limits; a file over 48,000 bytes is dropped when read, as the tree gives no sizes). Runs even when memory recalls nothing. |
| Agent routing | `routeAgent` / `routeTool` (`orchestration/LocalOrchestrationUtilities.kt`, `bySimilarityTo` in `OrchestrationBaselineSupport.kt`) | Done: `AgentRoutingInput.taskText` / `AgentRouteCandidate.description` and `ToolRoutingInput.taskText` / `ToolCapability.description`. Similarity (built-in embedder; routing is synchronous) breaks ties after preference rank and cost per reliability, before the id; it never overrides the capability filter or an explicit rank. Today's callers rank every candidate distinctly, so they route as before until they pass equal ranks and descriptions. |

## Storage

Recall's vectors are saved per bank as described under Indexes (`SqlMemoryStore.vectors`; an in-memory store keeps none unless given one, and a read-only shared bank is never written). The consolidator holds its association index in memory and rebuilds it each start from the vectors saved in the same table (a model's vectors; the built-in hashing embedder's are made again, as recall does), embedding only memories with none saved for their current text. Repository and artifact chunk vectors are cached in memory by the retriever (bounded); the trees and files they come from are re-read from GitHub as needed.

## Order of work

1. Indexes and codec.
2. Built-in embedder; semantic recall signal (done); a vector table in memory banks (built: recall's and the consolidator's vectors; the index itself is rebuilt, not saved).
3. ~~Whole-bank neighbours for associations.~~ Done.
4. ~~MiniLM adapter and Settings install.~~ Done.
5. ~~Routing tie-breaks.~~ Done.
6. ~~Repository/artifact chunking and retrieval.~~ Done (GitHub, GitLab and local Git repositories). Local repositories (desktop, `LocalRepositoryChunkSource`) are read at the commit the agent's worktree branch starts from: the upstream task's `headCommit`, else HEAD, never the uncommitted working copy.
