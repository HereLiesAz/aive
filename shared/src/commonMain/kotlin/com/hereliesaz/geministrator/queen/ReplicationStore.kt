package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.persistence.ChunkedStringSettings
import com.russhwolf.settings.Settings
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * Durable, bounded replication and negative-result record so a failed replication survives a restart. Entries are
 * append-only through [ReplicationLog]; this store only saves and loads them. Failed replications are kept in
 * preference to others when the bound is reached. Erased by [clear] with the other collective records.
 */
internal class ReplicationStore(settings: Settings) {
    private val store = ChunkedStringSettings.unbounded(settings)
    private val mutex = Mutex()

    suspend fun load(): ReplicationLog = mutex.withLock {
        ReplicationLog().restore(
            store.getStringOrNull(KEY)?.let {
                runCatching { Json.decodeFromString(ListSerializer(Replication.serializer()), it) }.getOrNull()
            }.orEmpty(),
        )
    }

    suspend fun save(log: ReplicationLog) = mutex.withLock {
        val all = log.all.map { it.copy(note = it.note.take(TEXT)) }
        val failed = all.filter { it.result == ReplicationResult.Failed }.takeLast(ENTRIES)
        val others = all.filter { it.result != ReplicationResult.Failed }.takeLast(ENTRIES - failed.size)
        val kept = (failed + others).sortedBy { it.id }
        store.putString(KEY, Json.encodeToString(ListSerializer(Replication.serializer()), kept))
    }

    suspend fun clear() = mutex.withLock { store.remove(KEY) }

    private companion object {
        const val KEY = "aive.collective.replications.v1"
        const val ENTRIES = 256
        const val TEXT = 400
    }
}
