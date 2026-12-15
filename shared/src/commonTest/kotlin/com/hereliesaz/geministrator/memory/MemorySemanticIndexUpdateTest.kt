package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.vector.BuiltInTextEmbedder
import com.hereliesaz.geministrator.vector.TextEmbedder
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The recall tool keeps one similarity index and adds each commit's new memories to it, instead of building a new index from every vector
 * after each commit. These hold that to the same answers as a tool that has never seen the bank before, and to embedding only what is new.
 */
class MemorySemanticIndexUpdateTest {
    private class CountingEmbedder(private val inner: TextEmbedder = BuiltInTextEmbedder()) : TextEmbedder by inner {
        var texts = 0
        override suspend fun embed(texts: List<String>): List<FloatArray> {
            this.texts += texts.size
            return inner.embed(texts)
        }
    }

    private fun node(id: String, text: String, at: Long) = MemoryNode(MemoryNodeId(id), MemoryNodeKind.Context, text, createdAtEpochMillis = at)

    private val texts = listOf(
        "Picked a relational datastore for the project.",
        "Splash animation stutters on cold start.",
        "Release notes go out with every tagged build.",
        "The cache is warm and the build is green.",
        "Retry the upload with a longer timeout.",
    )

    @Test
    fun aCommitEmbedsOnlyWhatIsNewAndRecallMatchesAFreshTool() = runBlocking {
        val store = InMemoryMemoryStore()
        val embedder = CountingEmbedder()
        val tool = GraphMemoryTool(store, embedder = embedder)
        val query = MemoryQuery("relational database", resolution = MemoryResolution.Context)

        check(store.commit(0L, MemoryStoreMutation(nodesToAdd = texts.take(3).mapIndexed { i, t -> node("n$i", t, i + 1L) })))
        tool.grip(query)
        val afterFirst = embedder.texts
        assertEquals(3 + 1, afterFirst, "three memories and the query are embedded the first time")

        check(store.commit(store.read().revision, MemoryStoreMutation(nodesToAdd = texts.drop(3).mapIndexed { i, t -> node("m$i", t, 10L + i) })))
        val grown = tool.grip(query).hits.map { it.node.id.value }
        assertEquals(2 + 1, embedder.texts - afterFirst, "only the two new memories and the query are embedded after a commit")

        val fresh = GraphMemoryTool(store, embedder = BuiltInTextEmbedder()).grip(query).hits.map { it.node.id.value }
        assertEquals(fresh, grown, "an index updated in place answers as one built from scratch")
    }

    @Test
    fun recallBetweenCommitsEmbedsOnlyTheQuery() = runBlocking {
        val store = InMemoryMemoryStore()
        val embedder = CountingEmbedder()
        val tool = GraphMemoryTool(store, embedder = embedder)
        check(store.commit(0L, MemoryStoreMutation(nodesToAdd = texts.mapIndexed { i, t -> node("n$i", t, i + 1L) })))
        val query = MemoryQuery("release build", resolution = MemoryResolution.Context)
        tool.grip(query)
        val before = embedder.texts
        tool.grip(query)
        assertEquals(1, embedder.texts - before)
    }
}
