# Vector stores

On-device similarity search for the memory layer and the workflow agents.

## Memory's vectors

The vectors made for memories and tags are saved in the bank (table `memory_vector`: memory id, embedding space, a hash of the text, and the number of the vector; table `memory_vector_bytes`: each vector once, at one byte a number, whoever is at it). Rust reads them:

- **Recall** (`aive_memory::recall`) reads them from disk for each question, adds every memory near it in meaning to the seeds, and fuses their ranking with relevance, keywords, scope, salience, confidence and recency.
- **Consolidation** (`aive_memory::consolidate::alike`) pairs memories by a one-bit shortlist (`BinaryIndex`), re-scored from the saved vectors.
- **Tag links** ([The graph of tags](GRAPH_OF_TAGS.md)) use the second embedding stage's vectors ([`SLEEP.md`](SLEEP.md)).

The saved vectors are a cache of work, not memory. A restart embeds only what is new or whose text changed; a vector made in another space, or for text that has since changed under the same id, is ignored. A read-only shared bank is never written.

## Embedders

Each embedder is its own vector space, named by `TextEmbedder.space` (id, version, dimension). Vectors are saved and read by space, so spaces never mix.

- **Built-in (always available).** Deterministic, no download: hashed word and character n-gram features, expanded through the shipped WordNet synonym groups, projected to a fixed dimension. Closer to concept-aware keyword matching than to a neural model.
- **MiniLM (optional).** The `AssociationLinker` role's int8 sentence-embedding ONNX model, a SHA-verified release asset. Settings > Memory > On-device models installs and removes it (`MemoryModelsPanel.kt`), and installing sets that stage to the local model. It is tokenized with its own `tokenizer.json` and mean-pooled. Text longer than the model's 512 tokens is read in several rows and averaged (`EmbeddingBatch`), so nothing is cut off. See [`MEMORY_LOCAL_INFERENCE.md`](MEMORY_LOCAL_INFERENCE.md).

`ModelTextEmbedder` reports the model's space while the model answers and the built-in space when it cannot (not installed, removed, runtime failure). It tries the model again every five minutes, so one installed mid-session is picked up. The model is in RAM only while something is being embedded: `whileLoaded` keeps it for work that embeds more than once.

## Retrieval for agents

`SimilarityContextRetriever` (`retrieval/`, called from `ProviderBackedManagedSessionGateway.withRecalledMemory`) ranks chunks by similarity to the task's objective and acceptance criteria. `chunkText` packs paragraphs to 1,200 characters. The best 8 at cosine 0.2 or more go to the Context Packer as `ContextEvidence`, below memory and within their own budget. Text already in the prompt is not repeated. It runs even when memory recalls nothing.

| Source | Reads |
| --- | --- |
| `ArtifactChunkSource` | The upstream artifacts' text, always. |
| `GitHubRepositoryChunkSource` | With a linked GitHub account: text files whose paths share words with the task, plus READMEs. Build, vendor and generated paths are skipped, and chunks are cached by blob SHA. |
| `GitLabRepositoryChunkSource` | With a linked GitLab account (gitlab.com only): the same choice of files. |
| `LocalRepositoryChunkSource` | Desktop: the commit the agent's worktree branch starts from (the upstream task's `headCommit`, else HEAD), never the uncommitted working copy. |

Chunk vectors are held in memory by the retriever, bounded, in a `FlatVectorIndex`.

## Kotlin indexes

`shared/.../vector/` holds pure Kotlin indexes behind `VectorIndex` (`upsert`, `remove`, `search(query, k, filter)`), scoring L2-normalized vectors by cosine.

| Index | Storage per 384-dim vector | Search |
|---|---|---|
| `FlatVectorIndex` | 1.5 KB (float32) | exact, linear |
| `QuantizedVectorIndex` | 388 B (int8 + scale), optional floats for re-rank | linear on bytes, exact re-rank |
| `BinaryVectorIndex` | 48 B (1 bit/dim) | Hamming shortlist, exact re-rank |
| `HnswVectorIndex` | floats and graph links | approximate; seeded, so the same inserts give the same graph |

Only `FlatVectorIndex` has a caller in the app. `VectorIndexTest` asserts recall@10 of the others against it on clustered data: HNSW ≥ 0.95, int8 ≥ 0.98, binary ≥ 0.80 with re-rank.

## Routing ties

`routeAgent` and `routeTool` break ties by the built-in embedder's similarity of the task text to a candidate's description (`bySimilarityTo`), after preference rank and cost per reliability and before the id. It never overrides the capability filter or an explicit rank.
