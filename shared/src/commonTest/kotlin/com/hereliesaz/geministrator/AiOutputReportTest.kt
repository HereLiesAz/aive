package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AiOutputReportTest {
    @Test
    fun theReportCarriesTheOutputTheSpeakerAndTheSourceIdAndNothingElse() {
        val body = AiOutputReport("Coder", "task-7", "the offending text").reportBody()
        assertTrue("Said by: Coder" in body)
        assertTrue("Source id: task-7" in body)
        assertTrue(body.endsWith("Output:\nthe offending text"))
        assertEquals(6, body.lines().count { it.isNotBlank() }, "heading, prompt, speaker, source id, label and text: no more")
    }

    @Test
    fun aLineWithNoSpeakerOrSourceSaysSo() {
        val body = AiOutputReport(null, null, "x").reportBody()
        assertTrue("Said by: (no speaker)" in body)
        assertTrue("Source id: (none)" in body)
    }
}
