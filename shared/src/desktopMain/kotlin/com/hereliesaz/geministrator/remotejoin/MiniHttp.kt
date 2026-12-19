package com.hereliesaz.geministrator.remotejoin

import java.io.ByteArrayOutputStream
import java.io.InputStream

/** A request the listener refuses before any handler sees it: [status] and a plain reason. */
class HttpRefused(val status: Int, message: String) : RuntimeException(message)

/**
 * A deliberately small HTTP/1.1 reader for the remote join listener: one request per connection, a request line, headers and a body of
 * stated length, each with a hard cap and a deadline. No chunked bodies, no `Expect`, no upgrades, no pipelining, no keep-alive. It
 * exists so the listener controls every byte count and every wait itself, rather than inheriting a general server's defaults.
 */
object MiniHttp {
    fun readRequest(input: InputStream, maxHeaderBytes: Int, maxBodyBytes: Int, deadlineNanos: Long): RemoteRequest {
        val head = ByteArrayOutputStream()
        var matched = 0 // how much of CRLF CRLF has just been seen
        while (true) {
            if (System.nanoTime() > deadlineNanos) throw HttpRefused(408, "The request took too long")
            val b = input.read()
            if (b < 0) throw HttpRefused(400, "The request ended early")
            head.write(b)
            if (head.size() > maxHeaderBytes) throw HttpRefused(431, "The request headers are too large")
            matched = when {
                b == '\r'.code && (matched == 0 || matched == 2) -> matched + 1
                b == '\n'.code && (matched == 1 || matched == 3) -> matched + 1
                b == '\r'.code -> 1
                else -> 0
            }
            if (matched == 4) break
        }
        val text = head.toString(Charsets.ISO_8859_1)
        val lines = text.split("\r\n").filter { it.isNotEmpty() }
        val requestLine = lines.firstOrNull()?.split(' ') ?: throw HttpRefused(400, "No request line")
        if (requestLine.size != 3 || !requestLine[2].startsWith("HTTP/1.")) throw HttpRefused(400, "The request line is not HTTP/1.x")
        val method = requestLine[0]
        val target = requestLine[1]
        if (method.length > 10 || !method.all { it in 'A'..'Z' }) throw HttpRefused(400, "Bad method")
        if (!target.startsWith("/") || target.length > 512 || target.any { it.isISOControl() || it == ' ' }) throw HttpRefused(400, "Bad path")
        val headers = LinkedHashMap<String, String>()
        for (line in lines.drop(1)) {
            val colon = line.indexOf(':')
            if (colon <= 0) throw HttpRefused(400, "A header line is malformed")
            val name = line.substring(0, colon).trim().lowercase()
            if (name.isEmpty() || name.any { it.isWhitespace() }) throw HttpRefused(400, "A header name is malformed")
            if (name in headers) throw HttpRefused(400, "A header is repeated: $name".take(80))
            headers[name] = line.substring(colon + 1).trim()
        }
        if ("transfer-encoding" in headers) throw HttpRefused(411, "Chunked bodies are not accepted; send Content-Length")
        if ("expect" in headers || "upgrade" in headers) throw HttpRefused(400, "That header is not accepted")
        val length = headers["content-length"]?.let { it.toIntOrNull()?.takeIf { n -> n >= 0 } ?: throw HttpRefused(400, "Content-Length is not a number") } ?: 0
        if (length > maxBodyBytes) throw HttpRefused(413, "The body is too large (at most $maxBodyBytes bytes)")
        val body = ByteArray(length)
        var read = 0
        while (read < length) {
            if (System.nanoTime() > deadlineNanos) throw HttpRefused(408, "The request took too long")
            val n = input.read(body, read, length - read)
            if (n < 0) throw HttpRefused(400, "The body ended early")
            read += n
        }
        return RemoteRequest(method, target, headers, body.toString(Charsets.UTF_8))
    }

    fun write(status: Int, body: String): ByteArray {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val reason = when (status) {
            200 -> "OK"; 400 -> "Bad Request"; 403 -> "Forbidden"; 404 -> "Not Found"; 405 -> "Method Not Allowed"
            408 -> "Request Timeout"; 409 -> "Conflict"; 411 -> "Length Required"; 413 -> "Payload Too Large"; 415 -> "Unsupported Media Type"
            429 -> "Too Many Requests"; 431 -> "Request Header Fields Too Large"; 503 -> "Service Unavailable"; else -> "Error"
        }
        val head = "HTTP/1.1 $status $reason\r\nContent-Type: application/json; charset=utf-8\r\nContent-Length: ${bytes.size}\r\n" +
            "Cache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\nConnection: close\r\n\r\n"
        return head.toByteArray(Charsets.ISO_8859_1) + bytes
    }

    fun errorJson(code: String, message: String): String =
        """{"ok":false,"error":{"code":"$code","message":"${message.replace("\\", "\\\\").replace("\"", "\\\"")}"}}"""
}
