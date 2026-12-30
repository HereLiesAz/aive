package com.hereliesaz.geministrator.remotejoin

import com.hereliesaz.geministrator.control.ControlErrorCode
import com.hereliesaz.geministrator.control.ControlException
import com.hereliesaz.geministrator.control.ControlRedaction
import com.hereliesaz.geministrator.hostbridge.HostBridgeEngine
import com.hereliesaz.geministrator.hostbridge.HostRequestInbox
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

class RemoteRequest(val method: String, val path: String, val headers: Map<String, String>, val body: String)
class RemoteResponse(val status: Int, val body: String)

/**
 * What a program on another computer may ask, once the connection is TLS and the address is allowed (docs/THREAT_MODEL.md, "Joining from
 * another computer"). It is a **subset** of the tie-in: list the roles that can be joined, join with a pairing code, and then the
 * session calls (status, next task, result, changes, read file, ask, leave) with the session's own key. Nothing else is reachable: no memory, schedules,
 * Store, repositories, proposals, kit attach, hive or run control, and no route that answers a request. Everything that arrives is
 * untrusted content exactly as over loopback: [HostBridgeEngine] clips, scrubs and files it.
 *
 * A session that joined from one address is served only from that address afterwards.
 */
class RemoteJoinHandler(
    private val bridge: HostBridgeEngine,
    private val codes: PairingCodes,
    private val now: () -> Long,
    private val audit: (String) -> Unit,
    perAddressPerMinute: Int = 120,
    overallPerMinute: Int = 600,
) {
    private val perAddress = SlidingWindow(perAddressPerMinute, 60_000L, now)
    private val overall = SlidingWindow(overallPerMinute, 60_000L, now)
    private val origins = ConcurrentHashMap<String, String>()
    private val json = Json { ignoreUnknownKeys = true }

    /** The ids of sessions that joined through this listener and may still be live. */
    fun remoteSessionIds(): Set<String> = origins.keys.toSet()

    suspend fun handle(request: RemoteRequest, peer: String): RemoteResponse {
        return try {
            if (!overall.tryTake("*") || !perAddress.tryTake(peer)) fail(ControlErrorCode.Conflict, "Too many requests. Slow down.", 429)
            val lower = request.headers.mapKeys { it.key.lowercase() }
            // A browser is never the client of this door: it sends Origin or Sec-Fetch-* on a cross-site request.
            if (lower.keys.any { it == "origin" || it.startsWith("sec-fetch-") }) fail(ControlErrorCode.Forbidden, "Browser requests are refused", 403)
            val host = lower["host"].orEmpty()
            if (host.isEmpty() || host.length > 255 || !host.all { it.isLetterOrDigit() || it in ".:-[]_" }) fail(ControlErrorCode.Forbidden, "A Host header is required", 400)
            if (request.method != "POST") fail(ControlErrorCode.MethodNotAllowed, "Only POST is served here", 405)
            val type = lower["content-type"].orEmpty().substringBefore(';').trim().lowercase()
            if (type != "application/json") fail(ControlErrorCode.InvalidArgument, "Send application/json", 415)
            val path = request.path.substringBefore('?')
            if (!path.startsWith(PREFIX)) fail(ControlErrorCode.NotFound, "Unknown path", 404)
            val segments = path.removePrefix(PREFIX).trim('/').split('/').filter(String::isNotEmpty)
            val body = parse(request.body)
            val result: JsonObject = when {
                segments == listOf("roles") -> roles(body, peer)
                segments == listOf("join") -> join(body, peer)
                segments.size == 3 && segments[0] == "sessions" -> session(segments[1], segments[2], body, peer)
                else -> fail(ControlErrorCode.NotFound, "Unknown path", 404)
            }
            RemoteResponse(200, envelope(true, result))
        } catch (failure: RemoteFailure) {
            RemoteResponse(failure.http, errorBody(failure.code, failure.message.orEmpty()))
        } catch (failure: ControlException) {
            RemoteResponse(failure.code.http, errorBody(failure.code, failure.message))
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            RemoteResponse(500, errorBody(ControlErrorCode.Internal, "The app could not complete this request"))
        }
    }

    private suspend fun roles(body: JsonObject, peer: String): JsonObject {
        checkCode(body, peer, consume = false)
        return bridge.joinableRoles()
    }

    private suspend fun join(body: JsonObject, peer: String): JsonObject {
        checkCode(body, peer, consume = true)
        val label = HostRequestInbox.clean(body.text("host").orEmpty(), 40).ifEmpty { "A program" }
        // The person is told where it came from, in the one line they read before allowing it.
        val forwarded = JsonObject(
            body.filterKeys { it in setOf("sessionId", "hostKind", "role") } + ("host" to JsonPrimitive("$label (from $peer)")),
        )
        val answer = try {
            bridge.sessionJoin(forwarded)
        } catch (failure: ControlException) {
            audit("a join from $peer was refused: ${failure.message.take(120)}")
            throw ControlException(failure.code, failure.message + " The pairing code was used up: ask the person for a new one.")
        }
        (forwarded["sessionId"] as? JsonPrimitive)?.contentOrNull?.let {
            if (origins.size > 200) origins.keys.take(50).forEach(origins::remove)
            origins[it] = peer
        }
        audit("a program asked to join from $peer")
        return answer
    }

    private suspend fun session(id: String, action: String, body: JsonObject, peer: String): JsonObject {
        val origin = origins[id]
        // The same answer for an unknown session and for one that joined from elsewhere: nothing to learn from the difference.
        if (origin == null || origin != peer) throw ControlException(ControlErrorCode.Forbidden, "That session id and key do not match a session")
        return when (action) {
            "status" -> bridge.sessionStatus(id, body)
            "next-task" -> bridge.sessionNextTask(id, body)
            "results" -> bridge.sessionSubmitResult(id, body)
            "changes" -> bridge.sessionSubmitChange(id, body)
            "read-file" -> bridge.sessionReadFile(id, body)
            "ask" -> bridge.sessionAsk(id, body)
            "leave" -> bridge.sessionLeave(id, body).also { origins.remove(id) }
            else -> fail(ControlErrorCode.NotFound, "Unknown path", 404)
        }
    }

    private fun checkCode(body: JsonObject, peer: String, consume: Boolean) {
        val attempt = body.text("code").orEmpty().take(32)
        when (codes.redeem(attempt, peer, consume)) {
            PairingCodes.Outcome.Accepted -> Unit
            PairingCodes.Outcome.Locked -> { audit("pairing from $peer was refused: too many wrong codes"); fail(ControlErrorCode.Forbidden, "Too many wrong codes. Wait, or ask the person for a new one.", 429) }
            PairingCodes.Outcome.Refused -> { audit("a wrong or used pairing code from $peer"); fail(ControlErrorCode.Forbidden, "That pairing code is not valid", 403) }
        }
    }

    private fun parse(text: String): JsonObject {
        if (text.isBlank()) return JsonObject(emptyMap())
        return try {
            json.parseToJsonElement(text) as? JsonObject ?: fail(ControlErrorCode.InvalidArgument, "The body must be a JSON object", 400)
        } catch (e: RemoteFailure) {
            throw e
        } catch (_: Exception) {
            fail(ControlErrorCode.InvalidArgument, "The body is not valid JSON", 400)
        }
    }

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    private class RemoteFailure(val code: ControlErrorCode, message: String, val http: Int) : RuntimeException(message)

    private fun fail(code: ControlErrorCode, message: String, http: Int): Nothing = throw RemoteFailure(code, message, http)

    private fun envelope(ok: Boolean, result: JsonElement): String = ControlRedaction.scrubJson(buildJsonObject { put("ok", ok); put("result", result) }).toString()

    private fun errorBody(code: ControlErrorCode, message: String): String = ControlRedaction.scrubJson(
        buildJsonObject { put("ok", false); put("error", buildJsonObject { put("code", code.wire); put("message", message) }) },
    ).toString()

    companion object {
        const val PREFIX = "/remote/v1"
    }
}
