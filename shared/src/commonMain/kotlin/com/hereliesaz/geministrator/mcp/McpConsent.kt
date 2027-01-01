package com.hereliesaz.geministrator.mcp

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

enum class McpConsentDecision {
    /** Allow this server's tools, or the secret asked about, for the rest of this run. */
    AllowForRun,

    /** Allow this server's tools from now on (its "Always allow" setting), or this tool to have the secret asked about. */
    AllowAlways,
    Deny,
}

/** The first tool call a run makes to a server the keeper has not always allowed, or the first that would send it a [secret]. */
data class McpConsentRequest(
    val serverId: String,
    val serverName: String,
    val serverLocation: String,
    val toolName: String,
    /** The call's arguments, shortened: what would leave the device. */
    val argumentsPreview: String,
    /** The workflow run (or, outside one, the task run) the consent covers. */
    val runKey: String,
    /** The kept secret this call would send ([KeptSecret.name]): the question is then whether this tool may have it. Null when it is about the call. */
    val secret: String? = null,
)

/** Asks the keeper whether a server's tools may run. Reachability or a listing is never consent. */
fun interface McpConsentGate {
    suspend fun decide(request: McpConsentRequest): McpConsentDecision

    companion object {
        /** No keeper to ask: every call to a server not always allowed is refused. */
        val DenyUnasked: McpConsentGate = McpConsentGate { McpConsentDecision.Deny }
    }
}

/**
 * The approval gate the app shows: one question at a time in [pending], answered with [answer].
 * Unanswered questions are refused after [timeoutMillis], so a run never waits forever on a
 * window nobody is looking at.
 */
class PromptingMcpConsentGate(
    private val timeoutMillis: Long = 10 * 60_000L,
) : McpConsentGate {
    private val queue = Mutex()
    private val current = MutableStateFlow<Pair<McpConsentRequest, CompletableDeferred<McpConsentDecision>>?>(null)
    private val _pending = MutableStateFlow<McpConsentRequest?>(null)

    /** The question waiting for the keeper, or null. */
    val pending: StateFlow<McpConsentRequest?> = _pending.asStateFlow()

    override suspend fun decide(request: McpConsentRequest): McpConsentDecision = queue.withLock {
        val answer = CompletableDeferred<McpConsentDecision>()
        current.value = request to answer
        _pending.value = request
        try {
            withTimeoutOrNull(timeoutMillis) { answer.await() } ?: McpConsentDecision.Deny
        } finally {
            current.value = null
            _pending.value = null
        }
    }

    /** The keeper's answer to [pending]; ignored when nothing is waiting. */
    fun answer(decision: McpConsentDecision) {
        current.value?.second?.complete(decision)
    }

    /** As [answer], only while [request] is still the one waiting; false when it is not. */
    fun answer(request: McpConsentRequest, decision: McpConsentDecision): Boolean {
        val (asked, reply) = current.value ?: return false
        return asked == request && reply.complete(decision)
    }
}

/**
 * What the approval shows of a call's [arguments]: the first [maxChars] characters and, when there is more, how many
 * characters there are in all and a fingerprint of the whole text, so a long argument cannot hide its tail.
 */
internal fun mcpArgumentsPreview(arguments: kotlinx.serialization.json.JsonObject, maxChars: Int = 600): String {
    val text = arguments.toString()
    if (text.length <= maxChars) return text
    var hash = -0x340d631b7bdddcdbL
    for (char in text) {
        hash = hash xor char.code.toLong()
        hash *= 0x100000001b3L
    }
    return text.take(maxChars) + "… [${text.length} characters in all, fingerprint ${hash.toULong().toString(16).padStart(16, '0')}]"
}

/** A lower-to-upper or acronym-to-word boundary inside a camelCase tool name. */
private val CAMEL_BOUNDARY = Regex("(?<=[a-z0-9])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])")

private val DESTRUCTIVE_WORDS = Regex("(^|[^a-z])(delete|remove|drop|destroy|wipe|erase|purge|truncate|overwrite)([^a-z]|$)")

/**
 * True when a tool's name or its (untrusted) annotation says it destroys data. Only ever used to ask more often:
 * such a call needs its own approval even after the server was allowed for the run. A server that says nothing is
 * judged by its name alone.
 */
internal fun mcpLooksDestructive(toolName: String, annotations: kotlinx.serialization.json.JsonObject?): Boolean {
    val hint = (annotations?.get("destructiveHint") as? kotlinx.serialization.json.JsonPrimitive)?.content
    return hint == "true" || DESTRUCTIVE_WORDS.containsMatchIn(toolName.split(CAMEL_BOUNDARY).joinToString("_").lowercase())
}
