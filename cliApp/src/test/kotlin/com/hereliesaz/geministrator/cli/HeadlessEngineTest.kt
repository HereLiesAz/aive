package com.hereliesaz.geministrator.cli

import com.hereliesaz.geministrator.launchSavedWorkflow
import com.hereliesaz.geministrator.control.ControlErrorCode
import com.hereliesaz.geministrator.control.ControlException
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.mcpbridge.ControlUnreachable
import java.nio.file.Files
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class HeadlessEngineTest {
    @Test fun argumentValidationIsStrict() {
        assertEquals(HeadlessRunOptions("Ship", null, "Headless"), HeadlessRunArguments.parse(listOf("--objective", "Ship")))
        assertEquals(HeadlessRunOptions("Inspect", "audit", "Ops"), HeadlessRunArguments.parse(
            listOf("--hive", "audit", "--objective", "Inspect", "--project", "Ops"),
        ))
        assertFailsWith<IllegalArgumentException> { HeadlessRunArguments.parse(emptyList()) }
        assertFailsWith<IllegalArgumentException> { HeadlessRunArguments.parse(listOf("--objective", "x", "--objective", "y")) }
        assertFailsWith<IllegalArgumentException> { HeadlessRunArguments.parse(listOf("--hive")) }
        assertFailsWith<IllegalArgumentException> { HeadlessRunArguments.parse(listOf("--secret", "no")) }
        assertEquals(null, HeadlessRunArguments.parse(listOf("--objective", "Ship")).repository, "unlinked unless one is named")
    }

    @Test
    fun aRunLinksTheRepositoryThePersonNames() {
        fun named(text: String) = HeadlessRunArguments.parse(listOf("--objective", "Ship", "--repository", text)).repository
        val github = checkNotNull(named("octo/hello"))
        assertEquals(listOf("octo", "hello", "https://github.com/octo/hello"), listOf(github.owner, github.name, github.remoteUrl))
        assertEquals("https://gitlab.com/group/sub/app", named("https://user:tok@gitlab.com/group/sub/app.git")?.remoteUrl)
        assertEquals(com.hereliesaz.geministrator.domain.RepositorySource.GitLab, named("git@gitlab.com:group/app.git")?.source)
        assertFailsWith<IllegalArgumentException> { named("https://example.com/a/b") }
        val folder = Files.createTempDirectory("aive-linked-").toFile()
        try {
            assertFailsWith<IllegalArgumentException> { named(folder.path) }
            java.io.File(folder, ".git").mkdir()
            assertEquals(folder.canonicalPath, named(folder.path)?.localPath)
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test fun providerSecretsComeOnlyFromEnvironmentAndNeverFromAConfigFile() {
        val keys = HeadlessCredentials.providers(mapOf(
            "OPENAI_API_KEY" to "  test-openai  ",
            "ANTHROPIC_API_KEY" to " ",
            "GITHUB_TOKEN" to "gh-secret",
        ))
        assertEquals(mapOf("openai" to "test-openai"), keys)
        assertEquals(mapOf("github" to "gh-secret"), HeadlessCredentials.repositories(mapOf("GITHUB_TOKEN" to "gh-secret")))
        assertTrue("gh-secret" !in keys.values)
    }

    @Test
    fun anEngineRemembersUnderItsOwnDirectoryAndOneThatOnlyLooksKeepsNothing(): Unit = runBlocking {
        val looked = Files.createTempDirectory("aive-headless-looked-").toFile()
        val ran = Files.createTempDirectory("aive-headless-remembers-").toFile()
        try {
            HeadlessEngine.open(looked, emptyMap(), lookOnly = true).use {}
            assertTrue(!java.io.File(looked, "memory").exists())
            HeadlessEngine.open(ran, emptyMap()).use {}
            assertTrue(java.io.File(ran, "memory/banks").isDirectory)
        } finally {
            looked.deleteRecursively()
            ran.deleteRecursively()
        }
    }

    @Test fun localControlServerUsesTheHeadlessStateAndRejectsBadCredentials(): Unit = runBlocking {
        val directory = Files.createTempDirectory("aive-headless-control-").toFile()
        try {
            HeadlessEngine.open(directory, emptyMap()).use { engine ->
                HeadlessControlServer.start(engine, directory, port = 0).use { server ->
                    val client = HeadlessConnection.transport(directory, emptyMap())
                    val status = client.send("GET", "/status", null)
                    assertEquals(200, status.status)
                    assertEquals("The Aive", Json.parseToJsonElement(status.body)
                        .let { it as kotlinx.serialization.json.JsonObject }["result"]
                        .let { it as kotlinx.serialization.json.JsonObject }["app"]?.jsonPrimitive?.content)
                    val wrong = com.hereliesaz.geministrator.mcpbridge.HttpControlTransport(server.address, { "wrong-token" })
                    assertEquals(401, wrong.send("GET", "/status", null).status)
                }
            }
        } finally {
            directory.deleteRecursively()
        }
        Unit
    }

    @Test fun separateEngineProcessCannotOwnTheSameStateDirectory(): Unit = runBlocking {
        val directory = Files.createTempDirectory("aive-headless-lock-").toFile()
        try {
            HeadlessEngine.open(directory, emptyMap()).use {
                assertFailsWith<IllegalStateException> {
                    runBlocking { HeadlessEngine.open(directory, emptyMap()) }
                }
            }
        } finally {
            directory.deleteRecursively()
        }
        Unit
    }

    @Test fun humanApprovalTaskActuallyRunsAndSurvivesRestartWithoutDesktopApp(): Unit = runBlocking {
        val directory = Files.createTempDirectory("aive-headless-run-").toFile()
        try {
            val runId = HeadlessEngine.open(directory, emptyMap()).use { engine ->
                val hive = engine.controlHost.createHive(buildJsonObject {
                    put("name", "Human gate")
                    put("creatures", buildJsonArray {
                        add(buildJsonObject { put("id", "gate"); put("name", "Approve"); put("kind", "approval") })
                    })
                })
                val id = hive["id"]!!.jsonPrimitive.content
                // The control API requires a queen for every swarm. This single-gate fixture
                // deliberately has no model or queen, so it cannot launch through that boundary.
                val denial = assertFailsWith<ControlException> {
                    engine.controlHost.startRun(buildJsonObject {
                        put("hiveId", id)
                        put("objective", "Check the approval boundary")
                        put("projectName", "Headless test")
                    })
                }
                assertEquals(ControlErrorCode.InvalidArgument, denial.code)

                // Exercise the provider-free approval engine directly, without relaxing
                // the public control API's queen requirement.
                val definition = engine.runtime.persistence.definitions.get(WorkflowDefinitionId(id))!!
                engine.runtime.launchSavedWorkflow(
                    definition = definition,
                    projectName = "Headless test",
                    objective = "Check the approval boundary",
                )
                val runId = engine.runtime.persistence.projects.all()
                    .flatMap { engine.runtime.persistence.runs.byProject(it.id) }.single().id
                withTimeout(15_000) {
                    while (engine.runtime.persistence.runs.get(runId)?.taskRuns
                        ?.get(TaskDefinitionId("gate"))?.status != TaskRunStatus.AwaitingApproval
                    ) delay(100)
                }
                // The HTTP control surface cannot decide this gate; the owner terminal calls the runtime.
                engine.runtime.approveTask(TaskDefinitionId("gate"))
                withTimeout(15_000) {
                    while (engine.runtime.persistence.runs.get(runId)?.status != WorkflowRunStatus.Completed) {
                        delay(100)
                    }
                }
                runId
            }
            HeadlessEngine.open(directory, emptyMap()).use { reopened ->
                assertEquals(WorkflowRunStatus.Completed, reopened.runtime.persistence.runs.get(runId)?.status)
                assertEquals("The Aive", reopened.controlHost.status()["app"]?.jsonPrimitive?.content)
            }
        } finally {
            directory.deleteRecursively()
        }
        Unit
    }

    @Test fun followingKeepsUpWithEveryLiveRunAndADecisionReachesTheRunItNames(): Unit = runBlocking {
        val directory = Files.createTempDirectory("aive-headless-follow-").toFile()
        try {
            HeadlessEngine.open(directory, emptyMap()).use { engine ->
                val hive = engine.controlHost.createHive(buildJsonObject {
                    put("name", "Human gate")
                    put("creatures", buildJsonArray {
                        add(buildJsonObject { put("id", "gate"); put("name", "Approve"); put("kind", "approval") })
                    })
                })
                val definition = engine.runtime.persistence.definitions.get(WorkflowDefinitionId(hive["id"]!!.jsonPrimitive.content))!!
                engine.runtime.launchSavedWorkflow(definition = definition, projectName = "Follow", objective = "First")
                engine.runtime.launchSavedWorkflow(definition = definition, projectName = "Follow", objective = "Second", show = false)
                val runs = engine.runtime.liveSwarms.value.map { it.run.id }
                assertEquals(2, runs.size)

                // With no terminal both are named, nothing is approved, and the command ends for a person.
                val unattended = StringBuilder()
                assertEquals(4, withTimeout(30_000) { HeadlessForeground(engine, console = null, output = unattended).follow() })
                runs.forEach { assertTrue("Human approval required for gate in ${it.value}" in unattended, unattended.toString()) }

                // The same step waits in both: the console must be told which.
                val approves = KeeperConsole { "APPROVE gate" }
                val foreground = HeadlessForeground(engine, approves, StringBuilder())
                assertFailsWith<IllegalArgumentException> { foreground.approve("gate", approves) }
                assertTrue(foreground.approve("${runs[1].value} gate", approves))
                assertEquals(TaskRunStatus.AwaitingApproval, engine.runtime.persistence.runs.get(runs[0])?.taskRuns?.get(TaskDefinitionId("gate"))?.status)

                assertEquals(0, withTimeout(30_000) { foreground.follow() })
                assertEquals(WorkflowRunStatus.Completed, engine.runtime.persistence.runs.get(runs[0])?.status)
            }
        } finally {
            directory.deleteRecursively()
        }
        Unit
    }

    @Test fun serveTicksSchedulesAndAStartedHiveStillWaitsAtItsApprovalGate(): Unit = runBlocking {
        val directory = Files.createTempDirectory("aive-headless-schedule-").toFile()
        try {
            HeadlessEngine.open(directory, emptyMap()).use { engine ->
                // Hosts are told about schedules here (the call answers instead of "unavailable").
                assertTrue("schedules" in engine.hostBridge.schedulesList())
                val hive = engine.controlHost.createHive(buildJsonObject {
                    put("name", "Scheduled gate")
                    put("creatures", buildJsonArray {
                        add(buildJsonObject { put("id", "gate"); put("name", "Approve"); put("kind", "approval") })
                    })
                })
                val hiveId = hive["id"]!!.jsonPrimitive.content
                engine.scheduleStore.put(
                    com.hereliesaz.geministrator.workflow.schedule.WorkflowSchedule(
                        id = "s1", workflowId = hiveId, name = "Nightly", objective = "Check the gate",
                        cadence = com.hereliesaz.geministrator.workflow.schedule.ScheduleCadence.daily(3),
                        createdAtEpochMillis = System.currentTimeMillis(), runNowRequested = true,
                    ),
                )
                engine.startSchedules()
                withTimeout(30_000) {
                    while (engine.runtime.persistence.projects.all()
                        .flatMap { engine.runtime.persistence.runs.byProject(it.id) }
                        .none { it.taskRuns[TaskDefinitionId("gate")]?.status == TaskRunStatus.AwaitingApproval }
                    ) delay(200)
                }
                // Nothing approved it: the ticker only starts what is due, as drawn.
                assertTrue(engine.runtime.persistence.projects.all()
                    .flatMap { engine.runtime.persistence.runs.byProject(it.id) }.none { it.status == WorkflowRunStatus.Completed })
                engine.scheduleStore.remove("s1")
            }
        } finally {
            directory.deleteRecursively()
        }
        Unit
    }

    @Test fun closingTheEngineTwiceIsHarmlessAsTheShutdownHookMay(): Unit = runBlocking {
        val directory = Files.createTempDirectory("aive-headless-close").toFile()
        try {
            val engine = HeadlessEngine.open(directory, emptyMap())
            engine.close()
            engine.close()
            HeadlessEngine.open(directory, emptyMap()).close()
        } finally {
            directory.deleteRecursively()
        }
        assertTrue(interactiveConsole(null) == null)
    }

    @Test fun clientDoesNotFallBackToTheGraphicalDesktopControlServer() {
        val directory = Files.createTempDirectory("aive-headless-discovery-").toFile()
        try {
            assertFailsWith<ControlUnreachable> { HeadlessConnection.transport(directory, emptyMap()) }
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun aSwitchedOffSourceIsNotBuiltIntoAHeadlessProvider() {
        io.ktor.client.HttpClient(io.ktor.client.engine.cio.CIO).use { client ->
            val built = headlessProviders(mapOf("openai" to "k", "anthropic" to "k"), emptyMap(), client) { it != "openai" }
                .map { it.id.value }
            assertTrue("openai" !in built, "switched off: $built")
            assertTrue("anthropic" in built, "left on: $built")
        }
    }

    @Test fun theDefaultPortIsNoneOfTheOnesTheDesktopUses() {
        assertTrue(HeadlessControlServer.DEFAULT_PORT !in 41241..41245)
    }
}
