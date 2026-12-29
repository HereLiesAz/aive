package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.log.AppLog
import com.hereliesaz.geministrator.persistence.ChunkedStringSettings
import com.hereliesaz.geministrator.persistence.PersistenceCorruptionException
import com.russhwolf.settings.Settings
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * What a running session has captured but not yet sent to memory, kept against a crash. Each entry is
 * the envelope the session would send next (its parts after the capture cursor); the entry goes when
 * that envelope is in the queue, and at the next start whatever is left is sent then. Nothing here is
 * memory: it is a holding place, read once and emptied.
 */
interface MemoryCaptureJournal {
    /** Keeps [unsent] as what session [key] has not sent yet; null clears it. */
    suspend fun record(key: String, unsent: MemorySessionEnvelope?)

    /** Everything kept and not cleared, by session key. */
    suspend fun pending(): Map<String, MemorySessionEnvelope>

    /** What is kept for [key] alone; null when nothing is, or when what was kept can no longer be read. */
    suspend fun get(key: String): MemorySessionEnvelope? = pending()[key]

    /** Applies [changes] (a null value clears that key); an implementation that can makes it one atomic write. */
    suspend fun recordAll(changes: Map<String, MemorySessionEnvelope?>) {
        changes.forEach { (key, value) -> record(key, value) }
    }
}

/** Joins a session key and a shard number in a journal key: `<session>#shard#<n>`; the number is zero-padded so keys sort in order. */
internal const val SHARD_SEPARATOR: String = "#shard#"

internal fun shardKey(session: String, index: Int): String = session + SHARD_SEPARATOR + index.toString().padStart(9, '0')

/** The session a shard key belongs to, or null if [key] is not a shard key. */
internal fun shardSession(key: String): String? = key.substringBefore(SHARD_SEPARATOR, "").takeIf { it.isNotEmpty() && key.length > it.length + SHARD_SEPARATOR.length }

/**
 * The journal in a platform [Settings], one entry per journal key at `<key>.<slot>`, so a write costs what changed and not what is held.
 * The index at [key] says which slot holds which journal key. New entries are written first, the index is switched in one write, and only
 * then are the replaced entries removed: a crash in between leaves the earlier state whole. Nothing is dropped for size.
 *
 * An entry that cannot be read stays in its slot and is only taken out of the index, so any number of them is kept. A settings read that
 * fails is thrown on and never taken for an empty journal, which the next write would then have wiped.
 */
