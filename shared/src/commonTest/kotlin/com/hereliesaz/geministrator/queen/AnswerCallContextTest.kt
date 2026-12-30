package com.hereliesaz.geministrator.queen

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AnswerCallContextTest {
    @Test
    fun aTallyIsKnownOnlyWhenEveryCallReported() {
        val tally = AnswerTokenTally()
        assertNull(tally.total())
        tally.report(3, 4)
        tally.report(10, 1)
        assertEquals(ReportedTokens(13, 5), tally.total())
        tally.report(null, 1)
        assertNull(tally.total())
    }

    @Test
    fun everyValueShownIsAPrefixOfTheScrubbedAnswer() {
        val answer = "One two three four five six seven eight nine ten. The password: hunter2hunter2 is not for you, so leave it out of the answer entirely please."
        val clean = com.hereliesaz.geministrator.control.ControlRedaction.scrub(answer).trim()
        val soFar = AnswerSoFar(1200)
        val shown = answer.chunked(3).mapNotNull(soFar::accept)
        assertTrue(shown.size > 3)
        assertTrue(shown.all { clean.startsWith(it) })
        assertTrue(shown.none { "hunter2" in it })
        assertEquals(shown.map { it.length }.sorted().distinct(), shown.map { it.length })
    }

    @Test
    fun onlyTheFacilitatorsAnswerIsStreamedAndEveryCallIsCounted() = runTest {
        val words = (1..30).joinToString(" ") { "word$it" }
        fun model(text: String) = QueenModel {
            currentCoroutineContext()[AnswerTextSink]?.let { sink -> text.chunked(4).forEach { piece -> sink.text(piece) } }
            currentCoroutineContext()[AnswerTokenTally]?.report(5, 2)
            text
        }
        val heard = mutableListOf<String>()
        val tally = AnswerTokenTally()
        val result = withContext(tally) {
            answerCollectively("Question", "", listOf(CollectiveVoice("a", model("REVIEW: none\nPosition."))),
                CollectiveVoice("queen", model(words)), onAnswerSoFar = { heard += it }) { _, _ -> true }
        }
        assertEquals(words, result.answer)
        assertTrue(heard.isNotEmpty() && heard.all { words.startsWith(it) })
        assertEquals(ReportedTokens(10, 4), tally.total())
    }

    @Test
    fun aModelThatDoesNotReportLeavesTheTotalUnknown() = runTest {
        val tally = AnswerTokenTally()
        withContext(tally) {
            answerCollectively("Question", "", listOf(CollectiveVoice("a", QueenModel { "REVIEW: none\nPosition." })),
                CollectiveVoice("queen", QueenModel { currentCoroutineContext()[AnswerTokenTally]?.report(1, 1); "Answer." })) { _, _ -> true }
        }
        assertNull(tally.total())
    }
}
