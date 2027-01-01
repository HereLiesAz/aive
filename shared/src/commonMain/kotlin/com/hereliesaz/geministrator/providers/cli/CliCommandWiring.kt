package com.hereliesaz.geministrator.providers.cli

import com.hereliesaz.geministrator.commands.COMMAND_TOOL_TIMEOUT_SECONDS
import com.hereliesaz.geministrator.commands.CommandBridge
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** The command-line agents that can be given the app's command tool. The others have no shell and no way to it. */
enum class CliCommandClient { Claude, Codex }

/** The variable a CLI reads its run's token from, where it takes one from the environment. */
const val COMMAND_TOKEN_VARIABLE = "AIVE_COMMAND_TOKEN"

/** One run's address of the app's command tool, and the token only that run has. */
data class CliCommandEndpoint(val url: String, val token: String)

/**
 * One run's command tool for a CLI: the whole [arguments] to run it with, which of them the app wrote and hold nothing a
 * Windows command script would obey ([appWritten]), what its [environment] needs, and the text of the file to put at the
 * path the arguments name ([configFile]), or null when it needs none.
 */
class CliCommandWiring(
    val arguments: List<String>,
    val appWritten: Set<String>,
    val environment: Map<String, String>,
    val configFile: String?,
)

/**
 * [arguments], with the command tool at [url] added. [token] is this run's; [configPath] is where a config file goes,
 * outside the checkout. Null when this CLI cannot be given the tool.
 */
fun CliAgentSpec.withCommandTool(arguments: List<String>, url: String, token: String, configPath: String): CliCommandWiring? {
    val server = CommandBridge.SERVER_NAME
    val timeoutMillis = (COMMAND_TOOL_TIMEOUT_SECONDS * 1000).toString()
    return when (commandClient) {
        CliCommandClient.Claude -> {
            val allowed = arguments.indexOf("--allowedTools")
            if (allowed < 0 || allowed + 1 >= arguments.size) return null
            val tools = "${arguments[allowed + 1]},mcp__${server}__${CommandBridge.TOOL_NAME}"
            val config = buildJsonObject {
                putJsonObject("mcpServers") {
                    putJsonObject(server) {
                        put("type", "http")
                        put("url", url)
                        putJsonObject("headers") { put("Authorization", "Bearer $token") }
                    }
                }
            }.toString()
            CliCommandWiring(
                // `--mcp-config` takes several values, so the next argument is an option and not one of the task's.
                arguments = arguments.take(allowed) + listOf("--mcp-config", configPath, "--allowedTools", tools) + arguments.drop(allowed + 2),
                appWritten = emptySet(),
                // A question may wait ten minutes for its answer, longer than Claude Code waits for a quiet tool by itself.
                environment = mapOf("MCP_TOOL_TIMEOUT" to timeoutMillis, "CLAUDE_CODE_MCP_TOOL_IDLE_TIMEOUT" to timeoutMillis),
                configFile = config,
            )
        }
        CliCommandClient.Codex -> {
            val settings = listOf(
                "mcp_servers.$server.url=$url",
                "mcp_servers.$server.bearer_token_env_var=$COMMAND_TOKEN_VARIABLE",
                // Codex's own approval is not asked: the app asks, for every command.
                "mcp_servers.$server.default_tools_approval_mode=approve",
                "mcp_servers.$server.tool_timeout_sec=$COMMAND_TOOL_TIMEOUT_SECONDS",
            )
            val after = arguments.indexOf("exec") + 1
            CliCommandWiring(
                arguments = arguments.take(after) + settings.flatMap { listOf("-c", it) } + arguments.drop(after),
                appWritten = settings.toSet(),
                environment = mapOf(COMMAND_TOKEN_VARIABLE to token),
                configFile = null,
            )
        }
        null -> null
    }
}
