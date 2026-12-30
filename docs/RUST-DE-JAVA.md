# Where the Rust ports differ from the JVM on purpose

**Status: current.** The memory and core crates replaced Kotlin code. Where the JVM's behaviour was an accident of the JVM (hash-table order, UTF-16 units, `java.util.regex` classes), Rust does what is natural in Rust instead, and its answers differ. This document says where.

## The golden rule

The `jvm_*_parity` tests hold what the JVM answered, frozen. Never regenerate them from Rust to make a test pass.

- Where Rust's output is equivalent, the golden line is untouched.
- Where it differs on purpose, the expected line changes and carries a comment with the old value: `# de-Java'd: was <old>` (or `# de-Java'd (UTF-8): was ...`, `# de-Java'd (first-seen order): was ...`).
- Where the Kotlin rule still lives in the app, `RustFixtureTest` (desktop tests) reads the inputs in the fixture, asks that Kotlin, and fails when the file says something else. Run it with `AIVE_WRITE_RUST_FIXTURES=1` to write Kotlin's answers, for a new case or a changed rule. It covers backoff, cancel, chain, cords, downstream, failure, frame, graph, hypha, marker, queen, readiness, spore, status, substrate, substrate_deep, tardigrade and trig in `aive-core`, and memory_embedder and memory_model_embedder in `aive-memory`. Every other fixture is frozen.
- The readers skip `#` lines. The habits cases are overridden from a second file, `tests/data/jvm_habits_dejava.txt`, and its test fails when an override is stale.

## Hash-map order

Floating-point sums depend on their order, so no result may depend on a hash table's.

| Place | Order |
|---|---|
| `recall::embedder` `BuiltInTextEmbedder::embed_one` | words are added in first-seen order |
| `consolidate::synthesis` `CategoryLexicon::classify` | grams sorted by text; a tie among categories goes to the alphabetically first name |

The embedder's components stay within 1e-5 of the JVM's where only the order differs. Everything else keyed by hash is looked up, never iterated for output.

## Mesh builders: f32 order and vectorisation

- Trigonometry is `f32` (`sinf`, `cosf`, `powf`, `expf`, `atan2f`, `sqrtf` in `mesh.rs`), not the double function rounded to `f32`. The worst differences from the Kotlin goldens are agent 8.5e-6, antagonist 1.66e-5, queen 2.9e-6, lights 3e-7 and substrate 7e-7, all inside the 2e-5 of [`RUST-FLOAT-PARITY.md`](RUST-FLOAT-PARITY.md).
- The Kotlin builders of the agent and the Antagonist are gone, with the Java scripts that transcribed them. `jvm_agents_fixture.txt`, `jvm_parts_fixture.txt`, `jvm_prims_fixture.txt` and `jvm_antagonist_fixture.txt` are the frozen reference; nothing regenerates them.
- A tube's per-side `cos`/`sin` are taken once per tube, the radius once per ring, and a sphere's trigonometry once per band and turn.
- Rayon is not used: a creature is built once and drawn instanced, and the cost left is memory bandwidth.

Bench: `cargo test --release -p aive-core --test mesh_builders_bench -- --ignored --nocapture`.

## Rust-native bank layout

Rust holds the one connection to a bank's file (`aive_memory::bank::store`), so the layout serves Rust. Kotlin gets rows as JSON through `NativeBank` and never opens the file.

