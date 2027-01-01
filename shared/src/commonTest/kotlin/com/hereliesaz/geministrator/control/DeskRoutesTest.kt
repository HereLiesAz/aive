package com.hereliesaz.geministrator.control

import com.hereliesaz.geministrator.hostbridge.HostBridgeEngine
import com.hereliesaz.geministrator.hostbridge.HostRoleView
import com.hereliesaz.geministrator.hostbridge.HostServices
import com.hereliesaz.geministrator.hostbridge.KeeperDeskGate
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * The keeper desk (`aive desk`): the only place the control API lets a person answer a host's request, behind a second key, from a
 * desk that has said it is there. A program that holds only the bearer token (every MCP bridge does) can file requests and can never answer one.
 */
class DeskRoutesTest {
    private val token = "tok-ABCDEFGHIJKLMNOPQRSTUVWXYZ012345"
    private val deskToken = "desk-ABCDEFGHIJKLMNOPQRSTUVWXYZ01234"
    private var t = 1_000_000L
    private var n = 0
    private val noted = mutableListOf<String>()
    private val approved = mutableListOf<String>()
    private val engine = HostBridgeEngine(
        HostServices(
            roles = { listOf(HostRoleView("reviewer", "Reviewer", "reads", true, true, false)) },
            packageDetail = { id -> buildJsonObject { put("id", id); put("name", "Pack") } },
            notePackage = { id -> noted += id; "Noted $id." },
        ),
        now = { t }, newId = { "id${++n}" }, newKey = { "key-${++n}-0123456789abcdefghijklmnop" },
        deskPresent = { gate.attached() }, declineUnattendedAfterMillis = 60_000L,
    )
    private val gate: KeeperDeskGate = KeeperDeskGate(
        desk = engine, now = { t },
        approvals = { buildJsonObject { put("gates", JsonArray(emptyList())) } },
        approveCreature = { run, creature -> approved += "$run/$creature"; "Approved." },
        declineAfterMillis = 60_000L,
    )
    private val host = object : ControlHost by FakeControlHost() {
        override val hostBridge: HostBridge get() = engine
        override val deskBridge: DeskBridge get() = gate
    }
    private val api = ControlApi(host, terminalLock = FixedLock(deskToken)) { token }
    private val bearer = mapOf("Host" to "127.0.0.1", "Authorization" to "Bearer $token")
    private val desk = bearer + (ControlApi.DESK_HEADER to deskToken)

    private suspend fun call(method: String, path: String, body: String = "", headers: Map<String, String> = desk, api: ControlApi = this.api) =
        api.handle(method, ControlApi.PREFIX + path, headers, body, ControlCaller.Loopback)

    private fun result(r: ControlHttpResponse): JsonObject = Json.parseToJsonElement(r.body).jsonObject["result"]!!.jsonObject

    @Test
    fun theDeskRoutesAreNotAmongTheRoutesAnMcpToolCanReach() {
        assertTrue(ControlApi.deskRoutes.isNotEmpty())
        assertTrue(ControlApi.deskRoutes.all { it.pattern.startsWith("/desk") })
        assertTrue(ControlApi.routes.none { it.pattern.startsWith("/desk") }, "no tool maps to a desk route")
    }

    @Test
    fun theBearerTokenAloneNeverAnswersAnything() = runTest {
        val filed = result(call("POST", "/package-requests", """{"id":"p1","reason":"worth a look","host":"Claude Code"}""", headers = bearer))
        val id = filed["requestId"]!!.jsonPrimitive.content
        for ((method, path) in listOf("GET" to "/desk", "POST" to "/desk/attach", "POST" to "/desk/requests/$id/answer", "POST" to "/desk/sessions/s1/remove", "POST" to "/desk/approvals/r/c/approve", "POST" to "/desk/detach")) {
            assertEquals(401, call(method, path, """{"yes":true}""", headers = bearer).status, "$method $path with only the bearer token")
            assertEquals(401, call(method, path, """{"yes":true}""", headers = bearer + (ControlApi.DESK_HEADER to "wrong")).status, "$method $path with a wrong desk key")
        }
        assertTrue(noted.isEmpty())
        assertEquals("pending", result(call("GET", "/proposals/$id", headers = bearer))["status"]!!.jsonPrimitive.content)
    }

    @Test
    fun theDeskRoutesKeepTheSameDoorChecksAsEveryOtherRoute() = runTest {
        assertEquals(401, call("GET", "/desk", headers = mapOf("Host" to "127.0.0.1", ControlApi.DESK_HEADER to deskToken)).status)
        assertEquals(403, call("GET", "/desk", headers = desk + ("Origin" to "http://evil.example")).status)
        assertEquals(403, call("GET", "/desk", headers = desk + ("Host" to "evil.example")).status)
        assertEquals(403, api.handle("GET", ControlApi.PREFIX + "/desk", desk, "", ControlCaller("10.0.0.5", false)).status)
    }

    @Test
    fun withNoDeskKeyConfiguredTheRoutesAreSimplyOff() = runTest {
        val off = ControlApi(host) { token }
        assertEquals(503, call("GET", "/desk", api = off).status)
        assertEquals(503, call("POST", "/desk/attach", api = off).status)
    }

    @Test
    fun untilAPassphraseIsSetTheDeskIsShut() = runTest {
        val unset = ControlApi(host, terminalLock = FixedLock(null)) { token }
        assertEquals(403, call("GET", "/desk", api = unset).status)
        assertEquals(403, call("POST", "/desk/attach", api = unset).status)
    }

