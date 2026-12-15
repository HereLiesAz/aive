package com.hereliesaz.geministrator.queen

import kotlin.test.Test
import kotlin.test.assertEquals

class SuggestionMessagesTest {
    private fun suggest(id: String, proposal: String) =
        QueenNote(id, QueenVoice.SuggestRedoStep, suggestion = QueenSuggestionRef(proposal, QueenAction.RaiseAllowance, confirm = false))

    @Test
    fun eachSuggestionIsItsOwnMessageWithItsOwnAction() {
        val notes = listOf(
            QueenNote("s", QueenVoice.StatusIdle),
            suggest("a", "p1"), suggest("b", "p2"), suggest("a", "p1"),
            QueenNote("t", QueenVoice.AntagonistAsks, takeover = QueenTakeoverRef("r")),
        )
        val out = suggestionMessages(notes)
        assertEquals(listOf("a", "b"), out.map { it.id })
        assertEquals(listOf("p1", "p2"), out.map { it.suggestion?.proposalId })
    }
}
