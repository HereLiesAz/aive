package com.hereliesaz.geministrator.providers.llm

import com.hereliesaz.geministrator.ErrorKind
import com.hereliesaz.geministrator.ModelChoice
import com.hereliesaz.geministrator.ModelChoiceProblem
import com.hereliesaz.geministrator.WebSignInResult
import com.hereliesaz.geministrator.WebVendor
import com.hereliesaz.geministrator.classifyError
import com.hereliesaz.geministrator.providers.ProviderBilling
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class WebSessionTest {
    private val opened = mutableListOf<HttpClient>()

    @AfterTest
    fun close() {
        opened.forEach { it.close() }
        opened.clear()
    }

    private class Exchange(val method: HttpMethod, val url: String, val cookie: String?, val body: String)

    private fun client(log: MutableList<Exchange>, answer: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData): HttpClient =
        HttpClient(
            MockEngine { request ->
                val body = (request.body as? OutgoingContent.ByteArrayContent)?.bytes()?.decodeToString().orEmpty()
                log += Exchange(request.method, request.url.toString(), request.headers[HttpHeaders.Cookie], body)
                answer(request)
            },
        ) { expectSuccess = false }.also { opened += it }

    private fun MockRequestHandleScope.json(body: String, status: HttpStatusCode = HttpStatusCode.OK) =
        respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))

    private fun MockRequestHandleScope.sse(vararg events: String) =
        respond(events.joinToString("") { "data: $it\n\n" }, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "text/event-stream"))

    // --- the parsers ---

    @Test
    fun `Claude's stream reads both event shapes and raises its error events`() {
        assertEquals(
            "Hello, world",
            claudeAnswer("""data: {"type":"completion","completion":"Hello, "}""" + "\n\n" + """data: {"type":"completion","completion":"world"}"""),
        )
        assertEquals(
            "Hi there",
            claudeAnswer(
                """data: {"type":"content_block_delta","delta":{"type":"text_delta","text":"Hi "}}""" + "\n" +
                    """data: {"type":"content_block_delta","delta":{"type":"text_delta","text":"there"}}""" + "\n" + "data: [DONE]",
            ),
        )
        val limit = assertFailsWith<WebSessionUnavailable> {
            claudeAnswer("""data: {"type":"error","error":{"type":"rate_limit_error","message":"slow down"}}""")
        }
        assertEquals(ErrorKind.RateLimited, classifyError(limit.message))
    }

    @Test
    fun `ChatGPT's answer is the last whole assistant message`() {
        val events = listOf(
            """{"message":{"author":{"role":"user"},"content":{"content_type":"text","parts":["question"]}}}""",
            """{"message":{"author":{"role":"assistant"},"content":{"content_type":"text","parts":["Par"]}}}""",
            """{"message":{"author":{"role":"assistant"},"content":{"content_type":"text","parts":["Partial then whole"]}}}""",
            "[DONE]",
        )
        assertEquals("Partial then whole", chatGptAnswer(events.joinToString("\n") { "data: $it" }))
    }

    @Test
    fun `Gemini's answer is read from the position its page reads`() {
        val inner = buildJsonArray {
            add(JsonPrimitive("c_1"))
            add(JsonPrimitive("r_1"))
            add(kotlinx.serialization.json.JsonNull)
            add(kotlinx.serialization.json.JsonNull)
            add(buildJsonArray { add(buildJsonArray { add(JsonPrimitive("rc_1")); add(buildJsonArray { add(JsonPrimitive("The answer")) }) }) })
        }.toString()
        val chunk = buildJsonArray { add(buildJsonArray { add(JsonPrimitive("wrb.fr")); add(kotlinx.serialization.json.JsonNull); add(JsonPrimitive(inner)) }) }.toString()
        assertEquals("The answer", geminiAnswer(")]}'\n\n${chunk.length}\n$chunk\n"))
        assertEquals(null, geminiAnswer(")]}'\n\n5\n[[\"e\"]]\n"))
    }

    // --- the private routes against a pretend site ---

    @Test
    fun `Claude's route opens a conversation, asks, and deletes it, sending the session cookie each time`() = runTest {
        val log = mutableListOf<Exchange>()
        val http = client(log) { request ->
            val url = request.url.toString()
            when {
                url.endsWith("/api/organizations") -> json("""[{"uuid":"org-1","name":"me"}]""")
                url.endsWith("/chat_conversations") -> json("""{"uuid":"conv-1"}""", HttpStatusCode.Created)
                url.endsWith("/completion") -> sse("""{"type":"completion","completion":"forty-two"}""")
                request.method == HttpMethod.Delete -> respond("", HttpStatusCode.NoContent)
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val route = ClaudeWebRoute(WebHttp(http, "UA"), newId = { "conv-1" })
        assertEquals("forty-two", route.ask("the question", "sessionKey=abc"))
        assertEquals(
            listOf(HttpMethod.Get, HttpMethod.Post, HttpMethod.Post, HttpMethod.Delete),
            log.map { it.method },
        )
        assertTrue(log.all { it.cookie == "sessionKey=abc" })
        assertTrue("the question" in log[2].body)
        assertTrue(log[3].url.endsWith("/api/organizations/org-1/chat_conversations/conv-1"))
    }

    @Test
    fun `a refused session makes a route refuse and a limit does not`() = runTest {
        val refused = ClaudeWebRoute(WebHttp(client(mutableListOf()) { json("""{"error":"no"}""", HttpStatusCode.Forbidden) }, "UA"))
        assertFailsWith<WebRouteRefused> { refused.ask("q", "c=1") }
        val limited = ClaudeWebRoute(WebHttp(client(mutableListOf()) { json("""{"error":"slow"}""", HttpStatusCode.TooManyRequests) }, "UA"))
        val failure = assertFailsWith<WebSessionUnavailable> { limited.ask("q", "c=1") }
        assertEquals(ErrorKind.RateLimited, classifyError(failure.message))
    }

    @Test
    fun `ChatGPT's route asks its requirements first and gives way to the page when a check is demanded`() = runTest {
        val log = mutableListOf<Exchange>()
        val easy = client(log) { request ->
            val url = request.url.toString()
            when {
                url.endsWith("/api/auth/session") -> json("""{"accessToken":"tok"}""")
                url.endsWith("/chat-requirements") -> json("""{"token":"pass","proofofwork":{"required":false}}""")
                url.endsWith("/backend-api/conversation") ->
                    sse("""{"message":{"author":{"role":"assistant"},"content":{"content_type":"text","parts":["done"]}}}""", "[DONE]")
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        assertEquals("done", ChatGptWebRoute(WebHttp(easy, "UA")).ask("q", "c=1"))
        assertTrue(log.any { it.url.endsWith("/backend-api/conversation") && "\"history_and_training_disabled\":true" in it.body })

        val hard = client(mutableListOf()) { request ->
            if (request.url.toString().endsWith("/api/auth/session")) json("""{"accessToken":"tok"}""")
            else json("""{"token":"pass","proofofwork":{"required":true,"seed":"s","difficulty":"0fffff"}}""")
        }
        assertFailsWith<WebRouteRefused> { ChatGptWebRoute(WebHttp(hard, "UA")).ask("q", "c=1") }
    }

    @Test
    fun `Gemini's route reads its page's token and posts one form`() = runTest {
        val log = mutableListOf<Exchange>()
        val inner = buildJsonArray {
            add(JsonPrimitive("c")); add(JsonPrimitive("r")); add(kotlinx.serialization.json.JsonNull); add(kotlinx.serialization.json.JsonNull)
            add(buildJsonArray { add(buildJsonArray { add(JsonPrimitive("rc")); add(buildJsonArray { add(JsonPrimitive("from Gemini")) }) }) })
        }.toString()
        val chunk = buildJsonArray { add(buildJsonArray { add(JsonPrimitive("wrb.fr")); add(kotlinx.serialization.json.JsonNull); add(JsonPrimitive(inner)) }) }.toString()
        val http = client(log) { request ->
            if (request.method == HttpMethod.Get) respond("""<script>WIZ_global_data = {"SNlM0e":"TOKEN123","cfb2h":"boq_build"}</script>""", HttpStatusCode.OK)
            else respond(")]}'\n\n${chunk.length}\n$chunk\n", HttpStatusCode.OK)
        }
        assertEquals("from Gemini", GeminiWebRoute(WebHttp(http, "UA"), requestId = { 123456 }).ask("hello there", "SID=1"))
        val post = log.single { it.method == HttpMethod.Post }
        assertTrue("at=TOKEN123" in post.body)
        assertTrue("f.req=" in post.body && "hello" in post.body)
        assertTrue("bl=boq_build" in post.url && "_reqid=123456" in post.url)
        assertEquals("SID=1", post.cookie)
    }

    // --- one ask: private route first, the page when it is refused ---

    private class FakePlatform(
        var cookies: String? = "k=v",
        private val page: FakePage = FakePage(),
    ) : WebSessionPlatform {
        override val userAgent = "UA"
        var pageRuns = 0
        var guestRuns = 0
        override fun signedIn(vendor: WebVendor) = cookies != null
        override suspend fun signIn(vendor: WebVendor) = WebSignInResult(true)
        override fun signOut(vendor: WebVendor) { cookies = null }
        override fun cookieHeader(vendor: WebVendor) = cookies
        override suspend fun <T> withChat(vendor: WebVendor, guest: Boolean, read: suspend (AiModePage) -> T): T {
            pageRuns++
            if (guest) guestRuns++
            return read(page)
        }
    }

    private class Route(override val takesModel: Boolean = true, private val answer: () -> String) : WebPrivateRoute {
        var asked = 0
        var model: String? = null
        override suspend fun ask(prompt: String, cookies: String, model: String?): String { asked++; this.model = model; return answer() }
    }

    /** Time that moves only when something waits, so a loop that waits for the clock cannot spin forever in a test. */
    private var clock = 0L

    private fun api(platform: WebSessionPlatform, route: WebPrivateRoute, choice: ModelChoice = ModelChoice.AsItComes) =
        WebSessionApi(WebVendor.Claude, platform, route, timeoutMillis = 120_000L, now = { clock }, pause = { clock += it }, choice = { choice })

    @Test
    fun `a chosen id goes with the question, and a name or an amount of thinking is picked on the page`() = runTest {
        val route = Route { "from the service" }
        assertEquals("from the service", api(FakePlatform(), route, ModelChoice("claude-opus-5-6")).generate("hi").text)
        assertEquals("claude-opus-5-6", route.model)
        for (choice in listOf(ModelChoice("Opus 5.6"), ModelChoice(thinking = "Extended"), ModelChoice("claude-opus-5-6", "Extended"))) {
            assertEquals("page answer", api(FakePlatform(), route, choice).generate("hi").text, "$choice")
        }
        assertEquals(1, route.asked)
        val noModel = Route(takesModel = false) { "from the service" }
        assertEquals("page answer", api(FakePlatform(), noModel, ModelChoice("gemini-x-pro")).generate("hi").text)
        assertEquals(0, noModel.asked)
    }

    @Test
    fun `the page is asked for the chosen model before the question, and a missing one does not lose the answer`() = runTest {
        clock = 0L
        val shown = FakePage(menu = setOf("Opus 5.6", "Extended"))
        val problems = mutableListOf<ModelChoiceProblem?>()
        suspend fun ask(page: FakePage, choice: ModelChoice) =
            WebChatDriver.ask(WebVendor.Claude, page, "q", 60_000L, { clock }, { clock += it }, choice = choice) { problems += it }
        assertEquals("page answer", ask(shown, ModelChoice("Opus 5.6", "Extended")))
        assertEquals(listOf("Opus 5.6", "Extended"), shown.picked)
        assertEquals("page answer", ask(FakePage(menu = setOf("Extended")), ModelChoice("Opus 9", "Extended")))
        assertEquals("page answer", ask(FakePage(menu = setOf("Opus 5.6")), ModelChoice("Opus 5.6", "Extended")))
        assertEquals("page answer", ask(FakePage(), ModelChoice.AsItComes))
        assertEquals(listOf(null, ModelChoiceProblem.ModelNotOnPage, ModelChoiceProblem.ThinkingNotOnPage), problems)
    }

    @Test
    fun `a chosen name is carried into the page as text and cannot leave its quotes`() {
        val name = "x\"); alert(1); (\""
        assertTrue(JsonPrimitive(name).toString() in WebChatDriver.pickScript(name))
        assertTrue(JsonPrimitive(name).toString() in WebChatDriver.openMenuScript("button", name))
    }

    @Test
    fun `a guest is asked on the page with no session kept`() = runTest {
        val platform = FakePlatform(cookies = null)
        assertEquals("page answer", GuestChatApi(WebVendor.ChatGpt, platform, now = { clock }, pause = { clock += it }).generate("hi").text)
        assertEquals(1, platform.guestRuns)
    }

    @Test
    fun `an ask goes by the private route when it works, and the page is never opened`() = runTest {
        val platform = FakePlatform()
        val route = Route { "from the service" }
        val api = api(platform, route)
        assertEquals("from the service", api.generate("hi").text)
        assertEquals(WebRoute.Private, api.lastRoute)
        assertEquals(0, platform.pageRuns)
        assertFalse(api.billsPerToken)
    }

    @Test
    fun `a refused route falls back to the page, and is not retried straight away`() = runTest {
        val platform = FakePlatform()
        val route = Route { throw WebRouteRefused("changed") }
        val api = api(platform, route)
        assertEquals("page answer", api.generate("hi").text)
        assertEquals(WebRoute.Page, api.lastRoute)
        assertEquals(1, route.asked)
        // Straight away: the route that was just refused is not tried again.
        api.generate("again")
        assertEquals(1, route.asked)
        assertEquals(2, platform.pageRuns)
        // Long after: it is tried once more.
        clock = 11 * 60_000L
        api.generate("later")
        assertEquals(2, route.asked)
    }

    @Test
    fun `a plan limit is said, not worked around through the page`() = runTest {
        val platform = FakePlatform()
        val api = api(platform, Route { throw WebSessionUnavailable("Claude says too many requests (429): your plan's limit for now.") })
        val failure = assertFailsWith<WebSessionUnavailable> { api.generate("hi") }
        assertEquals(ErrorKind.RateLimited, classifyError(failure.message))
        assertEquals(0, platform.pageRuns)
    }

    @Test
    fun `no kept session reads as an expired one, and is a rejected key to the rest of the app`() = runTest {
        val platform = FakePlatform(cookies = null)
        val failure = assertFailsWith<WebSessionExpired> { api(platform, Route { "x" }).generate("hi") }
        assertEquals(ErrorKind.KeyRejected, classifyError(failure.message))
        assertTrue("sign in again" in failure.message.orEmpty())
    }

    // --- the page driver ---

    @Test
    fun `the page driver waits for the box, sends, and returns the finished answer`() = runTest {
        val page = FakePage()
        clock = 0L
        val text = WebChatDriver.ask(WebVendor.ChatGpt, page, "the question", 60_000L, { clock }, { clock += it })
        assertEquals("page answer", text)
        assertEquals(listOf("the question"), page.sent)
    }

    @Test
    fun `a page that asks to sign in says the session expired`() = runTest {
        val page = FakePage(state = "login")
        clock = 0L
        assertFailsWith<WebSessionExpired> {
            WebChatDriver.ask(WebVendor.Claude, page, "q", 60_000L, { clock }, { clock += it })
        }
        assertTrue(page.sent.isEmpty())
    }

    @Test
    fun `a human check is named, and an answer that never finishes is a timeout`() = runTest {
        clock = 0L
        val challenge = assertFailsWith<WebSessionUnavailable> {
            WebChatDriver.ask(WebVendor.Gemini, FakePage(state = "challenge"), "q", 60_000L, { clock }, { clock += it })
        }
        assertTrue("human check" in challenge.message.orEmpty())
        clock = 0L
        val endless = assertFailsWith<WebSessionUnavailable> {
            WebChatDriver.ask(WebVendor.Claude, FakePage(neverDone = true), "q", 10_000L, { clock }, { clock += it })
        }
        assertEquals(ErrorKind.TimedOut, classifyError(endless.message))
    }

    // --- how it joins the app ---

    @Test
    fun `a web account counts as a subscription, never as a free gateway or a per-call key`() {
        val platform = FakePlatform()
        WebSessionHost.install(platform)
        try {
            val spec = assertNotNull(HostedLlmProviders.entry(WebVendor.Claude.providerId))
            val provider = HostedLlmProviders.create(spec, com.hereliesaz.geministrator.ProviderCatalog.ANONYMOUS_CREDENTIAL)
            assertEquals(ProviderBilling.Subscription, provider.billing)
            assertFalse(provider.keyless)
        } finally {
            WebSessionHost.platform = null
            com.hereliesaz.geministrator.WebSessionAccountsHost.accounts = null
            com.hereliesaz.geministrator.ProviderCatalog.webSessionsAvailable = false
        }
    }

    @Test
    fun `the page selectors are written out for every vendor`() {
        for (vendor in WebVendor.entries) {
            assertTrue(WebChatDriver.boxSelector(vendor).isNotBlank())
            assertTrue(WebChatDriver.answerSelector(vendor).isNotBlank())
            assertTrue(WebChatDriver.busySelector(vendor).isNotBlank())
            assertTrue(vendor.modelSelector.isNotBlank())
            // The scripts are valid JSON-quoted selectors inside an immediately-invoked function.
            assertTrue(WebChatDriver.answerScript(vendor).trim().endsWith("})()"))
        }
    }
}

/** A chat page that shows [state], takes a question, then writes its answer and finishes (unless [neverDone]). */
private class FakePage(
    private val state: String = "box",
    private val neverDone: Boolean = false,
    /** What its model menu holds. */
    private val menu: Set<String> = emptySet(),
) : AiModePage {
    val sent = mutableListOf<String>()
    val picked = mutableListOf<String>()
    private var polls = 0

    override suspend fun text(): String = ""

    override suspend fun typeAndSend(question: String): Boolean { sent += question; return true }

    override suspend fun evaluate(script: String): String = when {
        "JSON.stringify" in script -> {
            polls++
            when {
                neverDone -> """{"text":"writing...","busy":true}"""
                polls < 3 -> """{"text":"page ans","busy":true}"""
                else -> """{"text":"page answer","busy":false}"""
            }
        }
        "var menu = " in script -> if (menu.isEmpty()) "" else "open"
        "var items = " in script -> menu.firstOrNull { JsonPrimitive(it).toString() in script }?.also { picked += it }?.let { "picked" }.orEmpty()
        "[role=switch]" in script || "'Escape'" in script -> ""
        else -> state
    }
}
