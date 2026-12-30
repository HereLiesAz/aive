package com.hereliesaz.geministrator.cli

import com.hereliesaz.geministrator.ExternalWorkflowLaunchRequest
import com.hereliesaz.geministrator.hostbridge.HostDesk
import com.hereliesaz.geministrator.hostbridge.HostDeskItem
import com.hereliesaz.geministrator.hostbridge.HostDeskSession
import com.hereliesaz.geministrator.orchestration.OrchestrationPlan
import com.hereliesaz.geministrator.orchestration.OrchestrationPlanStep
import com.hereliesaz.geministrator.orchestration.PlanDecision
import com.hereliesaz.geministrator.orchestration.PlanReviewOutcome
import com.hereliesaz.geministrator.remote.RemoteBridge
import com.hereliesaz.geministrator.remote.RemoteRelayPairing
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** Runs asked for from outside `aive serve`'s own terminal: over A2A, and through the relay. */
class HeadlessOutsideRunsTest {
    private class EmptyDesk : HostDesk {
        override suspend fun waiting(): List<HostDeskItem> = emptyList()
        override suspend fun sessions(): List<HostDeskSession> = emptyList()
        override suspend fun answer(id: String, yes: Boolean): String = "inner:$id"
        override suspend fun remove(sessionId: String): String = "removed"
        override suspend fun recent(): List<String> = emptyList()
    }

    private class MemoryPairing(var pairing: RemoteRelayPairing? = null) : RelayPairingStore {
        override fun read(): RemoteRelayPairing? = pairing
        override fun write(pairing: RemoteRelayPairing) { this.pairing = pairing }
        override fun clear() { pairing = null }
    }

    private val decision = PlanDecision(
        objective = "Ship\u001b[2J it",
        reviewerName = "Reviewer",
        outcome = PlanReviewOutcome(
            plan = OrchestrationPlan(listOf(OrchestrationPlanStep(id = "a", name = "Write", objective = "Write the page", roleId = "writer"))),
            rounds = emptyList(),
        ),
        roleNames = mapOf("writer" to "Writer"),
    )

    private fun directory(name: String): File = Files.createTempDirectory("aive-$name-").toFile()

    private suspend fun PlanDesk.onlyItem(): HostDeskItem = withTimeout(5_000) {
        while (waiting().isEmpty()) delay(5)
        waiting().single()
    }

    @Test
    fun aPlanAskedForFromOutsideWaitsForTheDesk(): Unit = runBlocking {
        val desk = PlanDesk(EmptyDesk(), deskPresent = { true }, declineAfterMillis = 10_000, pollMillis = 5)
        for (yes in listOf(true, false)) {
            val asked = async { desk.ask("another agent", decision) }
            val item = desk.onlyItem()
            assertEquals("another agent", item.origin)
            assertTrue(item.lines.any { it == "Write (Writer): Write the page" }, item.lines.toString())
            assertTrue(item.lines.none { line -> line.any(Char::isISOControl) }, "text from outside cannot drive the terminal")
            desk.answer(item.id, yes)
            assertEquals(yes, asked.await())
            assertTrue(desk.waiting().isEmpty())
        }
        assertEquals("inner:other", desk.answer("other", true))
    }

    @Test
    fun aPlanIsDeclinedWhenNobodyIsThereOrTheRequestIsWithdrawn(): Unit = runBlocking {
        var clock = 0L
        val unattended = PlanDesk(EmptyDesk(), deskPresent = { false }, declineAfterMillis = 100, now = { clock.also { clock += 60 } }, pollMillis = 5)
        assertFalse(withTimeout(5_000) { unattended.ask("another agent", decision) })
        var wanted = true
        val waits = PlanDesk(EmptyDesk(), deskPresent = { false }, declineAfterMillis = null, pollMillis = 5)
        val asked = async { waits.ask("another agent", decision) { wanted } }
        waits.onlyItem()
        wanted = false
        assertFalse(withTimeout(5_000) { asked.await() })
        assertTrue(waits.waiting().isEmpty())
    }

