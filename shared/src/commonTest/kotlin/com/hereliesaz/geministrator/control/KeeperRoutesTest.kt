package com.hereliesaz.geministrator.control

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The keeper's own actions: behind the desk credential, and out of every MCP tool's reach. */
class KeeperRoutesTest {
    private val token = "tok-ABCDEFGHIJKLMNOPQRSTUVWXYZ012345"
    private val deskToken = "desk-ABCDEFGHIJKLMNOPQRSTUVWXYZ01234"
    private val done = mutableListOf<String>()
    private val keeper = object : KeeperBridge {
        override suspend fun run(runId: String): JsonObject = note("run $runId")
        override suspend fun start(spec: JsonObject): JsonObject = note("start ${spec.keys.sorted()}")
        override suspend fun pause(runId: String, paused: Boolean): JsonObject = note("pause $runId $paused")
        override suspend fun judge(runId: String, good: Boolean): JsonObject = note("judge $runId $good")
        override suspend fun reply(runId: String, creatureId: String, questionKey: String, text: String): JsonObject =
            note("reply $runId $creatureId $questionKey $text")
    }

    private fun note(what: String): JsonObject {
        done += what
        return JsonObject(emptyMap())
    }

    private val host = object : ControlHost by FakeControlHost() {
        override val keeperBridge: KeeperBridge get() = keeper
    }
    private val api = ControlApi(host, deskToken = { deskToken }) { token }
    private val bearer = mapOf("Host" to "127.0.0.1", "Authorization" to "Bearer $token")
    private val keyed = bearer + (ControlApi.DESK_HEADER to deskToken)

    private suspend fun call(method: String, path: String, body: String, headers: Map<String, String>) =
        api.handle(method, ControlApi.PREFIX + path, headers, body, ControlCaller.Loopback)

    private val calls = listOf(
        Triple("GET", "/keeper/runs/r", ""),
        Triple("POST", "/keeper/runs", """{"hiveId":"h","objective":"o"}"""),
        Triple("POST", "/keeper/runs/r/pause", """{"paused":true}"""),
        Triple("POST", "/keeper/runs/r/verdict", """{"good":false}"""),
        Triple("POST", "/keeper/runs/r/creatures/c/reply", """{"questionKey":"k","text":"yes"}"""),
    )

    @Test
    fun noToolMapsToAKeeperRoute() {
        assertTrue(ControlApi.keeperRoutes.all { it.pattern.startsWith("/keeper/") && it.name.startsWith("keeper_") })
        assertTrue(ControlApi.routes.none { it.pattern.startsWith("/keeper") })
    }

    @Test
    fun theBearerTokenAloneDoesNothing() = runTest {
        for ((method, path, body) in calls) {
            assertEquals(401, call(method, path, body, bearer).status, "$method $path")
            assertEquals(401, call(method, path, body, bearer + (ControlApi.DESK_HEADER to "wrong")).status, "$method $path")
        }
        assertTrue(done.isEmpty())
    }

    @Test
    fun eachRouteReachesItsOwnAction() = runTest {
        for ((method, path, body) in calls) assertEquals(200, call(method, path, body, keyed).status, "$method $path")
        assertEquals(
            listOf("run r", "start [hiveId, objective]", "pause r true", "judge r false", "reply r c k yes"),
            done,
        )
    }

    @Test
    fun aMissingValueIsRefused() = runTest {
        assertEquals(400, call("POST", "/keeper/runs/r/pause", "{}", keyed).status)
        assertEquals(400, call("POST", "/keeper/runs/r/creatures/c/reply", """{"text":"yes"}""", keyed).status)
        assertTrue(done.isEmpty())
    }
}
