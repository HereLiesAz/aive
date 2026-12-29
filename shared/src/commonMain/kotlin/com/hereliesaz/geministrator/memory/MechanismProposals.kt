package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.log.AppLog
import com.hereliesaz.geministrator.persistence.ChunkedStringSettings
import com.russhwolf.settings.Settings
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** A mechanism a new note may express, offered to the Keeper. It is never a link: nothing in memory changes until the Keeper accepts. */
data class MechanismProposal(val id: String, val note: String, val mechanism: String, val matched: List<String>, val atEpochMillis: Long)

/** Every open [MechanismProposal], kept on the device until the Keeper answers it (docs/Bisociation.md). */
class MechanismProposalStore(backing: Settings?) {
    // The list can pass the desktop Preferences per-entry limit, so a long value is stored in pieces.
    private val settings: Settings? = backing?.let(ChunkedStringSettings::unbounded)
    private val mutex = Mutex()
    private val serializer = ListSerializer(NoteProposals.serializer())

    /** One note and what is open for it (mechanism to the words that matched), so a note with several mechanisms is stored once. */
    @Serializable
    private data class NoteProposals(val note: String, val atEpochMillis: Long, val open: Map<String, List<String>>)

    /** Throws when what is stored cannot be read, so that no caller takes it for an empty list and writes over it. */
    private fun read(): List<NoteProposals> = try {
        settings?.getStringOrNull(KEY)?.let { Json.decodeFromString(serializer, it) }.orEmpty()
    } catch (failure: Exception) {
        AppLog.record("memory", "The open mechanism proposals could not be read and are left as they are: ${failure.message ?: failure::class.simpleName}")
        throw failure
    }

    private fun idOf(held: NoteProposals, mechanism: String) = "${held.atEpochMillis}:$mechanism"

    suspend fun list(): List<MechanismProposal> = mutex.withLock {
        read().flatMap { held -> held.open.map { (mechanism, matched) -> MechanismProposal(idOf(held, mechanism), held.note, mechanism, matched, held.atEpochMillis) } }
    }

    /** Adds one per mechanism the note does not already have open; returns how many were added (none when saving failed). */
    suspend fun add(note: String, suggestions: List<com.hereliesaz.otherwise.MechanismSuggestion>, atEpochMillis: Long): Int = mutex.withLock {
        runCatching {
            val now = read()
            val open = now.filter { it.note == note }.flatMapTo(HashSet()) { it.open.keys }
            val fresh = suggestions.filter { it.mechanism !in open }.associate { it.mechanism to it.matched }
            if (fresh.isNotEmpty()) settings?.putString(KEY, Json.encodeToString(serializer, now + NoteProposals(note, atEpochMillis, fresh)))
            fresh.size
        }.getOrDefault(0)
    }

    suspend fun remove(id: String): Unit = mutex.withLock {
        runCatching {
            val left = read().map { held -> held.copy(open = held.open.filterKeys { idOf(held, it) != id }) }.filter { it.open.isNotEmpty() }
            settings?.putString(KEY, Json.encodeToString(serializer, left))
        }
    }

    companion object {
        const val KEY = "aive.bisociation.mechanism-proposals.v2"
        val device: MechanismProposalStore by lazy { MechanismProposalStore(runCatching { Settings() }.getOrNull()) }
    }
}