    @Test
    fun aRunCannotStartWithoutAPlanner(): Unit = runBlocking {
        val directory = directory("outside")
        try {
            HeadlessEngine.open(directory, emptyMap()).use { engine ->
                val launches = HeadlessLaunches(engine.runtime, planner = null, reviewer = null, desk = engine.planDesk, say = {})
                val outcome = launches.launch("another agent", ExternalWorkflowLaunchRequest(1, "P", "Ship it"))
                assertEquals("No planning provider is set up in this engine", outcome.failure)
                assertNull(outcome.runId)
                val withdrawn = launches.launch("another agent", ExternalWorkflowLaunchRequest(2, "P", "Ship it")) { false }
                assertEquals("The request was withdrawn", withdrawn.failure)
            }
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun theA2aServerIsOffUntilSwitchedOnAndNeedsItsToken(): Unit = runBlocking {
        val directory = directory("a2a")
        try {
            HeadlessEngine.open(directory, emptyMap()).use { engine ->
                val launches = HeadlessLaunches(engine)
                assertNull(HeadlessA2aServer.startIfEnabled(engine, launches, emptyMap(), directory, port = 0, say = {}))
                fun start() = assertNotNull(
                    HeadlessA2aServer.startIfEnabled(engine, launches, mapOf("AIVE_A2A_SERVER" to "on"), directory, port = 0, say = {}),
                )
                val token = start().use { server ->
                    assertEquals(200, get(server.cardUrl))
                    val token = server.tokenFile.readText()
                    val list = """{"jsonrpc":"2.0","id":1,"method":"GetTask","params":{"id":"none"}}"""
                    assertEquals(401, post(server.baseUrl + "/a2a", list, null))
                    assertEquals(401, post(server.baseUrl + "/a2a", list, "not-the-token"))
                    assertNotEquals(401, post(server.baseUrl + "/a2a", list, token))
                    server.close()
                    token
                }
                start().use { assertEquals(token, it.tokenFile.readText(), "the token outlives a restart") }
            }
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun theRelayPairingIsKeptUntilTheRelayChanges() {
        val store = MemoryPairing()
        val (first, none) = HeadlessRelayHost.pairingFor(store, null)
        assertNull(none)
        assertSame(first, HeadlessRelayHost.pairingFor(store, null).first)
        assertSame(first, HeadlessRelayHost.pairingFor(store, first.relay).first)
        val (moved, replaced) = HeadlessRelayHost.pairingFor(store, "https://relay.example.com")
        assertEquals("https://relay.example.com", moved.relay)
        assertSame(first, replaced)
        assertSame(moved, store.pairing)
        assertFalse(HeadlessRelaySettings.enabled(emptyMap()), "off unless switched on")
        assertFailsWith<IllegalArgumentException> { HeadlessRelaySettings.relay(mapOf("AIVE_REMOTE_RELAY_URL" to "http://relay.example.com")) }
    }

    @Test
    fun theRelayStartsNoRunOnARepositoryAndNamesASourceThatIsNotLinked(): Unit = runBlocking {
        val bridge = RemoteBridge()
        val actions = HeadlessRemoteActions(bridge) { _, _ -> null }
        assertFailsWith<IllegalArgumentException> { actions.launchWorkflow("P", "Ship it", "https://github.com/octo/hello") }
        assertTrue(bridge.pendingLaunches.value.isEmpty())
        val id = actions.launchWorkflow("P", "Ship it", null)
        assertEquals(listOf(id), bridge.pendingLaunches.value.map { it.requestId })
        assertNull(bridge.pendingLaunches.value.single().repository)
        assertFailsWith<IllegalStateException> { actions.prompt("Hello", "openai", null) }
    }

    @Test
    fun thePairingChangesOnlyWhileTheEngineIsStoppedAndTheCodeNeedsATerminal(): Unit = runBlocking {
        val directory = directory("remote")
        try {
            val old = RemoteRelayPairing.generate("https://relay.example.com")
            val store = MemoryPairing(old)
            val deleted = mutableListOf<RemoteRelayPairing>()
            fun command(atTerminal: Boolean = true) = RemoteCommand(atTerminal, emptyMap(), directory, store) { deleted += it; true }
            fun run(vararg args: String, atTerminal: Boolean = true): String {
                val bytes = ByteArrayOutputStream()
                assertEquals(0, command(atTerminal).run(args.asList(), PrintStream(bytes, true, "UTF-8")))
                return bytes.toString("UTF-8")
            }
            assertTrue(old.code in run("code"))
            assertFailsWith<IllegalStateException> { run("code", atTerminal = false) }
            HeadlessEngine.open(directory, emptyMap()).use {
                assertFailsWith<IllegalStateException> { run("pair-again") }
                assertFailsWith<IllegalStateException> { run("off") }
            }
            assertSame(old, store.pairing)
            val again = run("pair-again")
            val fresh = assertNotNull(store.pairing)
            assertNotEquals(old.room, fresh.room)
            assertEquals(old.relay, fresh.relay)
            assertTrue(fresh.code in again && old.code !in again)
            run("off", atTerminal = false)
            assertNull(store.pairing)
            assertEquals(listOf(old, fresh), deleted)
            assertFailsWith<IllegalArgumentException> { run("on") }
        } finally {
            directory.deleteRecursively()
        }
    }

    private fun get(url: String): Int = (URI(url).toURL().openConnection() as HttpURLConnection).responseCode

    private fun post(url: String, body: String, token: String?): Int {
        val connection = URI(url).toURL().openConnection() as HttpURLConnection
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        token?.let { connection.setRequestProperty("Authorization", "Bearer $it") }
        connection.outputStream.use { it.write(body.encodeToByteArray()) }
        return connection.responseCode
    }
}
