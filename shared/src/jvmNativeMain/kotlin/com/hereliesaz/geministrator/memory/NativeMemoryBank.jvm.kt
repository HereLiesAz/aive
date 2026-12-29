package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.NativeCore
import com.hereliesaz.geministrator.NativeCoreUnavailable
import uniffi.aive_ffi.BankMutation
import uniffi.aive_ffi.BankVector
import uniffi.aive_ffi.FfiException
import uniffi.aive_ffi.NativeBank

/**
 * One native call: the core must be present and answer, or [NativeCoreUnavailable]. A write the store's rules refuse is the
 * [IllegalArgumentException] the store has always thrown for it, and a record that cannot be decoded is its [MemoryStoreCorruptionException].
 */
private inline fun <T> bankCall(call: () -> T): T {
    NativeCore.require()
    try {
        return call()
    } catch (invalid: FfiException.MemoryInvalid) {
        throw IllegalArgumentException(invalid.reason, invalid)
    } catch (corrupt: FfiException.MemoryCorrupt) {
        throw MemoryStoreCorruptionException("Memory database holds an unreadable record and must be repaired. ${corrupt.reason}", corrupt)
    } catch (refused: FfiException) {
        throw NativeCoreUnavailable("the native core refused the call: ${refused.message}", refused)
    }
}

internal actual fun openNativeMemoryBank(path: String, allowExternalReferences: Boolean): ClosableMemoryStore? =
    RustMemoryBank(path, bankCall { NativeBank.open(path, allowExternalReferences) })

/** The bodies Rust returns are the codec the file stores: the one the bank file was always written with. */
private val bodies = MemoryPersistence.defaultJson

/** Vectors a page at a time, as the old store streamed them. */
private const val VECTOR_PAGE = 1_000

/** [ClosableMemoryStore] over a bank Rust owns: every member is one crossing into [NativeBank], which Rust answers from SQL. */
internal class RustMemoryBank(private val path: String, private val bank: NativeBank) : ClosableMemoryStore {
    override val bankFilePath: String get() = path

    private fun <T> List<String>.decoded(serializer: kotlinx.serialization.KSerializer<T>): List<T> = map { decodeBankRecord(bodies, serializer, it) }

    private fun nodes(found: List<String>) = found.decoded(MemoryNode.serializer())

    private fun edges(found: List<String>) = found.decoded(MemoryEdge.serializer())

    override val vectors: MemoryVectorStore = object : MemoryVectorStore {
        override suspend fun load(space: String, action: (String, Int, FloatArray) -> Unit) {
            var after = ""
            while (true) {
                val page = bankCall { bank.loadVectorsPage(space, after, VECTOR_PAGE.toUInt()) }
                page.vectors.forEach { action(it.nodeId, it.textHash, it.vector.toFloatArray()) }
                after = page.nextAfter ?: return
            }
        }

        override suspend fun fetch(space: String, nodeIds: Collection<String>): Map<String, FloatArray> =
            fetchHashed(space, nodeIds).mapValues { it.value.vector }

        override suspend fun fetchHashed(space: String, nodeIds: Collection<String>): Map<String, StoredVector> {
            if (nodeIds.isEmpty()) return emptyMap()
            return bankCall { bank.fetchVectors(space, nodeIds.distinct()) }.associate {
                it.nodeId to StoredVector(it.nodeId, it.textHash, it.vector.toFloatArray())
            }
        }

        override suspend fun save(space: String, vectors: List<StoredVector>) {
            if (vectors.isEmpty()) return
            bankCall { bank.saveVectors(space, vectors.map { BankVector(it.nodeId, it.textHash, it.vector.toList()) }) }
        }

        override suspend fun tagsWithoutVectors(space: String, limit: Int): List<String> =
            if (limit <= 0) emptyList() else bankCall { bank.tagsWithoutVectors(space, limit.toUInt()) }

        override suspend fun linkTags(space: String, tags: List<String>, vectors: List<FloatArray>) {
            if (tags.isEmpty()) return
            bankCall { bank.linkTags(space, tags, vectors.map { it.toList() }) }
        }
    }

    override suspend fun read(): MemorySnapshot {
        val started = kotlin.time.TimeSource.Monotonic.markNow()
        val rows = bankCall { bank.read().toKotlin() }
        return snapshotOfNativeRows(bodies, rows, null).also { println(memoryLoadLine(it, started.elapsedNow().inWholeMilliseconds)) }
    }

    override suspend fun readSince(previous: MemorySnapshot): MemorySnapshot {
        val started = kotlin.time.TimeSource.Monotonic.markNow()
        val rows = bankCall { bank.readSince(previous.toNativePosition()).toKotlin() }
        return snapshotOfNativeRows(bodies, rows, previous).also {
            if (rows.whole && !rows.unchanged) println(memoryLoadLine(it, started.elapsedNow().inWholeMilliseconds))
        }
    }

    override suspend fun commit(expectedRevision: Long, mutation: MemoryStoreMutation): Boolean = bankCall {
        bank.commit(
            expectedRevision,
            BankMutation(
                episodes = mutation.episodesToAdd.map { bodies.encodeToString(MemoryEpisode.serializer(), it) },
                sections = mutation.sectionsToAdd.map { bodies.encodeToString(MemorySection.serializer(), it) },
                nodes = mutation.nodesToAdd.map { bodies.encodeToString(MemoryNode.serializer(), it) },
                edges = mutation.edgesToAdd.map { bodies.encodeToString(MemoryEdge.serializer(), it) },
                tagged = mutation.taggedToAdd.map { bodies.encodeToString(MemoryTagged.serializer(), it) },
                queueUpserts = mutation.queueUpserts.map { bodies.encodeToString(MemoryQueueEntry.serializer(), it) },
            ),
        )
    }

