package com.hereliesaz.aive

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What an installer prints reaches the chat as it goes, thinned, with its errors always said and the script's own markers never. */
class InstallProgressTest {
    private fun splitter(into: MutableList<String>) = LineSplitter { into += it }

    @Test
    fun linesAreCutAtNewlinesAndCarriageReturns() {
        val said = mutableListOf<String>()
        val s = splitter(said)
        val bytes = "Get:1 http://x\nUnpacking a\r 40%\r\n\n  \nSetting up b".toByteArray()
        s.feed(bytes, bytes.size)
        assertEquals(listOf("Get:1 http://x", "Unpacking a", "40%"), said)
        s.finish()
        assertEquals("Setting up b", said.last())
    }

    @Test
    fun aLineSplitAcrossReadsIsOneLine() {
        val said = mutableListOf<String>()
        val s = splitter(said)
        "Unpack".toByteArray().let { s.feed(it, it.size) }
        "ing x\n".toByteArray().let { s.feed(it, it.size) }
        assertEquals(listOf("Unpacking x"), said)
    }

    @Test
    fun aVeryLongLineIsHeld() {
        val said = mutableListOf<String>()
        val s = splitter(said)
        val bytes = ("x".repeat(5_000) + "\n").toByteArray()
        s.feed(bytes, bytes.size)
        assertTrue(said.single().length <= 300)
    }

    @Test
    fun chatterIsThinnedToTheLatestAndErrorsAreAlwaysSaid() {
        var now = 0L
        val said = mutableListOf<String>()
        val p = InstallProgress("Codex", { said += it }, { now })
        p.line("Get:1 a"); now += 1_000
        p.line("Get:2 b"); now += 1_000
        p.line("Get:3 c")
        assertTrue(said.isEmpty(), "nothing yet: under three seconds")
        now += 1_500
        p.line("Get:4 d")
        assertEquals(listOf("Codex: Get:4 d"), said)
        p.line("E: Unable to locate package codex")
        assertEquals("Codex: E: Unable to locate package codex", said.last())
        p.line("Setting up codex")
        p.flush()
        assertEquals("Codex: Setting up codex", said.last())
    }

    @Test
    fun theScriptsMarkersAndTheLogTailAfterItsResultAreNotSaid() {
        var now = 10_000L
        val said = mutableListOf<String>()
        val p = InstallProgress("Codex", { said += it }, { now })
        p.line("AIVE-READY abc")
        p.line("Unpacking codex"); now += 5_000
        p.line("Setting up codex")
        assertEquals(listOf("Codex: Setting up codex"), said)
        p.line("AIVE-INSTALL abc 0")
        p.line("Unpacking codex")
        p.flush()
        assertEquals(1, said.size)
    }
}
