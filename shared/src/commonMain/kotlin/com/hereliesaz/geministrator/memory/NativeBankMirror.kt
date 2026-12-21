package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * A Rust-owned bank in a temporary file that follows a [MemoryStore] which has no file of its own (an in-memory store, a store in settings): the
 * file Rust recalls over for it. Recall is Rust's everywhere (docs/RUST-MEMORY-SWITCHOVER.md, slice 7), so a store with nothing for Rust to open is
 * copied into one. The source is add-only, so each [path] call appends the rows added since the last; a source that no longer starts as it did
 * (a restore replaced it) is copied again into a fresh file. Vectors the source holds are copied by [syncVectors].
 */
internal class NativeBankMirror(private val source: MemoryStore) {
    private val lock = Mutex()
    private var bank: ClosableMemoryStore? = null
    private var path: String? = null
    private var copied: MemorySnapshot = MemorySnapshot()
    private var copiedRevision: Long = -1
    private val copiedVectors = HashMap<String, Int>()

    /** The mirror's file, brought up to what [source] holds now. */
    suspend fun path(): String = lock.withLock {
        val snapshot = source.read()
        val current = bank
        if (current != null && snapshot.revision == copiedRevision) return@withLock checkNotNull(path)
        if (current != null && !startsAs(snapshot)) {
            current.close()
            bank = null
            copiedVectors.clear()
            copied = MemorySnapshot()
        }
        val target = bank ?: open().also { bank = it }
        val mutation = MemoryStoreMutation(
            episodesToAdd = snapshot.episodes.drop(copied.episodes.size),
            sectionsToAdd = snapshot.sections.drop(copied.sections.size),
            nodesToAdd = snapshot.nodes.drop(copied.nodes.size),
            edgesToAdd = snapshot.edges.drop(copied.edges.size),
        )
        val empty = mutation.episodesToAdd.isEmpty() && mutation.sectionsToAdd.isEmpty() && mutation.nodesToAdd.isEmpty() && mutation.edgesToAdd.isEmpty()
        if (!empty) check(target.commit(target.revision(), mutation)) { "The mirror of a memory bank was changed under it" }
        copied = snapshot
        copiedRevision = snapshot.revision
        checkNotNull(path)
    }

    /** Copies the vectors the source saved in [space] that the mirror lacks, so a recall by a model's query vector finds them. Returns whether any were copied. */
    suspend fun syncVectors(space: String): Boolean = lock.withLock {
        val from = source.vectors ?: return@withLock false
        val target = bank?.vectors ?: return@withLock false
        val fresh = ArrayList<StoredVector>()
        from.load(space) { id, hash, vector -> if (copiedVectors["$space\u0000$id"] != hash) fresh += StoredVector(id, hash, vector) }
        if (fresh.isEmpty()) return@withLock false
        target.save(space, fresh)
        fresh.forEach { copiedVectors["$space\u0000${it.nodeId}"] = it.textHash }
        true
    }

    private fun startsAs(next: MemorySnapshot): Boolean {
        val old = copied
        if (next.nodes.size < old.nodes.size || next.edges.size < old.edges.size || next.episodes.size < old.episodes.size || next.sections.size < old.sections.size) return false
        if (old.nodes.isNotEmpty() && next.nodes[old.nodes.size - 1].id != old.nodes.last().id) return false
        if (old.edges.isNotEmpty() && next.edges[old.edges.size - 1].id != old.edges.last().id) return false
        if (old.episodes.isNotEmpty() && next.episodes[old.episodes.size - 1].id != old.episodes.last().id) return false
        return true
    }

    private fun open(): ClosableMemoryStore {
        val file = newTemporaryBankPath()
        path = file
        return checkNotNull(openNativeMemoryBank(file, allowExternalReferences = true)) { "A mirror needs the native core" }
    }
}
