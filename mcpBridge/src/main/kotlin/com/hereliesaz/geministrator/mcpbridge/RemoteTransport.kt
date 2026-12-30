package com.hereliesaz.geministrator.mcpbridge

import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The bridge's way to The Aive when the host session runs on **another computer** (docs/THREAT_MODEL.md, "Joining from another computer").
 * Chosen only when `AIVE_REMOTE_HOST` is set. It reaches the app's separate remote join listener, not the control API, and only for the
 * session tools: join, status, next task, result, changes and leave (and the roles a pairing code may join as). Every other tool answers
 * that it is not available from another computer.
 *
 * TLS only. The server's certificate is checked by **fingerprint** (`AIVE_REMOTE_PIN_SHA256`, shown on the Host desk), not by an
 * authority and not by name, and a connection to a server with any other certificate is refused. The pairing code comes from
 * `AIVE_REMOTE_PAIRING_CODE` at the moment of joining; nothing here is stored in a file.
 */
class RemoteControlTransport(
    private val host: String,
    private val port: Int,
    private val pinSha256: String,
    private val pairingCode: () -> String?,
    private val connectTimeoutMillis: Int = 8_000,
    private val readTimeoutMillis: Int = 60_000,
) : ControlTransport {
    private val pin = normalizePin(pinSha256)

    init {
        require(host.isNotBlank() && host.none { it.isWhitespace() || it == '/' }) { "AIVE_REMOTE_HOST must be a host name or address" }
        require(port in 1..65535) { "AIVE_REMOTE_PORT must be a port number" }
        require(pin.length == 64 && pin.all { it in "0123456789ABCDEF" }) { "AIVE_REMOTE_PIN_SHA256 must be the SHA-256 fingerprint shown on the Host desk" }
    }

    override fun send(method: String, path: String, body: String?): ControlReply {
        val route = route(method, path, body) ?: return ControlReply(
            404, """{"ok":false,"error":{"code":"not_found","message":"That is not available from another computer. Only joining and working as a role is."}}""",
        )
        val payload = route.second.toByteArray(Charsets.UTF_8)
        val socket = connect()
        try {
            val out = socket.getOutputStream()
            val head = "POST ${route.first} HTTP/1.1\r\nHost: $host:$port\r\nContent-Type: application/json\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n"
            out.write(head.toByteArray(Charsets.ISO_8859_1)); out.write(payload); out.flush()
            return parse(socket)
        } catch (e: java.io.IOException) {
            throw ControlUnreachable("The Aive is not reachable at $host:$port, or it did not present the certificate you pinned.")
        } finally {
            runCatching { socket.close() }
        }
    }

    /** The remote path and body for a tool's route, or null when that route is not offered from another computer. */
    internal fun route(method: String, path: String, body: String?): Pair<String, String>? {
        val obj = runCatching { Json.parseToJsonElement(body ?: "{}") as? JsonObject }.getOrNull() ?: JsonObject(emptyMap())
        fun withCode(o: JsonObject): String = JsonObject(o + ("code" to JsonPrimitive(pairingCode().orEmpty()))).toString()
        return when {
            method == "GET" && path == "/roles" -> "/remote/v1/roles" to withCode(JsonObject(emptyMap()))
            method == "POST" && path == "/sessions/join" -> "/remote/v1/join" to withCode(obj)
            method == "POST" && Regex("^/sessions/[^/]+/(status|next-task|results|changes|read-file|ask|leave)$").matches(path) -> "/remote/v1$path" to (body ?: "{}")
            else -> null
        }
    }

    private fun connect(): SSLSocket {
        val context = SSLContext.getInstance("TLS").apply { init(null, arrayOf(PinnedTrust(pin)), SecureRandom()) }
        val plain = Socket()
        plain.connect(InetSocketAddress(host, port), connectTimeoutMillis)
        plain.soTimeout = readTimeoutMillis
        val socket = context.socketFactory.createSocket(plain, host, port, true) as SSLSocket
        socket.enabledProtocols = arrayOf("TLSv1.3", "TLSv1.2").filter { it in socket.supportedProtocols }.toTypedArray()
        try { socket.startHandshake() } catch (e: java.io.IOException) { runCatching { socket.close() }; throw e }
        return socket
    }

    private fun parse(socket: Socket): ControlReply {
        val input = socket.getInputStream()
        val all = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            all.write(buffer, 0, n)
            if (all.size() > 2_000_000) throw java.io.IOException("The answer is too large")
        }
        val text = all.toString(Charsets.UTF_8)
        val status = text.lineSequence().firstOrNull()?.split(' ')?.getOrNull(1)?.toIntOrNull() ?: throw java.io.IOException("No status")
        return ControlReply(status, text.substringAfter("\r\n\r\n", ""))
    }

    private class PinnedTrust(private val pin: String) : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = throw CertificateException("No client certificates")
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            val leaf = chain?.firstOrNull() ?: throw CertificateException("The server sent no certificate")
            val seen = MessageDigest.getInstance("SHA-256").digest(leaf.encoded).joinToString("") { "%02X".format(it) }
            var diff = seen.length xor pin.length
            for (i in 0 until maxOf(seen.length, pin.length)) diff = diff or (seen.getOrElse(i) { '0' }.code xor pin.getOrElse(i) { '1' }.code)
            if (diff != 0) throw CertificateException("The server's certificate is not the one you pinned")
        }
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    companion object {
        fun normalizePin(text: String): String = text.filter { it.isLetterOrDigit() }.uppercase()
    }
}
