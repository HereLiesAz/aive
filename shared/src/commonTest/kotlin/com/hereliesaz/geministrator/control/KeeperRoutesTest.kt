package com.hereliesaz.geministrator.control

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The keeper's own actions: behind the desk key, and out of every MCP tool's reach. */
class KeeperRoutesTest {
    private val token = "tok-ABCDEFGHIJKLMNOPQRSTUVWXYZ012345"
    private val deskToken = "desk-ABCDEFGHIJKLMNOPQRSTUVWXYZ01234"
    private val done = mutableListOf<String>()
    private val keeper = object : KeeperBridge {
        override suspend fun run(runId: String): JsonObject = did("run $runId")
        override suspend fun start(spec: JsonObject): JsonObject = did("start ${spec.keys.sorted()}")
        override suspend fun pause(runId: String, paused: Boolean): JsonObject = did("pause $runId $paused")
        override suspend fun judge(runId: String, good: Boolean): JsonObject = did("judge $runId $good")
        override suspend fun reply(runId: String, creatureId: String, questionKey: String, text: String): JsonObject =
            did("reply $runId $creatureId $questionKey $text")
        override suspend fun memories(runId: String, query: String, offset: Int): JsonObject = did("memories $runId $query $offset")
        override suspend fun note(runId: String, noteId: String): JsonObject = did("note $runId $noteId")
        override suspend fun remember(runId: String, text: String): JsonObject = did("remember $runId $text")
        override suspend fun train(runId: String, roleId: String, domain: String): JsonObject = did("train $runId $roleId $domain")
        override suspend fun setSchedule(id: String, on: Boolean): JsonObject = did("schedule $id $on")
        override suspend fun runSchedule(id: String): JsonObject = did("now $id")
        override suspend fun device(): JsonObject = did("device")
        override suspend fun setCaps(spec: JsonObject): JsonObject = did("caps ${spec.keys.sorted()}")
        override suspend fun setModel(sourceId: String, spec: JsonObject): JsonObject = did("model $sourceId ${spec.keys.sorted()}")
        override suspend fun checkMcpServer(id: String): JsonObject = did("check $id")
        override suspend fun forgetMcpServer(id: String): JsonObject = did("forget $id")
        override suspend fun shareCompute(on: Boolean): JsonObject = did("share $on")
    }

    private fun did(what: String): JsonObject {
        done.add(what)
        return JsonObject(emptyMap())
    }

    private val host = object : ControlHost by FakeControlHost() {
        override val keeperBridge: KeeperBridge get() = keeper
    }
    private val api = ControlApi(host, terminalLock = FixedLock(deskToken)) { token }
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
        Triple("GET", "/keeper/runs/r/memories?q=ink&offset=3", ""),
        Triple("GET", "/keeper/runs/r/memories/n", ""),
        Triple("POST", "/keeper/runs/r/memories", """{"text":"black"}"""),
        Triple("POST", "/keeper/runs/r/train", """{"roleId":"coder","domain":"ink"}"""),
        Triple("POST", "/keeper/schedules/s/on", """{"on":true}"""),
        Triple("POST", "/keeper/schedules/s/run", ""),
        Triple("GET", "/keeper/device", ""),
        Triple("POST", "/keeper/caps", """{"runUsd":2}"""),
        Triple("POST", "/keeper/models/openai", """{"model":null}"""),
        Triple("POST", "/keeper/mcp/m/check", ""),
        Triple("DELETE", "/keeper/mcp/m", ""),
        Triple("POST", "/keeper/compute", """{"share":false}"""),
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
    fun anEngineWithoutAThingSaysSo() = runTest {
        val bare = ControlApi(object : ControlHost by FakeControlHost() {
            override val keeperBridge: KeeperBridge get() = RuntimeKeeperBridge({ null })
        }, terminalLock = FixedLock(deskToken)) { token }
        for ((method, path, body) in calls.drop(5)) {
            val answer = bare.handle(method, ControlApi.PREFIX + path.substringBefore('?'), keyed, body, ControlCaller.Loopback)
            assertEquals(503, answer.status, "$method $path")
        }
    }

    @Test
    fun eachRouteReachesItsOwnAction() = runTest {
        for ((method, path, body) in calls) assertEquals(200, call(method, path, body, keyed).status, "$method $path")
        assertEquals(
            listOf(
                "run r", "start [hiveId, objective]", "pause r true", "judge r false", "reply r c k yes",
                "memories r ink 3", "note r n", "remember r black", "train r coder ink", "schedule s true", "now s", "device",
                "caps [runUsd]", "model openai [model]", "check m", "forget m", "share false",
            ),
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
