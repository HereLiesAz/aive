package com.hereliesaz.geministrator.mcpbridge

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The bridge on another computer reaches only the session subset, and only over a pinned TLS connection. */
class RemoteTransportTest {
    private val pin = "AB:CD:" + (1..30).joinToString(":") { "%02X".format(it) }
    private fun transport(code: String? = "ABCD-EFGH") = RemoteControlTransport("192.168.1.20", 41244, pin, { code })

    @Test
    fun theSessionToolsMapToTheRemoteListenerAndNothingElseDoes() {
        val t = transport()
        assertEquals("/remote/v1/join", t.route("POST", "/sessions/join", """{"sessionId":"s","role":"r"}""")!!.first)
        assertTrue("\"code\":\"ABCD-EFGH\"" in t.route("POST", "/sessions/join", """{"sessionId":"s"}""")!!.second)
        assertEquals("/remote/v1/roles", t.route("GET", "/roles", null)!!.first)
        for (action in listOf("status", "next-task", "results", "changes", "read-file", "ask", "leave")) {
            assertEquals("/remote/v1/sessions/sess-1/$action", t.route("POST", "/sessions/sess-1/$action", """{"sessionKey":"k"}""")!!.first)
        }
        for ((method, path) in listOf(
            "POST" to "/sessions/sess-1/kit-attach", "GET" to "/roles/reviewer", "GET" to "/status", "POST" to "/hives", "GET" to "/memory/search",
            "POST" to "/memory/proposals", "GET" to "/proposals", "POST" to "/runs", "POST" to "/approvals/r/c/approve", "GET" to "/desk", "DELETE" to "/hives/h",
            "GET" to "/sessions/sess-1/status", "POST" to "/sessions/sess-1/../x/status",
        )) assertNull(t.route(method, path, "{}"), "$method $path")
    }

    @Test
    fun aToolOutsideTheSubsetAnswersThatItIsNotAvailableWithoutConnecting() {
        val reply = transport().send("GET", "/status", null)
        assertEquals(404, reply.status)
        assertTrue("not available from another computer" in reply.body || "not available" in reply.body)
    }

    @Test
    fun aPinMustBeAFullSha256AndTheHostAPlainName() {
        assertFailsWith<IllegalArgumentException> { RemoteControlTransport("h", 1, "", { null }) }
        assertFailsWith<IllegalArgumentException> { RemoteControlTransport("h", 1, "AB:CD", { null }) }
        assertFailsWith<IllegalArgumentException> { RemoteControlTransport("", 41244, pin, { null }) }
        assertFailsWith<IllegalArgumentException> { RemoteControlTransport("a/b", 41244, pin, { null }) }
        assertFailsWith<IllegalArgumentException> { RemoteControlTransport("h", 0, pin, { null }) }
        assertEquals(64, RemoteControlTransport.normalizePin(pin.lowercase()).length)
    }

    @Test
    fun theBridgeChoosesTheRemoteListenerOnlyWhenToldTo() {
        val remote = BridgeConfig.load(mapOf("AIVE_REMOTE_HOST" to "10.0.0.5", "AIVE_REMOTE_PIN_SHA256" to pin), java.io.File("."))
        assertTrue(remote is RemoteControlTransport)
        val local = BridgeConfig.load(emptyMap(), java.io.File("."))
        assertTrue(local is HttpControlTransport)
    }
}
