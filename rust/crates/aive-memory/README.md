# aive-memory

The Aive's memory layer. Rust holds the one connection to a bank's file, and there is no Kotlin fallback. Kotlin keeps the queue, the order of the stages and what a screen reads. The `jvm_*` tests hold frozen outputs of the Kotlin code this replaced.

| Module | Role |
|---|---|
| `bank` | bank format (SQLite, binary bodies and typed columns, vector bytes), the store and its keyed reads, lineage (heredity), `memory-index.json` |
| `recall` | BM25F, tag and vector recall read from the banks on disk, the graph of tags, the graph of vectors kept between runs (`kept`), the fusion, the graph walk, the sign-bit shortlist consolidation pairs memories by, the built-in hashing embedder (`embedder`, `tests/jvm_embedder_parity.rs`) |
| `consolidate` | consolidation: memories alike by their vectors are paired for the pass (`alike`) and merged into one that says what they said (`consolidation`, `context`); the contrast step and variant register, claim signatures, the contrast between two actions (`action`, over `habits::json::Jv` and `habits::action::frame_text`), the summary and category clerks (`clerks`, over `synthesis`), sectioning (`section`) with the Sectioner and Salience clerks (`text_clerks`), the technical lexicon (`lexicon`), the text analyzer (`analyzer`, over `code_semantics`, `lexical`, `tagging`) with the noun, verb and phrase clerks (`text_clerks`), the temporal index (`temporal`) and the adapter between the bank's types and the passes' (`adapter`); WordNet (`wordnet`, loaded from the repository's own resource, parity-tested by `tests/jvm_wordnet_parity.rs`) and the tagger are the `language` traits. No link between memories is stored but what a memory was merged from and what it diverges from |
| `habits` | habits and macros: receipts, formation, offers, sequences, text-habit replay, action bodies and slotted macros, the procedure store (SQLite) with keyed reads, the replay executor's journal; regex-dependent logic runs on the `regex` crate (Unicode classes, `(?-u:\b)` where a boundary must stay ASCII); `tests/jvm_habits_parity.rs` keeps the JVM's outputs as a frozen regression, with the intended changes in `tests/data/jvm_habits_dejava.txt` |
| `web`, `web_layout`, `bridge`, `pin` | the memory web as a graph, its layout, the gaps the bridge cards are drawn across, and pin on touch |
| `ort_env` | with `--features minilm`: the one ONNX Runtime environment |

## Bank format

`bank::store::ddl` is the Rust-native layout (schema 6; a test holds a fresh bank to it). A bank is a SQLite file in WAL mode whose rows carry their record as a compact binary `postcard` blob in `body` next to typed columns (`kind`, `relation`, `stage`, `status` as small integers, `weight` as a real, `clerk` as a flag, a partial index on `created_at` for the newest-first page); JSON is only the export format (`read_raw`). Text is stored once (`bank::text`), and so is a vector (`memory_vector_bytes`, `bank::vectors`): a memory or a tag names it by number. Tags are in the file once each (`memory_tag`), with their links. Which memories hold a tag (`memory_tagged`, and `memory_node_tag` from the other end), a word (`memory_term`) or come from an episode (`memory_node_episode`) are packed lists (`bank::lists`); recall reads them, so no word index is held in RAM. A bank of an older schema N is not migrated: a writer moves it to `<name>.schemaN` and starts an empty bank, and a reader refuses it. No file is deleted. Vector blobs are a tag byte (1 float32, 3 int8) then little-endian components; `text_hash` is 64-bit FNV-1a over the UTF-8 of the text, folded into 32 (`bank::codec::text_hash`, Kotlin `memoryTextHash`); bank files are `w-<fnv hash>-<readable>.db` next to `memory-index.json`. The procedure store has its own `user_version`, 1: a store of version 0 gets the keys of its flags and deliberations rewritten when it is opened.

## Bounded RAM

A store holds no copy of its bank, and neither does recall: `recall::index::Lineage` reads what a question reaches from the banks' files, by key, and lets it go. Between questions it keeps the graph of vectors alone, and keeps that in `<bank>.graph` for the next run (`recall::kept`).

`cargo bench --locked -p aive-memory --bench bank_size` measures stored and resident bytes and recall time; the numbers are in [The graph of tags](../../../docs/architecture/GRAPH_OF_TAGS.md).

## Recall order (deterministic)

Seeds sort by score, salience, confidence (descending); ties stay in candidate order (own bank first, then rowid order). The final ranking ends in the memory id in `str` order, so it is total. No hash-map iteration order reaches a result.

## MiniLM

`recall::model_embedder::ModelTextEmbedder` wraps a model with the built-in embedder as its fallback and retries the model after five minutes. The model is `recall::minilm` and, with `--features minilm`, `recall::minilm_ort` (`ort` with `load-dynamic`: set `ORT_DYLIB_PATH` to ONNX Runtime 1.31 or newer). It is read from the directory the desktop app installs it in; nothing here downloads it.

## Test

~~~sh
cd rust && cargo fmt --check && cargo clippy -p aive-memory --all-targets -- -D warnings && cargo test -p aive-memory
~~~
