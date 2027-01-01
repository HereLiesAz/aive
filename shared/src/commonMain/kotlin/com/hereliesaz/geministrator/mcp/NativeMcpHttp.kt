package com.hereliesaz.geministrator.mcp

/** Which HTTP client carries messages to an MCP server that has an address. */
enum class McpHttpCarrier {
    /** Kotlin's: Ktor over the platform's own TLS. */
    Ktor,

    /** Rust's: `aive-runtime::mcp::post` over rustls with the `rustls-graviola` crypto provider. */
    Native,
}

/**
 * The carrier every [McpStreamableHttpTransport] uses unless it is given another: the one switch. Rust's, by the owner's
 * decision of 2027-01-01, except on a processor its TLS cannot use ([nativeTlsUsable]), where Kotlin's carries on.
 *
 * Rust's client trusts only the certificates it ships with, reads no system proxy, and its cryptography library has had no
 * independent audit. docs/RUST-RUNTIME-DESIGN.md, section 3b.
 */
val MCP_HTTP_CARRIER: McpHttpCarrier get() = if (nativeTlsUsable()) McpHttpCarrier.Native else McpHttpCarrier.Ktor

/** False where Rust cannot make a secure connection: an old processor, or no library. */
internal expect fun nativeTlsUsable(): Boolean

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
