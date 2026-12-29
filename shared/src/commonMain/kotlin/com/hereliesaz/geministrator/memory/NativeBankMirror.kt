package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * A Rust-owned bank in a temporary file that follows a [MemoryStore] which has no file of its own (an in-memory store, a store in settings): the
 * file Rust recalls over for it. Recall is Rust's everywhere (docs/archive/RUST-MEMORY-SWITCHOVER.md, slice 7), so a store with nothing for Rust to open is
 * copied into one. The source is add-only, so each [path] call appends the rows added since the last; a source that no longer holds everything copied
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
        // A lineage view's revision is its own bank's alone, so an ancestor's additions are seen by the counts (banks only add).
        if (current != null && snapshot.revision == copiedRevision && sameCounts(snapshot)) return@withLock checkNotNull(path)
        if (current != null && !holdsAll(snapshot)) {
            current.close()
            bank = null
            copiedVectors.clear()
            copied = MemorySnapshot()
        }
        val target = bank ?: open().also { bank = it }
        // By id, not by position: a lineage view lists its own bank before its ancestors', so what is new need not be last.
        val episodes = copied.episodes.mapTo(HashSet()) { it.id }
        val sections = copied.sections.mapTo(HashSet()) { it.id }
        val nodes = copied.nodes.mapTo(HashSet()) { it.id }
        val edges = copied.edges.mapTo(HashSet()) { it.id }
        val mutation = MemoryStoreMutation(
            episodesToAdd = snapshot.episodes.filterNot { it.id in episodes },
            sectionsToAdd = snapshot.sections.filterNot { it.id in sections },
            nodesToAdd = snapshot.nodes.filterNot { it.id in nodes },
            edgesToAdd = snapshot.edges.filterNot { it.id in edges },
            // A tag's list grows in place, so it is said again whole.
            taggedToAdd = if (snapshot.tagged == copied.tagged) emptyList() else snapshot.tagged,
        )
        if (mutation != MemoryStoreMutation()) check(target.commit(target.revision(), mutation)) { "The mirror of a memory bank was changed under it" }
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

    private fun sameCounts(next: MemorySnapshot): Boolean = next.nodes.size == copied.nodes.size && next.edges.size == copied.edges.size &&
        next.episodes.size == copied.episodes.size && next.sections.size == copied.sections.size &&
        next.tagged.sumOf { it.memories.size } == copied.tagged.sumOf { it.memories.size }

    /** Whether [next] still holds everything copied; a source that lost something is mirrored afresh. */
    private fun holdsAll(next: MemorySnapshot): Boolean =
        next.nodes.mapTo(HashSet()) { it.id }.let { ids -> copied.nodes.all { it.id in ids } } &&
            next.edges.mapTo(HashSet()) { it.id }.let { ids -> copied.edges.all { it.id in ids } } &&
            next.episodes.mapTo(HashSet()) { it.id }.let { ids -> copied.episodes.all { it.id in ids } } &&
            next.sections.mapTo(HashSet()) { it.id }.let { ids -> copied.sections.all { it.id in ids } }

    private fun open(): ClosableMemoryStore {
        val file = newTemporaryBankPath()
        path = file
        return checkNotNull(openNativeMemoryBank(file, allowExternalReferences = true)) { "A mirror needs the native core" }
    }
}
