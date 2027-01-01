package com.hereliesaz.geministrator.commands

import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.providers.AgentOrchestrationContext
import com.hereliesaz.geministrator.providers.AgentTaskRequest
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CommandBridgeTest {
    private val ran = mutableListOf<Pair<String, String>>()
    private val shell = object : CommandShell {
        override val name = "a test shell"
        override suspend fun scratchFolder(hiveKey: String) = "/scratch/$hiveKey"
        override suspend fun run(command: String, folder: String): CommandResult {
            ran += command to folder
            return CommandResult(0, "done")
        }
    }
    private val asked = mutableListOf<CommandRequest>()
    private var answer = CommandDecision.Deny
    private val grants = CommandGrants()
    private val bridge = CommandBridge(shell, { request -> asked += request; answer }, grants = grants)
    private val builder = CommandCaller("hive-1", "builder", "Builder")
    private val antagonist = CommandCaller("hive-1", "antagonist", "Antagonist")

    @Test
    fun nothingRunsWithoutAYes() = runBlocking {
        val refused = bridge.run(builder, "ls")

        assertTrue(refused.isError)
        assertTrue(ran.isEmpty())
        assertEquals("ls", asked.single().command)
        assertEquals("/scratch/hive-1", asked.single().folder)
    }

    @Test
    fun oneYesIsForOneCommand() = runBlocking {
        answer = CommandDecision.Once
        assertFalse(bridge.run(builder, "ls", "/w").isError)
        bridge.run(builder, "ls", "/w")

        assertEquals(2, asked.size)
        assertEquals(listOf("ls" to "/w", "ls" to "/w"), ran)
    }

    @Test
    fun aRoleAllowedForAHiveIsNotAskedAgainThereButIsElsewhere() = runBlocking {
        answer = CommandDecision.RoleForHive
        bridge.run(builder, "ls")
        bridge.run(builder, "pwd")
        assertEquals(1, asked.size)

        bridge.run(builder.copy(hiveKey = "hive-2"), "ls")
        bridge.run(builder.copy(roleId = "reviewer"), "ls")
        assertEquals(3, asked.size)

        grants.forgetHive("hive-1")
        bridge.run(builder, "ls")
        assertEquals(4, asked.size)
    }

    @Test
    fun theQuestionNamesTheHive() = runBlocking {
        bridge.run(builder.copy(hiveName = "Ledger"), "ls")

        assertEquals("Ledger", asked.single().hiveName)
        val context = AgentOrchestrationContext(projectName = "Ledger")
        assertEquals("Ledger", AgentTaskRequest(TaskRunId("t"), "do", "", emptyList(), orchestrationContext = context).commandCaller()?.hiveName)
    }

    @Test
    fun anAnswerToAGoneQuestionNeverLandsOnALikeOne() = runBlocking {
        val gate = PromptingCommandGate()
        val gone = CommandRequest("Builder", "ls", "/w", mayAllowRole = true)
        val waiting = CommandRequest("Builder", "ls", "/w", mayAllowRole = true)
        val decided = async { gate.decide(waiting) }
        gate.pending.first { it != null }

        assertFalse(gate.answer(gone, CommandDecision.Once))
        assertTrue(gate.answer(waiting, CommandDecision.Deny))
        assertEquals(CommandDecision.Deny, decided.await())
    }

    @Test
    fun theAntagonistIsAskedEveryTimeWhateverIsAnswered() = runBlocking {
        answer = CommandDecision.RoleForHive
        bridge.run(antagonist, "ls")
        bridge.run(antagonist, "ls")

        assertEquals(2, asked.size)
        assertTrue(asked.none { it.mayAllowRole })
    }

    @Test
    fun whatCouldHideInACommandIsWrittenOutAndAnEmptyOneIsNeverAsked() = runBlocking {
        assertTrue(bridge.run(builder, "  ").isError)
        assertTrue(asked.isEmpty())
        bridge.run(builder, "echo a\u202eb")

        assertEquals("echo a\\u{202e}b", asked.single().command)
    }

    @Test
    fun aRequestAwaitingItsPlanOrAllowedNoToolsCallsNothing() {
        val request = AgentTaskRequest(TaskRunId("t"), "do", "", emptyList())
        assertNotNull(request.commandCaller())
        assertNull(request.copy(requirePlanApproval = true).commandCaller())
        assertNull(request.copy(allowedTools = emptyList()).commandCaller())
        assertNull(request.copy(allowedTools = listOf("search")).commandCaller())
        assertNotNull(request.copy(allowedTools = listOf(CommandBridge.TOOL_NAME)).commandCaller())
    }

    @Test
    fun theServerAnswersOnlyARunsOwnTokenAndItsCallStillAsks() = runBlocking {
        CommandMcpServer(bridge).use { server ->
            val session = assertNotNull(server.open(builder, "/w"))
            val headers = mapOf("Authorization" to "Bearer ${session.token}")
            val call = """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"run_command","arguments":{"command":"ls"}}}"""

            assertEquals(401, server.answer(mapOf("Authorization" to "Bearer nothing"), call).status)
            answer = CommandDecision.Once
            val response = server.answer(headers, call)
            val result = assertNotNull(Json.parseToJsonElement(response.body).jsonObject["result"]).jsonObject
            assertEquals("false", result["isError"].toString())
            assertEquals(listOf("ls" to "/w"), ran)
            assertEquals(202, server.answer(headers, """{"jsonrpc":"2.0","method":"notifications/initialized"}""").status)

            session.close()
            assertEquals(401, server.answer(headers, call).status)
        }
    }
}
