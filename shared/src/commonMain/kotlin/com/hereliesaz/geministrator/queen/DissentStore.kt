package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.persistence.ChunkedStringSettings
import com.russhwolf.settings.Settings
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * Durable, bounded dissent per dispute key so an unresolved material objection survives across turns. Entries are
 * append-only through [DissentLog]; this store only saves and loads them. Erased by [clear] with the other collective records.
 */
internal class DissentStore(settings: Settings) {
    private val store = ChunkedStringSettings.unbounded(settings)
    private val mutex = Mutex()

    @Serializable
    private data class Book(val key: String, val entries: List<Dissent>)

    private fun read(): List<Book> = store.getStringOrNull(KEY)?.let {
        runCatching { Json.decodeFromString(ListSerializer(Book.serializer()), it) }.getOrNull()
    }.orEmpty()

    suspend fun load(disputeKey: String): DissentLog = mutex.withLock {
        DissentLog().restore(read().firstOrNull { it.key == disputeKey }?.entries.orEmpty())
    }

    suspend fun save(disputeKey: String, log: DissentLog) = mutex.withLock {
        val trimmed = log.all.takeLast(ENTRIES).map { it.copy(objection = it.objection.take(TEXT)) }
        val books = (listOf(Book(disputeKey.take(128), trimmed)) + read().filterNot { it.key == disputeKey }).take(DISPUTES)
        store.putString(KEY, Json.encodeToString(ListSerializer(Book.serializer()), books))
    }

    suspend fun clear() = mutex.withLock { store.remove(KEY) }

    private companion object {
        const val KEY = "aive.collective.dissent.v1"
        const val DISPUTES = 64
        const val ENTRIES = 32
        const val TEXT = 400
    }
}
