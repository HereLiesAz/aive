package com.hereliesaz.geministrator.remotejoin

import com.hereliesaz.geministrator.hostbridge.HostBridgeEngine
import com.hereliesaz.geministrator.hostbridge.HostRoleView
import com.hereliesaz.geministrator.hostbridge.HostServices
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The door for a host on another computer: a small route set, a pairing code, TLS only, and every bound enforced. */
class RemoteJoinServerTest {
    private var t = 1_000_000L
    private var n = 0
    private val audit = mutableListOf<String>()
    private val engine = HostBridgeEngine(
        HostServices(
            roles = { listOf(HostRoleView("reviewer", "Reviewer", "reads", true, true, false), HostRoleView("dev", "Developer", "writes", true, true, true), HostRoleView("off", "Off", "x", false, true, false)) },
        ),
        now = { t }, newId = { "id${++n}" }, newKey = { "key-${++n}-0123456789abcdefghijklmnop" },
    )
    private val codes = PairingCodes({ t })
    private val handler = RemoteJoinHandler(engine, codes, { t }, { audit += it })
    private val goodHeaders = mapOf("host" to "10.0.0.1:41244", "content-type" to "application/json")

    private fun req(path: String, body: String = "{}", method: String = "POST", headers: Map<String, String> = goodHeaders) =
        RemoteRequest(method, "/remote/v1$path", headers, body)

    private fun send(r: RemoteRequest, peer: String = "10.0.0.2") = runBlocking { handler.handle(r, peer) }
    private fun JsonObject.result(): JsonObject = this["result"]!!.jsonObject
    private fun parse(r: RemoteResponse): JsonObject = Json.parseToJsonElement(r.body).jsonObject

    @Test
    fun theRolesAreListedWithTheCodeWithoutSpendingIt() = runTest {
        val code = codes.issue()
        assertEquals(403, send(req("/roles", """{"code":"WRONG-CODE"}""")).status)
        val ok = send(req("/roles", """{"code":"$code"}"""))
        assertEquals(200, ok.status)
        val roles = (parse(ok).result()["roles"] as JsonArray).map { it.jsonObject["id"]!!.jsonPrimitive.content }
        assertEquals(listOf("reviewer", "dev"), roles, "only roles that are on and run as an agent")
        assertEquals(200, send(req("/roles", """{"code":"$code"}""")).status, "looking does not use the code up")
    }

    @Test
    fun joiningUsesTheCodeOnceAndTheSessionThenWorksWithItsOwnKeyFromTheSameAddressOnly() = runTest {
        val code = codes.issue()
        val joined = send(req("/join", """{"code":"$code","sessionId":"remote-1","host":"Claude Code on a laptop","hostKind":"claude","role":"reviewer"}"""))
        assertEquals(200, joined.status, joined.body)
        val key = parse(joined).result()["sessionKey"]!!.jsonPrimitive.content
        assertEquals("waiting_for_you", parse(joined).result()["state"]!!.jsonPrimitive.content)
        // The person sees where it came from.
        assertTrue(engine.waiting().single().title.contains("from 10.0.0.2"), engine.waiting().single().title)
        assertEquals(403, send(req("/join", """{"code":"$code","sessionId":"remote-2","host":"x","role":"reviewer"}""")).status, "the code was single use")
        val status = send(req("/sessions/remote-1/status", """{"sessionKey":"$key"}"""))
        assertEquals(200, status.status)
        assertEquals(403, send(req("/sessions/remote-1/status", """{"sessionKey":"$key"}"""), peer = "10.0.0.77").status, "another address is refused")
        assertEquals(403, send(req("/sessions/remote-1/status", """{"sessionKey":"wrong"}""")).status)
        assertEquals(403, send(req("/sessions/never/status", """{"sessionKey":"$key"}""")).status)
        engine.answer(engine.waiting().single().id, true)
        assertEquals("active", parse(send(req("/sessions/remote-1/status", """{"sessionKey":"$key"}"""))).result()["state"]!!.jsonPrimitive.content)
        assertEquals(200, send(req("/sessions/remote-1/next-task", """{"sessionKey":"$key"}""")).status)
        assertEquals("left", parse(send(req("/sessions/remote-1/leave", """{"sessionKey":"$key"}"""))).result()["state"]!!.jsonPrimitive.content)
        assertTrue(handler.remoteSessionIds().isEmpty())
    }

