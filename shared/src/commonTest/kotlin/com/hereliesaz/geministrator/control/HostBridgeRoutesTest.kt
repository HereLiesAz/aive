package com.hereliesaz.geministrator.control

import com.hereliesaz.geministrator.hostbridge.HostBridgeEngine
import com.hereliesaz.geministrator.hostbridge.HostRoleView
import com.hereliesaz.geministrator.hostbridge.HostServices
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The two-way tie-in over the control API: the same loopback, Host, Origin and token checks as every route, nothing that answers a request, and
 * a request filed over HTTP changes nothing in the app.
 */
class HostBridgeRoutesTest {
    private val token = "tok-ABCDEFGHIJKLMNOPQRSTUVWXYZ012345"
    private var n = 0
    private val noted = mutableListOf<String>()
    private val engine = HostBridgeEngine(
        HostServices(
            roles = { listOf(HostRoleView("reviewer", "Reviewer", "reads", true, true, false)) },
            packages = { q -> listOf(buildJsonObject { put("id", "p1"); put("name", "found $q") }) },
            packageDetail = { id -> buildJsonObject { put("id", id); put("name", "Pack") } },
            notePackage = { id -> noted += id; "Noted $id." },
        ),
        now = { 1_000_000L }, newId = { "id${++n}" }, newKey = { "key-${++n}-0123456789abcdefghijklmnop" },
    )
    private val host = object : ControlHost by FakeControlHost() {
        override val hostBridge: HostBridge get() = engine
    }
    private val api = ControlApi(host) { token }
    private val good = mapOf("Host" to "127.0.0.1", "Authorization" to "Bearer $token")

    private suspend fun call(method: String, path: String, body: String = "", headers: Map<String, String> = good, caller: ControlCaller = ControlCaller.Loopback) =
        api.handle(method, ControlApi.PREFIX + path, headers, body, caller)

    private fun result(r: ControlHttpResponse): JsonObject = Json.parseToJsonElement(r.body).jsonObject["result"]!!.jsonObject

    @Test
    fun everyTieInRouteKeepsTheSameDoorChecks() = runTest {
        val hostRoutes = ControlApi.routes.filter { it.name.startsWith("session_") || it.name.startsWith("schedule") || it.name.startsWith("package") || it.name.startsWith("repositor") || it.name.startsWith("proposal") }
        assertTrue(hostRoutes.size >= 17, "the tie-in's routes are in the table: ${hostRoutes.map { it.name }}")
        for (route in hostRoutes) {
            val path = route.pattern.replace("{id}", "r1")
            val method = route.method.name
            assertEquals(401, call(method, path, "{}", headers = mapOf("Host" to "127.0.0.1")).status, "$method $path without a token")
            assertEquals(403, call(method, path, "{}", headers = good + ("Origin" to "http://evil.example")).status, "$method $path from a browser")
            assertEquals(403, call(method, path, "{}", headers = good + ("Host" to "evil.example")).status, "$method $path with a foreign Host")
            assertEquals(403, call(method, path, "{}", caller = ControlCaller("10.0.0.5", false)).status, "$method $path from another computer")
        }
    }

    @Test
    fun nothingAnswersARequestOverTheControlApi() = runTest {
        val filed = result(call("POST", "/package-requests", """{"id":"p1","host":"h"}"""))
        val id = filed["requestId"]!!.jsonPrimitive.content
        for (path in listOf("/proposals/$id/approve", "/proposals/$id/answer", "/proposals/$id/decision", "/proposals/$id/yes", "/sessions/s1/approve", "/sessions/s1/allow")) {
            for (method in listOf("POST", "PUT", "PATCH", "DELETE")) {
                val r = call(method, path, """{"approve":true}""")
                assertTrue(r.status in setOf(404, 405), "$method $path answered ${r.status}")
            }
        }
        for (method in listOf("POST", "PUT", "PATCH", "DELETE")) assertTrue(call(method, "/proposals/$id", "{}").status in setOf(404, 405))
        assertEquals("pending", result(call("GET", "/proposals/$id"))["status"]!!.jsonPrimitive.content)
        assertTrue(noted.isEmpty(), "filing a request over HTTP stores nothing")
    }

    @Test
    fun aReadAndAFilingGoThroughAndOddInputIsRefused() = runTest {
        val search = result(call("GET", "/packages?query=cache"))
        assertTrue("found cache" in search["packages"].toString())
        assertEquals(400, call("POST", "/package-requests", """{"host":"h"}""").status)
        assertEquals(400, call("POST", "/package-requests", """{"id":"p1","host":"h","approve":true}""").status)
        assertEquals(503, call("GET", "/schedules").status, "a part nobody wired says so, not an empty list")
        val joined = result(call("POST", "/sessions/join", """{"sessionId":"sess-1","host":"Claude Code","role":"reviewer"}"""))
        assertEquals("waiting_for_you", joined["state"]!!.jsonPrimitive.content)
        assertEquals(403, call("POST", "/sessions/sess-1/next-task", """{"sessionKey":"wrong"}""").status)
        assertEquals(409, call("POST", "/sessions/sess-1/next-task", """{"sessionKey":"${joined["sessionKey"]!!.jsonPrimitive.content}"}""").status)
        assertFalse(token in call("POST", "/sessions/join", """{"sessionId":"sess-2","host":"h","role":"reviewer"}""").body)
    }

    @Test
    fun memoryIsNotAToolSoNoControlRouteReachesIt() = runTest {
        assertTrue(ControlApi.routes.none { it.pattern.startsWith("/memory") || it.name.startsWith("memory") }, "no memory route is in the table")
        for ((method, path) in listOf("GET" to "/memory/search?query=cache", "GET" to "/memory/notes/m1", "POST" to "/memory/proposals")) {
            val r = call(method, path, """{"text":"a note","host":"h"}""")
            assertTrue(r.status in setOf(404, 405), "$method $path answered ${r.status}")
        }
    }
}
