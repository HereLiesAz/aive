package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PromptAttachmentsTest {
    @Test
    fun theGoalComesFirstAndBinaryFilesTravelAsNamesOnly() {
        assertEquals("go", PromptAttachments.compose("go", emptyList()))
        val image = PromptAttachments.read("a.png", byteArrayOf(1, 0, 2))
        assertNull(image.text)
        val goal = PromptAttachments.compose("go", listOf(PromptAttachments.read("n.txt", "hello".encodeToByteArray()), image))
        assertTrue(goal.startsWith("go\n") && "===== n.txt =====\nhello" in goal && "a.png" in goal)
    }

    @Test
    fun whatDoesNotFitIsSaid() {
        val goal = PromptAttachments.compose("go", listOf(PromptAttachment("big", "x".repeat(PromptAttachments.MAX_FILE_CHARS + 1))))
        assertTrue(goal.endsWith("(cut: the rest did not fit)"))
    }
}