    @Test
    fun aFailedJoinSaysTheCodeIsSpent() = runTest {
        val code = codes.issue()
        val r = send(req("/join", """{"code":"$code","sessionId":"remote-1","host":"h","role":"off"}"""))
        assertEquals(403, r.status)
        assertTrue("new one" in r.body)
    }

    @Test
    fun onlyTheSessionSubsetIsReachableAndNothingThatAnswersARequest() = runTest {
        val code = codes.issue()
        val joined = parse(send(req("/join", """{"code":"$code","sessionId":"remote-1","host":"h","role":"reviewer"}""")))
        val key = joined.result()["sessionKey"]!!.jsonPrimitive.content
        for (path in listOf("/memory/search", "/schedules", "/packages", "/repositories", "/proposals", "/proposals/x/answer", "/sessions/remote-1/kit-attach", "/sessions/remote-1/approve", "/hives", "/runs", "/desk", "/status", "/approvals", "/sessions/remote-1/allow")) {
            val r = send(req(path, """{"sessionKey":"$key"}"""))
            assertTrue(r.status in setOf(403, 404), "$path answered ${r.status}")
        }
        assertEquals(404, send(RemoteRequest("POST", "/control/v1/status", goodHeaders, "{}")).status)
        assertEquals(405, send(req("/roles", method = "GET")).status)
    }

    @Test
    fun aSessionFromAnotherComputerAsksOnlyOnceItIsAllowed() = runTest {
        val code = codes.issue()
        val joined = parse(send(req("/join", """{"code":"$code","sessionId":"remote-1","host":"h","role":"reviewer"}"""))).result()
        val ask = req("/sessions/remote-1/ask", """{"sessionKey":"${joined["sessionKey"]!!.jsonPrimitive.content}","question":"Which way?"}""")
        assertEquals(409, send(ask).status)
        assertEquals(403, send(ask, peer = "10.0.0.9").status, "the key works only from the address that joined")
        engine.answer(joined["requestId"]!!.jsonPrimitive.content, true)
        val reply = send(ask)
        assertTrue("unavailable" in reply.body, "this engine has no collective: ${reply.body}")
    }

    @Test
    fun aBrowserOrAnOddRequestIsRefused() = runTest {
        val code = codes.issue()
        val body = """{"code":"$code"}"""
        assertEquals(403, send(req("/roles", body, headers = goodHeaders + ("origin" to "http://evil.example"))).status)
        assertEquals(403, send(req("/roles", body, headers = goodHeaders + ("sec-fetch-site" to "cross-site"))).status)
        assertEquals(400, send(req("/roles", body, headers = goodHeaders - "host")).status)
        assertEquals(400, send(req("/roles", body, headers = goodHeaders + ("host" to "a b"))).status)
        assertEquals(415, send(req("/roles", body, headers = goodHeaders + ("content-type" to "text/plain"))).status)
        assertEquals(400, send(req("/roles", "not json")).status)
        assertEquals(400, send(req("/roles", "[1]")).status)
        assertEquals(200, send(req("/roles", body)).status, "none of that spent the code")
    }

