package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.vector.BuiltInTextEmbedder
import com.hereliesaz.geministrator.vector.TextEmbedder
import com.hereliesaz.geministrator.vector.space
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Recall saves the vectors it makes in the bank, so a restart (a new tool over the same bank) embeds only what is new instead of every
 * memory again (docs/architecture/VECTOR_STORES.md).
 */
class MemoryVectorPersistenceTest {
    private class CountingEmbedder(private val inner: TextEmbedder = BuiltInTextEmbedder()) : TextEmbedder by inner {
        var texts = 0
        override suspend fun embed(texts: List<String>): List<FloatArray> {
            this.texts += texts.size
            return inner.embed(texts)
        }
    }

    private val texts = listOf(
        "Picked a relational datastore for the project.",
        "Splash animation stutters on cold start.",
        "Release notes go out with every tagged build.",
    )

    private suspend fun bank(vectors: InMemoryVectorStore): InMemoryMemoryStore {
        val store = InMemoryMemoryStore(vectors = vectors)
        check(store.commit(0L, MemoryStoreMutation(nodesToAdd = texts.mapIndexed { i, t ->
            MemoryNode(MemoryNodeId("n$i"), MemoryNodeKind.Context, t, createdAtEpochMillis = i + 1L)
        })))
        return store
    }

    @Test
    fun aRestartEmbedsOnlyTheQueryBecauseTheVectorsWereSaved() = runBlocking {
        val vectors = InMemoryVectorStore()
        val store = bank(vectors)
        val query = MemoryQuery("relational database", resolution = MemoryResolution.Context)

        val first = CountingEmbedder()
        val before = GraphMemoryTool(store, embedder = first).grip(query).hits.map { it.node.id.value }
        assertEquals(texts.size + 1, first.texts, "every memory and the query are embedded the first time")
        assertEquals(texts.size, vectors.count(first.space), "and the vectors are saved")

        val restarted = CountingEmbedder()
        val after = GraphMemoryTool(store, embedder = restarted).grip(query).hits.map { it.node.id.value }
        assertEquals(1, restarted.texts, "after a restart only the query is embedded")
        assertEquals(before, after, "and recall answers the same")
    }

    @Test
    fun aMemoryAddedLaterIsTheOnlyOneEmbeddedAfterARestart() = runBlocking {
        val vectors = InMemoryVectorStore()
        val store = bank(vectors)
        val query = MemoryQuery("cache", resolution = MemoryResolution.Context)
        GraphMemoryTool(store, embedder = CountingEmbedder()).grip(query)

        check(store.commit(store.read().revision, MemoryStoreMutation(nodesToAdd = listOf(
            MemoryNode(MemoryNodeId("late"), MemoryNodeKind.Context, "The cache is warm and the build is green.", createdAtEpochMillis = 9L),
        ))))
        val restarted = CountingEmbedder()
        GraphMemoryTool(store, embedder = restarted).grip(query)
        assertEquals(2, restarted.texts, "the new memory and the query")
    }

    @Test
    fun vectorsFromAnotherEmbeddingSpaceAreNotUsed() = runBlocking {
        val vectors = InMemoryVectorStore()
        val store = bank(vectors)
        val query = MemoryQuery("relational database", resolution = MemoryResolution.Context)
        GraphMemoryTool(store, embedder = CountingEmbedder(BuiltInTextEmbedder(dimension = 64))).grip(query)

        val other = CountingEmbedder(BuiltInTextEmbedder(dimension = 128))
        GraphMemoryTool(store, embedder = other).grip(query)
        assertEquals(texts.size + 1, other.texts, "a different space starts from nothing")
    }

    @Test
    fun aBankWithNoVectorStoreStillWorksAsBefore() = runBlocking {
        val store = InMemoryMemoryStore()
        check(store.commit(0L, MemoryStoreMutation(nodesToAdd = listOf(MemoryNode(MemoryNodeId("a"), MemoryNodeKind.Context, texts[0], createdAtEpochMillis = 1L)))))
        val counting = CountingEmbedder()
        GraphMemoryTool(store, embedder = counting).grip(MemoryQuery("relational", resolution = MemoryResolution.Context))
        assertEquals(2, counting.texts)
    }
}
