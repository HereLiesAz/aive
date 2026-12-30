package com.hereliesaz.geministrator.providers.llm

import com.hereliesaz.geministrator.NativeStreamFailure
import com.hereliesaz.geministrator.NativeStreamFormat
import com.hereliesaz.geministrator.NativeStreamPart
import com.hereliesaz.geministrator.NativeStreamRequest
import com.hereliesaz.geministrator.nativeLlmStream

/** Which HTTP client carries a hosted model's streamed answers. */
enum class HostedStreamTransport {
    /** Kotlin's: Ktor over the platform's own TLS. */
    Ktor,

    /** Rust's: `aive-runtime::llm` over rustls with the `rustls-graviola` crypto provider. */
    Native,
}

/**
 * The transport every hosted-model API uses unless it is given another: the one switch.
 *
 * It stays [HostedStreamTransport.Ktor] until the owner decides otherwise. [HostedStreamTransport.Native] would send people's API
 * keys through a cryptography library that has had no independent audit; docs/RUST-RUNTIME-DESIGN.md, section 3b, lists what else changes.
 */
val HOSTED_STREAM_TRANSPORT: HostedStreamTransport = HostedStreamTransport.Ktor

/**
 * One streamed request through Rust, ending as the Ktor path ends: the same result, and for each failure the exception the retries,
 * the failover and the accounting above already read. [operation] is the wording a refusal carries.
 */
internal suspend fun streamNatively(
    format: NativeStreamFormat,
    url: String,
    operation: String,
    headers: Map<String, String>,
    body: ByteArray,
    onChunk: suspend (TextGenerationChunk) -> Unit,
): TextGenerationResult {
    var end: NativeStreamPart.Done? = null
    try {
        nativeLlmStream(NativeStreamRequest(format, url, headers, body)).collect { part ->
            when (part) {
                is NativeStreamPart.Thinking -> onChunk(TextGenerationChunk.Thinking(part.text))
                is NativeStreamPart.Text -> onChunk(TextGenerationChunk.Text(part.text))
                is NativeStreamPart.Done -> end = part
            }
        }
    } catch (failure: NativeStreamFailure) {
        throw when (failure) {
            is NativeStreamFailure.Rejected -> StreamRejected(failure.status, failure.body, operation, failure.retryAfterMillis)
            is NativeStreamFailure.Truncated ->
                OutputTruncatedException(failure.message.orEmpty(), failure.inputTokens, failure.outputTokens, failure.cachedInputTokens)
            is NativeStreamFailure.Spent ->
                SpentGenerationFailure(failure.message.orEmpty(), null, failure.inputTokens, failure.outputTokens, failure.cachedInputTokens)
            // Read by their text, as Ktor's are.
            is NativeStreamFailure.Connection, is NativeStreamFailure.Failed -> failure
        }
    }
    val done = checkNotNull(end) { "The stream ended without a result" }
    return TextGenerationResult(
        text = done.text,
        inputTokens = done.inputTokens,
        outputTokens = done.outputTokens,
        thinking = done.thinking,
        cachedInputTokens = done.cachedInputTokens,
    )
}
