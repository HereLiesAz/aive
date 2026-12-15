package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class MycelialLayoutCacheTest {
    private fun graph(n: Int) = WebGraph(
        List(n) { WebNode("n$it", WebGroup.Phrase, "Phrase", "n$it", "body", 0.5f, 0L, emptyList()) },
        emptyList(),
    )

    @Test
    fun aLayoutIsKeptForExactlyTheGraphItWasMadeFor() = runTest {
        val vectors = InMemoryVectorStore()
        val g = graph(3)
        val layout = MemoryWebLayout.layout(g, iterations = 5)
        val stamp = MycelialLayoutCache.stamp(7L, g)
        MycelialLayoutCache.save(vectors, stamp, layout)
        val loaded = assertNotNull(MycelialLayoutCache.load(vectors, stamp, g))
        assertEquals(layout.radius, loaded.radius)
        assertEquals(layout.positions.getValue("n1"), loaded.positions.getValue("n1"))
        // the bank has moved on, or grown: a stale layout is not used
        assertNull(MycelialLayoutCache.load(vectors, MycelialLayoutCache.stamp(8L, g), g))
        assertNull(MycelialLayoutCache.load(vectors, stamp, graph(4)))
    }
}
