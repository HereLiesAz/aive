package com.hereliesaz.geministrator.a2a

import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import java.net.BindException
import java.net.InetAddress
import java.net.Socket
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** The phone's own small HTTP server, spoken to over real sockets on this computer's loopback address. */
class LoopbackA2aHttpTest {
    private object NoRuns : A2aWorkflowHost {
        override suspend fun run(runId: String): Pair<WorkflowRun, WorkflowDefinition?>? = null
        override suspend fun cancel(runId: String) = false
        override suspend fun roles(): List<RoleDefinition> = emptyList()
    }

    private val core = A2aServer(host = NoRuns, token = { "secret" }, baseUrl = { "http://127.0.0.1:41241" }, agentVersion = "1")
    private val http = LoopbackA2aHttp(core, 0)

    @AfterTest
    fun stop() = http.close()

    /** Sends [request] as it stands and returns the whole answer. */
    private fun send(request: String): String =
        Socket(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), http.port).use { socket ->
            socket.soTimeout = 10_000
            socket.getOutputStream().apply {
                write(request.encodeToByteArray())
                flush()
            }
            socket.getInputStream().readBytes().decodeToString()
        }

    private fun post(body: String, headers: String = "Authorization: Bearer secret\r\nContent-Length: ${body.encodeToByteArray().size}\r\n") =
        send("POST /a2a HTTP/1.1\r\nHost: 127.0.0.1:${http.port}\r\n$headers\r\n$body")

    private fun statusOf(answer: String) = answer.substringAfter(' ').substringBefore(' ').toInt()

    @Test
    fun theCardIsReadWithoutATokenAndIsNotKeptByCaches() {
        val answer = send("GET ${A2aCodec.WELL_KNOWN_CARD_PATH} HTTP/1.1\r\nHost: localhost:${http.port}\r\n\r\n")
        assertEquals(200, statusOf(answer))
        assertTrue("Cache-Control: no-store" in answer)
        assertTrue("\"The Aive\"" in answer.substringAfter("\r\n\r\n"))
    }

    @Test
    fun aCallWithTheTokenReachesTheServerAndOneWithoutDoesNot() {
        val answer = post("not json")
        assertEquals(200, statusOf(answer))
        assertTrue(A2aErrorCodes.PARSE_ERROR.toString() in answer)
        assertEquals(401, statusOf(post("{}", headers = "Content-Length: 2\r\n")))
    }

    @Test
    fun anotherNameForThisDeviceIsRefused() {
        assertEquals(403, statusOf(send("GET ${A2aCodec.WELL_KNOWN_CARD_PATH} HTTP/1.1\r\nHost: evil.example\r\n\r\n")))
    }

    @Test
    fun aBodyIsReadOnlyWhenItsLengthIsDeclaredAndAllowed() {
        val token = "Authorization: Bearer secret\r\n"
        assertEquals(411, statusOf(post("", headers = token + "Transfer-Encoding: chunked\r\n")))
        assertEquals(413, statusOf(post("", headers = token + "Content-Length: ${A2aServer.MAX_BODY_BYTES + 1}\r\n")))
        assertEquals(400, statusOf(post("", headers = token + "Content-Length: many\r\n")))
    }

    @Test
    fun whatIsNotHttpIsRefused() {
        assertEquals(400, statusOf(send("hello\r\n\r\n")))
    }

    @Test
    fun aTakenPortSaysSoAndAClosedServerLetsGoOfIt() {
        val port = http.port
        assertFailsWith<BindException> { LoopbackA2aHttp(core, port) }
        http.close()
        // Again and again, since a port let go of a moment too late is only sometimes still taken.
        repeat(50) { LoopbackA2aHttp(core, port).close() }
    }
}
