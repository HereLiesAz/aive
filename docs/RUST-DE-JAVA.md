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

**Old banks are not rebuilt.** A file with `user_version` 1 (the Kotlin layout) is moved by `open` to `<name>.schema1` (with its WAL files; an earlier one is never overwritten) and an empty bank takes its place. `open_read_only`, and `open` when that name is taken, refuse it with `MemoryError::Corrupt` ("this bank is in the retired Kotlin layout (schema 1) ... delete the bank file and re-import the memory"), which crosses the FFI as `MemoryCorrupt` like any unreadable bank. Its contents are never rewritten. A file with tables but no version, or any other version, is refused too.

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

## Java regex emulation (`aive-memory`: habits and consolidate)

`habits::java_pattern` rewrote every Kotlin pattern for `fancy-regex` so it read as `java.util.regex` does: `\s \d \w \b` as ASCII classes, `.` and `^`/`$` as Java's line-terminator rules (lookarounds), `(?i)` as ASCII-only (each letter expanded to `[aA]`), `[\s\S]` as `(?s:.)`. The expansions pushed every pattern off the fast `regex` engine onto `fancy-regex`'s backtracking VM. It is deleted. The habit patterns are now the `regex` crate's own, and the 15 redaction patterns, the caution sentence splitter and the slash-command guard are written for it (no look-around):

| Was | Now |
| --- | --- |
| `\s`, `\S`, `\b`, `\w` ASCII | Unicode (`\s` includes U+00A0, U+2003, U+0085, U+2028 ...) |
| `.`, `^`, `$` stopped at `\n \r U+0085 U+2028 U+2029` | the crate's (`\n`); `(?R)` where CRLF lines are read (`/habit` command, context fields) |
| `(?i)` ASCII-only | Unicode case folding |
| fail-closed on a backtrack limit in `scrub` | gone: the engine is linear time and has no limit |
| redaction look-behind `(?<![A-Za-z0-9_\-])` and look-ahead `(?!(?:bearer\|basic)\s)` | checked in code on the match (`redact::scrub_keyed`) |
| caution `(?<=[.!?])\s+\|\n+` | hand-written splitter (`caution::split_sentences`) |
| slash command `(?=[\s.,;:!?]\|$)` | the next character is checked in code |
| cue words `[a-z][a-z0-9_-]{2,}` | byte scanner (`cues::words_of`) |

Kept on purpose, in plain regex syntax, not emulation: `(?-u:\b)` (the ASCII word boundary) in the redaction patterns and the replay guards (command heads, URLs), so a key or URL glued to a letter of another script is still found; `[0-9]` where the digits are parsed as numbers (`(\d+)\s+words`); `[A-Za-z0-9_]` classes in the validators, which name the allowed characters.

Consolidate: every pattern is on the `regex` crate and `fancy-regex` is no longer a dependency of `aive-memory`. The ASCII word boundary is `WB = (?-u:\b)`, the same boundary as the look-arounds it replaced. The last three modules moved like this:

| Was | Now |
| --- | --- |
| `sentences`: look-ahead after a file name | no rule: no space follows the dot inside a file name, so nothing could end there |
| `section`, `analyzer`: `.` and `$` with Java's line ends (`DOT`, `EOL`) | the crate's; a line holds no `\n` or `\r` |
| `section`: `(?<=;)\s+`, `(?<=,)\s+` | `;\s+`, `,\s+`: only where the match ends is used |
| `analyzer`: look-behind before a Gradle task path and before a flag | the character before the match is checked in code (`may_follow`); a refused match is read as one `:` or `-` |

Only a line that holds U+0085, U+2028 or U+2029 can be read differently. No golden covers these three modules, so none changed; their own tests hold the rules. `aive-core` (`hygiene`, `rules`) has no regex and no Java emulation. `aive-runtime` keeps `fancy-regex` for `llm::redact`.

### Text helpers

`habits::kotlin` and `consolidate::kt` each rebuilt Kotlin's `String` functions, one over `char` and one over `u16`. Both are replaced by `aive_memory::text`: `trim`, `take16`, `lines` and `words` return slices of the text, and every character test is on a `char`. The memory's hashes and number formats are all in `bank::codec`.

What changed: a character outside the Basic Multilingual Plane is one character, so a letter or digit there counts as one (it was two halves, neither a letter), and a cut that would split one leaves it out (`consolidate` wrote U+FFFD). White space, line ends and lengths are the same as before. The fixtures' only such characters are emoji, neither letter nor digit read either way, and mathematical letters given to the embedder, which does not use these helpers; so no golden changed.

### Golden rule applied

`tests/jvm_habits_parity.rs` reads `tests/data/jvm_habits_dejava.txt` over the fixture: 58 of 16,207 cases changed (27 replay guards x 2 inputs, 3 action frames, 1 redaction), each with `# de-Java'd: was <JVM output>`; the test asserts each override differs from the fixture line and is in it, so none is stale. All 58 are non-ASCII white space: a command after U+00A0/U+2003/U+0085 is now a slash command (the guard is stricter), a URL ends at U+00A0/U+2028 (it used to carry them), `token<U+1680>:value` is now redacted, an action name with U+2003 is no longer a canonical frame. The other 16,149 cases and every other golden (`jvm_habit_observers`, `jvm_action`, `jvm_guard`, all consolidate goldens) are untouched and pass.

