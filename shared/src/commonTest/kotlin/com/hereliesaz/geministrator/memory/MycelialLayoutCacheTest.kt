package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MycelialLayoutCacheTest {
    private fun graph(n: Int) = WebGraph(
        List(n) { WebNode("n$it", WebGroup.Phrase, "Phrase", "n$it", "body", 0.5f, 0L, emptyList()) },
        emptyList(),
    )

    @Test
    fun anOlderLayoutIsUsedAndNewMemoriesAreSetBesideTheirNeighbours() = runTest {
        val vectors = InMemoryVectorStore()
        val g = graph(10)
        val layout = MemoryWebLayout.layout(g, iterations = 5)
        MycelialLayoutCache.save(vectors, layout)
        val grown = WebGraph(
            g.nodes + WebNode("new", WebGroup.Phrase, "Phrase", "new", "body", 0.5f, 0L, emptyList()),
            listOf(WebEdge("new", "n3", "AssociatedWith", 0.5f)),
        )
        val loaded = assertNotNull(MycelialLayoutCache.approximate(vectors, grown))
        assertEquals(layout.positions.getValue("n1"), loaded.positions.getValue("n1"))
        val beside = loaded.positions.getValue("new")
        val anchor = loaded.positions.getValue("n3")
        assertTrue(kotlin.math.abs(beside.x - anchor.x) + kotlin.math.abs(beside.y - anchor.y) < layout.radius * 0.1f)
    }

    @Test
    fun aWebThatHasGrownPastTheLayoutNeedsANewOne() = runTest {
        val vectors = InMemoryVectorStore()
        MycelialLayoutCache.save(vectors, MemoryWebLayout.layout(graph(10), iterations = 5))
        assertNull(MycelialLayoutCache.approximate(vectors, graph(20)))
        assertNull(MycelialLayoutCache.approximate(InMemoryVectorStore(), graph(3)))
    }
}
