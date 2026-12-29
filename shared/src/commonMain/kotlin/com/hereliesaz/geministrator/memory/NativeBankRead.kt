package com.hereliesaz.geministrator.memory

/**
 * A bank's rows as the stored JSON bodies Rust read from the file (rust/crates/aive-ffi `BankRows`), undecoded: Kotlin decodes them with the
 * serializers the store already has.
 */
internal class NativeBankRows(
    val revision: Long,
    val episodes: List<String>,
    val sections: List<String>,
    val nodes: List<String>,
    val edges: List<String>,
    val tagged: List<String>,
    val queue: List<String>,
)

/*
 * Slice 3 of docs/archive/RUST-MEMORY-SWITCHOVER.md: whole-bank reads in one call into Rust (`aive_memory::bank::store::SqlMemoryStore::read_raw`, the Rust store, through
 * rust/crates/aive-ffi). The app's banks are Rust-owned ([RustMemoryBank] reads through its handle); this is the same read by file path. A library that is missing or from another API version throws
 * [com.hereliesaz.geministrator.NativeCoreUnavailable]; a bank Rust cannot read does too.
 */

/** The whole bank at [bankPath] (`MemoryStore.read`). */
internal expect fun readBankNatively(bankPath: String): NativeBankRows?

/** A stored record decoded; a body that cannot be is a corrupt bank, not a raw serialization error . */
internal fun <T> decodeBankRecord(json: kotlinx.serialization.json.Json, serializer: kotlinx.serialization.KSerializer<T>, text: String): T =
    try { json.decodeFromString(serializer, text) } catch (failure: kotlinx.serialization.SerializationException) {
        throw MemoryStoreCorruptionException("Memory database holds an unreadable record and must be repaired.", failure)
    } catch (failure: IllegalArgumentException) {
        throw MemoryStoreCorruptionException("Memory database holds an unreadable record and must be repaired.", failure)
    }

/** What Rust read ([rows], undecoded bodies) as a snapshot. A body that cannot be decoded is a corrupt bank. */
internal fun snapshotOfNativeRows(json: kotlinx.serialization.json.Json, rows: NativeBankRows): MemorySnapshot {
    try {
        return MemorySnapshot(
            revision = rows.revision,
            episodes = rows.episodes.map { decodeBankRecord(json, MemoryEpisode.serializer(), it) },
            sections = rows.sections.map { json.decodeFromString(MemorySection.serializer(), it) },
            nodes = rows.nodes.map { decodeBankRecord(json, MemoryNode.serializer(), it) },
            edges = rows.edges.map { decodeBankRecord(json, MemoryEdge.serializer(), it) },
            tagged = rows.tagged.map { decodeBankRecord(json, MemoryTagged.serializer(), it) },
            queue = rows.queue.map { json.decodeFromString(MemoryQueueEntry.serializer(), it) },
        )
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (corrupt: MemoryStoreCorruptionException) {
        throw corrupt
    } catch (failure: Exception) {
        throw MemoryStoreCorruptionException("Memory database is unreadable and must be repaired.", failure)
    }
}

/** The one line logged when a bank is read from disk: how many records it holds and how long reading them took. Counts only, never content. */
internal fun memoryLoadLine(snapshot: MemorySnapshot, millis: Long): String =
    "AiveMemory bank loaded: revision ${snapshot.revision}, ${snapshot.episodes.size} episodes, ${snapshot.sections.size} sections, " +
        "${snapshot.nodes.size} nodes, ${snapshot.edges.size} links, ${snapshot.queue.size} queued, in $millis ms"
