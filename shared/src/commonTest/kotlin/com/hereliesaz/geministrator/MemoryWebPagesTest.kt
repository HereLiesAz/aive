package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.memory.WebEdge
import com.hereliesaz.geministrator.memory.WebGraph
import com.hereliesaz.geministrator.memory.WebGroup
import com.hereliesaz.geministrator.memory.WebLayout
import com.hereliesaz.geministrator.memory.WebNode
import com.hereliesaz.geministrator.memory.WebPoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The notes list's order and the flat map's arithmetic: what is drawn, where, and which note a tap means. */
class MemoryWebPagesTest {
    private fun node(id: String, size: Float) = WebNode(id, WebGroup.Phrase, "Phrase", "title $id", "", size, 0L, emptyList())

    @Test
    fun theHeaviestNoteComesFirstAndTheTitleSettlesATie() {
        assertEquals(listOf("c", "a", "b"), notesByWeight(listOf(node("b", .2f), node("c", .9f), node("a", .2f))).map { it.id })
    }

    @Test
    fun theMapKeepsTheHeaviestNotesAndOnlyLinksBetweenThem() {
        val graph = WebGraph(
            listOf(node("a", .9f), node("b", .8f), node("c", .1f)),
            listOf(WebEdge("a", "c", "near", 1f), WebEdge("a", "b", "near", .2f), WebEdge("b", "a", "near", .7f)),
        )
        val drawn = mapGraph(graph, notes = 2, links = 1)
        assertEquals(listOf("a", "b"), drawn.nodes.map { it.id })
        assertEquals(listOf(.7f), drawn.edges.map { it.weight })
    }

    @Test
    fun comingCloserKeepsWhatIsUnderTheFingerWhereItIs() {
        val point = WebPoint(3f, -2f)
        val before = MemoryMapView().place(point, 200f, 200f, 10f)
        val closer = MemoryMapView().moved(0f, 0f, 2f, before.x - 100f, before.y - 100f)
        val after = closer.place(point, 200f, 200f, 10f)
        assertEquals(2f, closer.zoom)
        assertEquals(before.x, after.x, .01f)
        assertEquals(before.y, after.y, .01f)
        assertTrue(MemoryMapView().moved(0f, 0f, 1_000f).zoom <= MemoryMapView.MAX_ZOOM)
    }

    @Test
    fun aTapMeansTheNearestNoteWithinReach() {
        val notes = listOf(node("a", .9f), node("b", .8f))
        val layout = WebLayout(mapOf("a" to WebPoint(0f, 0f), "b" to WebPoint(5f, 0f)), radius = 10f)
        val view = MemoryMapView()
        val b = view.place(WebPoint(5f, 0f), 200f, 200f, 10f)
        assertEquals("b", view.nearest(notes, layout, 200f, 200f, b.x + 3f, b.y, 24f))
        assertNull(view.nearest(notes, layout, 200f, 200f, 0f, 0f, 24f))
    }
}
