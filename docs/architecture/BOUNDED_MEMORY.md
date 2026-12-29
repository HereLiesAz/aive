# Bounded memory: no pass reads the whole bank

**Status: current.** How the Kotlin layer before it was bounded is in [the archive](../archive/BOUNDED_MEMORY-history.md).

## What bounds RAM now

Every app bank is a Rust-owned SQLite file (`aive_memory::bank::store::SqlMemoryStore`, held by Kotlin as `RustMemoryBank`). A row, once written, never changes, so what was read stays true and what is new is a range read; only the queue and the revision are updated in place.

- **The decoded copy of a bank in Kotlin** (what the screen's snapshot, exports and habit formation read) is held once per physical bank under `BankSnapshotBudget` (60,000 memories by default), advanced by the rows added since (`MemoryStore.readSince`) and dropped least recently used first. `MemoryBankSnapshotHeldOnceTest` covers it.
- **Recall reads the bank from disk** (`recall::index::Lineage`): the memories a question reaches, their words, tags, links and vectors, by key, for that question, and lets them go. Between questions a lineage keeps only the graph of vectors (`consolidate::context`, 0.3 MB for a 751-memory chat); at most 16 lineage and option combinations are open (`MAX_LINEAGES`, `rust/crates/aive-ffi/src/memory.rs`). Measured on that chat (172 KB of text, 73 questions): 0.3 MB held where a snapshot and its structures held 11.8 MB, 43 ms a question where it was 54 ms, the same 92% answered.
- **The vector model** is in RAM only while something is being embedded (`TextEmbedder.whileLoaded`, `HeldWhileUsed`): one question loads it and lets it go, and a run of batches holds it until the run is done. Loading it takes about 160 ms on a desktop processor and it takes about 55 MB while loaded, measured outside the app.
- **Keyed reads** answer everything else (episode nodes, the memories a merge may take, related candidates, the words of a question, a tag's links and holders, revision and episode ids).
- **Which memories hold a word** is read from the bank's word table for the words of the question; no word index is held in RAM.
- **No link between memories is stored** but what one was consolidated from and what it diverges from ([The graph of tags](GRAPH_OF_TAGS.md)).
- **Bisociation and the planner's pairs** read the seed, its categories and what hangs from them, by key.
- **Banking and consolidating a chat** read by key (`MemoryStore`): the revision, the queue entries not yet done, the last queue number, the one chat, its sections and its memories. A commit against that revision fails if anything was written since, and the step is read again. `MemoryKeyedConsolidationTest` runs both over a bank that refuses to be read whole.
- **A chat's words are looked up in the bank's word index** (`MemoryStore.tagsByWords`), so no table of tags is held for the cues.
- **Who wrote a memory** is read for the memories a run's requests carried, not for the whole bank.
- **Contrast and consolidation** read a page of rows at a time and hold what they need (`consolidate::slice`): the contrast step the chat's own memories and those that could differ from one of them, consolidation the memories not merged yet and what links them, a merge's contrast marking the memories that state something. None reads the raw chat.
- **The hive** holds the notes the world draws and the names of those the run's tasks made; a note's text is read when it is opened, looked for or named (`web_hive`, `web_note`, `web_search`, `web_titles`).
- Still whole: the Memory Web while it is built (read, used and let go), a mirror of a bank with no file (tests), the screen's snapshot, and export and restore.

Dropping a held copy deletes nothing.
