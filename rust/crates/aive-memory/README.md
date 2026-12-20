# aive-memory

Rust port of the Aive memory layer. The Kotlin code under `shared/.../memory/` and its tests remain the parity oracle until this crate replaces them.

| Module | Role |
|---|---|
| `bank` | bank format (SQLite, JSON bodies, vector bytes) and store, lineage |
| `recall` | BM25, tag and vector recall per bank, binary vector index |
| `consolidate` | consolidation |
| `habits` | habits and macros |
