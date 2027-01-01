package com.hereliesaz.geministrator.providers.llm

import kotlinx.coroutines.delay
import kotlin.concurrent.Volatile

/**
 * Gemini in Google Search ("AI Mode"), reached the way a person reaches it: the search page, in a browser view on the keeper's own
 * device and connection. There is no key and no API, and nothing is sent anywhere but Google. It answers like a search assistant:
 * one answer per question, no system prompt, no tools, no structured output. So it is a chat and research source, never a creature's model.
 */
object GoogleAiMode {
    const val ID = com.hereliesaz.geministrator.ProviderCatalog.GOOGLE_AI_MODE_ID

    /**
     * The most one message may hold: AI Mode takes only messages shorter than 1,300 characters. A longer request goes in parts or as a
     * file, and is refused where neither works; it is never cut.
     */
    const val MAX_QUESTION_CHARS = 1_299

    /** AI Mode with no question yet, for a request too long for one message: it goes in parts, or as an attached document. */
    const val BLANK_URL = "https://www.google.com/search?udm=50&hl=en"

    /** What is asked of the page when the request itself is the attached document. */
    const val ATTACHED_REQUEST_QUESTION = "Please read the attached file, request.md, and answer the request in it."

    /** The attached document's name. */
    const val ATTACHED_REQUEST_FILE = "request.md"

    /** The page that shows the answer to [question] (`udm=50` is AI Mode). The question is percent-encoded; nothing else is added. */
    fun url(question: String): String = "https://www.google.com/search?udm=50&hl=en&q=" + percentEncode(question.trim())

    private fun percentEncode(text: String): String = buildString {
        for (byte in text.encodeToByteArray()) {
            val c = byte.toInt() and 0xFF
            val plain = c in 'A'.code..'Z'.code || c in 'a'.code..'z'.code || c in '0'.code..'9'.code || c == '-'.code || c == '_'.code || c == '.'.code || c == '~'.code
            if (plain) append(c.toChar()) else append('%').append(HEX[c shr 4]).append(HEX[c and 15])
        }
    }

    private const val HEX = "0123456789ABCDEF"

    /** What the visible text of the page says about Google refusing the request, or null when it does not. */
    fun refusal(pageText: String): String? {
        val t = pageText.lowercase()
        return when {
            "unusual traffic" in t || "not a robot" in t || "/sorry/" in t -> "Google asked for a human check (unusual traffic). Open Google in a browser on this connection, pass the check, then try again."
            "before you continue" in t && ("cookies" in t || "consent" in t) -> "Google is asking for cookie consent first."
            "ai mode is not available" in t || "ai mode isn't available" in t -> "AI Mode is not available in this region or account."
            else -> null
        }
    }

    /**
     * Why the page cannot give an answer, said in one line for the keeper, or null while nothing is wrong yet. [url] is where the view
     * is now ("" when this view cannot say), [pageText] what it shows, [elapsedMillis] how long the page has had to load. It does not try
     * to get past anything: a sign-in, a consent page and a human check are reported, never worked around.
     */
    fun diagnose(url: String, pageText: String, elapsedMillis: Long): String? {
        refusal(pageText)?.let { return it }
        val lower = url.lowercase()
        val web = lower.startsWith("http://") || lower.startsWith("https://")
        val host = lower.substringAfter("://").substringBefore('/').substringBefore('?')
        val path = lower.substringAfter("://", "").substringAfter('/', "")
        val text = pageText.lowercase()
        return when {
            web && ("/sorry/" in lower || path.startsWith("sorry")) ->
                "Google asked for a human check (unusual traffic). Open Google in a browser on this connection, pass the check, then try again."
            web && host.startsWith("consent.") -> "Google is asking for cookie consent first."
            web && host == "accounts.google.com" ->
                "Google wants you signed in before it will use AI Mode, and a Source cannot sign in for you."
            ("sign in" in text || "sign-in" in text) && "ai mode" in text && "ai responses may include mistakes" !in text ->
                "Google wants you signed in before it will use AI Mode, and a Source cannot sign in for you."
            "enable javascript" in text || "javascript is disabled" in text ->
                "Google says JavaScript is off in this view, so AI Mode cannot run."
            // Google took the AI Mode flag off the address: an ordinary results page is showing, which never holds an answer.
            web && elapsedMillis >= LOAD_GRACE_MILLIS && (host == "www.google.com" || host.startsWith("www.google.")) &&
                path.startsWith("search") && !Regex("""[?&]udm=50(&|$)""").containsMatchIn(lower) ->
                "Google showed ordinary search results instead of AI Mode (it is not offered to this browser view, account or region)."
            elapsedMillis >= BLANK_GRACE_MILLIS && pageText.isBlank() ->
                "Google's page stayed blank (the network, JavaScript or a blocked page may be the cause)."
            else -> null
        }
    }