    @Test
    fun wrongCodesLockTheAddressAndEveryAddressIsRateLimited() = runTest {
        val h = RemoteJoinHandler(engine, PairingCodes({ t }, perAddressFailures = 3), { t }, { audit += it }, perAddressPerMinute = 6, overallPerMinute = 100)
        repeat(3) { assertEquals(403, runBlocking { h.handle(req("/roles", """{"code":"NOPE"}"""), "10.0.0.3") }.status) }
        assertEquals(429, runBlocking { h.handle(req("/roles", """{"code":"NOPE"}"""), "10.0.0.3") }.status)
        assertTrue(audit.any { "too many wrong codes" in it })
        repeat(2) { runBlocking { h.handle(req("/roles", """{"code":"NOPE"}"""), "10.0.0.3") } }
        assertEquals(429, runBlocking { h.handle(req("/roles", "{}"), "10.0.0.3") }.status, "past the per-minute limit")
        t += 61_000
        assertEquals(403, runBlocking { h.handle(req("/roles", """{"code":"NOPE"}"""), "10.0.0.4") }.status, "another address still gets an answer")
    }

    @Test
    fun theKeyNeverAppearsAnywhereButTheJoinAnswer() = runTest {
        val code = codes.issue()
        val joined = send(req("/join", """{"code":"$code","sessionId":"remote-1","host":"h","role":"reviewer"}"""))
        val key = parse(joined).result()["sessionKey"]!!.jsonPrimitive.content
        assertTrue(audit.none { key in it })
        assertTrue(engine.waiting().none { w -> w.lines.any { key in it } || key in w.title })
    }

    // ---- The listener itself, over a plain socket (the same code that runs under TLS) ----

    private fun plain(allow: String = "", limits: RemoteJoinLimits = RemoteJoinLimits(), a: MutableList<String> = audit): RemoteJoinServer =
        RemoteJoinServer(handler, IpAllowlist.parse(allow), { a += it }, limits, { t }, socketFactory = { port -> ServerSocket(port, 16, InetAddress.getLoopbackAddress()) })

    private fun roundTrip(port: Int, request: String): String =
        Socket(InetAddress.getLoopbackAddress(), port).use { s ->
            s.soTimeout = 5_000
            val out = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            try {
                s.getOutputStream().write(request.toByteArray()); s.getOutputStream().flush()
                while (true) { val n = s.getInputStream().read(buf); if (n < 0) break; out.write(buf, 0, n) }
            } catch (_: java.io.IOException) { }
            out.toString(Charsets.UTF_8)
        }

