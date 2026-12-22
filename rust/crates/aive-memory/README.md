# aive-memory

Rust port of the Aive memory layer. The owner ruled (2026-12-20) that the Kotlin code under `shared/.../memory/` is the parity oracle until this crate replaces it. The Kotlin recall engine and SQL store have since been removed (the `jvm_*` tests keep their frozen outputs); the Kotlin consolidator, queue and clerks remain.

| Module | Role |
|---|---|
| `bank` | bank format (SQLite, binary bodies and typed columns, vector bytes), the store and its keyed reads, lineage (heredity), `memory-index.json`, the per-bank snapshot budget |
| `recall` | BM25F, tag and vector recall composed per bank with supersession, the fusion, the graph walk, the similarity indexes (flat, int8, sign-bit, and the seeded HNSW graph, `hnsw`, parity-tested by `tests/jvm_hnsw_parity.rs`), the built-in hashing embedder (`embedder`, `tests/jvm_embedder_parity.rs`) |
| `consolidate` | consolidation passes: contrast, claim signature, condensation clusters, bridge fold, size-budget fold, salience, the contrast step and variant register, the action fold (`action`, over `habits::json::Jv` and `habits::action::frame_text`, the one `ActionFrameText`), the summary, category and condensation clerks (`clerks`, over `synthesis`), sectioning (`section`) with the Sectioner and Salience clerks (`text_clerks`), the technical lexicon, MinHash and tag similarity (`lexicon`, `minhash`, `similarity`), the text analyzer (`analyzer`, over `code_semantics`, `lexical`, `tagging`) with the noun, verb and phrase clerks (`text_clerks`), the association linker (`clerks::link_packet`), recollection linking (`recollection`), the semantic associator (`semantic`), the `requireRewritesShrink` commit guard, the lexical and programmatic associators (`lexical_assoc`, `programmatic_assoc`), pair summaries and the summarizer chain (`pair_summary`, `summary_chain`), associative strength (`strength`), the temporal index (`temporal`), the epoch-8 specialists' prompt and answer format (`epoch8`) and the adapter between the bank's types and the passes' (`adapter`); WordNet (`wordnet`, loaded from the repository's own resource, parity-tested by `tests/jvm_wordnet_parity.rs`) and the tagger are the `language` traits, the tagger not loaded; pure functions, parity-tested against the Kotlin ones |
| `habits` | habits and macros: receipts, formation, offers, sequences, text-habit replay, action bodies and slotted macros, the procedure store (SQLite) with keyed reads, the replay executor's journal; regex-dependent logic runs on the `regex` crate (Unicode classes, `(?-u:\b)` where a boundary must stay ASCII); `tests/jvm_habits_parity.rs` keeps the JVM's outputs as a frozen regression, with the intended changes in `tests/data/jvm_habits_dejava.txt` |
| `web`, `web_layout`, `bridge`, `pin` | the memory web as a graph, its layout, the gaps the bridge cards are drawn across, and pin on touch |
| `specialist`, `ort_env` | with `--features specialists`: the generative specialists (Qwen2.5 on ONNX Runtime) and the one ONNX Runtime environment they share with MiniLM; `aive-ffi` enables it |

## Bank format

`bank::store::SCHEMA` is the Rust-native layout (schema 2; a test holds a fresh bank to it). A bank is a SQLite file in WAL mode whose rows carry their record as a compact binary `postcard` blob in `body` next to typed columns (`kind`, `relation`, `stage`, `status` as small integers, `weight` as a real, `clerk` as a flag, a partial index on `created_at` for the newest-first page); JSON is only the export format (`read_raw`). A bank in the retired Kotlin layout (schema 1) is refused with a re-import message, nothing is migrated. Vector blobs are a tag byte (1 float32, 3 int8) then little-endian components; `text_hash` is Java's `String.hashCode()`; bank files are `w-<fnv hash>-<readable>.db` next to `memory-index.json`.

## Bounded RAM

A store holds no copy of its bank. `BankBudget` holds one decoded snapshot per bank, advances it by the rows added since (records shared by `Arc`), and drops the least recently used past its limit; a dropped snapshot deletes nothing and changes no result. Recall composes one `BankRecall` per physical bank at query time and never merges a lineage.

## Recall order (deterministic)

Seeds sort by score, salience, confidence (descending); ties stay in candidate order (own bank first, then rowid order), which is what Kotlin's stable sorts give. The final ranking ends in the memory id in UTF-16 order, so it is total. No hash-map iteration order reaches a result.

## Not ported yet

Not ported: the keyed subgraph recall (removed from Kotlin too, 2026-12-21), the generations reach (likewise removed) and the downloader of the MiniLM archive. The summarizer chain's model engine (`specialist` with `epoch8`, the released Summary Synthesizer) and embedding-centroid engine (`SummarizerChain::with_embedder`) are built. A missing pair summary is written at recall when `GraphRecall::with_summarizer` is given a `SummarizerChain` (`consolidate::pair_summary`, proven by `tests/jvm_pair_summary_parity.rs`). The MiniLM embedder is `recall::model_embedder::ModelTextEmbedder` (Kotlin's wrapper, with the fallback and the five-minute retry; `tests/jvm_model_embedder_parity.rs`) over `recall::minilm` and, with `--features minilm`, `recall::minilm_ort` (`ort` with `load-dynamic`: set `ORT_DYLIB_PATH` to ONNX Runtime 1.31 or newer; the model is read from the directory the desktop app installs it in).

## Test

```sh
cd rust && cargo fmt --check && cargo clippy -p aive-memory --all-targets -- -D warnings && cargo test -p aive-memory
```
