package com.hereliesaz.geministrator.mcp

/** Which HTTP client carries messages to an MCP server that has an address. */
enum class McpHttpCarrier {
    /** Kotlin's: Ktor over the platform's own TLS. */
    Ktor,

    /** Rust's: `aive-runtime::mcp::post` over rustls with the `rustls-graviola` crypto provider. */
    Native,
}

/**
 * The carrier every [McpStreamableHttpTransport] uses unless it is given another: the one switch.
 *
 * It stays [McpHttpCarrier.Ktor] until the owner decides otherwise, as `HOSTED_STREAM_TRANSPORT` does and for the same reason:
 * [McpHttpCarrier.Native] would send people's MCP tokens through a cryptography library that has had no independent audit.
 * docs/RUST-RUNTIME-DESIGN.md, section 3b, lists what else changes.
 */
val MCP_HTTP_CARRIER: McpHttpCarrier = McpHttpCarrier.Ktor

/** A server's reply: its status, the session it opened, and the body or the response found in its event stream. */
internal class NativeMcpReply(val status: Int, val sessionId: String?, val message: String?)

/**
 * POSTs [body] to [url] through Rust and waits for the reply to request [id] (null for a notification, whose reply has no message).
 * Cancelling closes the connection. Throws [McpProtocolException], or `NativeCoreUnavailable` when the library cannot be loaded.
 */
internal expect suspend fun nativeMcpPost(
    url: String,
    headers: Map<String, String>,
    body: ByteArray,
    id: Long?,
    maxResponseBytes: Int,
): NativeMcpReply
