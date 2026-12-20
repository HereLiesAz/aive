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

/** A stored record decoded; a body that cannot be is a corrupt bank, not a raw serialization error (as in [SqlMemoryStore]). */
internal fun <T> decodeBankRecord(json: kotlinx.serialization.json.Json, serializer: kotlinx.serialization.KSerializer<T>, text: String): T =
    try { json.decodeFromString(serializer, text) } catch (failure: kotlinx.serialization.SerializationException) {
        throw MemoryStoreCorruptionException("Memory database holds an unreadable record and must be repaired.", failure)
    } catch (failure: IllegalArgumentException) {
        throw MemoryStoreCorruptionException("Memory database holds an unreadable record and must be repaired.", failure)
    }

/**
 * What Rust read ([rows], undecoded bodies) as a snapshot: the bank whole, or [previous] with the rows added since (every record [previous] holds is
 * shared, not decoded again), or [previous] itself when the bank has not moved. A body that cannot be decoded is a corrupt bank.
 */
internal fun snapshotOfNativeRows(json: kotlinx.serialization.json.Json, rows: NativeBankRows, previous: MemorySnapshot?): MemorySnapshot {
    if (rows.unchanged && previous != null) return previous
    val held = previous?.takeUnless { rows.whole }
    try {
        return MemorySnapshot(
            revision = rows.revision,
            episodes = held?.episodes.orEmpty() + rows.episodes.map { decodeBankRecord(json, MemoryEpisode.serializer(), it) },
            sections = held?.sections.orEmpty() + rows.sections.map { json.decodeFromString(MemorySection.serializer(), it) },
            nodes = held?.nodes.orEmpty() + rows.nodes.map { decodeBankRecord(json, MemoryNode.serializer(), it) },
            edges = held?.edges.orEmpty() + rows.edges.map { decodeBankRecord(json, MemoryEdge.serializer(), it) },
            queue = rows.queue.map { json.decodeFromString(MemoryQueueEntry.serializer(), it) },
            declinedCondensations = rows.declinedCondensations,
        )
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (corrupt: MemoryStoreCorruptionException) {
        throw corrupt
    } catch (failure: Exception) {
        throw MemoryStoreCorruptionException("Memory database is unreadable and must be repaired.", failure)
    }
}
