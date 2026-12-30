package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.persistence.ChunkedStringSettings
import com.russhwolf.settings.Settings
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** What was observed between two specialists. Only transport and receiver events appear; no thought is inferred or invented. */
@Serializable
internal enum class CognitiveEventKind { NoteSent, NoteRejected, NoteUncertain, NoteAcknowledged }

/**
 * One observed event, kept so the world's log and the inspector can show who said what to whom after a restart.
 * [text] is already scrubbed of keys and cut; [noteId] ties the event to its mailbox note and [replyTo] to the note it answers.
 */
@Serializable
internal data class CognitiveEvent(
    val at: Long,
    val kind: CognitiveEventKind,
    val fromRole: String,
    val toRole: String,
    val noteId: String,
    val replyTo: String? = null,
    val intent: PeerIntent = PeerIntent.Inquiry,
    val text: String = "",
    /** Further causes the note cited (validated by the mailbox); shown as links, never used to nest. Events kept before it existed read as none. */
    val alsoCauses: List<String> = emptyList(),
    /** The run the note was sent in, and the task runs of the two sessions; [toTask] is null when a dormant specialist answered, which has none. */
    val run: String? = null,
    val fromTask: String? = null,
    val toTask: String? = null,
    /** The sender asked for a skill and the app chose the receiver, instead of the sender naming one. */
    val recruited: Boolean = false,
)

/** Bounded, durable ring of [CognitiveEvent]s. Newest last; the oldest fall away at [LIMIT]. Holds no memory, prompt or permission. */
internal class CognitiveEventLedger(settings: Settings) {
    private val store = ChunkedStringSettings.unbounded(settings)
    private val mutex = Mutex()
    private val serializer = ListSerializer(CognitiveEvent.serializer())

    private fun read(): List<CognitiveEvent> =
        store.getStringOrNull(KEY)?.let { runCatching { Json.decodeFromString(serializer, it) }.getOrNull() }.orEmpty()

    suspend fun append(event: CognitiveEvent) = mutex.withLock {
        store.putString(KEY, Json.encodeToString(serializer, (read() + event.copy(text = event.text.take(TEXT_LIMIT))).takeLast(LIMIT)))
    }

    /** The newest [limit] events, oldest first. */
    suspend fun recent(limit: Int = LIMIT): List<CognitiveEvent> = mutex.withLock { read().takeLast(limit.coerceIn(0, LIMIT)) }

    /** Every event in the thread of one note: the note, what answered it, and what answered those. */
    suspend fun thread(noteId: String): List<CognitiveEvent> = mutex.withLock {
        val all = read()
        val ids = mutableSetOf(noteId)
        var grew = true
        while (grew) {
            grew = false
            for (event in all) if (event.replyTo in ids && ids.add(event.noteId)) grew = true
        }
        all.filter { it.noteId in ids }
    }

    suspend fun clear() = mutex.withLock { store.remove(KEY) }

    companion object {
        const val LIMIT = 200
        const val TEXT_LIMIT = 240
        private const val KEY = "aive.cognitive.events.v1"
    }
}
