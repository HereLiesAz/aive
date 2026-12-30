package com.hereliesaz.geministrator

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import uniffi.aive_ffi.LlmStreamException
import uniffi.aive_ffi.LlmStreamFormat
import uniffi.aive_ffi.LlmStreamPiece
import uniffi.aive_ffi.LlmStreamStep
import uniffi.aive_ffi.NativeRuntime

actual fun nativeLlmStream(request: NativeStreamRequest): Flow<NativeStreamPart> = nativeLlmStream(request) { NativeAsyncRuntime.get() }

/** [runtime] is asked for on collection, so making the flow loads nothing. */
internal fun nativeLlmStream(request: NativeStreamRequest, runtime: () -> NativeRuntime): Flow<NativeStreamPart> = flow {
    val stream = orFailure { runtime().streamLlm(request.format.toNative(), request.url, request.headers, request.body) }
    try {
        while (true) {
            // Only the wait is mapped: what a collector throws from emit passes through as it is.
            when (val step = orFailure { stream.next() }) {
                is LlmStreamStep.Pieces -> step.pieces.forEach { piece ->
                    emit(
                        when (piece) {
                            is LlmStreamPiece.Thinking -> NativeStreamPart.Thinking(piece.text)
                            is LlmStreamPiece.Text -> NativeStreamPart.Text(piece.text)
                        },
                    )
                }
                is LlmStreamStep.Done -> {
                    val end = step.end
                    emit(NativeStreamPart.Done(end.text, end.thinking, end.inputTokens, end.outputTokens, end.cachedTokens))
                    return@flow
                }
            }
        }
    } finally {
        // Releasing it is what abandons an unfinished request.
        stream.close()
    }
}

private inline fun <T> orFailure(call: () -> T): T = try {
    call()
} catch (failure: LlmStreamException) {
    throw failure.toFailure()
}

private fun LlmStreamException.toFailure(): NativeStreamFailure = when (this) {
    is LlmStreamException.Rejected -> NativeStreamFailure.Rejected(status, body, retryAfterMillis)
    is LlmStreamException.Truncated -> NativeStreamFailure.Truncated(reason, inputTokens, outputTokens, cachedTokens)
    is LlmStreamException.Spent -> NativeStreamFailure.Spent(reason, inputTokens, outputTokens, cachedTokens)
    is LlmStreamException.Connection -> NativeStreamFailure.Connection(reason)
    is LlmStreamException.Failed -> NativeStreamFailure.Failed(reason)
    is LlmStreamException.Stopped -> NativeStreamFailure.Failed("The native runtime was shut down")
}

private fun NativeStreamFormat.toNative(): LlmStreamFormat = when (this) {
    NativeStreamFormat.Responses -> LlmStreamFormat.RESPONSES
    NativeStreamFormat.Anthropic -> LlmStreamFormat.ANTHROPIC
    NativeStreamFormat.Gemini -> LlmStreamFormat.GEMINI
    NativeStreamFormat.Chat -> LlmStreamFormat.CHAT
}
