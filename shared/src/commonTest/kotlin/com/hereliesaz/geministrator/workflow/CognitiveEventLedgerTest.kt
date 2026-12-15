package com.hereliesaz.geministrator.workflow

import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CognitiveEventLedgerTest {
    private fun event(id: String, at: Long, replyTo: String? = null, kind: CognitiveEventKind = CognitiveEventKind.NoteSent) =
        CognitiveEvent(at, kind, "architect", "reviewer", id, replyTo, text = "text $id")

    @Test
    fun eventsSurviveARestartAndTheOldestFallAwayAtTheLimit() = runTest {
        val settings = MapSettings()
        val ledger = CognitiveEventLedger(settings)
        repeat(CognitiveEventLedger.LIMIT + 5) { ledger.append(event("n$it", it.toLong())) }
        val reopened = CognitiveEventLedger(settings).recent()
        assertEquals(CognitiveEventLedger.LIMIT, reopened.size)
        assertEquals("n5", reopened.first().noteId)
        assertEquals("n${CognitiveEventLedger.LIMIT + 4}", reopened.last().noteId)
    }

    @Test
    fun aThreadFollowsRepliesToRepliesAndNothingElse() = runTest {
        val ledger = CognitiveEventLedger(MapSettings())
        ledger.append(event("a", 1))
        ledger.append(event("b", 2, replyTo = "a"))
        ledger.append(event("c", 3, replyTo = "b"))
        ledger.append(event("x", 4))
        ledger.append(event("a", 5, kind = CognitiveEventKind.NoteAcknowledged))
        assertEquals(listOf("a", "b", "c", "a"), ledger.thread("a").map { it.noteId })
    }

    @Test
    fun longTextIsCutAndAnUnreadableStoreReadsAsEmpty() = runTest {
        val settings = MapSettings()
        val ledger = CognitiveEventLedger(settings)
        ledger.append(event("a", 1).copy(text = "x".repeat(1000)))
        assertEquals(CognitiveEventLedger.TEXT_LIMIT, ledger.recent().single().text.length)
        val broken = MapSettings()
        broken.putString("aive.cognitive.events.v1", "not json")
        assertTrue(CognitiveEventLedger(broken).recent().isEmpty())
    }
}
