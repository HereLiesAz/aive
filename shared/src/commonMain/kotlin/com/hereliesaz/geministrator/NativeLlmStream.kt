package com.hereliesaz.geministrator

import kotlinx.coroutines.flow.Flow

/*
 * A hosted model's streamed answer, read by the Rust client (`aive-runtime::llm`, reached through
 * `rust/crates/aive-ffi/src/async_runtime.rs`; docs/RUST-RUNTIME-DESIGN.md, section 3b). Public because its caller lives in
 * `:providers:llm`, which depends on this module. It sends one request and reads one stream: retries, pacing, the choice of model and
 * how much to think all stay with the caller.
 */

/** The stream format an endpoint speaks; [Responses] is OpenAI's and xAI's. */
enum class NativeStreamFormat { Responses, Anthropic, Gemini, Chat }

/**
 * One streamed request. [headers] hold the API key, so this is deliberately not a data class: nothing prints them.
 * [body] is the JSON to send, already asking for a stream.
 */
class NativeStreamRequest(
    val format: NativeStreamFormat,
    val url: String,
    val headers: Map<String, String>,
    val body: ByteArray,
)

/** What a stream delivers: pieces in the order they arrived, then one [Done]. */
sealed interface NativeStreamPart {
    data class Thinking(val text: String) : NativeStreamPart

    data class Text(val text: String) : NativeStreamPart

    /** The whole answer and what it cost; always the last part. */
    data class Done(
        val text: String,
        val thinking: String?,
        val inputTokens: Long?,
        val outputTokens: Long?,
        val cachedInputTokens: Long?,
    ) : NativeStreamPart
}

/** Why a stream failed. Messages and bodies are already scrubbed of credentials. */
sealed class NativeStreamFailure(message: String) : IllegalStateException(message) {
    /** Refused before any output. */
    class Rejected(val status: Int, val body: String, val retryAfterMillis: Long?) : NativeStreamFailure("HTTP $status: $body")

    /** Cut off at an output limit, and billed. */
    class Truncated(message: String, val inputTokens: Long?, val outputTokens: Long?, val cachedInputTokens: Long?) : NativeStreamFailure(message)

    /** Finished without a usable answer, and billed. */
    class Spent(message: String, val inputTokens: Long?, val outputTokens: Long?, val cachedInputTokens: Long?) : NativeStreamFailure(message)

    /** The connection could not be made, broke or timed out. */
    class Connection(message: String) : NativeStreamFailure(message)

    /** Anything else, including a processor the TLS library cannot use. */
    class Failed(message: String) : NativeStreamFailure(message)
}

/**
 * Sends [request] when collected and emits its answer; each collection is a new request. A slow collector slows the server down
 * (nothing piles up without limit), and a collector that throws or is cancelled abandons the request and its connection.
 * Throws [NativeStreamFailure], or `NativeCoreUnavailable` when the library cannot be loaded.
 */
expect fun nativeLlmStream(request: NativeStreamRequest): Flow<NativeStreamPart>
