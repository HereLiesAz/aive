package com.hereliesaz.geministrator.providers

import com.hereliesaz.geministrator.memory.characterCount
import kotlinx.serialization.json.JsonObject

/**
 * What the keeper's consent rule did for one action (docs/architecture/HABITS_AS_MEMORY.md, section 6: "an action is a memory").
 * A fact recorded with the action, never a verdict on it: whether the original needed approval is what a later rerun reads.
 */
enum class ActionGate {
    /** Nothing was asked: the action ran without a consent step (or was refused before one applied). */
    None,

    /** The server was already allowed for good (`alwaysAllowed`), or the keeper allowed it for good at this call. */
    McpConsentAlways,

    /** The keeper had allowed the server for this run, or allowed it for this run at this call. */
    McpConsentRun,

    /** The tool looks destructive: the keeper approved this one call alone. */
    McpConsentEach,
}

/**
 * One thing an agent did, as the structured event the app saw: an MCP tool call is the first path (`AgentEvent.ActionPerformed`).
 * It is the body of an action memory: banked as a canonical text ([ActionFrameText]) by the memory session observer, and later the
 * source of a replayable body kept in the procedure sidecar (never in a memory node).
 */
data class ActionRecord(
    /** `mcp:<server id>/<tool>`: the server's id (stable, never a name the keeper can change) and the tool, with characters outside `[A-Za-z0-9._:/-]` as `_` ([operationOf]). */
    val operation: String,
    /** The arguments the model sent, exactly as sent. Nothing is scrubbed or cut. */
    val args: JsonObject,
    /** What the server returned, without the fence the model was shown, as the server returned it. */
    val resultText: String,
    val isError: Boolean,
    val gate: ActionGate,
    /** The tool says, or its name suggests, it destroys data (`McpToolOffer.destructive`): a declared effect. */
    val effectHint: Boolean,
    val startedAt: Long,
    val finishedAt: Long,
) {
    init {
        require(operation.isNotEmpty() && operation.none { it.isWhitespace() }) { "An action's operation is one token" }
        require(finishedAt >= startedAt) { "An action finishes after it starts" }
    }

    /**
     * True when [args] is small enough to keep as a replayable body in the sidecar (a content-addressed artifact holds at most
     * [MAX_REPLAY_ARGS_CHARS]). The record keeps the arguments whole either way; this only says whether a body can be made from them.
     */
    val replayable: Boolean get() = args.toString().characterCount() <= MAX_REPLAY_ARGS_CHARS

    companion object {
        /** The size of the sidecar's procedure artifact (64 KiB), counted in characters of the arguments' JSON. */
        const val MAX_REPLAY_ARGS_CHARS: Int = 64 * 1024

        /** The operation for [toolName] on the MCP server [serverId]. */
        fun operationOf(serverId: String, toolName: String): String =
            "mcp:" + serverId.sanitizedForOperation() + "/" + toolName.sanitizedForOperation()

        /** The operation for [toolName] of the CLI agent [agentId] (`cli:<agent>/<tool>`): its own tool, not one the app's MCP host carried out. */
        fun cliOperationOf(agentId: String, toolName: String): String =
            "cli:" + agentId.sanitizedForOperation() + "/" + toolName.sanitizedForOperation()

        /** True when the app's MCP host carried the action out, which is the only kind its executor can carry out again. */
        fun isMcp(operation: String): Boolean = operation.startsWith("mcp:")

        private fun String.sanitizedForOperation(): String =
            map { if (it.code < 128 && (it.isLetterOrDigit() || it in "._:/-")) it else '_' }.joinToString("").ifEmpty { "_" }
    }
}
