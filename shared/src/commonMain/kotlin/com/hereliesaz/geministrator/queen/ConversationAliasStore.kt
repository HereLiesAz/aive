package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.persistence.ChunkedStringSettings
import com.russhwolf.settings.Settings
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * One conversation identity across transports: a transport's own thread id (an API client's `user`, a chat thread) maps to the
 * stored collective conversation id, so the same dialogue continues whichever door it comes through. Only ids are kept (never
 * text), bounded, and erased with the other collective records. A transport's id is a label, not a credential: it grants nothing
 * but the continuation of that transport's own conversation.
 */
internal class ConversationAliasStore(settings: Settings) {
    private val store = ChunkedStringSettings.unbounded(settings)
    private val mutex = Mutex()
    private val serializer = MapSerializer(String.serializer(), String.serializer())

    private fun read(): Map<String, String> =
        store.getStringOrNull(KEY)?.let { runCatching { Json.decodeFromString(serializer, it) }.getOrNull() }.orEmpty()

    private fun key(transport: String, externalId: String) = "${transport.take(32)}:${externalId.trim().take(MAX_ID)}"

    suspend fun resolve(transport: String, externalId: String): String? = mutex.withLock { read()[key(transport, externalId)] }

    /** Binds (or rebinds, when the old conversation is gone) an external id; the newest [MAX] bindings are kept. */
    suspend fun bind(transport: String, externalId: String, conversationId: String) = mutex.withLock {
        val k = key(transport, externalId)
        val next = (read() - k) + (k to conversationId)
        store.putString(KEY, Json.encodeToString(serializer, next.entries.toList().takeLast(MAX).associate { it.key to it.value }))
    }

    suspend fun clear() = mutex.withLock { store.remove(KEY) }

    private companion object {
        const val KEY = "aive.collective.alias.v1"
        const val MAX = 256
        const val MAX_ID = 128
    }
}
