package com.hereliesaz.geministrator.providers.cli

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CliCommandWiringTest {
    private val url = "http://127.0.0.1:5000/mcp"
    private val token = "0a1b2c"

    @Test
    fun claudeIsAllowedTheOneToolAndItsTokenIsNeverOnTheCommandLine() {
        val plain = CliAgentSpecs.Claude.arguments(CliRunMode.ReadOnly, "/w", "task")
        val wired = assertNotNull(CliAgentSpecs.Claude.withCommandTool(plain, url, token, "/tmp/tool.json"))

        assertEquals("Read,Glob,Grep,mcp__aive__run_command", wired.arguments[wired.arguments.indexOf("--allowedTools") + 1])
        assertEquals("/tmp/tool.json", wired.arguments[wired.arguments.indexOf("--mcp-config") + 1])
        assertEquals("Bash,WebFetch,WebSearch", wired.arguments[wired.arguments.indexOf("--disallowedTools") + 1])
        assertFalse(wired.arguments.any { token in it })
        assertTrue("Bearer $token" in assertNotNull(wired.configFile) && url in wired.configFile.orEmpty())
        assertEquals("1200000", wired.environment["MCP_TOOL_TIMEOUT"])
    }

    @Test
    fun codexReadsItsTokenFromTheEnvironmentAndItsOwnApprovalIsNotAsked() {
        val plain = CliAgentSpecs.Codex.arguments(CliRunMode.EditFiles, "/w", "task")
        val wired = assertNotNull(CliAgentSpecs.Codex.withCommandTool(plain, url, token, "/tmp/tool.json"))

        assertTrue("mcp_servers.aive.url=$url" in wired.appWritten)
        assertTrue("mcp_servers.aive.default_tools_approval_mode=approve" in wired.appWritten)
        assertTrue(wired.arguments.containsAll(wired.appWritten))
        assertEquals("exec", wired.arguments.first())
        assertEquals("-", wired.arguments.last())
        assertFalse(wired.arguments.any { token in it })
        assertEquals(token, wired.environment[COMMAND_TOKEN_VARIABLE])
        assertNull(wired.configFile)
    }

    @Test
    fun aCliThatTakesNoToolIsGivenNone() {
        CliAgentSpecs.all.filter { it.commandClient == null }.forEach { spec ->
            assertNull(spec.withCommandTool(listOf("-p"), url, token, "/tmp/tool.json"), spec.id)
        }
    }
}
