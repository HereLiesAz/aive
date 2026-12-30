# aive-memory

Rust port of the Aive memory layer. The Kotlin recall engine, SQL store, clerks and consolidation passes it replaced are removed (the `jvm_*` tests keep their frozen outputs). Kotlin keeps the queue, the order of the stages and what a screen reads.

| Module | Role |
|---|---|
| `bank` | bank format (SQLite, binary bodies and typed columns, vector bytes), the store and its keyed reads, lineage (heredity), `memory-index.json` |
| `recall` | BM25F, tag and vector recall read from the banks on disk, the graph of tags, the fusion, the graph walk, the sign-bit shortlist consolidation pairs memories by, the built-in hashing embedder (`embedder`, `tests/jvm_embedder_parity.rs`) |
| `consolidate` | consolidation: memories alike by their vectors are paired for the pass (`alike`) and merged into one that says what they said (`consolidation`, `context`); the contrast step and variant register, claim signatures, the contrast between two actions (`action`, over `habits::json::Jv` and `habits::action::frame_text`), the summary and category clerks (`clerks`, over `synthesis`), sectioning (`section`) with the Sectioner and Salience clerks (`text_clerks`), the technical lexicon (`lexicon`), the text analyzer (`analyzer`, over `code_semantics`, `lexical`, `tagging`) with the noun, verb and phrase clerks (`text_clerks`), the temporal index (`temporal`) and the adapter between the bank's types and the passes' (`adapter`); WordNet (`wordnet`, loaded from the repository's own resource, parity-tested by `tests/jvm_wordnet_parity.rs`) and the tagger are the `language` traits. No link between memories is stored but what a memory was merged from and what it diverges from |
| `habits` | habits and macros: receipts, formation, offers, sequences, text-habit replay, action bodies and slotted macros, the procedure store (SQLite) with keyed reads, the replay executor's journal; regex-dependent logic runs on the `regex` crate (Unicode classes, `(?-u:\b)` where a boundary must stay ASCII); `tests/jvm_habits_parity.rs` keeps the JVM's outputs as a frozen regression, with the intended changes in `tests/data/jvm_habits_dejava.txt` |
| `web`, `web_layout`, `bridge`, `pin` | the memory web as a graph, its layout, the gaps the bridge cards are drawn across, and pin on touch |
| `ort_env` | with `--features minilm`: the one ONNX Runtime environment |

## Bank format

`bank::store::SCHEMA` is the Rust-native layout (schema 5; a test holds a fresh bank to it). A bank is a SQLite file in WAL mode whose rows carry their record as a compact binary `postcard` blob in `body` next to typed columns (`kind`, `relation`, `stage`, `status` as small integers, `weight` as a real, `clerk` as a flag, a partial index on `created_at` for the newest-first page); JSON is only the export format (`read_raw`). Tags are in the file once each (`memory_tag`), with their links (`memory_tag_link`) and which memories hold them (`memory_tagged`); the words of every memory are in `memory_term`, which recall reads, so no word index is held in RAM. Opening an older Rust bank (schema 2 or 4) brings it to this schema in one transaction: from schema 2 the links between memories go; from either, the words, lengths and vector hashes are worked out again over characters and UTF-8. No memory is changed and no file is deleted. A bank in the retired Kotlin layout (schema 1) is refused with a re-import message, nothing is migrated. Vector blobs are a tag byte (1 float32, 3 int8) then little-endian components; `text_hash` is 64-bit FNV-1a over the UTF-8 of the text, folded into 32 (`bank::codec::text_hash`, Kotlin `memoryTextHash`); bank files are `w-<fnv hash>-<readable>.db` next to `memory-index.json`. The procedure store has its own `user_version`, 1: a store of version 0 gets the keys of its flags and deliberations rewritten when it is opened.

## Bounded RAM

A store holds no copy of its bank, and neither does recall: `recall::index::Lineage` reads what a question reaches from the banks' files, by key, and lets it go. Between questions it keeps the graph of vectors alone.

## Recall order (deterministic)

Seeds sort by score, salience, confidence (descending); ties stay in candidate order (own bank first, then rowid order), which is what Kotlin's stable sorts give. The final ranking ends in the memory id in `str` order, so it is total. No hash-map iteration order reaches a result.

## Not ported yet

Not ported: the keyed subgraph recall (removed from Kotlin too, 2026-12-21), the generations reach (likewise removed) and the downloader of the MiniLM archive. The summarizer chain's embedding-centroid engine (`SummarizerChain::with_embedder`) is built. The MiniLM embedder is `recall::model_embedder::ModelTextEmbedder` (Kotlin's wrapper, with the fallback and the five-minute retry; `tests/jvm_model_embedder_parity.rs`) over `recall::minilm` and, with `--features minilm`, `recall::minilm_ort` (`ort` with `load-dynamic`: set `ORT_DYLIB_PATH` to ONNX Runtime 1.31 or newer; the model is read from the directory the desktop app installs it in).

## Test

~~~sh
cd rust && cargo fmt --check && cargo clippy -p aive-memory --all-targets -- -D warnings && cargo test -p aive-memory
~~~
