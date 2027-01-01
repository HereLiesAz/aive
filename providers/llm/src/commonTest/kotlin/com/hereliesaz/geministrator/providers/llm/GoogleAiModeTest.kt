package com.hereliesaz.geministrator.providers.llm

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GoogleAiModeTest {
    private val question = "what is a laryngectomy"
    private val finishedPage = """
        AI Mode
        All
        Images
        what is a laryngectomy
        A laryngectomy is a surgical procedure to remove part or all of the larynx.

        Types of Laryngectomy
        Total and partial.
        This is for informational purposes only. For medical advice or diagnosis, consult a professional. AI responses may include mistakes. Learn more
        Sponsored
        You might consider these options:
        Ask anything
    """.trimIndent()

    @Test
    fun theQuestionIsPercentEncodedAndNothingElseIsSent() {
        assertEquals("https://www.google.com/search?udm=50&hl=en&q=what%20is%20a%20larynx%3F%20%C3%A9", GoogleAiMode.url(" what is a larynx? é "))
    }

    @Test
    fun theAnswerIsWhatFollowsTheQuestionUpToTheDisclaimer() {
        val answer = assertNotNull(GoogleAiMode.answer(finishedPage, question))
        assertTrue(answer.startsWith("A laryngectomy is a surgical procedure"))
        assertTrue("Total and partial." in answer)
        assertFalse("AI responses" in answer || "Sponsored" in answer || "Images" in answer || "informational purposes" in answer)
        assertTrue(GoogleAiMode.finished(finishedPage, question))
    }

    @Test
    fun anAnswerStillWritingIsNotFinished() {
        val partial = "AI Mode\nwhat is a laryngectomy\nA laryngectomy is a surg"
        assertFalse(GoogleAiMode.finished(partial, question))
        assertEquals("A laryngectomy is a surg", GoogleAiMode.answer(partial, question))
    }

    @Test
    fun aPageWithoutTheQuestionHasNoAnswerYet() {
        assertNull(GoogleAiMode.answer("AI Mode\nAll\nImages", question))
    }

    @Test
    fun aHumanCheckOrConsentWallIsReportedPlainly() {
        assertNotNull(GoogleAiMode.refusal("Our systems have detected unusual traffic from your computer network."))
        assertNotNull(GoogleAiMode.refusal("Before you continue to Google Search, cookies and consent"))
        assertNull(GoogleAiMode.refusal(finishedPage))
    }

    private fun api(pages: List<String>, clock: LongArray = longArrayOf(0L)): GoogleAiModeApi {
        var i = 0
        val browser = object : AiModeBrowser {
            override suspend fun <T> withPage(url: String, read: suspend (AiModePage) -> T): T = read(
                object : AiModePage {
                    override suspend fun text(): String = pages[minOf(i++, pages.lastIndex)]
                },
            )
        }
        return GoogleAiModeApi(browser, now = { clock[0] }, pause = { clock[0] += it })
    }

    @Test
    fun theApiWaitsForTheFinishedAnswerAndReturnsOnlyIt() = runTest {
        val partial = "what is a laryngectomy\nA laryngectomy is"
        val result = api(listOf("AI Mode", partial, finishedPage)).generate(question)
        assertTrue(result.text.startsWith("A laryngectomy is a surgical"))
        assertFalse("AI responses" in result.text)
    }

    @Test
    fun aRefusalBecomesAnUnavailableErrorWithWordsForTheKeeper() = runTest {
        val e = assertFailsWith<GoogleAiModeUnavailable> { api(listOf("unusual traffic")).generate(question) }
        assertTrue("human check" in e.message.orEmpty())
    }

    @Test
    fun noAnswerInTimeIsAnErrorNotAnEmptyReply() = runTest {
        assertFailsWith<GoogleAiModeUnavailable> { api(listOf("AI Mode")).generate(question) }
    }

    /** A page that can take a file, recording what it was given. */
    private class FilePage(
        private val pages: List<String>,
        private val takesFile: Boolean = true,
        private val findsBox: Boolean = true,
    ) : AiModePage {
        var url: String? = null
        var attached: Pair<String, String>? = null
        var typed: String? = null
        private var i = 0
        override suspend fun text(): String = pages[minOf(i++, pages.lastIndex)]
        override suspend fun attachDocument(fileName: String, content: String): Boolean {
            if (takesFile) attached = fileName to content
            return takesFile
        }
        override suspend fun typeAndSend(question: String): Boolean {
            if (findsBox) typed = question
            return findsBox
        }
    }

    private fun fileApi(page: FilePage): GoogleAiModeApi {
        val clock = longArrayOf(0L)
        val browser = object : AiModeBrowser {
            override suspend fun <T> withPage(url: String, read: suspend (AiModePage) -> T): T {
                page.url = url
                return read(page)
            }
        }
        return GoogleAiModeApi(browser, now = { clock[0] }, pause = { clock[0] += it })
    }

    @Test
    fun aRequestOverTheAddressLimitIsAttachedAsAFileAndAskedAboutBriefly() = runTest {
        val long = "Summarise this: " + "word ".repeat(5_000)
        val asked = GoogleAiMode.ATTACHED_REQUEST_QUESTION
        val answerPage = "$asked\nThe summary is short.\nAI responses may include mistakes."
        val page = FilePage(listOf("AI Mode", answerPage))
        val result = fileApi(page).generate(long)
        assertEquals(GoogleAiMode.BLANK_URL, page.url)
        assertEquals(GoogleAiMode.ATTACHED_REQUEST_FILE to long.trim(), page.attached)
        assertEquals(asked, page.typed)
        assertTrue(result.text.startsWith("The summary is short."), result.text)
        // The request itself is in the file, not in the address or the box.
        assertTrue(page.typed!!.length < GoogleAiMode.MAX_QUESTION_CHARS)
    }

    /** A page that keeps a conversation: every message is echoed and answered, "CONTINUE" until the last part. */
    private class ChatPage : AiModePage {
        val sent = mutableListOf<String>()
        private val shown = StringBuilder("AI Mode\n")
        override suspend fun text(): String = shown.toString()
        override suspend fun typeAndSend(question: String): Boolean {
            sent += question
            val reply = if ("(the last part" in question) "The summary is short." else "CONTINUE"
            shown.append(question).append('\n').append(reply).append("\nAI responses may include mistakes.\n")
            return true
        }
    }

    @Test
    fun aRequestOverOneMessageGoesInPartsEachUnderTheLimit() = runTest {
        val clock = longArrayOf(0L)
        val page = ChatPage()
        val browser = object : AiModeBrowser {
            override suspend fun <T> withPage(url: String, read: suspend (AiModePage) -> T): T = read(page)
        }
        val api = GoogleAiModeApi(browser, now = { clock[0] }, pause = { clock[0] += it })
        // A coding request may say what a refusing page says; its own echo must not be read as Google refusing.
        val result = api.generate("Say why a page asks you to enable javascript. " + "word ".repeat(600))
        assertEquals("The summary is short.", result.text)
        assertTrue(page.sent.size > 1, page.sent.size.toString())
        assertTrue(page.sent.all { it.length < 1_300 }, page.sent.maxOf { it.length }.toString())
    }

    @Test
    fun aViewThatCannotAttachFailsAsOverLongSoAnotherSourceCanTakeIt() = runTest {
        val e = assertFailsWith<GoogleAiModeUnavailable> { fileApi(FilePage(listOf("AI Mode"), takesFile = false)).generate("x".repeat(30_000)) }
        assertTrue("takes at most" in e.message.orEmpty(), e.message)
        assertTrue("attached as a file" in e.message.orEmpty(), e.message)
    }

    @Test
    fun aPageWithNoQuestionBoxFailsTheSameWayAndSendsNothing() = runTest {
        val page = FilePage(listOf("AI Mode"), findsBox = false)
        val e = assertFailsWith<GoogleAiModeUnavailable> { fileApi(page).generate("x".repeat(30_000)) }
        assertTrue("takes at most" in e.message.orEmpty(), e.message)
        assertNull(page.typed)
    }

    @Test
    fun aQuestionTooLongForTheAddressIsRefusedNotCut() = runTest {
        val e = assertFailsWith<GoogleAiModeUnavailable> { api(listOf("AI Mode")).generate("x".repeat(GoogleAiMode.MAX_QUESTION_CHARS + 1)) }
        assertTrue("at most" in e.message.orEmpty())
    }

    @Test
    fun itNeverBillsAndNamesItself() {
        val api = api(listOf(""))
        assertFalse(api.billsPerToken)
        assertEquals("google-ai-mode", api.modelId)
    }

    private val noBrowser = object : AiModeBrowser {
        override suspend fun <T> withPage(url: String, read: suspend (AiModePage) -> T): T = error("not used")
    }

    @Test
    fun theSourceExistsOnlyWhereThePlatformProvidesABrowserView() {
        GoogleAiModeHost.browser = null
        try {
            assertNull(HostedLlmProviders.entries.firstOrNull { it.id == GoogleAiMode.ID })
            GoogleAiModeHost.browser = noBrowser
            val spec = assertNotNull(HostedLlmProviders.entry(GoogleAiMode.ID))
            assertTrue(spec.keyOptional)
            assertTrue(HostedLlmProviders.GOOGLE_AI_MODE_PROTOCOL in spec.protocols)
            // A provider is built from it, but it is never a planner's raw chat API.
            assertEquals(GoogleAiMode.ID, HostedLlmProviders.create(spec, "anonymous").id.value)
            assertFailsWith<IllegalArgumentException> { HostedLlmProviders.textApi(spec, "anonymous") }
            // And it is never among the built-in entries a first launch connects by itself.
            assertFalse(HostedLlmProviders.builtInEntries.any { it.id == GoogleAiMode.ID })
        } finally {
            GoogleAiModeHost.browser = null
        }
    }
}
