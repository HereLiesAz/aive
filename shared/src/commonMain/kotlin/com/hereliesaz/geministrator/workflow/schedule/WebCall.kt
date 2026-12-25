package com.hereliesaz.geministrator.workflow.schedule

import com.hereliesaz.geministrator.a2a.A2aHttpResponse
import com.hereliesaz.geministrator.a2a.A2aRateLimiter
import com.hereliesaz.geministrator.a2a.A2aServer
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * What the screens need of the web-call listener (docs/Scheduled-Workflows.md); null on a platform that cannot listen. The
 * secret token is copied to the clipboard, never shown on screen.
 */
data class WebCallSetting(
    /** `http://127.0.0.1:41243` while the listener is up, else null. */
    val baseUrl: String?,
    /** Why it is not listening although a web-call schedule is on (the port is taken, say), else null. */
    val problem: String? = null,
    /** The token cannot be kept in this computer's keychain, so it changes when the app restarts. */
    val tokenIsTemporary: Boolean = false,
    /** Starts or stops the listener: true only while a web-call schedule is on. Safe to repeat. */
    val onWantedChange: suspend (Boolean) -> Unit,
    val onCopyToken: () -> Unit,
    /** Replaces the token; callers holding the old one are refused from then on. */
    val onResetToken: () -> Unit,
)

/** Whether the listener should exist: some schedule that waits for a web call is on. */
fun webCallWanted(schedules: List<WorkflowSchedule>): Boolean =
    schedules.any { it.enabled && it.trigger.kind == ScheduleTrigger.Kind.Webhook }

/** The address a web call to [scheduleId] is sent to. */
fun webCallAddress(baseUrl: String, scheduleId: String): String = baseUrl.trimEnd('/') + WebCallGate.PATH_PREFIX + scheduleId

/**
 * The rules one web call (`POST /hooks/{scheduleId}`) passes, apart from the socket, so they can be tested. Only this computer
 * is heard, the `Host` header must name it (DNS rebinding), and every call needs `Authorization: Bearer <token>`, compared in
 * constant time. The body is outside text for the hive: it is cleaned and capped, and never read as instructions.
 */
class WebCallGate(
    /** The listener's secret; null or blank refuses every call. */
    private val token: () -> String?,
    /** Where accepted calls are queued; null while no ticker runs. */
    private val intake: () -> TriggerIntake?,
    private val limiter: A2aRateLimiter = A2aRateLimiter(),
) {
    private val mutex = Mutex()

    /**
     * The refusal this request earns from its headers alone, before its body is read; null means the body may be read.
     * [headers] keys are compared case-insensitively.
     */
    fun refusalBeforeBody(method: String, path: String, headers: Map<String, String>, fromLoopback: Boolean): A2aHttpResponse? {
        if (!fromLoopback || !A2aServer.isLoopbackHost(header(headers, "Host"))) return error(403, "forbidden")
        val presented = header(headers, "Authorization")?.trim()?.takeIf { it.startsWith("Bearer ", ignoreCase = true) }
            ?.substring(7)?.trim()
        val expected = token()?.trim()?.takeIf(String::isNotEmpty)
        // The token is judged before the path, so a caller without it learns nothing about what exists here.
        if (expected == null || presented == null || !A2aServer.constantTimeEquals(presented, expected)) {
            return A2aHttpResponse(401, """{"error":"unauthorized"}""", headers = mapOf("WWW-Authenticate" to "Bearer"))
        }
        if (scheduleIdOf(path) == null) return error(404, "not found")
        if (!method.equals("POST", ignoreCase = true)) {
            return A2aHttpResponse(405, """{"error":"method not allowed"}""", headers = mapOf("Allow" to "POST"))
        }
        return null
    }

    /** One whole call: the header checks again, then size, the rate limit and the schedule's own trigger rules. */
    suspend fun handle(method: String, path: String, headers: Map<String, String>, body: String, fromLoopback: Boolean): A2aHttpResponse {
        refusalBeforeBody(method, path, headers, fromLoopback)?.let { return it }
        val scheduleId = scheduleIdOf(path) ?: return error(404, "not found")
        if (body.encodeToByteArray().size > MAX_BODY_BYTES) return error(413, "request too large")
        mutex.withLock { limiter.tryAcquire(CLIENT) }?.let { wait -> return later("too many requests", wait) }
        val queue = intake() ?: return error(503, "schedules are not running in this app")
        val eventId = TriggerGuard.webhookEventId(header(headers, "Idempotency-Key") ?: header(headers, "X-Event-Id"), body)
        val verdict = queue.submit(scheduleId, ScheduleTrigger.Kind.Webhook, eventId, "a web call", TriggerGuard.cleanText(body))
        return when (verdict) {
            is TriggerVerdict.Accept -> A2aHttpResponse(202, buildJsonObject { put("accepted", true); put("eventId", eventId) }.toString())
            TriggerVerdict.Duplicate ->
                A2aHttpResponse(200, buildJsonObject { put("accepted", false); put("duplicate", true); put("eventId", eventId) }.toString())
            is TriggerVerdict.TooSoon -> later("too soon after the last start", verdict.retryAfterMillis)
            is TriggerVerdict.CapReached -> later("daily limit reached", verdict.retryAfterMillis)
            is TriggerVerdict.Refused -> if (verdict.unknownSchedule) error(404, "not found") else error(409, verdict.reason)
        }
    }

    private fun header(headers: Map<String, String>, name: String): String? =
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

    private fun scheduleIdOf(path: String): String? = path.substringBefore('?')
        .takeIf { it.startsWith(PATH_PREFIX) }?.removePrefix(PATH_PREFIX)
        ?.takeIf { it.isNotEmpty() && it.length <= 128 && '/' !in it }

    private fun error(status: Int, message: String) = A2aHttpResponse(status, buildJsonObject { put("error", message) }.toString())

    private fun later(message: String, waitMillis: Long) =
        error(429, message).copy(headers = mapOf("Retry-After" to ((waitMillis + 999) / 1000).toString()))

    companion object {
        const val PATH_PREFIX = "/hooks/"
        const val MAX_BODY_BYTES = 64 * 1024

        /** Every caller is this computer, so they share one rate limit. */
        private const val CLIENT = "loopback"
    }
}
