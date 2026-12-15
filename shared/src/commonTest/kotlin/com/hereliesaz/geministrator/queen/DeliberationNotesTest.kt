package com.hereliesaz.geministrator.queen

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DeliberationNotesTest {
    private val reports = listOf(
        PersuasionReport("case-1", "antagonist", "The cost argument.", 2),
        PersuasionReport("case-1", "nanny", "Line one\nline two " + "x".repeat(300), 3),
    )

    @Test
    fun onePersuasionNotePerCaseWithBoundedSingleLineText() {
        val note = persuasionNote("r1", "case-1", reports)!!
        assertEquals(QueenVoice.DisputePersuaded, note.voice)
        assertEquals(note.id, persuasionNote("r1", "case-1", reports.take(1))!!.id)
        assertTrue(note.args.single().contains("The cost argument."))
        assertTrue(!note.args.single().contains('\n'))
        assertTrue(note.args.single().length < 400)
        assertNull(persuasionNote("r1", "case-1", emptyList()))
    }

    @Test
    fun theFallbackNoteIsStablePerCaseAndNamesTheFacilitator() {
        val note = facilitatorFallbackNote("r1", "case-1", "Antagonist")
        assertEquals(QueenVoice.DisputeQueenSpoke, note.voice)
        assertEquals(listOf("Antagonist"), note.args)
        assertEquals(note.id, facilitatorFallbackNote("r1", "case-1", "Antagonist").id)
        assertTrue(note.id != facilitatorFallbackNote("r1", "case-2", "Antagonist").id)
    }
}