    /** How long a page may take to settle on its final address before an ordinary results page is called a refusal. */
    private const val LOAD_GRACE_MILLIS = 6_000L

    /** How long a page may stay blank. */
    private const val BLANK_GRACE_MILLIS = 20_000L

    /** What the page showed when no answer came, in a few words, so "did not answer in time" says what was there instead. */
    fun timeoutReason(url: String, pageText: String): String {
        val where = url.substringAfter("://", "").substringBefore('?').take(60).takeIf { it.isNotBlank() }
        val shown = pageText.lines().map(String::trim).firstOrNull { it.length > 3 }?.take(60)
        return "Google did not answer in time" + listOfNotNull(where?.let { "on $it" }, shown?.let { "showing \"$it\"" })
            .takeIf { it.isNotEmpty() }?.joinToString(", ", prefix = " (", postfix = ")").orEmpty() + "."
    }

    /** The line Google ends every answer with; its presence means the answer has finished writing. */
    private val FINISHED = Regex("""(?i)ai responses may include mistakes""")

    /** Where the answer stops: the end-of-answer line, the ads block, or the follow-up box. */
    private val ENDS = listOf(FINISHED, Regex("""(?m)^\s*Sponsored\s*$"""), Regex("""(?m)^\s*Ask anything\s*$"""))

    /** True once the page text holds a finished answer to [question]. */
    fun finished(pageText: String, question: String): Boolean {
        // Only after the question: an earlier answer in the same conversation ends with the same line.
        val start = answerStart(pageText, question) ?: return false
        return FINISHED.containsMatchIn(pageText.substring(start))
    }

    private fun answerStart(pageText: String, question: String): Int? {
        val q = question.trim()
        if (q.isEmpty()) return null
        // The page echoes the question above the answer; the answer follows its last echo.
        val at = pageText.lastIndexOf(q)
        if (at >= 0) return at + q.length
        // Long questions are shown shortened: fall back to the first line of the question.
        val head = q.lineSequence().first().take(60)
        return pageText.lastIndexOf(head).takeIf { it >= 0 }?.let { pageText.indexOf('\n', it).takeIf { n -> n >= 0 } }
    }

    /** The answer text of [pageText] for [question], or null while there is none. Cuts the page's chrome, the disclaimer and the ads. */
    fun answer(pageText: String, question: String): String? {
        val start = answerStart(pageText, question) ?: return null
        val tail = pageText.substring(start)
        // Each end marker cuts from the start of its own line, so the disclaimer sentence that leads into it goes too.
        val end = ENDS.mapNotNull { rx -> rx.find(tail)?.range?.first?.let { tail.lastIndexOf('\n', it) + 1 } }.minOrNull() ?: tail.length
        val text = tail.substring(0, end).lines().joinToString("\n") { it.trimEnd() }.trim()
        return text.takeIf { it.length >= 2 }
    }
}

