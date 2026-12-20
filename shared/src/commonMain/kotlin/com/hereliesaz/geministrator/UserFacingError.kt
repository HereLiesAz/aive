package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.error_bad_request
import com.hereliesaz.geministrator.resources.error_blocked
import com.hereliesaz.geministrator.resources.error_key_rejected
import com.hereliesaz.geministrator.resources.error_native_core
import com.hereliesaz.geministrator.resources.error_no_agent
import com.hereliesaz.geministrator.resources.error_offline
import com.hereliesaz.geministrator.resources.error_other
import com.hereliesaz.geministrator.resources.error_input_too_long
import com.hereliesaz.geministrator.resources.error_output_too_long
import com.hereliesaz.geministrator.resources.error_out_of_credit
import com.hereliesaz.geministrator.resources.error_rate_limited
import com.hereliesaz.geministrator.resources.error_server_error
import com.hereliesaz.geministrator.resources.error_timed_out
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

/** Coarse cause of a raw failure message, enough to tell the user what to do next. */
enum class ErrorKind { KeyRejected, OutOfCredit, RateLimited, Offline, TimedOut, ServerError, NoAgent, OutputTooLong, InputTooLong, BadRequest, Blocked, NativeCore, Other }

private val unauthorizedCode = Regex("""(^|[^0-9])40[13]([^0-9]|$)""")
private val paymentRequiredCode = Regex("""(^|[^0-9])402([^0-9]|$)""")
private val rateLimitCode = Regex("""(^|[^0-9])429([^0-9]|$)""")
private val badRequestCode = Regex("""(^|[^0-9])400([^0-9]|$)""")
private val serverErrorCode = Regex("""(^|[^0-9])(500|502|503|504|529)([^0-9]|$)""")

/**
 * Pure classifier from a raw exception or HTTP error message to an [ErrorKind].
 *
 * On Android and the desktop the rule is a call into Rust (`aive_rules::classify_error` through `rust/crates/aive-ffi`; the rules that read its kind
 * and `Retry-After` cross the same way, see `FailureRules.kt`); if the native library cannot be loaded it throws `NativeCoreUnavailable` and does not fall
 * back. The app's own sentence about a missing library is decided here first, in Kotlin, because it is what that failure says and it must
 * not need the library to be read. The browser has no native library (docs/NATIVE-LIBRARIES.md), so there it is [classifyErrorInKotlin].
 * `NativeCoreParityTest` pins the two together and `UserFacingErrorTest` pins the Kotlin rule.
 */
fun classifyError(raw: String?): ErrorKind {
    if ("aive native core" in raw?.lowercase().orEmpty()) return ErrorKind.NativeCore
    return classifyRawError(raw)
}

/** Every kind but [ErrorKind.NativeCore], which [classifyError] has already ruled out: Rust on Android and the desktop, Kotlin in the browser. */
internal expect fun classifyRawError(raw: String?): ErrorKind

