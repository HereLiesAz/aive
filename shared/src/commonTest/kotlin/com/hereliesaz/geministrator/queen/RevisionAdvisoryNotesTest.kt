package com.hereliesaz.geministrator.queen

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RevisionAdvisoryNotesTest {
    @Test
    fun eachDistinctFindingIsOneStableAdvisoryNote() {
        val notes = revisionAdvisoryNotes("r1", listOf("Step 'b' gains the tool 'web'.", "Step 'b' gains the tool 'web'.", "Step 'c' gains the effect X."))
        assertEquals(2, notes.size)
        assertTrue(notes.all { it.voice == QueenVoice.RevisionNeedsKeeper && it.suggestion == null && it.takeover == null })
        assertEquals(notes.map { it.id }, revisionAdvisoryNotes("r1", listOf("Step 'b' gains the tool 'web'.", "Step 'c' gains the effect X.")).map { it.id })
        assertTrue(revisionAdvisoryNotes("r1", emptyList()).isEmpty())
    }
}
