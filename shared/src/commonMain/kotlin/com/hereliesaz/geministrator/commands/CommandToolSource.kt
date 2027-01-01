package com.hereliesaz.geministrator.commands

import com.hereliesaz.geministrator.mcp.McpToolOffer
import com.hereliesaz.geministrator.mcp.McpToolOutcome
import com.hereliesaz.geministrator.mcp.McpToolSource
import com.hereliesaz.geministrator.mcp.McpToolbox
import com.hereliesaz.geministrator.providers.AgentTaskRequest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The tool's arguments: one command. */
val COMMAND_INPUT_SCHEMA: JsonObject = buildJsonObject {
    put("type", "object")
    put("properties", buildJsonObject { put("command", buildJsonObject { put("type", "string") }) })
    put("required", buildJsonArray { add("command") })
}

/** The command in [arguments], or empty when there is none: [CommandBridge] refuses that. */
fun commandArgument(arguments: JsonObject): String = (arguments["command"] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()

/**
 * [inner] with the command tool for every model that can call one and may run a command ([commandCaller]). What keeps a
 * command from running is the person's answer. A script in the sandbox cannot reach it.
 */
class CommandToolSource(private val inner: McpToolSource, private val bridge: CommandBridge) : McpToolSource {
    override suspend fun toolbox(runKey: String): McpToolbox? = inner.toolbox(runKey)

    override fun adding(toolbox: McpToolbox?, request: AgentTaskRequest): McpToolbox? {
        val beside = inner.adding(toolbox, request)
        if (!bridge.shell.available) return beside
        val caller = request.commandCaller() ?: return beside
        return WithCommands(beside, caller)
    }

    private inner class WithCommands(private val beside: McpToolbox?, private val caller: CommandCaller) : McpToolbox {
        private val offer = McpToolOffer(
            name = CommandBridge.TOOL_NAME,
            description = bridge.description(),
            inputSchema = COMMAND_INPUT_SCHEMA,
            serverId = CommandBridge.SERVER_ID,
            serverName = CommandBridge.SERVER_NAME,
            toolName = CommandBridge.TOOL_NAME,
            destructive = true,
        )
        override val offers: List<McpToolOffer> = beside?.offers.orEmpty().filter { it.name != offer.name } + offer
        override val secretGuidance: String get() = beside?.secretGuidance.orEmpty()

        override suspend fun call(offerName: String, arguments: JsonObject): McpToolOutcome {
            if (offerName != offer.name && beside != null) return beside.call(offerName, arguments)
            val answer = if (offerName == offer.name) bridge.run(caller, commandArgument(arguments)) else CommandAnswer("There is no tool '$offerName'.", isError = true)
            return McpToolOutcome(offerName, offer.serverId, offer.serverName, offerName, answer.text, answer.isError)
        }
    }
}
