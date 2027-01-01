package com.hereliesaz.geministrator.mcp

import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import uniffi.aive_ffi.NativeRuntime
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The crossing into Rust's MCP client, against small shell servers. */
class McpStdioTransportTest {
    private val runtime = NativeRuntime()
    private val dir: File = Files.createTempDirectory("aive-mcp-stdio-").toFile()

    @AfterTest
    fun stop() {
        runtime.shutdown()
        runtime.close()
        dir.deleteRecursively()
    }

    private fun start(script: String): McpStdioTransport {
        val file = File(dir, "server.sh").apply { writeText(script) }
        return McpStdioTransport.start(runtime, listOf("sh", file.path), dir, mapOf("PATH" to System.getenv("PATH").orEmpty()))
    }

    private fun message(method: String, id: Long? = null) = McpOutgoing(
        JsonObject(
            buildMap {
                put("jsonrpc", JsonPrimitive("2.0"))
                id?.let { put("id", JsonPrimitive(it)) }
                put("method", JsonPrimitive(method))
            },
        ),
    )

    private fun waitFor(what: String, holds: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 20_000
        while (!holds()) {
            assertTrue(System.currentTimeMillis() < deadline, "never: $what")
            Thread.sleep(20)
        }
    }

    @Test
    fun aRequestIsAnsweredANotificationIsNotAndAClosedServerRefuses(): Unit = runBlocking {
        val transport = start("read a\nread b\nprintf '{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"ok\":\"é\"}}\\n'\nread c\n")
        assertNull(withTimeout(20_000) { transport.exchange(message("note")) }.message)
        val answer = withTimeout(20_000) { transport.exchange(message("ask", id = 1)) }.message
        assertEquals(JsonPrimitive("é"), answer!!.getValue("result").jsonObject["ok"])
        transport.close()
        transport.close()
        assertFailsWith<McpProtocolException> { transport.exchange(message("ask", id = 2)) }
    }

    @Test
    fun aServerThatStopsSaysWhatItPrinted(): Unit = runBlocking {
        val transport = start("read a\necho 'no such profile' >&2\nexit 3\n")
        val failure = assertFailsWith<McpProtocolException> { withTimeout(20_000) { transport.exchange(message("ask", id = 1)) } }
        assertTrue("no such profile" in failure.message.orEmpty(), failure.message)
        transport.close()
    }

    @Test
    fun givingUpOnARequestTellsTheServer(): Unit = runBlocking {
        val seen = File(dir, "seen")
        val transport = start("while read l; do echo \"\$l\" >> seen; done\n")
        assertFailsWith<TimeoutCancellationException> { withTimeout(500) { transport.exchange(message("slow", id = 7)) } }
        waitFor("the cancellation") { seen.isFile && "notifications/cancelled" in seen.readText() }
        transport.close()
    }

    @Test
    fun closingEndsWhatTheServerStarted(): Unit = runBlocking {
        val pidFile = File(dir, "pid")
        // Windows' sh numbers processes its own way; /proc/<n>/winpid gives the system's number, once the child is `sleep` itself.
        val transport = start("sleep 60 &\nsleep 1\ncat /proc/\$!/winpid > pid 2>/dev/null || echo \$! > pid\nread l\nwait\n")
        waitFor("the child's pid") { pidFile.isFile && pidFile.readText().trim().isNotEmpty() }
        val child = ProcessHandle.of(pidFile.readText().trim().toLong())
        transport.close()
        waitFor("the child ended") { !child.map(ProcessHandle::isAlive).orElse(false) }
    }

    @Test
    fun aCommandThatCannotStartIsAProtocolFailure() {
        assertFailsWith<McpProtocolException> {
            McpStdioTransport.start(runtime, listOf("/no/such/server"), dir, emptyMap())
        }
    }
}