| Part | Layout |
|---|---|
| Bodies | `postcard` binary blobs; JSON is only the export format |
| Typed columns | `kind`, `relation`, `stage`, `status` as small integers (the variant's position: add new variants at the end), `weight` a real, `clerk` a flag |
| Hot queries | a partial index over the clerks' memories serves the newest-first page; `memory_edge(relation, to_id)` and `memory_queue(status, sequence)` serve theirs |
| Who holds what (words, tags, episodes) | packed lists, `WITHOUT ROWID`, in pieces of at most 900 bytes: `bank::lists` |
| Vectors | each once in `memory_vector_bytes`; a memory or a tag has its number |
| Pragmas | WAL, `synchronous=NORMAL`, `temp_store=MEMORY`, a 16 MiB page cache; the WAL is folded into the file when a writable store is dropped, so the file alone is the bank |
| Version | `user_version` 6 (`SCHEMA_VERSION`) |

**Older banks.**

- None is migrated. `open` moves the file of schema N to `<name>.schemaN` with its WAL files and starts an empty bank. `open_read_only`, and `open` when that name is taken, refuse it with `MemoryError::Corrupt`.
- A file with tables but no version, or with a later version, is refused.

Bench: `cargo bench -p aive-memory --bench bank`. On a synthetic bank of 10,000 memories the newest 50 take about 0.03 ms, a three-term candidate read 0.8 ms and the whole bank 9 ms (cloud machine, release build, schema 5). Sizes: `--bench bank_size`, in [The graph of tags](architecture/GRAPH_OF_TAGS.md).

## Java regex emulation

There is none: the habit and consolidation patterns are the `regex` crate's own, which is linear in time and has no look-around.

- `\s`, `\S`, `\w` and `(?i)` are Unicode. `.`, `^` and `$` stop at `\n`; `(?R)` is used where CRLF lines are read.
- What a look-around would do is checked in code on the match: `redact::scrub_keyed`, `caution::split_sentences`, the character after a slash command, `may_follow` in `analyzer`.
- `(?-u:\b)`, the ASCII word boundary, is kept on purpose in the redaction patterns and replay guards, so a key or URL glued to a letter of another script is still found. `[0-9]` is used where digits are parsed as numbers.
- 58 of 16,207 habit cases differ from the JVM, all over non-ASCII white space: a command after U+00A0 is a slash command, a URL ends at U+00A0, `token<U+1680>:value` is redacted.

`aive-runtime` keeps `fancy-regex` for `llm::redact`.

### Text helpers

`aive_memory::text` (`trim`, `take_chars`, `lines`, `words`) returns slices of the text and tests whole characters. A cut never splits a character.

## UTF-16 hashing and surrogates

A character is a `char`, and a hash reads UTF-8 bytes. For ASCII text this gives what UTF-16 units gave.

- The embedder's feature hash is FNV-1a/64 over UTF-8; trigrams, stems and the one-letter rule count characters. Its space is `builtin-hash@3/384`. Kotlin's `BuiltInTextEmbedder` does the same, so a bank and a query meet in one space; change both together and raise the version.
- MinHash shingles are five characters, hashed over their UTF-8 bytes.

Bench: `cargo bench -p aive-memory --bench utf8_hash`.

## Bank hashes, lengths and order

| Place | Rule |
|---|---|
| `bank::codec::stable_hash` (ids `frame:`, `variant:`; file stems `w-`) | FNV-1a/64 over UTF-8 |
| `bank::codec::text_hash` (a saved vector's text) | the same, folded into 32 bits |
| Order of ids, tags, words, operations | `str` order |
| Lengths and cuts | characters |

Kotlin works out the first two as well (`memory/StableHash.kt`). `StableHashTest` pins the values Rust pins.

**What still reads UTF-16, and why.**

- `habits::json`: `\u` escapes of JSON are UTF-16 by its specification; half a pair becomes `?`.
- `aive_core` `workflow::backoff`, `hygiene`, `kotlin_random`, `memory_draw`: each gives the value Kotlin code still works out for the same input, with goldens for it.
- `tests/jvm_embedder_parity.rs`: its concept function is the Java generator's, made from `String.hashCode`.

## Run machine: one question at a time

`aive_core::workflow::run` holds one `Option<Waiting>` per task, and a new question replaces the old one. The Kotlin loop could have two questions out for one task. One of 19,400 cases of `jvm_runloop_fixture.txt` differs for that reason: a second answer is `ERR:notpending` and refuses its step.