class SettingsMemoryCaptureJournal(
    settings: Settings,
    private val key: String = DEFAULT_KEY,
) : MemoryCaptureJournal {
    private val settings: Settings = ChunkedStringSettings.unbounded(settings)
    private val mutex = Mutex()
    private var swept = false

    /** [aside] are the slots whose entry could not be read. */
    @Serializable
    private data class Index(val next: Long = 0, val slots: Map<String, Long> = emptyMap(), val aside: List<Long> = emptyList())

    /** An entry names its own journal key, so the index can be made again from the entries. */
    @Serializable
    private data class Entry(val key: String, val envelope: MemorySessionEnvelope)

    override suspend fun record(key: String, unsent: MemorySessionEnvelope?) = recordAll(mapOf(key to unsent))

    override suspend fun recordAll(changes: Map<String, MemorySessionEnvelope?>): Unit = mutex.withLock {
        val index = index()
        val slots = index.slots.toMutableMap()
        val replaced = mutableListOf<Long>()
        var next = index.next
        changes.forEach { (journalKey, unsent) ->
            slots.remove(journalKey)?.let(replaced::add)
            if (unsent != null) {
                settings.putString(slotKey(next), json.encodeToString(Entry.serializer(), Entry(journalKey, unsent)))
                slots[journalKey] = next++
            }
        }
        if (replaced.isEmpty() && next == index.next) return@withLock
        write(index.copy(next = next, slots = slots))
        // The change is made once the index is switched, so a removal that fails is not a failed write; the next start removes the slot.
        replaced.forEach { slot -> runCatching { settings.remove(slotKey(slot)) } }
    }

    override suspend fun pending(): Map<String, MemorySessionEnvelope> = mutex.withLock {
        val index = index()
        val unreadable = mutableListOf<String>()
        val held = LinkedHashMap<String, MemorySessionEnvelope>()
        index.slots.forEach { (journalKey, slot) ->
            val envelope = entry(slot)?.envelope
            if (envelope == null) unreadable += journalKey else held[journalKey] = envelope
        }
        setAside(index, unreadable)
        held
    }

    override suspend fun get(key: String): MemorySessionEnvelope? = mutex.withLock {
        val index = index()
        val slot = index.slots[key] ?: return@withLock null
        entry(slot)?.envelope.also { if (it == null) setAside(index, listOf(key)) }
    }

    /** The entry in [slot], or null when what is stored there is damaged. Any other failure to read is thrown. */
    private fun entry(slot: Long): Entry? = try {
        settings.getStringOrNull(slotKey(slot))?.let { json.decodeFromString(Entry.serializer(), it) }
    } catch (damaged: PersistenceCorruptionException) {
        null
    } catch (damaged: IllegalArgumentException) {
        // SerializationException is one of these.
        null
    }

    private fun setAside(index: Index, unreadable: List<String>) {
        if (unreadable.isEmpty()) return
        val slots = unreadable.mapNotNull(index.slots::get)
        AppLog.record("memory", "The memory crash journal holds unreadable entries, kept aside at ${slots.joinToString { slotKey(it) }}.")
        write(index.copy(slots = index.slots - unreadable.toSet(), aside = index.aside + slots))
    }

    private fun write(index: Index) {
        if (index.slots.isEmpty() && index.aside.isEmpty()) settings.remove(key)
        else settings.putString(key, json.encodeToString(Index.serializer(), index))
    }

    private fun index(): Index {
        val raw = try {
            settings.getStringOrNull(key)
        } catch (damaged: PersistenceCorruptionException) {
            return rebuilt(null, damaged)
        }
        val index = try {
            raw?.let { json.decodeFromString(Index.serializer(), it) } ?: Index()
        } catch (damaged: IllegalArgumentException) {
            return rebuilt(raw, damaged)
        }
        if (!swept) {
            // Slots no index names are what a crash left between two writes: replaced entries, or a change that was never made.
            val named = index.slots.values + index.aside
            (storedSlots() - named.toSet()).forEach { settings.remove(slotKey(it)) }
            swept = true
        }
        return index
    }

    /** An index that cannot be read is copied aside and made again from the entries, which say their own keys. */
    private fun rebuilt(raw: String?, error: Exception): Index {
        AppLog.record("memory", "The index of the memory crash journal was unreadable and is made again from its entries: ${error.message ?: error::class.simpleName}")
        if (raw != null) settings.putString(corruptKey(key, generateSequence(0) { it + 1 }.first { !settings.hasKey(corruptKey(key, it)) }), raw)
        val slots = LinkedHashMap<String, Long>()
        val aside = mutableListOf<Long>()
        val stored = storedSlots().sorted()
        stored.forEach { slot ->
            val entry = entry(slot)
            if (entry == null) aside += slot else slots[entry.key] = slot
        }
        return Index(next = (stored.lastOrNull() ?: -1L) + 1L, slots = slots, aside = aside).also { write(it) }
    }

    private fun storedSlots(): Set<Long> = settings.keys
        .mapNotNullTo(HashSet()) { stored -> stored.takeIf { it.startsWith("$key.") }?.removePrefix("$key.")?.substringBefore('.')?.toLongOrNull() }

    private fun slotKey(slot: Long): String = "$key.$slot"

    companion object {
        const val DEFAULT_KEY: String = "aive.memory.capture-journal.v2"
        internal fun corruptKey(key: String, n: Int): String = "$key.corrupt.$n"
        private val json = Json { encodeDefaults = true }
    }
}
