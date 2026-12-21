# De-Java'ing the Rust ports

The Rust memory and core ports first reproduced Java and Kotlin behaviour so the `jvm_*_parity` golden tests could prove them. The Kotlin oracles are mostly gone, so each item below replaces an emulation with what Rust does best. The goldens stay as frozen regression tests: where the output is now different on purpose, the expected line has a `# de-Java'd: was <old>` line before it (the case's old Kotlin output); where it is equivalent the golden is untouched.

Benchmarks are std-only (`harness = false`) benches that print the median ns per call: `cargo bench -p aive-memory --bench hash_order`.


## Hash-map order (`aive-memory`: the hashing embedder and the category clerk)

Two places emulated `java.util.HashMap` iteration order (the spread hash `h ^ h >>> 16`, a table doubling at three quarters, first-insertion order in a bucket) because the result depends on the order: single-precision (embedder) and double-precision (category scores) addition is not associative, and the category clerk's evidence order and its cut among equal scores followed the table.

| Place | Was | Now |
| --- | --- | --- |
| `recall::embedder` `BuiltInTextEmbedder::embed_one` | distinct words added in Java bucket order (`java_hash_map_order`, UTF-16 `String.hashCode`) | first-seen order; the emulation and `java_hash` are deleted |
| `consolidate::synthesis` `CategoryLexicon::classify` | grams visited in Java bucket order (`java_hash_order`); category scores in a Java-ordered list; a tie among categories decided by that order | grams in a `BTreeMap` (sorted by text, UTF-8 byte order, which is ASCII here); category scores in a `Vec` indexed by lexicon position; a tie among categories goes to the alphabetically first name |

Kotlin agrees (no divergence): `MemoryCategoryLexicon.classify` visits `grams.entries.sortedBy { it.key }` and sorts the scores by name before the cut; `BuiltInTextEmbedder.embedOne` counts in a `LinkedHashMap`. The strings involved are ASCII (gram tokens, category names), so Kotlin's UTF-16 order and Rust's byte order are the same. Edited without Gradle; CI is the compile.

Everything else keyed by hash (the lexicon's term table, the recall indexes) is only looked up, never iterated for output; those are untouched.

### Golden rule applied

- `jvm_memory_embedder_fixture.txt`: 150 of 700 vectors changed in the last bits (the texts with more than a handful of distinct words). Each carries `# de-Java'd: was <old>`; the test asserts each new component is within 1e-5 of the Kotlin jar's (the largest sits at single-precision rounding) and the other 550 stay bit-identical.
- `jvm_memory_clerks_fixture.txt`: 195 of 980 cases changed (category packets and `CAT`: evidence order within a category, and which of two equal-scoring categories is kept). Each carries `# de-Java'd: was <old>`. The scores themselves are the same numbers up to the order they are summed in.
- The test readers skip `#` lines; nothing is deleted, weakened or skipped.

### Numbers (release, median ns per call over 101 rounds of 20 texts, best of three runs; the machine is noisy, single runs varied by up to 40 percent)

| Bench | before | after |
| --- | --- | --- |
| `embed_one`, 12 words | 11,137 | 10,443 |
| `embed_one`, 120 words | 49,137 | 49,535 |
| `classify`, 12 words | 17,576 | 6,782 |
| `classify`, 120 words | 48,666 | 37,239 |

The embedder is unchanged within noise (its cost is the trigram work, not the ordering); `classify` is 2.6 times faster at 12 words and 1.3 times at 120, from dropping the Java-order sort, the per-key `Vec` scans and the `HashMap` of evidence.


Each section is one item of `docs/roadmap.md` group 3 item 7. The `jvm_*_parity` tests are frozen regression tests: where an item makes output
intentionally different the expected value changes with a `de-Java'd: was <old>` comment; where the output is equivalent the golden is untouched.

## Mesh builders: f32 order and vectorisation

Bench: `cargo test --release -p aive-core --test mesh_builders_bench -- --ignored --nocapture` (median of 11, ns per op, 4-core shared box so
expect noise of about 15 percent).

Rules applied:

- Trigonometry is `f32` (`sinf`, `cosf`, `powf`, `expf`, `atan2f`, `sqrtf` in `mesh.rs`), not the double function rounded to `f32`. Worst difference
  from the Kotlin goldens afterwards: agent 8.5e-6, antagonist 1.66e-5 (tightest; limit 2e-5), queen 2.9e-6, lights 3e-7, substrate 7e-7.
  No tolerance was raised, no golden value changed.
- A tube's per-side `cos`/`sin` are taken once per tube, not once per ring per side; the radius along the path is taken once per ring; a sphere's
  band and turn trigonometry is taken once per band and turn (`rows + cols` evaluations, not `rows * cols`). The output is bit-identical to before for
  these two.
- The sink reserves a tube's or sphere's vertices in one step instead of growing the chunk by doubling.

| Builder | Before (ns/op) | After (ns/op) |
| --- | --- | --- |
| tube, plain, 200 points x 12 sides | 406,533 | 411,000 to 423,000 (flat: bound by writing the vertices) |
| tube, shaped and normals | 450,014 | 464,000 to 473,000 (flat) |
| plain sphere, 24 bands | 84,632 | 67,600 to 93,000 (noise) |
| speck | 375 | 400 to 431 (flat) |
| agent builder, per creature (1.13 M floats) | 3,589,831 | 1,881,000 to 2,212,000 (about 40 percent less) |
| antagonist, per body | 2,067,007 | 1,366,000 to 1,645,000 (about 25 percent less) |
| queen, per body | 1,796,287 | 1,126,000 to 1,492,000 (about 25 percent less) |
| marker + spore bead | 191,458 | 150,000 to 182,000 (about 15 percent less) |

`memory_draw.rs` is a selection and sort, not a mesh loop; it has no f32 chain to relax and was left alone. Rayon was not used: a creature is built
once and drawn instanced, and the cost left is memory bandwidth (fresh multi-megabyte vertex chunks), not arithmetic.


## Rust-native bank layout (`aive-memory`: `bank::store`)

The bank was Kotlin's SQLDelight schema (`Memory.sq`, `user_version` 1) with every record as a JSON `body` text, written that way so the Kotlin store could read the same file. The Kotlin store is deleted and Kotlin never opens the file (Rust owns the one connection), so the layout is Rust's now (pre-1.0, no users: no migration).

| Part | Was | Now |
| --- | --- | --- |
| Bodies | JSON text, ids as `{"value":...}`, defaults always written | `postcard` binary blobs (compact, no field names) |
| Typed columns | `kind`, `relation`, `stage`, `status` as names; `weight` only inside the JSON; `text` duplicated beside the body | `kind`, `relation`, `stage`, `status` as small integers (`code()` of the enum: the variant's position, add new variants at the end), `weight` a real (so `edges_of_relation` filters in SQL), `clerk` a flag; the duplicate `text` column is gone |
| Hot-query indexes | `+kind IN (...)` plus a `created_at` index added on open; `kind`, `relation` one-column indexes | a partial index `memory_node(created_at DESC, id) WHERE clerk = 1` serves `recent_clerk_nodes` and `memory_count`; `memory_edge(relation, to_id)` serves `superseded_among` and the relation reads; `memory_queue(status, sequence)` serves `queue_entries`; episode lookups keep `memory_episode(source_session_id)`, `memory_section(episode_id)`, the `memory_node_episode` junction |
| Junction and vector tables | rowid tables with an extra index | `WITHOUT ROWID`, keyed the way they are read: `memory_term(term, node_id)`, `memory_node_episode(episode_id, node_id)`, `memory_vector(space, node_id)` (the vector pages and `NOT EXISTS` lookups are prefix scans of the key) |
| Pragmas | defaults (rollback journal, a sync per commit) | WAL, `synchronous=NORMAL`, `temp_store=MEMORY`, a 16 MiB page cache; the WAL is folded into the file when a writable store is dropped, so the file alone is the bank |
| Statements | `prepare` on every call in the write path and several reads | `prepare_cached` everywhere (capacity 128); a commit writes each table through one prepared statement in one transaction |
| Version | `user_version` 1 | `user_version` 2 (`SCHEMA_VERSION`) |

**Old banks are rejected, not rebuilt.** A file with `user_version` 1 (the Kotlin layout) is refused by `open` and `open_read_only` with `MemoryError::Corrupt` ("this bank is in the retired Kotlin layout (schema 1) ... delete the bank file and re-import the memory"), which crosses the FFI as `MemoryCorrupt` like any unreadable bank. Nothing is written to it. A file with tables but no version, or any other version, is refused too.

**Kotlin readers.** None needed a change. Kotlin does not open the SQLite file (`DesktopSqlMemoryStore.kt` and the Android store only call `openNativeMemoryBank`); `NativeBankRead`, the Memory Web mirror and the exports get rows through `read_raw` / `NativeBank.read`, which now decode each binary body and re-encode it as the same JSON (field names and values unchanged, so the Kotlin serializers read it as before). JSON is therefore only the export format. Deleted as superseded: `shared/.../sqldelight/.../memory/db/Memory.sq` and the `MemoryDatabase` block in `shared/build.gradle.kts` (nothing referenced the generated class; Gradle was not run, CI is the compile).

**Records.** `MemoryNode` serialises `valid_from_epoch_millis` as `Some(v)` so the binary form round-trips through the raw form that holds it optional (JSON output is unchanged).

**Goldens.** The `jvm_*_parity` tests do not touch the store and are unchanged. Cases that asserted the old layout changed, each with a `de-Java'd: was` comment: `schema_is_memory_sq_verbatim` became `a_fresh_bank_holds_exactly_the_rust_native_schema` (a fresh bank's `sqlite_master` equals `SCHEMA`, WAL on), `created_at_index_is_added_to_a_kotlin_made_bank_without_a_version_change` became `the_recent_index_is_in_the_schema_and_the_page_query_walks_it` (plan uses `memory_node_recent`, no temp sort), `user_version` 1 became 2 (`bank_parity`, two `aive-ffi` tests), the corrupt-body case writes `x'ff'` instead of the text `{not json`. New: `a_bank_in_the_retired_kotlin_layout_is_refused_with_a_re_import_message`. The Kotlin-written JSON fixtures (`kotlin-bank`, `recall-oracle`) are still read as plain JSON rows and re-encode byte for byte; `rust-bank/memory.db` was regenerated (`AIVE_WRITE_FIXTURE=1`).

**Bench** (`cargo bench -p aive-memory --bench bank`, std-only; synthetic bank of 10,000 clerk memories on a real file, 10,000 links, 1,000 episodes, 128-dimension vectors). Median of three runs of the whole bench, ns per call unless noted, same machine, release build, shared with other agents (so single runs vary up to 2x; the medians are the comparison):

| Operation | Before (Kotlin layout) | After | Speed-up |
| --- | --- | --- | --- |
| bulk insert 10k nodes + links + episodes (20 commits of 500) | 433,593,817 | 194,368,795 | 2.23x |
| save 10k vectors (one transaction, incl. open) | 48,422,383 | 48,005,211 | 1.01x |
| bank file size (bytes) | 20,226,048 | 11,829,248 | 1.71x smaller |
| open (existing 10k bank) | 96,875 | 110,638 | 0.88x (WAL pragma and the checkpoint on drop) |
| `recent_clerk_nodes(50)` | 83,905 | 30,965 | 2.71x |
| `recent_clerk_nodes(50, offset 5000)` | 2,218,174 | 132,539 | 16.74x |
| recall: `candidates_by_terms` (3 terms, 50) | 1,065,025 | 828,264 | 1.29x |
| recall: `related_candidates` (3 terms) | 8,597,090 | 3,263,258 | 2.63x |
| read by id: `nodes_by_ids` (100) | 235,920 | 96,647 | 2.44x |
| episode lookup: `nodes_in_episode` | 28,911 | 10,658 | 2.71x |
| episode lookup: `episodes_by_source` | 49,538 | 17,872 | 2.77x |
| vector rows: `fetch_vectors` (100) | 161,423 | 89,370 | 1.81x |
| vector rows: `load_vectors` (all 10k) | 6,104,066 | 4,075,830 | 1.50x |
| `read()` whole bank | 25,253,390 | 9,007,425 | 2.80x |
| `read_since` (+500 nodes on a ~10k snapshot) | 1,721,133 | 839,516 | 2.05x |

Open is the one thing that got slower (about 14 microseconds): the WAL pragma on every writable open and the checkpoint when the store drops. The vector save is flat: it is bound by encoding the float bytes, not the table.
