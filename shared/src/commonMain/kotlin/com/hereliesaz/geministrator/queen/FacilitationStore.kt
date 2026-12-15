package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.persistence.ChunkedStringSettings
import com.russhwolf.settings.Settings
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * How often each party has been chosen to facilitate, durably, so [chooseFacilitator] actually rotates across disputes and restarts
 * (the in-memory default of zero everywhere never would). Counts only; bounded; erased with the other collective records.
 */
internal class FacilitationStore(settings: Settings) {
    private val store = ChunkedStringSettings.unbounded(settings)
    private val mutex = Mutex()
    private val serializer = MapSerializer(String.serializer(), Int.serializer())

    private fun read(): Map<String, Int> =
        store.getStringOrNull(KEY)?.let { runCatching { Json.decodeFromString(serializer, it) }.getOrNull() }.orEmpty()

    suspend fun counts(): Map<String, Int> = mutex.withLock { read() }

    /** Records that [partyId] facilitated once more. Keeps the [MAX_PARTIES] most-used so the book stays bounded. */
    suspend fun record(partyId: String) = mutex.withLock {
        val id = partyId.take(128)
        val next = read().toMutableMap().also { it[id] = (it[id] ?: 0) + 1 }
        val kept = next.entries.sortedByDescending { it.value }.take(MAX_PARTIES).associate { it.key to it.value }
        store.putString(KEY, Json.encodeToString(serializer, kept))
    }

    suspend fun clear() = mutex.withLock { store.remove(KEY) }

    private companion object {
        const val KEY = "aive.collective.facilitation.v1"
        const val MAX_PARTIES = 256
    }
}