    private fun post(code: String) = "POST /remote/v1/roles HTTP/1.1\r\nHost: localhost\r\nContent-Type: application/json\r\nContent-Length: ${"""{"code":"$code"}""".length}\r\n\r\n{\"code\":\"$code\"}"

    @Test
    fun theListenerAnswersARequestAndClosesTheConnection() {
        val code = codes.issue()
        val server = plain()
        val port = server.start(0)
        try {
            val answer = roundTrip(port, post(code))
            assertTrue(answer.startsWith("HTTP/1.1 200 OK"), answer)
            assertTrue("\"reviewer\"" in answer)
            assertTrue("Connection: close" in answer)
            assertTrue(roundTrip(port, "GET / HTTP/1.1\r\n\r\n").startsWith("HTTP/1.1 4"), "a request that is not ours is refused with a status")
            assertTrue(roundTrip(port, "POST / HTTP/1.1\r\nContent-Length: 99999999\r\n\r\n").startsWith("HTTP/1.1 413"))
        } finally { server.stop() }
        assertFalse(server.running)
    }

    @Test
    fun aFinishedConnectionNoLongerCountsOnceItsClientSeesItClose() {
        val server = plain(limits = RemoteJoinLimits(maxPerAddress = 1))
        val port = server.start(0)
        try {
            repeat(50) { assertTrue(roundTrip(port, "GET / HTTP/1.1\r\n\r\n").startsWith("HTTP/1.1 4"), "request $it was turned away") }
        } finally { server.stop() }
    }

    @Test
    fun anAddressNotOnTheListIsClosedOnBeforeAnyBytesAreRead() {
        val lines = mutableListOf<String>()
        // Loopback is not in this list, so the one client we have is refused.
        val server = plain(allow = "203.0.113.9", a = lines)
        val port = server.start(0)
        try {
            val answer = roundTrip(port, post("X"))
            assertEquals("", answer, "no answer at all")
            Thread.sleep(100)
            assertTrue(lines.any { "is not on the allowed list" in it }, lines.toString())
        } finally { server.stop() }
    }

    @Test
    fun theConnectionCapAndThePerAddressCapHold() {
        val server = plain(limits = RemoteJoinLimits(maxConnections = 2, maxPerAddress = 1, readTimeoutMillis = 3_000))
        val port = server.start(0)
        try {
            val first = Socket(InetAddress.getLoopbackAddress(), port) // holds the one slot this address has, sending nothing
            Thread.sleep(150)
            assertEquals("", roundTrip(port, post("X")), "a second connection from the same address is turned away")
            first.close()
        } finally { server.stop() }
    }

    @Test
    fun theConnectionCapHoldsWhereTheAddressStillHasRoom() {
        val server = plain(limits = RemoteJoinLimits(maxConnections = 1, maxPerAddress = 5, readTimeoutMillis = 3_000))
        val port = server.start(0)
        try {
            Socket(InetAddress.getLoopbackAddress(), port).use {
                Thread.sleep(150)
                assertEquals("", roundTrip(port, post("X")), "a connection over the total cap is turned away")
            }
        } finally { server.stop() }
    }

    @Test
    fun aClientThatSendsNothingIsDroppedByTheTimeout() {
        val server = plain(limits = RemoteJoinLimits(readTimeoutMillis = 300, requestDeadlineMillis = 1_000))
        val port = server.start(0)
        try {
            val started = System.nanoTime()
            Socket(InetAddress.getLoopbackAddress(), port).use { s ->
                s.soTimeout = 5_000
                val n = try { s.getInputStream().read() } catch (_: java.io.IOException) { -1 }
                assertTrue(n == -1)
            }
            assertTrue((System.nanoTime() - started) / 1_000_000 < 4_000)
            Thread.sleep(100)
            assertEquals(0, server.connections)
        } finally { server.stop() }
    }

    @Test
    fun aHandshakeFedOneByteAtATimeIsCutAtTheDeadline() {
        // Each byte restarts the read timeout, so only the deadline can end this. The bounds are wide because a loaded CI
        // runner can stall for seconds; without the deadline the connection outlives the whole feeding loop.
        val server = RemoteJoinServer(
            handler, IpAllowlist.parse(""), { audit += it }, RemoteJoinLimits(readTimeoutMillis = 30_000, requestDeadlineMillis = 1_000), { t },
            socketFactory = RemoteJoinServer.tlsFactory(SSLContext.getDefault(), InetAddress.getLoopbackAddress()),
        )
        val port = server.start(0)
        try {
            val started = System.nanoTime()
            Socket(InetAddress.getLoopbackAddress(), port).use { s ->
                // The start of a TLS record holding a ClientHello that never finishes.
                val hello = byteArrayOf(22, 3, 1, 1, 0, 1, 0, 0, -4, 3, 3)
                var sent = 0
                while (server.connections == 0 && sent == 0) Thread.sleep(10)
                try {
                    while ((System.nanoTime() - started) / 1_000_000 < 20_000) {
                        s.getOutputStream().write(if (sent < hello.size) hello[sent].toInt() else 0)
                        s.getOutputStream().flush()
                        sent++
                        Thread.sleep(100)
                        if (server.connections == 0) break
                    }
                } catch (_: java.io.IOException) { }
            }
            assertEquals(0, server.connections)
            assertTrue((System.nanoTime() - started) / 1_000_000 < 15_000)
        } finally { server.stop() }
    }

    @Test
    fun stoppingClosesEveryOpenConnection() {
        val server = plain()
        val port = server.start(0)
        val open = Socket(InetAddress.getLoopbackAddress(), port)
        open.soTimeout = 5_000
        Thread.sleep(150)
        server.stop()
        val n = try { open.getInputStream().read() } catch (_: java.io.IOException) { -1 }
        assertEquals(-1, n)
        open.close()
        assertFailsWith<IllegalStateException> { server.start(0).also { server.start(0) } }.also { server.stop() }
    }

    // ---- TLS ----

    @Test
    fun overTlsTheFingerprintIsTheOneTheDeskShowsAndPlaintextIsNotSpoken() {
        val dir = Files.createTempDirectory("remote-join-cert").toFile()
        val cert = try { JoinCertificates.selfSigned(dir) } catch (e: IllegalStateException) { println("keytool is not available here: ${e.message}"); return }
        assertTrue(Regex("([0-9A-F]{2}:){31}[0-9A-F]{2}").matches(cert.fingerprint), cert.fingerprint)
        // The same certificate is served again after a restart, so a pinned fingerprint stays good.
        assertEquals(cert.fingerprint, JoinCertificates.selfSigned(dir).fingerprint)
        val code = codes.issue()
        val server = RemoteJoinServer(handler, IpAllowlist.parse(""), { audit += it }, RemoteJoinLimits(), { t }, socketFactory = RemoteJoinServer.tlsFactory(cert.sslContext, InetAddress.getLoopbackAddress()))
        val port = server.start(0)
        try {
            var seen: String? = null
            val trust = object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                    seen = MessageDigest.getInstance("SHA-256").digest(chain!![0].encoded).joinToString(":") { "%02X".format(it) }
                }
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
            val context = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), SecureRandom()) }
            val socket = context.socketFactory.createSocket(InetAddress.getLoopbackAddress(), port) as SSLSocket
            socket.soTimeout = 5_000
            socket.startHandshake()
            socket.outputStream.write(post(code).toByteArray()); socket.outputStream.flush()
            val answer = socket.inputStream.readBytes().toString(Charsets.UTF_8)
            socket.close()
            assertEquals(cert.fingerprint, seen)
            assertTrue(answer.startsWith("HTTP/1.1 200 OK"), answer)
            // Plain text on the TLS port gets nothing: it is not an HTTP server until the handshake succeeds.
            assertFalse(roundTrip(port, post(code)).startsWith("HTTP/"), "no plaintext answer")
        } finally { server.stop() }
    }

    @Test
    fun aKeeperSuppliedCertificateFileIsUsedAndAnExpiredOrMissingOneIsRefused() {
        val dir = Files.createTempDirectory("remote-join-own").toFile()
        val own = try { JoinCertificates.selfSigned(dir) } catch (e: IllegalStateException) { return }
        val password = java.io.File(dir, "join.pass").readText().trim().toCharArray()
        val loaded = JoinCertificates.fromKeystore(java.io.File(dir, "join.p12"), password, selfSigned = false)
        assertEquals(own.fingerprint, loaded.fingerprint)
        assertFalse(loaded.selfSigned)
        assertFailsWith<Exception> { JoinCertificates.fromKeystore(java.io.File(dir, "missing.p12"), password, false) }
        assertFailsWith<Exception> { JoinCertificates.fromKeystore(java.io.File(dir, "join.p12"), "wrong".toCharArray(), false) }
    }

    @Test
    fun aSuppliedCertificateNamedByPathIsLoadedAndAMissingFileOrPasswordFileSaysSo() {
        val dir = Files.createTempDirectory("remote-join-supplied").toFile()
        val own = try { JoinCertificates.selfSigned(dir) } catch (e: IllegalStateException) { return }
        val store = java.io.File(dir, "join.p12").absolutePath
        val pass = java.io.File(dir, "join.pass").absolutePath
        val loaded = JoinCertificates.supplied(" $store ", " $pass ")
        assertEquals(own.fingerprint, loaded.fingerprint)
        assertFalse(loaded.selfSigned)
        assertTrue(assertFailsWith<IllegalStateException> { JoinCertificates.supplied(store, "") }.message.orEmpty().contains("password"))
        assertTrue(assertFailsWith<IllegalStateException> { JoinCertificates.supplied("$store.none", pass) }.message.orEmpty().contains("no certificate file"))
        assertTrue(assertFailsWith<IllegalStateException> { JoinCertificates.supplied(store, "$pass.none") }.message.orEmpty().contains("no password file"))
    }
}
