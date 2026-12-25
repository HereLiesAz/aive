package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.persistence.ChunkedStringSettings
import com.russhwolf.settings.Settings
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** A mechanism a new note may express, offered to the Keeper. It is never a link: nothing in memory changes until the Keeper accepts. */
@Serializable
data class MechanismProposal(val id: String, val note: String, val mechanism: String, val matched: List<String>, val atEpochMillis: Long)

/** A small bounded list of open [MechanismProposal]s, kept on the device (docs/Bisociation.md). The oldest goes first when it is full. */
class MechanismProposalStore(backing: Settings?) {
    // A full list is close to the desktop Preferences per-entry limit, so a long value is stored in pieces.
    private val settings: Settings? = backing?.let(ChunkedStringSettings::unbounded)
    private val mutex = Mutex()
    private val json = Json
    private val serializer = ListSerializer(MechanismProposal.serializer())

    private fun read(): List<MechanismProposal> =
        settings?.getStringOrNull(KEY)?.let { runCatching { json.decodeFromString(serializer, it) }.getOrNull() }.orEmpty()

    suspend fun list(): List<MechanismProposal> = mutex.withLock { read() }

    /** Adds one per mechanism the note does not already have open; returns how many were added (none when saving failed). */
    suspend fun add(note: String, suggestions: List<com.hereliesaz.otherwise.MechanismSuggestion>, atEpochMillis: Long): Int = mutex.withLock {
        val now = read()
        val excerpt = note.filter { !it.isISOControl() }.replace(Regex("\\s+"), " ").trim().take(EXCERPT_CHARS)
        val fresh = suggestions.filter { s -> now.none { it.note == excerpt && it.mechanism == s.mechanism } }
            .map { MechanismProposal("$atEpochMillis:${it.mechanism}", excerpt, it.mechanism, it.matched, atEpochMillis) }
        if (fresh.isEmpty()) return@withLock 0
        val saved = runCatching { settings?.putString(KEY, json.encodeToString(serializer, (now + fresh).takeLast(MAX_OPEN))) }
        if (saved.isFailure) 0 else fresh.size
    }

    suspend fun remove(id: String) = mutex.withLock {
        runCatching { settings?.putString(KEY, json.encodeToString(serializer, read().filterNot { it.id == id })) }
        Unit
    }

    companion object {
        const val KEY = "aive.bisociation.mechanism-proposals.v1"
        const val MAX_OPEN = 24
        const val EXCERPT_CHARS = 160
        val device: MechanismProposalStore by lazy { MechanismProposalStore(runCatching { Settings() }.getOrNull()) }
    }
}