    @Test
    fun anEngineWithNoDeskWiredSaysSo() = runTest {
        val plain = ControlApi(FakeControlHost(), terminalLock = FixedLock(deskToken)) { token }
        assertEquals(503, call("GET", "/desk", api = plain).status)
    }

    @Test
    fun aDeskThatIsThereAnswersARequestAndItsOwnAnswerIsAWholeSentence() = runTest {
        val filed = result(call("POST", "/package-requests", """{"id":"p1","reason":"worth a look","host":"Claude Code"}""", headers = bearer))
        assertFalse(filed["deskAttached"]!!.jsonPrimitive.content.toBoolean(), "no desk is attached yet, and the receipt says so")
        assertTrue("aive desk" in filed["desk"]!!.jsonPrimitive.content)
        // Not attached: an answer is refused, so a stale credential in a script cannot say yes to something nobody looks at.
        val id = filed["requestId"]!!.jsonPrimitive.content
        assertEquals(409, call("POST", "/desk/requests/$id/answer", """{"yes":true}""").status)
        assertTrue(noted.isEmpty())
        val view = result(call("POST", "/desk/attach"))
        assertTrue(view["attached"]!!.jsonPrimitive.content.toBoolean())
        val request = (view["requests"] as JsonArray).single().jsonObject
        assertEquals(id, request["id"]!!.jsonPrimitive.content)
        assertTrue("Store package" in request["title"]!!.jsonPrimitive.content)
        assertEquals(400, call("POST", "/desk/requests/$id/answer", "{}").status)
        assertEquals(400, call("POST", "/desk/requests/$id/answer", """{"yes":"maybe"}""").status)
        val said = result(call("POST", "/desk/requests/$id/answer", """{"yes":true}"""))["said"]!!.jsonPrimitive.content
        assertTrue("Noted" in said)
        assertEquals(listOf("p1"), noted)
        // With a desk attached, the next receipt says so.
        val next = result(call("POST", "/package-requests", """{"id":"p1","reason":"worth a look","host":"Claude Code"}""", headers = bearer))
        assertTrue(next["deskAttached"]!!.jsonPrimitive.content.toBoolean())
        assertFalse("desk" in next.keys)
    }

    @Test
    fun aDeskThatLeavesOrGoesQuietIsNoLongerThere() = runTest {
        call("POST", "/desk/attach")
        assertTrue(gate.attached())
        t += 16_000
        assertFalse(gate.attached(), "a desk that stopped calling is gone")
        call("POST", "/desk/attach")
        call("POST", "/desk/detach")
        assertFalse(gate.attached())
    }

    @Test
    fun withNoDeskARequestIsDeclinedAfterTheKeepersTimeoutAndNeverAllowed() = runTest {
        val filed = result(call("POST", "/package-requests", """{"id":"p1","reason":"worth a look","host":"h"}""", headers = bearer))
        val id = filed["requestId"]!!.jsonPrimitive.content
        t += 61_000
        val after = result(call("GET", "/proposals/$id", headers = bearer))
        assertEquals("declined", after["status"]!!.jsonPrimitive.content)
        assertTrue("no desk" in after["outcome"]!!.jsonPrimitive.content.lowercase())
        assertTrue(noted.isEmpty(), "the policy only ever says no")
    }

    @Test
    fun whileADeskIsOpenARequestWaitsForThePerson() = runTest {
        val id = result(call("POST", "/package-requests", """{"id":"p1","reason":"worth a look","host":"h"}""", headers = bearer))["requestId"]!!.jsonPrimitive.content
        repeat(10) { t += 20_000; call("POST", "/desk/attach") }
        assertEquals("pending", result(call("GET", "/proposals/$id", headers = bearer))["status"]!!.jsonPrimitive.content)
    }

    @Test
    fun aJoinWaitsForTheDeskAndIsTurnedAwayWhenNobodyAnswersInTime() = runTest {
        val joined = result(call("POST", "/sessions/join", """{"sessionId":"sess-1","host":"Codex","role":"reviewer"}""", headers = bearer))
        val key = joined["sessionKey"]!!.jsonPrimitive.content
        t += 61_000
        val status = result(call("POST", "/sessions/sess-1/status", """{"sessionKey":"$key"}""", headers = bearer))
        assertNotEquals("active", status["state"]!!.jsonPrimitive.content)
        assertEquals("declined", result(call("GET", "/proposals/${joined["requestId"]!!.jsonPrimitive.content}", headers = bearer))["status"]!!.jsonPrimitive.content)
    }

    @Test
    fun anApprovalNeedsADeskThatIsThere() = runTest {
        assertEquals(409, call("POST", "/desk/approvals/run-1/c1/approve").status)
        call("POST", "/desk/attach")
        val said = result(call("POST", "/desk/approvals/run-1/c1/approve"))["said"]!!.jsonPrimitive.content
        assertEquals("Approved.", said)
        assertEquals(listOf("run-1/c1"), approved)
    }

    @Test
    fun theDeskKeyNeverAppearsInAnAnswer() = runTest {
        val body = call("GET", "/desk").body
        assertFalse(deskToken in body)
        assertFalse(token in body)
    }
}

/** A lock that opens for [key], or has no passphrase set where it is null. The real one is tested where it lives (desktop). */
internal class FixedLock(private val key: String?) : TerminalLock {
    override val isSet: Boolean get() = key != null
    override fun opens(key: String): Boolean = key == this.key
}
