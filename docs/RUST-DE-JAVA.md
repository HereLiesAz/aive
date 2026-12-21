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
