package com.hereliesaz.aive

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What the accessibility service may press, and what it may take for Gemini's answer. */
class InstalledGeminiBridgeHeuristicsTest {
    @Test
    fun onlyTheSendButtonIsPressedToSend() {
        listOf("Send", "send message", "Submit").forEach { assertTrue(InstalledGeminiBridgeHeuristics.isSendHint(it), it) }
        listOf(null, "", "Current chat", "Run", "Send feedback", "Tap here if you want to send this to a friend")
            .forEach { assertFalse(InstalledGeminiBridgeHeuristics.isSendHint(it), it.orEmpty()) }
    }

    @Test
    fun onlyACopyOfTheWholeAnswerIsPressedToCopy() {
        listOf("Copy", "Copy response").forEach { assertTrue(InstalledGeminiBridgeHeuristics.isCopyHint(it), it) }
        listOf("Copyright", "Copy link", "Copy code", "Copy prompt")
            .forEach { assertFalse(InstalledGeminiBridgeHeuristics.isCopyHint(it), it) }
    }

    @Test
    fun whatThePersonHadCopiedBeforeIsNeverTheAnswer() {
        val screen = "Ask Gemini\nThe plan has three steps\nFirst, read the file\nCopy"
        assertTrue(InstalledGeminiBridgeHeuristics.isOnScreen("**The plan** has three steps\n\n1. First, read the file", screen))
        assertFalse(InstalledGeminiBridgeHeuristics.isOnScreen("hunter2-my-password", screen))
        assertFalse(InstalledGeminiBridgeHeuristics.isOnScreen("  \n", screen))
    }
}