### Numbers (release, median ns per call, `tests/regex_bench.rs`: `cargo test --release -p aive-memory --test regex_bench -- --ignored --nocapture`)

| Bench | input | before | after |
| --- | --- | --- | --- |
| `redact::scrub`, with secrets | 4.6 KB | 7,003,200 | 29,370 |
| `redact::scrub`, clean text | 3.1 KB | 3,023,757 | 7,623 |
| `caution::recognize` | 4.6 KB | 3,768,899 | 51,725 |
| `cues::matches` | 4.6 KB | 47,498 | 22,962 |
| `guards::violation`, prose | 3.1 KB | 5,179,252 | 24,191 |
| `guards::violation`, command | 448 B | 1,722 | 319 |
| `criteria::check` | 3.1 KB | 14,246 | 6,226 |
| `code_semantics::extract_code_semantic_hints` | 3.6 KB | 6,395,027 | 147,707 |
| `salience::terms` | 3.6 KB | 59,467 | 57,895 |
| `sentences::memory_sentences` (not done) | 3.6 KB | 1,140,637 | 924,016 (noise) |
## UTF-16 hashing and surrogates (`aive-memory`: the hashing embedder, MinHash, the recall length rule; Kotlin agrees)

The hashing embedder and MinHash read strings as UTF-16 code units: the feature hash was FNV-1a over `u16` units, the character trigram and the five-character shingle were windows of units (so they could split a surrogate pair into two halves), and the one-letter-word and stem lengths counted units. Rust strings are UTF-8 and `char` is a scalar value, so:

| Place | Was | Now |
| --- | --- | --- |
| `recall::embedder` feature hash | FNV-1a/64 over UTF-16 units of `prefix + body` (`fnv1a64(&[u16])`, a `Vec<u16>` built per feature) | FNV-1a/64 over the UTF-8 bytes of `prefix` then `body` (`fnv1a64(&str, &str)`, no feature string built for words, stems or concepts) |
| `recall::embedder` trigrams | windows of three UTF-16 units of `^word$` | windows of three `char`s |
| `recall::embedder` `tokens`, `stem` | one-letter rule and stem lengths in UTF-16 units | in `char`s (`stem` takes `&[char]`) |
| `consolidate::minhash` shingles | five UTF-16 units, FNV over units | five `char`s, FNV over the UTF-8 bytes of the window (a byte slice of the text, no copy) |
| `recall::engine` keyword guard | `encode_utf16().count() > 2` | `chars().nth(2).is_some()` |

The embedder version is **3** (was 2): vectors with non-ASCII words move, so a bank's old vectors are a different space (`builtin-hash@3/384`) and are re-embedded; there is no migration (pre-1.0).

Kotlin agrees, so a bank and a query still meet in one space: `BuiltInTextEmbedder` hashes `encodeToByteArray()` bytes, cuts trigrams and stems over `BuiltInTextEmbedder.characters(word)` (a surrogate pair is one character; no code-point API, so common Kotlin compiles), its version is 3; `MemoryMinHash` shingles the same `characters` and hashes the UTF-8 bytes. A lone surrogate in a Kotlin string becomes `?` in `encodeToByteArray`, and a Rust `&str` cannot hold one: text that reaches Rust is already UTF-8, so the old lone-surrogate rule has no case left. Kotlin was edited, not compiled (no Gradle; CI is the compile).

