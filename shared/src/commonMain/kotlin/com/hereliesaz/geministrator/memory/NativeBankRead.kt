package com.hereliesaz.geministrator.memory

/**
 * A bank's rows as the stored JSON bodies Rust read from the file (rust/crates/aive-ffi `BankRows`), undecoded: Kotlin decodes them with the
 * serializers the store already has. [whole] says the add-only tables hold the whole bank and not only the rows after the earlier read;
 * [unchanged] says the bank is at the earlier read's revision and the earlier read stands.
 */
internal class NativeBankRows(
    val revision: Long,
    val whole: Boolean,
    val unchanged: Boolean,
    val episodes: List<String>,
    val sections: List<String>,
    val nodes: List<String>,
    val edges: List<String>,
    val queue: List<String>,
    val declinedCondensations: List<String>,
)

/*
 * Slice 3 of docs/RUST-MEMORY-SWITCHOVER.md: whole-bank reads (what the Memory Web, the inspection screens and the exports read) in one call into
 * Rust (`aive_memory::bank::store::SqlMemoryStore::read_raw`, through rust/crates/aive-ffi). Kotlin keeps writing the file; Rust opens its own
 * read-only connection for the call and reads everything in one transaction. On Android and the desktop a library that is missing or from another
 * API version throws [com.hereliesaz.geministrator.NativeCoreUnavailable] and there is no fallback; a bank Rust cannot read does too. The browser
 * has no native library and no bank file, so these return `null` there ([nativeBankReadSupported] is false) and [SqlMemoryStore] reads through its
 * own driver, which is also the oracle (`SqlMemoryStore.readInKotlin`, compared in `NativeCoreParityTest`).
 */
internal expect val nativeBankReadSupported: Boolean

/** The whole bank at [bankPath] (`MemoryStore.read`). */
internal expect fun readBankNatively(bankPath: String): NativeBankRows?

/** The bank at [bankPath] as it is now, given [previous], an earlier read of it (`MemoryStore.readSince`). */
internal expect fun readBankSinceNatively(bankPath: String, previous: MemorySnapshot): NativeBankRows?
