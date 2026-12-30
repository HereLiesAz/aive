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

/**
 * Pure classifier from a raw exception or HTTP error message to an [ErrorKind].
 *
 * On Android and the desktop the rule is a call into Rust (`aive_rules::classify_error` through `rust/crates/aive-ffi`; the rules that read its kind
 * and `Retry-After` cross the same way, see `FailureRules.kt`); if the native library cannot be loaded it throws `NativeCoreUnavailable` and does not fall
 * back. The app's own sentence about a missing library is decided here first, in Kotlin, because it is what that failure says and it must
 * not need the library to be read.
 */
fun classifyError(raw: String?): ErrorKind {
    if ("aive native core" in raw?.lowercase().orEmpty()) return ErrorKind.NativeCore
    return classifyRawError(raw)
}

/** Every kind but [ErrorKind.NativeCore], which [classifyError] has already ruled out: Rust on Android and the desktop. */
internal expect fun classifyRawError(raw: String?): ErrorKind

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