The rest of the UTF-16 code (the bank's hashes, lengths and orders) is gone too: next section, "Bank hashes, lengths and order".

### Golden rule applied

- ASCII text is bit-identical: for ASCII, UTF-8 bytes equal UTF-16 units and chars equal units. All 228 ASCII embedder cases and every ASCII MinHash case are unchanged.
- `jvm_memory_embedder_fixture.txt`: 429 of 472 non-ASCII vectors changed (the new hash puts features in other buckets). Each carries `# de-Java'd (UTF-8): was <old line>`; a case that was already `# de-Java'd: was <Kotlin>` for first-seen order keeps that note as `# de-Java'd (first-seen order): was ...`. Every line's version column reads 3 (was 2). The test asserts each marked case has the old width and a different value, and that 20 cases still carry the first-seen-order closeness check and 429 the UTF-8 mark.
- `jvm_memory_model_embedder_fixture.txt`: the built-in fallback's space reads `builtin-hash/3/64` (was `/2/`) and 181 of 300 scenarios carry a new vector for non-ASCII text, each marked `# de-Java'd (UTF-8): was <first 160 characters of the old line> (cut)`.
- `jvm_memory_section_fixture.txt`: one MinHash block (23) changed: `t1` gains `t4` and `t4` gains `t1` (a candidate filter; a different hash picks slightly different pairs for non-ASCII text), each marked `# de-Java'd: candidates of <id> were <old>`.
- The readers of those fixtures skip `#` lines; nothing was deleted, weakened or skipped.

### Numbers (`cargo bench -p aive-memory --bench utf8_hash`, release; median ns per pass over 120 mixed ASCII, German, Japanese texts, two runs each, same session; the machine is noisy)

| Bench | before | after |
| --- | --- | --- |
| `embed_one` x 120 texts, 384 dimensions | 3,282,614 / 2,892,315 | 1,352,546 / 1,477,122 |
| the same with a concept function | 3,864,010 / 3,551,932 | 1,427,994 / 1,500,546 |
| `minhash::candidates`, 120 texts | 7,874,678 / 6,861,003 | 4,900,217 / 4,776,528 |

The embedder is about 2.2 times faster (no `Vec<u16>` per word, stem, trigram and bigram feature, no per-feature `Vec<u16>` prefix copy; the hash walks bytes) and MinHash about 1.5 times (shingles hash a byte slice instead of a `Vec<u16>` of the whole text). Before is `origin/main` at the rebase (first-seen order already in); the first measurement before the rebase read 3.86 ms and 6.8 ms for the same two.

## Bank hashes, lengths and order (`aive-memory`, bank schema 5, procedure store version 1; Kotlin agrees)

| Place | Was | Now |
| --- | --- | --- |
| `bank::codec::stable_hash` (ids `frame:`, `variant:`; file stems `w-`) | FNV-1a/64 over UTF-16 units | FNV-1a/64 over UTF-8 bytes; the same for ASCII |
| `bank::codec::text_hash` (a saved vector's text) | `java_string_hash`, Java's `String.hashCode` | the same FNV-1a/64 folded into 32 bits |
| Keys of flag and deliberation receipts, `seq-` tags | end in `String.hashCode` in hex | end in `stable_hash` |
| Order of ids, tags, words, operations | `cmp_utf16` | `str` order (they differ only where a character above U+FFFF meets one from U+E000) |
| Lengths and cuts | `len16`, `take16`, indexes into `Vec<u16>` | `text::char_count`, `take_chars`, `char` boundaries |
| `bank::terms` words | split at each half of a surrogate pair | a letter outside the Basic Multilingual Plane is a letter |

**Kotlin.** Changed with Rust where both work out the value: `StableHash.kt` (`stableHash`, `memoryTextHash`), `Characters.kt` (`characterCount`, `takeCharacters`, `CHARACTER_ORDER`) and their callers, `memoryTermCounts`, `ProcedureTrace.receiptKey`, `EventHabitCues.refTag`. `StableHashTest` pins the values Rust pins. Kotlin was edited, not compiled (no Gradle; CI is the compile).

**Old banks.** Opening a bank of schema 2 or 4 brings it to 5 in one transaction: words and lengths are worked out again; a vector whose old hash matches its memory's text gets the new hash, any other vector is dropped and embedded again. Records and ids are not changed, so a non-ASCII `frame:` or `variant:` id keeps its old hash and the next contrast of that key writes a second record beside it. A procedure store of version 0 gets its flag and deliberation keys rewritten. A bank file named for a non-ASCII workflow id is renamed when it is opened (`memoryBankFile`; a read-only open reads it where it is). No file is deleted. Schema 1 is set aside as before, and a Kotlin-made file with `user_version` 4 is refused untouched.

**What still reads UTF-16, and why.**

- `bank::former`: the two old hashes, only to recognise them in a bank being upgraded.
- `habits::json`: `\u` escapes of JSON are UTF-16 by its specification; half a pair becomes `?`.
- `aive_core` `workflow::backoff`, `hygiene`, `kotlin_random`, `memory_draw`: each must give the value live Kotlin code still works out for the same input, with Java goldens for it; they move when that Kotlin goes.
- `tests/jvm_embedder_parity.rs`: its concept function is the Java generator's, which was made from `String.hashCode`.
- Kotlin's own hashes and cuts that Rust never works out again (episode ids, `MemoryConsolidation` slices, `MemoryCompactTables`).

**Goldens.** No golden file changed and none was retired. The JVM values of the old hashes now test `bank::former` (the "H" lines of the habits fixture, the vector hashes of the Kotlin bank fixture); the new hashes are pinned to the published FNV-1a vectors.

## Run machine: one question at a time

`aive_core::workflow::run` kept what each task waits on in six sets and maps, as the Kotlin loop's own bookkeeping was laid out, so a task could be in two. It is one `Option<Waiting>` per task now, and a new question replaces the old one.

- **Goldens.** `jvm_runloop_fixture.txt`: 1 of 19,400 cases changed. A system task polled, then parked as unavailable, then asked to dispatch again had two questions out and took two answers; the second is now `ERR:notpending`, which refuses its step. The line carries `# de-Java'd: was <old>`. The new expected value was worked out by hand and has not been run.
- **Fixed.** One answer cleared only one of the two questions, and the task was not polled again until another answer came.
- **Copies.** A step that can be refused keeps the tasks' state, not the whole machine; settling reads one list built at `open` instead of copying every id, dependency and condition each round. Nothing was measured.
