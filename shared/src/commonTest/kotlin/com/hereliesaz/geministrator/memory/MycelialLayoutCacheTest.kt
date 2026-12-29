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
        val layout = webLayoutNatively(g, iterations = 5)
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
    fun aLaterLayoutIsReadWithItsOwnSizeAndNotAnEarlierOnes() = runTest {
        val vectors = InMemoryVectorStore()
        fun layout(ids: IntRange, radius: Float) = WebLayout(ids.associate { "n$it" to WebPoint(radius / 2, 0f) }, radius = radius, fitRadius = radius)
        MycelialLayoutCache.save(vectors, layout(0..9, 10f))
        // The second layout leaves n0's row of the first one behind.
        MycelialLayoutCache.save(vectors, layout(1..9, 500f))
        val loaded = assertNotNull(MycelialLayoutCache.approximate(vectors, graph(10)))
        assertEquals(500f, loaded.radius)
        assertEquals(500f, loaded.fitRadius)
        val old = loaded.positions.getValue("n0")
        assertTrue(kotlin.math.sqrt(old.x * old.x + old.y * old.y) > 100f, "placed as a new memory on the present scale, not at its old point")
    }

    @Test
    fun aWebThatHasGrownPastTheLayoutNeedsANewOne() = runTest {
        val vectors = InMemoryVectorStore()
        MycelialLayoutCache.save(vectors, webLayoutNatively(graph(10), iterations = 5))
        assertNull(MycelialLayoutCache.approximate(vectors, graph(20)))
        assertNull(MycelialLayoutCache.approximate(InMemoryVectorStore(), graph(3)))
    }
}
