package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.Sha256
import com.hereliesaz.geministrator.persistence.ChunkedStringSettings
import com.russhwolf.settings.Settings
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * Local advisory attention checkpoints, one entry each. Only a caller with a stable conversation and participant
 * identity can resume one; scope is part of the key, not permission to read a memory bank.
 * No prompt, reply, raw tag, raw identity or memory address is stored.
 */
internal class DirectAttentionStore(settings: Settings, private val storageKey: String = "aive.memory.direct-attention.v2") {
    private val store = ChunkedStringSettings.unbounded(settings)
    private val mutex = Mutex()

    /** Serialize mutation and checkpoint replacement so concurrent turns cannot lose novelty state. */
    suspend fun <T> advance(
        workflowIds: List<String>,
        roleId: String,
        conversationId: String,
        participantId: String,
        @Suppress("UNUSED_PARAMETER") now: Long,
        policy: MemoryAttentionPolicy,
        level: Float,
        block: suspend (AttentionGatedRecall) -> T,
    ): T = mutex.withLock {
        require(conversationId.isNotBlank() && participantId.isNotBlank())
        val key = entryKey(listOf(conversationId, participantId, roleId) + workflowIds.distinct().sorted())
        val gate = AttentionGatedRecall(policy, MemoryAttentionState(baselineLevel = level), read(key))
        val result = block(gate)
        write(key, gate.checkpoint())
        result
    }

    /** Part of the hash (96 bits) keeps the key, with its chunk suffixes, within the 80 characters desktop Preferences allow. */
    private fun entryKey(parts: List<String>): String =
        storageKey + "." + Sha256.hex(Json.encodeToString(ListSerializer(String.serializer()), parts).encodeToByteArray()).take(24)

    /** A checkpoint that cannot be read starts that conversation's attention afresh; it only ever held counters and hashes. */
    private fun read(key: String): AttentionCheckpoint? = runCatching {
        store.getStringOrNull(key)?.let { Json.decodeFromString(AttentionCheckpoint.serializer(), it) }
    }.getOrNull()

    private fun write(key: String, checkpoint: AttentionCheckpoint) =
        store.putString(key, Json.encodeToString(AttentionCheckpoint.serializer(), checkpoint))

    /** Exact host session scope only. No recall authority is derived from the stored checkpoint. */
    suspend fun load(parts: List<String>, @Suppress("UNUSED_PARAMETER") now: Long): AttentionCheckpoint? = mutex.withLock { read(entryKey(parts)) }

    /** Snapshot under the ledger lock, preventing older concurrent snapshots from overwriting newer state. */
    suspend fun save(parts: List<String>, @Suppress("UNUSED_PARAMETER") now: Long, gate: AttentionGatedRecall) = mutex.withLock {
        write(entryKey(parts), gate.checkpoint())
    }

    /** Terminal sessions cannot resume their previous attention state. */
    suspend fun remove(parts: List<String>, @Suppress("UNUSED_PARAMETER") now: Long) = mutex.withLock { store.remove(entryKey(parts)) }

    /** Forget all derived attention metadata, including checkpoints referencing erased ancestors. */
    suspend fun clear() = mutex.withLock { store.keys.filter { it.startsWith("$storageKey.") }.forEach(store::remove) }
}
