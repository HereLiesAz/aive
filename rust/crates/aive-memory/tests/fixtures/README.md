# Fixtures

`kotlin-bank/memory.db` was written by the **real Kotlin `SqlMemoryStore`** (`desktopSqlMemoryStore`; both are deleted from the app, so the generators below are frozen and no longer build against it, and the fixtures are the goldens), driven by
`generator/GenerateBank.java` (three commits, two vectors). Regenerate with the shared-desktop jar and its classpath
from an installed `memoryServer` build:

    javac -cp "$LIB/*" -d out generator/GenerateBank.java
    java -cp "out:$LIB/*" GenerateBank tests/fixtures/kotlin-bank/memory.db

**Provenance and the one known difference.** The jar available when this was written (`memoryServer` install, commit
of 2026-12-19) is older than `Memory.sq` on the default branch: its file has `PRAGMA user_version` 4, no
`memory_node_episode` table, and episode bodies carry a `purged` field the current source no longer has. So the
fixture proves row-body parity (every node, edge, section and queue body, the `memory_term` words and the vector
blobs), which are otherwise unchanged; it cannot prove the current schema. The current schema is proven against
the Rust-native schema (the `a_fresh_bank_holds_exactly_the_rust_native_schema` test; `Memory.sq` is deleted, and these Kotlin-layout
fixtures are only read directly as JSON rows, never opened as banks), and the other direction, Kotlin reading a Rust-written
bank, by `shared/src/desktopTest/.../RustBankFixtureTest.kt` over `rust-bank/memory.db`, which only Gradle CI can run.
Regenerate this fixture from the current source when a Gradle run is available.

`rust-bank/memory.db` is written by this crate, in the current schema, from `generator/rust_bank.rs`. After a change of schema, write it
again and put it in the place of the old one:

    cargo run --locked -p aive-memory --example write_rust_fixture -- /tmp/memory.db

`recall-oracle/` is the recall oracle. `generator/GenerateRecallOracle.java` builds a deterministic 94-memory corpus (contexts,
noun and verb tags with aliases and keywords, phrases, categories, summaries that supersede contexts, similar and associated links
with hub groups and correlated-evidence families, a divergent pair, three episodes in two projects) in a bank with the real Kotlin
`SqlMemoryStore`, runs the real Kotlin `GraphMemoryTool` over a copy (`grip`, tag `grip`, `expand`, `termFrequency`, as-of queries,
a scoped query, query expansion, and a toy 8-dimension embedder), and writes every hit, score, conflict, linked pair and valid-until to
`expected.json`. `tests/recall_parity.rs` replays the same cases through the Rust recall. For `expand`, ids and order are identical. For `grip` and tag
`grip`, everything Kotlin found must be found, each scored at least as high: Kotlin cut its candidates before ranking them and Rust ranks them all.
A tag's weighted `keywords` are gone, so what Kotlin found by a side keyword (0.45) may score lower, by no more than that keyword explains, and "gradle"
is counted by hand. The memories a summary superseded are loaded as a kind recall walks through and never returns, as Kotlin did with them.
Scores were bit-identical before that change
(289 of 289 at the time of writing; the test allows 1e-6 and reports the exact count). The jar is the older build described above;
its recall is the code the later perf changes (#1671 to #1715) claim to leave result-preserving, so a difference found after a
regeneration from current source is a Kotlin or a Rust bug to investigate, not noise. The corpus has no summary-tree outlines
(covered by `recall_lineage.rs`) and no `Deliberation`s.

    javac -cp "$LIB/*" -d out generator/GenerateRecallOracle.java
    java -cp "out:$LIB/*" GenerateRecallOracle tests/fixtures/recall-oracle/bank.db tests/fixtures/recall-oracle/expected.json