    override suspend fun nodesByIds(ids: Collection<MemoryNodeId>): List<MemoryNode> {
        if (ids.isEmpty()) return emptyList()
        return nodes(bankCall { bank.nodesByIds(ids.map { it.value }.distinct()) })
    }

    override suspend fun edgesTouching(id: MemoryNodeId, limit: Int): List<MemoryEdge> {
        if (limit <= 0) return emptyList()
        return edges(bankCall { bank.edgesTouching(id.value, limit.toUInt()) })
    }

    override suspend fun candidatesByTerms(terms: Collection<String>, limit: Int): List<MemoryNodeId> {
        if (terms.isEmpty() || limit <= 0) return emptyList()
        return bankCall { bank.candidatesByTerms(terms.distinct(), limit.toUInt()) }.map(::MemoryNodeId)
    }

    override suspend fun relatedCandidates(terms: Collection<String>, ids: Collection<MemoryNodeId>): List<MemoryNode> {
        if (terms.isEmpty() && ids.isEmpty()) return emptyList()
        return nodes(bankCall { bank.relatedCandidates(terms.distinct(), ids.map { it.value }.distinct()) })
    }

    override suspend fun episodesByIds(ids: Collection<MemoryEpisodeId>): List<MemoryEpisode> {
        if (ids.isEmpty()) return emptyList()
        return bankCall { bank.episodesByIds(ids.map { it.value }.distinct()) }.decoded(MemoryEpisode.serializer())
    }

    override suspend fun episodesBySource(sourceSessionId: String): List<MemoryEpisode> =
        bankCall { bank.episodesBySource(sourceSessionId) }.decoded(MemoryEpisode.serializer())

    override suspend fun nodesInEpisode(episodeId: MemoryEpisodeId, kinds: Set<MemoryNodeKind>): List<MemoryNode> {
        if (kinds.isEmpty()) return emptyList()
        return nodes(bankCall { bank.nodesInEpisode(episodeId.value, kinds.map { it.name }) })
    }

    override suspend fun edgesOfRelation(relation: MemoryRelationKind, minWeight: Float): List<MemoryEdge> =
        edges(bankCall { bank.edgesOfRelation(relation.name, minWeight) })

    override suspend fun edgesOfRelationTouching(relation: MemoryRelationKind, ids: Collection<MemoryNodeId>): List<MemoryEdge> {
        if (ids.isEmpty()) return emptyList()
        return edges(bankCall { bank.edgesOfRelationTouching(relation.name, ids.map { it.value }.distinct()) })
    }

    override suspend fun sectionsByIds(ids: Collection<MemorySectionId>): List<MemorySection> {
        if (ids.isEmpty()) return emptyList()
        return bankCall { bank.sectionsByIds(ids.map { it.value }.distinct()) }.decoded(MemorySection.serializer())
    }

    override suspend fun sectionsInEpisode(episodeId: MemoryEpisodeId): List<MemorySection> =
        bankCall { bank.sectionsInEpisode(episodeId.value) }.decoded(MemorySection.serializer())

    override suspend fun tagsByWords(words: Collection<String>): List<MemoryNode> =
        if (words.isEmpty()) emptyList() else nodes(bankCall { bank.tagsByWords(words.distinct()) })

    override suspend fun lastQueueSequence(): Long = bankCall { bank.lastQueueSequence() }

    override suspend fun queueEntries(status: MemoryQueueStatus): List<MemoryQueueEntry> =
        bankCall { bank.queueEntries(status.name) }.decoded(MemoryQueueEntry.serializer())

    override suspend fun firstNodeId(): MemoryNodeId? = bankCall { bank.firstNodeId() }?.let(::MemoryNodeId)

    override suspend fun revision(): Long = bankCall { bank.revision() }

    override suspend fun episodeIds(): List<MemoryEpisodeId> = bankCall { bank.episodeIds() }.map(::MemoryEpisodeId)

    override suspend fun episodeIdsAfter(counted: Int, last: MemoryEpisodeId?): List<MemoryEpisodeId>? {
        if (counted < 0) return null
        return bankCall { bank.episodeIdsAfter(counted.toULong(), last?.value) }?.map(::MemoryEpisodeId)
    }

    override suspend fun memoryCount(): Int = bankCall { bank.memoryCount() }.toInt()

    override suspend fun termMemoryCount(term: String): Int? = bankCall { bank.termMemoryCount(term) }.toInt()

    override suspend fun recentClerkNodes(limit: Int, offset: Int): List<MemoryNode> {
        if (limit <= 0 || offset < 0) return emptyList()
        return nodes(bankCall { bank.recentClerkNodes(limit.toUInt(), offset.toUInt()) })
    }

    override suspend fun clerkNodesWithoutVectors(space: String, limit: Int): List<MemoryNode> {
        if (limit <= 0) return emptyList()
        return nodes(bankCall { bank.clerkNodesWithoutVectors(space, limit.toUInt()) })
    }

    /** Releases the connection (when no other reference holds the object); the bank is reopened from its file, not reused. */
    override fun close() = bank.close()
}

internal actual fun newTemporaryBankPath(): String {
    val directory = java.nio.file.Files.createTempDirectory("aive-bank-mirror").toFile().apply { deleteOnExit() }
    val file = java.io.File(directory, "bank.db").apply { deleteOnExit() }
    // SQLite creates the database and its journal files beside it; they are removed with the directory's contents at exit.
    java.io.File(directory, "bank.db-wal").deleteOnExit()
    java.io.File(directory, "bank.db-shm").deleteOnExit()
    return file.absolutePath
}
