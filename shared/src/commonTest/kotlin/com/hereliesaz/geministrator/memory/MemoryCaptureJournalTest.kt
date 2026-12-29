package com.hereliesaz.geministrator.memory

import com.russhwolf.settings.MapSettings
import com.russhwolf.settings.Settings
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MemoryCaptureJournalTest {
    /** A Settings that refuses a value over 8,192 characters, as desktop's java.util.prefs does. */
    private class LimitedSettings(private val inner: MapSettings = MapSettings()) : Settings by inner {
        override fun putString(key: String, value: String) {
            require(value.length <= 8_192) { "value too long: ${value.length}" }
            inner.putString(key, value)
        }
    }

    private fun envelope(id: String, text: String) = MemorySessionEnvelope(
        sourceSessionId = id,
        workflowRunId = "wf",
        userPrompt = "prompt",
        parts = listOf(MemorySessionPart(MemorySourceKind.Message, "Agent message", text)),
        closedAtEpochMillis = 1L,
        sequence = 0,
    )

    @Test
    fun aJournalLargerThanThePreferencesLimitIsWrittenAndReadBack() = runBlocking<Unit> {
        val journal = SettingsMemoryCaptureJournal(LimitedSettings())
        journal.record("a", envelope("a", "x".repeat(30_000)))
        assertEquals(30_000, journal.pending().getValue("a").parts.single().text.length)
    }

    @Test
    fun aWriteTouchesOnlyWhatChanged() = runBlocking<Unit> {
        val written = mutableListOf<String>()
        val inner = MapSettings()
        val counting = object : Settings by inner {
            override fun putString(key: String, value: String) {
                written += value
                inner.putString(key, value)
            }
        }
        val journal = SettingsMemoryCaptureJournal(counting)
        journal.record("big", envelope("big", "kept once"))
        written.clear()
        journal.record("small", envelope("small", "new"))
        assertTrue(written.none { "kept once" in it }, "$written")
        assertEquals("kept once", journal.get("big")?.parts?.single()?.text)
    }

    @Test
    fun everyUnreadableEntryIsKeptAndTheOthersAreStillRead() = runBlocking<Unit> {
        val settings = MapSettings()
        SettingsMemoryCaptureJournal(settings).recordAll(listOf("a", "b", "c").associateWith { envelope(it, "text $it") })
        settings.putString("$JOURNAL.0", "{first broken")
        settings.putString("$JOURNAL.1", "{second broken")
        val journal = SettingsMemoryCaptureJournal(settings)
        assertEquals(setOf("c"), journal.pending().keys)
        journal.record("d", envelope("d", "fresh"))
        journal.record("c", null)
        journal.record("d", null)
        assertTrue(SettingsMemoryCaptureJournal(settings).pending().isEmpty())
        assertEquals("{first broken", settings.getStringOrNull("$JOURNAL.0"))
        assertEquals("{second broken", settings.getStringOrNull("$JOURNAL.1"))
    }

    @Test
    fun anUnreadableIndexIsKeptEachTimeAndMadeAgainFromTheEntries() = runBlocking<Unit> {
        val settings = MapSettings()
        SettingsMemoryCaptureJournal(settings).record("a", envelope("a", "one"))
        repeat(2) { n ->
            settings.putString(JOURNAL, "{broken $n")
            assertEquals("one", SettingsMemoryCaptureJournal(settings).pending().getValue("a").parts.single().text)
            assertEquals("{broken $n", settings.getStringOrNull(SettingsMemoryCaptureJournal.corruptKey(JOURNAL, n)))
        }
    }

    @Test
    fun aReadThatFailsForNowIsNotAnEmptyJournal() = runBlocking<Unit> {
        val inner = MapSettings()
        SettingsMemoryCaptureJournal(inner).record("a", envelope("a", "one"))
        var failing = true
        val flaky = object : Settings by inner {
            override fun getStringOrNull(key: String): String? =
                if (failing) throw IllegalStateException("busy") else inner.getStringOrNull(key)
        }
        val journal = SettingsMemoryCaptureJournal(flaky)
        assertFailsWith<IllegalStateException> { journal.record("b", envelope("b", "two")) }
        failing = false
        journal.record("b", envelope("b", "two"))
        assertEquals(setOf("a", "b"), journal.pending().keys)
    }

    @Test
    fun aChangeCutShortBeforeTheIndexIsSwitchedLeavesWhatWasThere() = runBlocking<Unit> {
        val inner = MapSettings()
        SettingsMemoryCaptureJournal(inner).record("live", envelope("live", "whole"))
        val stopping = object : Settings by inner {
            override fun putString(key: String, value: String) {
                check(key != JOURNAL) { "the app stopped" }
                inner.putString(key, value)
            }
        }
        assertFailsWith<IllegalStateException> {
            SettingsMemoryCaptureJournal(stopping).recordAll(mapOf(shardKey("live", 0) to envelope("live", "whole"), "live" to null))
        }
        assertEquals(setOf("live"), SettingsMemoryCaptureJournal(inner).pending().keys)
        assertEquals(null, inner.getStringOrNull("$JOURNAL.1"), "the unfinished entry is cleared at the next start")
    }

    @Test
    fun aLargeEnvelopeIsKeptWholeAndNothingIsDropped() = runBlocking<Unit> {
        val journal = SettingsMemoryCaptureJournal(MapSettings())
        journal.record("a", envelope("a", "small"))
        journal.record("b", envelope("b", "other"))
        val big = "y".repeat(900_000)
        journal.record("a", envelope("a", big))
        val pending = journal.pending()
        assertEquals(setOf("a", "b"), pending.keys)
        assertEquals(big, pending.getValue("a").parts.single().text)
    }
}

private const val JOURNAL = SettingsMemoryCaptureJournal.DEFAULT_KEY
