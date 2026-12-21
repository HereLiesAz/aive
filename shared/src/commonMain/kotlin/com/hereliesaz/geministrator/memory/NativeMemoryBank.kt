package com.hereliesaz.geministrator.memory

/*
 * Slice 4 of docs/RUST-MEMORY-SWITCHOVER.md: the Rust-owned store. On Android and the desktop Rust holds the one connection to a bank's SQLite file
 * (`aive_memory::bank::store::SqlMemoryStore`, through rust/crates/aive-ffi `NativeBank`) and Kotlin holds only the object: the bank's Kotlin driver
 * is not opened. The file is unchanged (the schema of Memory.sq, the JSON record bodies, the vector codec), so there is nothing to migrate: the file a
 * Kotlin store wrote is the file this opens, and the other way round. A library that is missing or from another API version throws
 * [com.hereliesaz.geministrator.NativeCoreUnavailable] and there is no fallback; an invalid write is the [IllegalArgumentException] the Kotlin store
 * throws, an unreadable record its [MemoryStoreCorruptionException]. A store with no file returns `null` and the
 * bank is the Kotlin store, which is also the oracle (`SqlMemoryStore`, compared in `NativeCoreParityTest`).
 */

/**
 * The bank at [path] owned by Rust (created, with its directory, if absent). [allowExternalReferences] is true for a workflow's own bank, whose
 * records may cite its ancestors'. Closing the store releases the connection; the bank is reopened from its file.
 */
internal expect fun openNativeMemoryBank(path: String, allowExternalReferences: Boolean): ClosableMemoryStore?

/** A path for a bank file that does not exist yet, in the temporary directory, removed when the process ends (the mirror of a store that has no file, [NativeBankMirror]). */
internal expect fun newTemporaryBankPath(): String
