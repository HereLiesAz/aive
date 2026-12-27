package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.providers.llm.AiModePage
import com.hereliesaz.geministrator.providers.llm.ChatPageScripts
import com.hereliesaz.geministrator.providers.llm.WebSessionExpired
import com.hereliesaz.geministrator.providers.llm.WebSessionPlatform
import com.hereliesaz.geministrator.providers.llm.WebSessionUnavailable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.WebSocket
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Claude, ChatGPT and Gemini through the keeper's own signed-in account, on the desktop (docs/Web-Sessions.md). The keeper signs in on the site's own
 * page in their own Chromium-based browser (a window of its own, with a throw-away profile); Aive never sees a password. It watches that browser,
 * over the DevTools protocol on this machine only, until the site has set its session, reads the cookies, seals them in the operating system's
 * protected store ([DesktopProviderCredentialStore.writeSession]) and closes the window and deletes its profile. An ask replays the cookies against the
 * site's chat service, or, when that is refused, opens a hidden browser that carries them and drives the page ([withChat]), then closes it.
 *
 * NOT run against the live sites (no account here); where this computer has no protected place to keep a session, sign-in says so and keeps nothing.
 */
internal class DesktopWebSessions(
    private val browser: File,
    private val store: DesktopProviderCredentialStore,
) : WebSessionPlatform {
    private val http = HttpClient.newHttpClient()

    /** The browser's own identity, with the major version of the installed browser, so replayed requests look like the one the keeper signed in with. */
    override val userAgent: String by lazy { userAgentFor(ChromiumLocator.osName(), majorVersion(browser)) }

    override fun signedIn(vendor: WebVendor): Boolean = store.readSession(vendor.providerId) != null

    override fun cookieHeader(vendor: WebVendor): String? = store.readSession(vendor.providerId)

    override fun signOut(vendor: WebVendor) {
        store.clearSession(vendor.providerId)
    }

    override suspend fun signIn(vendor: WebVendor): WebSignInResult = withContext(Dispatchers.IO) {
        val running = launch(headless = false, startUrl = vendor.signInUrl)
        try {
            val deadline = System.currentTimeMillis() + SIGN_IN_MILLIS
            var seenAt: Long? = null
            while (System.currentTimeMillis() < deadline) {
                if (!running.process.isAlive) return@withContext WebSignInResult(false, "The browser window was closed before the sign-in finished.")
                val jar = runCatching { cookiesOf(running, vendor) }.getOrDefault("")
                if (vendor.looksSignedIn(jar)) {
                    // The session is set; give the page a moment to set the rest, then take it.
                    val first = seenAt ?: System.currentTimeMillis().also { seenAt = it }
                    if (System.currentTimeMillis() - first >= SETTLE_MILLIS) {
                        val final = runCatching { cookiesOf(running, vendor) }.getOrDefault(jar).ifBlank { jar }
                        if (!store.writeSession(vendor.providerId, final)) {
                            return@withContext WebSignInResult(false, "This computer has no protected place to keep a session (the keychain, Secret Service or Windows DPAPI), so nothing was kept.")
                        }
                        return@withContext WebSignInResult(true)
                    }
                }
                delay(POLL_MILLIS)
            }
            WebSignInResult(false, "The sign-in did not finish in ${SIGN_IN_MILLIS / 60_000} minutes.")
        } finally {
            running.close()
        }
    }

    override val takesBrowserSession: Boolean get() = true

    override suspend fun signInFromBrowser(vendor: WebVendor, onCode: (String) -> Unit): WebSignInResult =
        BrowserSessionReceiver(vendor).use { receiver ->
            withContext(Dispatchers.Main) { onCode(receiver.code) }
            val jar = withTimeoutOrNull(SIGN_IN_MILLIS) { receiver.received.await() }
            when {
                jar == null -> WebSignInResult(false, "Nothing came from your browser in ${SIGN_IN_MILLIS / 60_000} minutes.")
                !store.writeSession(vendor.providerId, jar) -> WebSignInResult(false, "This computer has no protected place to keep a session (the keychain, Secret Service or Windows DPAPI), so nothing was kept.")
                else -> WebSignInResult(true)
            }
        }

    override suspend fun <T> withChat(vendor: WebVendor, guest: Boolean, read: suspend (AiModePage) -> T): T = withContext(Dispatchers.IO) {
        val jar = if (guest) "" else store.readSession(vendor.providerId) ?: throw WebSessionExpired(vendor)
        val running = launch(headless = true, startUrl = "about:blank")
        try {
            val page = openPage(running, "about:blank")
            try {
                page.call("Network.enable")
                val cookies = buildJsonArray {
                    for (pair in jar.split(';').map { it.trim() }.filter { '=' in it }) {
                        for (url in vendor.cookieUrls) add(buildJsonObject {
                            put("name", pair.substringBefore('='))
                            put("value", pair.substringAfter('='))
                            put("url", url)
                            put("path", "/")
                            put("secure", true)
                        })
                    }
                }
                if (cookies.isNotEmpty()) page.call("Network.setCookies", buildJsonObject { put("cookies", cookies) })
                page.call("Page.navigate", buildJsonObject { put("url", vendor.chatUrl) })
                read(DesktopChatPage(page))
            } finally {
                page.close()
            }
        } finally {
            running.close()
        }
    }

    /** A started browser: its process, throw-away profile and debugging port. Closing it ends the process and deletes the profile. */
    private class Running(val process: Process, val profile: Path, val port: Int) : AutoCloseable {
        override fun close() {
            process.destroy()
            if (process.isAlive) process.destroyForcibly()
            runCatching { profile.toFile().deleteRecursively() }
        }
    }

    private suspend fun launch(headless: Boolean, startUrl: String): Running {
        val profile = Files.createTempDirectory("aive-websession-")
        val command = buildList {
            add(browser.absolutePath)
            if (headless) add("--headless=new")
            add("--remote-debugging-port=0")
            add("--remote-debugging-address=127.0.0.1")
            add("--user-data-dir=${profile.toAbsolutePath()}")
            add("--no-first-run")
            add("--no-default-browser-check")
            add("--disable-extensions")
            if (headless) add("--user-agent=$userAgent")
            add(startUrl)
        }
        val process = ProcessBuilder(command).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
        return try {
            repeat(80) {
                ChromiumLocator.portFrom(File(profile.toFile(), "DevToolsActivePort").takeIf { it.isFile }?.readText())?.let { return Running(process, profile, it) }
                if (!process.isAlive) throw WebSessionUnavailable("The browser closed before it was ready.")
                delay(250)
            }
            throw WebSessionUnavailable("The browser did not start in time.")
        } catch (failure: Exception) {
            Running(process, profile, 0).close()
            throw failure
        }
    }

    /** The cookies the browser holds for [vendor]'s addresses, as a `Cookie` header value. */
    private suspend fun cookiesOf(running: Running, vendor: WebVendor): String {
        val version = http.send(HttpRequest.newBuilder(URI("http://127.0.0.1:${running.port}/json/version")).GET().build(), HttpResponse.BodyHandlers.ofString())
        val socket = ChromiumLocator.socketFrom(version.body()) ?: return ""
        CdpConnection.open(http, socket).use { connection ->
            val all = connection.call("Storage.getCookies")["cookies"]?.jsonArray ?: JsonArray(emptyList())
            val hosts = vendor.cookieUrls.map { URI(it).host }
            return WebVendor.mergeCookies(
                all.mapNotNull { it as? JsonObject }
                    .filter { cookie -> cookieAppliesTo(cookie["domain"]?.jsonPrimitive?.contentOrNull.orEmpty(), hosts) }
                    .joinToString("; ") { cookie -> cookie["name"]?.jsonPrimitive?.contentOrNull.orEmpty() + "=" + cookie["value"]?.jsonPrimitive?.contentOrNull.orEmpty() },
            )
        }
    }

    private suspend fun openPage(running: Running, url: String): CdpConnection {
        val opened = http.send(
            HttpRequest.newBuilder(URI("http://127.0.0.1:${running.port}/json/new?" + URLEncoder.encode(url, Charsets.UTF_8))).PUT(HttpRequest.BodyPublishers.noBody()).build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        val target = ChromiumLocator.socketFrom(opened.body()) ?: throw WebSessionUnavailable("The browser did not open a page.")
        return CdpConnection.open(http, target)
    }

    /** A signed-in chat page over the DevTools protocol. */
    private class DesktopChatPage(private val page: CdpConnection) : AiModePage {
        override suspend fun text(): String = evaluate("(function(){return document.body ? document.body.innerText : ''})()")

        override suspend fun evaluate(script: String): String {
            val result = page.call(
                "Runtime.evaluate",
                buildJsonObject {
                    put("expression", script)
                    put("returnByValue", true)
                },
            )
            return result["result"]?.jsonObject?.get("value")?.jsonPrimitive?.takeIf { it.isString }?.contentOrNull.orEmpty()
        }

        override suspend fun typeAndSend(question: String): Boolean {
            if (evaluate(ChatPageScripts.typeQuestion(question)) != "typed") return false
            delay(400)
            return evaluate(ChatPageScripts.SEND_QUESTION) == "sent"
        }
    }

    companion object {
        const val SIGN_IN_MILLIS = 6 * 60_000L
        const val SETTLE_MILLIS = 4_000L
        const val POLL_MILLIS = 1_500L

        /** A browser identity for [os] with [major] (the installed browser's major version); Chrome reports the rest as zeros. */
        fun userAgentFor(os: String, major: Int?): String {
            val platform = when (os) {
                "windows" -> "Windows NT 10.0; Win64; x64"
                "mac" -> "Macintosh; Intel Mac OS X 10_15_7"
                else -> "X11; Linux x86_64"
            }
            return "Mozilla/5.0 ($platform) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/${major ?: 130}.0.0.0 Safari/537.36"
        }

        /** The major version in a browser's `--version` line ("Google Chrome 130.0.6723.58"), or null. */
        fun majorFrom(versionLine: String): Int? = Regex("""(\d{2,3})\.\d+\.\d+\.\d+""").find(versionLine)?.groupValues?.get(1)?.toIntOrNull()

        private fun majorVersion(browser: File): Int? = runCatching {
            CredentialTool.run(listOf(browser.absolutePath, "--version"), timeoutSeconds = 10)?.output?.let(::majorFrom)
        }.getOrNull()

        /** Whether a cookie set for [domain] is sent to any of [hosts] (a leading dot means the domain and its subdomains). */
        fun cookieAppliesTo(domain: String, hosts: List<String>): Boolean {
            val d = domain.removePrefix(".").lowercase()
            return d.isNotEmpty() && hosts.any { host -> host.lowercase() == d || host.lowercase().endsWith(".$d") }
        }
    }
}

/** One DevTools connection: JSON commands out, the answer to each back, over the JDK's own WebSocket client. */
internal class CdpConnection private constructor() : AutoCloseable {
    private var socket: WebSocket? = null
    private val ids = AtomicInteger()
    private val waiting = ConcurrentHashMap<Int, CompletableFuture<JsonObject>>()
    private val buffer = StringBuilder()

    private val listener = object : WebSocket.Listener {
        override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
            buffer.append(data)
            if (last) {
                val message = buffer.toString()
                buffer.setLength(0)
                runCatching {
                    val obj = Json.parseToJsonElement(message).jsonObject
                    val id = obj["id"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: return@runCatching
                    waiting.remove(id)?.complete(obj)
                }
            }
            webSocket.request(1)
            return null
        }

        override fun onError(webSocket: WebSocket, error: Throwable) {
            waiting.values.forEach { it.completeExceptionally(error) }
        }
    }

    /** Sends [method] and returns the `result` object of its answer; an error answer raises. */
    suspend fun call(method: String, params: JsonObject = JsonObject(emptyMap())): JsonObject {
        val id = ids.incrementAndGet()
        val reply = CompletableFuture<JsonObject>().also { waiting[id] = it }
        val command = buildJsonObject {
            put("id", id)
            put("method", method)
            put("params", params)
        }
        (socket ?: throw WebSessionUnavailable("The browser page is not open.")).sendText(command.toString(), true).await()
        val answer = reply.await()
        answer["error"]?.let { throw WebSessionUnavailable("The browser refused $method: " + it.jsonObject["message"]?.jsonPrimitive?.contentOrNull) }
        return answer["result"]?.jsonObject ?: JsonObject(emptyMap())
    }

    override fun close() {
        runCatching { socket?.sendClose(WebSocket.NORMAL_CLOSURE, "") }
    }

    companion object {
        suspend fun open(http: HttpClient, address: String): CdpConnection {
            val connection = CdpConnection()
            connection.socket = http.newWebSocketBuilder().buildAsync(URI(address), connection.listener).await()
            return connection
        }
    }
}
