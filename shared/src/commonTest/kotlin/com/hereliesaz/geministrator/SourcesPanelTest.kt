package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.workflow.AllProvidersFailedException
import com.hereliesaz.geministrator.workflow.ProviderFailure
import com.hereliesaz.geministrator.workflow.ProviderFailover
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The keeper's way out of a failed launch: which Sources failed, what the notice offers, and the order the panel lists them. */
class SourcesPanelTest {
    private val entries = listOf("a", "b", "c", "d").map { ProviderCatalogEntry(it, it.uppercase(), "https://$it.test", "$it key", "") }

    @Test
    fun failedSourcesComeFirstThenTheConnectedThenTheRest() {
        val ordered = orderedSources(entries, linked = setOf("c", "d"), failed = setOf("d")).map { it.id }
        assertEquals(listOf("d", "c", "a", "b"), ordered)
    }

    @Test
    fun theFailedSourcesAreReadFromTheCauseChain() {
        val all = AllProvidersFailedException(
            listOf(
                ProviderFailure("kilo", "Kilo Gateway", ErrorKind.TimedOut, "timeout"),
                ProviderFailure("llm7", "LLM7", ErrorKind.OutOfCredit, "402"),
            ),
        )
        val wrapped = RuntimeException("planning failed", all)
        assertEquals(mapOf("kilo" to ErrorKind.TimedOut, "llm7" to ErrorKind.OutOfCredit), wrapped.failedSources())
        assertEquals(emptyMap(), RuntimeException("nothing to do with sources").failedSources())
    }

    @Test
    fun theNoticeOffersSourcesForWhatSourcesMend() {
        val plain = RuntimeException("x")
        // Every source failed, even when the cause was lost on the way and only the text is left.
        assertTrue(launchFailureIsSourceProblem(plain, ProviderFailover.ALL_FAILED_PREFIX + " Kilo took too long."))
        assertTrue(launchFailureIsSourceProblem(plain, "HTTP 401 Unauthorized"))
        assertTrue(launchFailureIsSourceProblem(plain, "402 Payment Required"))
        assertTrue(launchFailureIsSourceProblem(plain, "429 Too many requests"))
        // A failure no Source can mend does not send the keeper there.
        assertFalse(launchFailureIsSourceProblem(plain, "The objective was empty."))
        assertFalse(launchFailureIsSourceProblem(plain, null))
    }

    @Test
    fun onlyASourceWithAKeyLabelTakesAKey() {
        assertTrue(takesKey(entries.first()))
        assertFalse(takesKey(entries.first().copy(credentialLabel = "")))
    }

    @Test
    fun everyFailureHasAShortLabel() {
        ErrorKind.entries.forEach { assertTrue(failureLabel(it).isNotBlank()) }
    }
}
