package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.memory.WebGroup
import com.hereliesaz.geministrator.memory.WebNode
import com.hereliesaz.geministrator.memory.WebNote
import kotlin.test.Test
import kotlin.test.assertEquals

/** The Memory place's search line finds notes by their words: a title before a body, the weightier first, nothing for a blank query. */
class MemorySearchTest {
    private fun note(id: String, title: String, text: String, size: Float = 1f) =
        WebNote(WebNode(id, WebGroup.Summary, "PairSummary", title, text, size, 1L, emptyList()), emptyList(), emptyList())

    private val notes = listOf(
        note("a", "Where the goal is entered", "The field at the bottom."),
        note("b", "Retries", "A goal that fails is retried twice.", size = 3f),
        note("c", "Goal wording", "Say what, not how.", size = 2f),
        note("d", "Colour", "Teal."),
    )

    @Test
    fun aTitleThatHoldsTheWordComesBeforeABodyThatDoes() {
        assertEquals(listOf("c", "a", "b"), memoryMatches(notes, "goal").map { it.node.id })
    }

    @Test
    fun aBlankQueryFindsNothingAndEveryMatchIsFound() {
        assertEquals(emptyList(), memoryMatches(notes, "  "))
        assertEquals(50, memoryMatches((1..50).map { note("n$it", "Goal $it", "") }, "goal").size)
        assertEquals(emptyList(), memoryMatches(notes, "zebra"))
    }
}
