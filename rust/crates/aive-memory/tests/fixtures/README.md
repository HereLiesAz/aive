# Fixtures

**`kotlin-bank/memory.db`** is frozen. The Kotlin `SqlMemoryStore`, since deleted, wrote it from `generator/GenerateBank.java` (three commits, two vectors). Its layout is an old one (`user_version` 4), so it is never opened as a bank: `tests/bank_parity.rs` reads its rows as JSON and holds the row bodies, the words and the vector blobs to them, and `tests/older_banks.rs` uses it as an older bank. The layout of today is held by `a_fresh_bank_holds_exactly_the_rust_native_schema`.

**`rust-bank/memory.db`** is written by this crate from `generator/rust_bank.rs`, in the current schema. `RustBankFixtureTest` (`shared/src/desktopTest`) reads it from Kotlin. After a change of schema, write it again and put it in the place of the old one:

~~~sh
cargo run --locked -p aive-memory --example write_rust_fixture -- memory.db
~~~

**`recall-oracle/`** is frozen. `generator/GenerateRecallOracle.java` built a deterministic bank of 94 memories, asked the Kotlin `GraphMemoryTool`, since deleted, and wrote every hit, score, conflict and link to `expected.json`. `tests/recall_parity.rs` asks the Rust recall the same questions:

- `expand` must give the same ids in the same order.
- `grip` and tag `grip` must find everything Kotlin found, each scored at least as high. Kotlin cut its candidates before ranking them; Rust ranks them all.
- A tag has no weighted `keywords`, so what Kotlin found by a side keyword may score lower, by no more than that keyword explains.

**`minilm_reference.json`** is written by `generator/GenerateMiniLmReference.py`.
