package com.hereliesaz.geministrator.mcp

import com.russhwolf.settings.MapSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Opt-in acceptance test against a real MCP server (docs/architecture/MCP_HOST.md, "Verification"). It is skipped
 * unless a server is named:
 *
 * - `AIVE_LIVE_MCP_URL` (Streamable HTTP, with `AIVE_LIVE_MCP_TOKEN` when it wants one), or
 * - `AIVE_LIVE_MCP_COMMAND` (a local server, split as Settings splits it: no shell).
 *
 * That connects and lists the tools. To call one as well, name it in `AIVE_LIVE_MCP_TOOL`, with its arguments as a
 * JSON object in `AIVE_LIVE_MCP_ARGS`; choose a tool that only reads. Naming the tool is the consent for that one
 * call: the test's gate refuses every other.
 */
class McpLiveServerTest {
    private fun env(name: String): String? = System.getenv(name)?.trim()?.takeIf(String::isNotEmpty)

    @Test
    fun aRealServerListsItsToolsAndAnswersTheNamedOne() = runBlocking<Unit> {
        val url = env("AIVE_LIVE_MCP_URL")
        val command = env("AIVE_LIVE_MCP_COMMAND")
        org.junit.Assume.assumeTrue("no live MCP server is named", url != null || command != null)
        val named = env("AIVE_LIVE_MCP_TOOL")
        val http = HttpClient(CIO)
        val host = McpHost(
            store = McpServerStore(MapSettings()),
            vault = InMemoryMcpCredentialVault(),
            transports = DefaultMcpTransportFactory(http, DesktopMcpStdioLauncher),
            consent = McpConsentGate { request ->
                if (request.toolName == named) McpConsentDecision.AllowForRun else McpConsentDecision.Deny
            },
            stdioSupported = true,
        )
        try {
            val server = if (url != null) {
                host.addHttpServer("Live", url, env("AIVE_LIVE_MCP_TOKEN"))
            } else {
                host.addStdioServer("Live", McpCommandLine.split(command!!))
            }
            val tools = host.check(server.id).getOrThrow()
            assertTrue(tools.isNotEmpty(), "the server lists no tool")
            if (named != null) {
                val toolbox = requireNotNull(host.toolbox("live")) { "no toolbox for a server that lists tools" }
                val offer = requireNotNull(toolbox.offers.firstOrNull { it.toolName == named }) {
                    "no tool named $named; the server offers ${tools.joinToString { it.name }}"
                }
                val arguments: JsonObject = Json.parseToJsonElement(env("AIVE_LIVE_MCP_ARGS") ?: "{}").jsonObject
                val outcome = toolbox.call(offer.name, arguments)
                assertFalse(outcome.isError, outcome.rawText.take(2_000))
                assertTrue(outcome.text.startsWith("⟦external tool result"), "a result is fenced as external content")
            }
        } finally {
            host.close()
            http.close()
        }
    }
}
