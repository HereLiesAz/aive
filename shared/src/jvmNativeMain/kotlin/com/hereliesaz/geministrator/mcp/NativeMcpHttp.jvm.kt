package com.hereliesaz.geministrator.mcp

import com.hereliesaz.geministrator.NativeAsyncRuntime
import uniffi.aive_ffi.McpServerException

internal actual suspend fun nativeMcpPost(
    url: String,
    headers: Map<String, String>,
    body: ByteArray,
    id: Long?,
    maxResponseBytes: Int,
): NativeMcpReply = try {
    val reply = NativeAsyncRuntime.get().postMcp(url, headers, body, id, maxResponseBytes.toUInt())
    NativeMcpReply(reply.status.toInt(), reply.sessionId, reply.message)
} catch (failure: McpServerException) {
    throw McpProtocolException(
        when (failure) {
            is McpServerException.Failed -> failure.reason
            is McpServerException.Stopped -> "The app is closing"
        },
    )
}