/** What a browser view reports back: the page's visible text so far. */
fun interface AiModePage {
    /** The visible text of the page now (`document.body.innerText`). */
    suspend fun text(): String

    /**
     * Attaches a document of [content] named [fileName] to the page's question box, the way a person attaches a file, and returns
     * whether the page took it (its name showed on the page). False where this view cannot (the default): the caller then says so
     * and does not send the text another way. The document goes only to the page it is attached on, and is deleted when the view closes.
     */
    suspend fun attachDocument(fileName: String, content: String): Boolean = false

    /** Types [question] into the page's question box and sends it; whether the box was found. False where this view cannot (the default). */
    suspend fun typeAndSend(question: String): Boolean = false

    /**
     * Runs [script] (an expression that gives a string) on the page and returns that string, or "" where it gives anything else or this view
     * cannot (the default). The signed-in chat pages ([WebChatDriver]) read their answer this way.
     */
    suspend fun evaluate(script: String): String = ""

    /**
     * A problem the view itself saw loading the page (no network, the page refused with an HTTP status), in a line fit for the keeper;
     * null when there is none or this view cannot tell (the default).
     */
    suspend fun loadProblem(): String? = null
}

/** A browser view the platform provides: opens [url] on the keeper's connection and lets the caller read the page as it renders. */
interface AiModeBrowser {
    /** Runs [read] against the page at [url] and closes the view when it returns. [read] polls [AiModePage.text]. */
    suspend fun <T> withPage(url: String, read: suspend (AiModePage) -> T): T
}

/** AI Mode could not answer; [message] says why in words fit for the keeper. */
class GoogleAiModeUnavailable(message: String) : Exception(message)

/**
 * A [TextGenerationApi] over [GoogleAiMode]: asks the question in a browser view, waits for the finished answer and returns its text.
 * Only the prompt's own words go to Google. Free, so it never bills.
 */
