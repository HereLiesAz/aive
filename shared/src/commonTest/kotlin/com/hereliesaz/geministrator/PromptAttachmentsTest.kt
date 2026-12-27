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
    fun aPictureTravelsAsAMarkerThatFindsItAgain() {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2)
        val goal = PromptAttachments.compose("go", listOf(PromptAttachments.read("a.png", png)))
        assertEquals("image/png", PromptImages.inPrompt(goal).single().mediaType)
        assertTrue(PromptImages.inPrompt("go [aive-image:0-1]").isEmpty())
    }

    @Test
    fun everyPictureGoesHoweverMany() {
        val pictures = (0 until 40).map { PromptAttachments.read("$it.png", byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, it.toByte())) }
        assertEquals(40, PromptImages.inPrompt(PromptAttachments.compose("go", pictures)).size)
    }

    @Test
    fun whatWasPutOnAGoalCanBeReadBackOut() {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 9)
        val files = listOf(PromptAttachment("n.txt", "one\n\ntwo"), PromptAttachments.read("a.png", png), PromptAttachment("z.bin", null))
        assertEquals(files, PromptAttachments.parse(PromptAttachments.compose("go", files)))
        assertTrue(PromptAttachments.parse("go").isEmpty())
    }

    @Test
    fun aHugeFileIsNotHeldWhole() {
        val read = PromptAttachments.read("big.log", ByteArray(2_000_000) { 'x'.code.toByte() })
        assertEquals(PromptAttachments.MAX_FILE_CHARS + 1, read.text?.length)
    }

    @Test
    fun whatDoesNotFitIsSaid() {
        val goal = PromptAttachments.compose("go", listOf(PromptAttachment("big", "x".repeat(PromptAttachments.MAX_FILE_CHARS + 1))))
        assertTrue(goal.endsWith("(cut: the rest did not fit)"))
    }
}
