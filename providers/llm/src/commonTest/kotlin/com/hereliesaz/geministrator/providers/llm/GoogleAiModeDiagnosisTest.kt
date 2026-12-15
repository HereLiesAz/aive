package com.hereliesaz.geministrator.providers.llm

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Why Google AI Mode cannot answer, said plainly instead of a silent timeout. Pure checks plus the loop that uses them. */
class GoogleAiModeDiagnosisTest {
    private val ai = "https://www.google.com/search?udm=50&hl=en&q=hello"

    @Test
    fun aSignInPageIsReportedNotWorkedAround() {
        assertContains(GoogleAiMode.diagnose("https://accounts.google.com/v3/signin/identifier", "Sign in", 3_000).orEmpty(), "signed in")
        assertContains(GoogleAiMode.diagnose(ai, "AI Mode\nSign in to use AI Mode", 3_000).orEmpty(), "signed in")
    }

    @Test
    fun aConsentPageAndAHumanCheckAreNamed() {
        assertContains(GoogleAiMode.diagnose("https://consent.google.com/ml?continue=x", "", 2_000).orEmpty(), "cookie consent")
        assertContains(GoogleAiMode.diagnose("https://www.google.com/sorry/index?continue=x", "", 2_000).orEmpty(), "human check")
    }

    @Test
    fun ordinarySearchResultsMeanAiModeWasNotOffered() {
        val plain = "https://www.google.com/search?hl=en&q=hello"
        // Not yet: the page may still be redirecting.
        assertNull(GoogleAiMode.diagnose(plain, "All Images", 1_000))
        assertContains(GoogleAiMode.diagnose(plain, "All Images", 7_000).orEmpty(), "ordinary search results")
        // The AI Mode address, however it is ordered, is fine.
        assertNull(GoogleAiMode.diagnose(ai, "AI Mode", 30_000))
        assertNull(GoogleAiMode.diagnose("https://www.google.com/search?q=hello&udm=50", "AI Mode", 30_000))
    }

    @Test
    fun aBlankPageIsOnlyCalledBlankAfterAWhile() {
        assertNull(GoogleAiMode.diagnose("", "", 5_000))
        assertContains(GoogleAiMode.diagnose("", "  ", 21_000).orEmpty(), "blank")
        assertContains(GoogleAiMode.diagnose(ai, "Please enable JavaScript", 2_000).orEmpty(), "JavaScript")
    }

    @Test
    fun theTimeoutSaysWhatTheViewWasShowing() {
        val reason = GoogleAiMode.timeoutReason("https://www.google.com/search?udm=50&q=private-words", "AI Mode\nLoading")
        assertTrue(reason.startsWith("Google did not answer in time"), reason)
        assertContains(reason, "www.google.com/search")
        assertContains(reason, "AI Mode")
        // The question rides in the query, which is not echoed.
        assertTrue("private-words" !in reason, reason)
    }

    private fun apiOver(url: String, text: String, loadProblem: String? = null): GoogleAiModeApi {
        val clock = longArrayOf(0L)
        val browser = object : AiModeBrowser {
            override suspend fun <T> withPage(url0: String, read: suspend (AiModePage) -> T): T = read(
                object : AiModePage {
                    override suspend fun text(): String = text
                    override suspend fun evaluate(script: String): String = url
                    override suspend fun loadProblem(): String? = loadProblem
                },
            )
        }
        return GoogleAiModeApi(browser, now = { clock[0] }, pause = { clock[0] += it })
    }

    @Test
    fun theApiStopsAtOnceOnASignInPageInsteadOfWaitingOutTheTimeout() = runTest {
        val e = assertFailsWith<GoogleAiModeUnavailable> { apiOver("https://accounts.google.com/signin", "Sign in").generate("hello") }
        assertContains(e.message.orEmpty(), "signed in")
    }

    @Test
    fun aLoadProblemTheViewSawIsTheReason() = runTest {
        val e = assertFailsWith<GoogleAiModeUnavailable> { apiOver("", "", "Google answered HTTP 429").generate("hello") }
        assertContains(e.message.orEmpty(), "HTTP 429")
    }

    @Test
    fun aSilentPageNamesWhereItStuck() = runTest {
        val e = assertFailsWith<GoogleAiModeUnavailable> { apiOver(ai, "AI Mode").generate("hello") }
        assertContains(e.message.orEmpty(), "did not answer in time")
        assertContains(e.message.orEmpty(), "www.google.com/search")
    }
}
