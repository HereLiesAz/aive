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

Consolidate: `WB` (Java `\b` as lookarounds) is replaced by `AWB = (?-u:\b)` in `code_semantics`, `salience`, `programmatic_assoc`, `rewrite` and `synthesis`, which moved to the `regex` crate. The output is identical (the same ASCII boundary), so no golden changed there. **Not done**: `sentences` (protected spans), `analyzer`, `section` and `text_clerks` still carry look-arounds and Java's end-of-line rule (`EOL`, `WB`) on `fancy-regex`; moving them needs hand-written scanners and changes the goldens on U+0085/U+2028/U+2029 text. `aive-core` (`hygiene`, `rules`) has no regex and no Java emulation; the `aive-ascii` and UTF-16 ordering items are other items.

### Golden rule applied

`tests/jvm_habits_parity.rs` reads `tests/data/jvm_habits_dejava.txt` over the fixture: 72 of 17,156 cases changed (27 replay guards x 2 inputs, 8 caution recognitions, 3 action frames, 1 redaction), each with `# de-Java'd: was <JVM output>`; the test asserts each override differs from the fixture line and is in it, so none is stale. All 72 are non-ASCII white space: a command after U+00A0/U+2003/U+0085 is now a slash command (the guard is stricter), a URL ends at U+00A0/U+2028 (it used to carry them), `token<U+1680>:value` is now redacted, an action name with U+2003 is no longer a canonical frame, and `Üfailedßbuild` is no longer the word `failed` (Unicode `\b`). The other 17,084 cases and every other golden (`jvm_habit_observers`, `jvm_action`, `jvm_guard`, all consolidate goldens) are untouched and pass.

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

Left as is, because they are the bank format Kotlin still reads and writes and changing them needs the bank rewrite (item (d)): `java_string_hash` (the stored text hash), `stable_hash` (FNV over UTF-16 units, in node ids such as `frame:`, `variant:`, `w-`), `cmp_utf16`, `java_hash_code`, and the `len16`/`units` lengths in the consolidation passes.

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