/** The Kotlin rule, unchanged: the browser's classifier and the oracle the Rust port is tested against. */
fun classifyErrorInKotlin(raw: String?): ErrorKind {
    val text = raw?.lowercase().orEmpty()
    if (text.isBlank()) return ErrorKind.Other
    return when {
        // The app's own sentence about its Rust core ("Aive native core unavailable: ..."), before every code: the reason
        // it carries (a library path, an ABI number) must not read as a status.
        "aive native core" in text -> ErrorKind.NativeCore

        // Before the codes: "no agent provider satisfies…" must not read as a rejected key.
        "no agent provider satisfies" in text || "only inside a linked repository" in text ||
            "runs against a linked" in text || "cannot resume without its linked" in text ||
            "is not registered" in text -> ErrorKind.NoAgent

        // A reply cut off at the provider's output limit: not a key, quota or outage problem.
        "truncated" in text && "token" in text -> ErrorKind.OutputTooLong

        // The request is longer than this source takes (Google AI Mode's question limit, a context window): another source
        // may take it, this one never will, so retrying it is pointless.
        ("takes at most" in text && "characters" in text) || "maximum context length" in text || "context_length_exceeded" in text ||
            "prompt is too long" in text || "input is too long" in text -> ErrorKind.InputTooLong

        // The app's own deadline sentences (CLI, A2A, Moyai), before the codes: a session id in them ("ab400cd1") must not read as a status.
        "did not finish in time" in text || "timed out and was stopped" in text -> ErrorKind.TimedOut

        // A free allowance that comes back by itself (LLM7: "Your free token allowance has been reached. Please retry in 3600 seconds",
        // code quota_exceeded, type insufficient_quota): waiting fixes it, so it is no spent balance.
        ("quota_exceeded" in text || "insufficient_quota" in text) && ("retry in" in text || "retry_after" in text) &&
            "free" in text -> ErrorKind.RateLimited

        // What the provider said in its status and error codes decides first: a status or a code is a statement, a
        // word in a body is not (a message about a "billing_address" field is no billing failure). A spent balance
        // is named before the rest, since it often comes as a 429 that waiting will not fix.
        paymentRequiredCode.containsMatchIn(text) ||
            "payment required" in text || "payment_required" in text || "insufficient_quota" in text -> ErrorKind.OutOfCredit

        unauthorizedCode.containsMatchIn(text) ||
            "unauthorized" in text || "forbidden" in text || "invalid api key" in text ||
            "invalid_api_key" in text || "incorrect api key" in text -> ErrorKind.KeyRejected

        rateLimitCode.containsMatchIn(text) ||
            "too many requests" in text || "resource_exhausted" in text -> ErrorKind.RateLimited

        // A provider that is up but failing: failing over to another one is the right answer (ProviderFailover.kt).
        serverErrorCode.containsMatchIn(text) ||
            "internal server error" in text || "bad gateway" in text || "service unavailable" in text ||
            // A free Source that answered with no text (only its reasoning, or nothing): up but failing, so another Source is the answer.
            "did not contain assistant text" in text -> ErrorKind.ServerError

        // A request the provider refused as malformed: its wording says which field, the keeper cannot fix that.
        badRequestCode.containsMatchIn(text) || "invalid_request" in text || "missing required parameter" in text ||
            "bad request" in text -> ErrorKind.BadRequest

        // Last resort, no status or code to go on: the words alone. Before the rate limit, a spent balance that names
        // its "quota" is still a balance.
        "insufficient balance" in text || "insufficient credit" in text || "credit balance" in text ||
            "out of credit" in text || "requires credits" in text || "add credits" in text || "need credits" in text ||
            "billing" in text -> ErrorKind.OutOfCredit

        "authentication" in text || "permission denied" in text -> ErrorKind.KeyRejected

        "rate limit" in text || "rate-limit" in text || "ratelimit" in text || "quota" in text -> ErrorKind.RateLimited

        "overloaded" in text || "server error" in text -> ErrorKind.ServerError

        "timeout" in text || "timed out" in text || "deadline exceeded" in text -> ErrorKind.TimedOut

        "unable to resolve host" in text || "unknownhost" in text || "unknown host" in text ||
            "connection refused" in text || "failed to connect" in text || "network is unreachable" in text ||
            "no address associated" in text || "offline" in text || "connectexception" in text ||
            "connection reset" in text || "no route to host" in text || "unreachable" in text -> ErrorKind.Offline

        else -> ErrorKind.Other
    }
}

private val httpStatusIn = Regex("""HTTP (\d{3})""")
private val bodyMessageIn = Regex(""""message"\s*:\s*"((?:[^"\\]|\\.)*)"""")

/**
 * What a Source's last failure really said, for its status line: the HTTP status and a short excerpt of the body ("HTTP 429: Free
 * model capacity exhausted"), so a Keeper can tell a real limit from a request the Source did not accept. Null when [raw] has
 * neither. The body's own `message` is preferred over raw JSON; the excerpt is at most [limit] characters. Pure.
 */
fun failureStatusDetail(raw: String?, limit: Int = 90): String? {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty()) return null
    val status = httpStatusIn.find(text)
    val afterStatus = status?.let { text.substring(it.range.last + 1).trimStart(':', ' ') } ?: text
    val message = bodyMessageIn.find(afterStatus)?.groupValues?.get(1)?.replace("\\\"", "\"")
    val excerpt = (message ?: afterStatus).replace(Regex("\\s+"), " ").trim().let {
        if (it.length > limit) it.take(limit - 1).trimEnd() + "\u2026" else it
    }
    return when {
        status != null && excerpt.isNotEmpty() -> "HTTP ${status.groupValues[1]}: $excerpt"
        status != null -> "HTTP ${status.groupValues[1]}"
        else -> excerpt.takeIf(String::isNotEmpty)
    }
}

