# Fixtures

`kotlin-bank/memory.db` was written by the **real Kotlin `SqlMemoryStore`** (`desktopSqlMemoryStore`), driven by
`generator/GenerateBank.java` (three commits, two vectors). Regenerate with the shared-desktop jar and its classpath
from an installed `memoryServer` build:

    javac -cp "$LIB/*" -d out generator/GenerateBank.java
    java -cp "out:$LIB/*" GenerateBank tests/fixtures/kotlin-bank/memory.db

**Provenance and the one known difference.** The jar available when this was written (`memoryServer` install, commit
of 2026-12-19) is older than `Memory.sq` on the default branch: its file has `PRAGMA user_version` 4, no
`memory_node_episode` table, and episode bodies carry a `purged` field the current source no longer has. So the
fixture proves row-body parity (every node, edge, section and queue body, the `memory_term` words, vector blobs and
`text_hash`), which are unchanged; it cannot prove the current schema. The current schema is proven against
`Memory.sq` itself (the `schema_is_memory_sq_verbatim` test), and the other direction, Kotlin reading a Rust-written
bank, by `shared/src/desktopTest/.../RustBankFixtureTest.kt` over `rust-bank/memory.db`, which only Gradle CI can run.
Regenerate this fixture from the current source when a Gradle run is available.

`rust-bank/memory.db` is written by this crate (`AIVE_WRITE_FIXTURE=1 cargo test -p aive-memory --test rust_fixture`).