class GoogleAiModeApi(
    private val browser: AiModeBrowser,
    private val timeoutMillis: Long = 75_000L,
    private val pollMillis: Long = 700L,
    private val settleMillis: Long = 1_800L,
    private val now: () -> Long,
    private val pause: suspend (Long) -> Unit = { delay(it) },
) : TextGenerationApi {
    override val modelId: String = GoogleAiMode.ID
    override val billsPerToken: Boolean = false

    private companion object {
        /** The address the view is on now, after any redirect. */
        const val CURRENT_URL = "(function(){return location.href})()"

        /** Room each part leaves for the line that marks its end. */
        const val MARKER_ROOM = 24

        /** How long the blank page has to show its question box. */
        const val BOX_WAIT_MILLIS = 20_000L
    }

    override suspend fun generate(prompt: String): TextGenerationResult {
        val question = prompt.trim()
        require(question.isNotEmpty()) { "Google AI Mode needs a question" }
        if (question.length > GoogleAiMode.MAX_QUESTION_CHARS) return generateOverLimit(question)
        val text = browser.withPage(GoogleAiMode.url(question)) { page -> readAnswer(page, question) }
        return TextGenerationResult(text = text)
    }

    /**
     * Waits on [page] for the finished answer to [asked] and returns it. [pages] gives the page's text without this request's own
     * words, which is what is read for a refusal.
     */
    private suspend fun readAnswer(page: AiModePage, asked: String, pages: (String) -> String = { it }): String {
        val started = now()
        var last = ""
        var stableSince = started
        var done: String? = null
        while (done == null) {
            val seen = page.text()
            page.loadProblem()?.let { throw GoogleAiModeUnavailable(it) }
            // Until an answer has begun, the address and the page say whether Google is refusing; once one has, only a refusal's own words count.
            if (last.isEmpty()) {
                GoogleAiMode.diagnose(page.evaluate(CURRENT_URL), pages(seen), now() - started)?.let { throw GoogleAiModeUnavailable(it) }
            } else {
                GoogleAiMode.refusal(pages(seen))?.let { throw GoogleAiModeUnavailable(it) }
            }
            val answer = GoogleAiMode.answer(seen, asked)
            if (answer != null) {
                if (answer != last) {
                    last = answer
                    stableSince = now()
                }
                // Done once Google marks it finished, or once it has stopped changing for a good while.
                if (GoogleAiMode.finished(seen, asked) || now() - stableSince >= settleMillis * 3) {
                    done = answer
                    continue
                }
            }
            if (now() - started >= timeoutMillis) {
                if (last.isEmpty()) {
                    throw GoogleAiModeUnavailable(GoogleAiMode.timeoutReason(page.evaluate(CURRENT_URL), seen))
                }
                done = last
                continue
            }
            pause(pollMillis)
        }
        return checkNotNull(done)
    }

    /** A request over one message's limit goes in parts ([ChunkedPrompt]); where the parts do not go through, as an attached file. */
    private suspend fun generateOverLimit(request: String): TextGenerationResult {
        val why = try {
            val text = browser.withPage(GoogleAiMode.BLANK_URL) { page ->
                ChunkedPrompt.send(PageConversation(page), request, GoogleAiMode.MAX_QUESTION_CHARS - MARKER_ROOM)
            }
            return TextGenerationResult(text = text)
        } catch (e: ChunkedPromptException) {
            e.message.orEmpty()
        }
        return generateFromAttachedDocument(request, why)
    }

    /**
     * One AI Mode page as a conversation: each message is typed into the question box and ends in a line of its own, which its reply
     * follows on the page.
     */
    private inner class PageConversation(private val page: AiModePage) : ConversationChannel {
        private val mine = mutableSetOf<String>()
        private var count = 0

        override suspend fun send(message: String): String {
            val marker = "[end of message ${++count}]"
            val typed = "$message\n$marker"
            mine += typed.lines().map(String::trim).filter(String::isNotEmpty)
            val started = now()
            while (!page.typeAndSend(typed)) {
                if (now() - started >= BOX_WAIT_MILLIS) throw ChunkedPromptException("The page's question box was not found.")
                pause(pollMillis)
            }
            return readAnswer(page, marker) { seen -> seen.lines().filterNot { it.trim() in mine }.joinToString("\n") }
        }
    }

    /**
     * The other way for a long request: the blank AI Mode page, the request attached as a file, then a short question pointing at it.
     * Where the view cannot attach (or the page does not take it) it fails in words that let another source take the work; the text is
     * never cut and never sent another way.
     */
    private suspend fun generateFromAttachedDocument(request: String, notInParts: String): TextGenerationResult {
        val tooLong = "The question is ${request.length} characters; Google AI Mode takes at most ${GoogleAiMode.MAX_QUESTION_CHARS} " +
            "a message, and it did not go in parts ($notInParts)"
        val text = browser.withPage(GoogleAiMode.BLANK_URL) { page ->
            if (!page.attachDocument(GoogleAiMode.ATTACHED_REQUEST_FILE, request)) {
                throw GoogleAiModeUnavailable("$tooLong, and it could not be attached as a file here.")
            }
            if (!page.typeAndSend(GoogleAiMode.ATTACHED_REQUEST_QUESTION)) {
                throw GoogleAiModeUnavailable("$tooLong, and the page's question box was not found to ask about the attached file.")
            }
            readAnswer(page, GoogleAiMode.ATTACHED_REQUEST_QUESTION)
        }
        return TextGenerationResult(text = text)
    }
}

/**
 * The browser view this platform provides for Google AI Mode, or null where there is none (the Source then does not appear at all).
 * Set once at start-up by the platform; read when the Sources list and the providers are built.
 */
object GoogleAiModeHost {
    @Volatile
    var browser: AiModeBrowser? = null

    /**
     * The platform has a browser view: the Source is listed (a Source the keeper adds on purpose) and the queen's research can ask
     * it once it is connected and switched on. Called once at start-up.
     */
    fun install(view: AiModeBrowser) {
        browser = view
        com.hereliesaz.geministrator.ProviderCatalog.googleAiModeAvailable = true
        com.hereliesaz.geministrator.research.GoogleAiModeResearch.answerer = answererFor(view)
    }

    /** One question, one answer: each ask is a fresh [GoogleAiModeApi] over [view]. */
    fun answererFor(view: AiModeBrowser): com.hereliesaz.geministrator.research.QuestionAnswerer {
        val started = kotlin.time.TimeSource.Monotonic.markNow()
        return com.hereliesaz.geministrator.research.QuestionAnswerer { question ->
            GoogleAiModeApi(view, now = { started.elapsedNow().inWholeMilliseconds }).generate(question).text
        }
    }
}