private val statusCodeInText = Regex("""(^|[^0-9])[45][0-9][0-9]([^0-9]|$)""")

/**
 * Whether [raw] reads as a sentence the app itself wrote ("Tests did not pass"), to be shown as it is, rather
 * than text a provider or the runtime produced (an HTTP body, an exception), which is said plainly instead
 * ([friendlyErrorMessage]) with the original behind Technical details.
 */
fun isPlainReason(raw: String?): Boolean {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty() || text.length > PLAIN_REASON_LIMIT || classifyError(text) != ErrorKind.Other) return false
    val lower = text.lowercase()
    return '{' !in text && '}' !in text && "http" !in lower && "exception" !in lower && "error:" !in lower &&
        "\n" !in text && !statusCodeInText.containsMatchIn(text)
}

private const val PLAIN_REASON_LIMIT = 160

internal fun ErrorKind.messageResource(): StringResource = when (this) {
    ErrorKind.KeyRejected -> Res.string.error_key_rejected
    ErrorKind.OutOfCredit -> Res.string.error_out_of_credit
    ErrorKind.RateLimited -> Res.string.error_rate_limited
    ErrorKind.Offline -> Res.string.error_offline
    ErrorKind.TimedOut -> Res.string.error_timed_out
    ErrorKind.ServerError -> Res.string.error_server_error
    ErrorKind.NoAgent -> Res.string.error_no_agent
    ErrorKind.OutputTooLong -> Res.string.error_output_too_long
    ErrorKind.InputTooLong -> Res.string.error_input_too_long
    ErrorKind.BadRequest -> Res.string.error_bad_request
    ErrorKind.Blocked -> Res.string.error_blocked
    ErrorKind.NativeCore -> Res.string.error_native_core
    ErrorKind.Other -> Res.string.error_other
}

/** Short plain-language message with a next step for [raw], for use inside composition. */
@Composable
internal fun friendlyErrorMessage(raw: String?): String = stringResource(classifyError(raw).messageResource())

/** A failure's one plain line: the app's own sentence as it is, anything technical said plainly. */
@Composable
internal fun plainFailureLine(raw: String?): String =
    if (isPlainReason(raw)) raw.orEmpty().trim() else friendlyErrorMessage(raw)

/** [plainFailureLine] as a suspending call, for code outside composition. */
internal suspend fun plainFailureLineOutsideComposition(raw: String?): String =
    if (isPlainReason(raw)) raw.orEmpty().trim() else friendlyErrorMessageOutsideComposition(raw)

/** Same as [friendlyErrorMessage] for code that runs outside composition. */
internal suspend fun friendlyErrorMessageOutsideComposition(raw: String?): String =
    getString(classifyError(raw).messageResource())

private const val RAW_DETAIL_LIMIT = 300

/** A plain [summary] and its [raw] text as one string: the summary is the first line, the raw text the rest. */
fun packFailureText(summary: String, raw: String?): String {
    val detail = raw?.trim().orEmpty().take(RAW_DETAIL_LIMIT)
    return if (detail.isEmpty()) summary else summary + "\n" + detail
}

/** The inverse of [packFailureText]: the summary, and the raw text when there is any. */
fun unpackFailureText(packed: String): Pair<String, String?> {
    val summary = packed.substringBefore('\n')
    val detail = packed.substringAfter('\n', "").trim()
    return summary to detail.ifEmpty { null }
}
