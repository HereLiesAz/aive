package com.hereliesaz.geministrator.a2a

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking

/**
 * [A2aServer] over plain HTTP/1.1 on this device's loopback address, for a host without the JDK's HTTP server (Android). It speaks what an
 * A2A client needs and no more: one request on each connection, a body of a declared length. As on the desktop, who is asking is judged from
 * the headers before any body is read, a body over [A2aServer.MAX_BODY_BYTES] is refused unread, and a request that dribbles in is cut off.
 *
 * Listens as soon as it is made; throws [java.net.BindException] when [port] is taken.
 */
class LoopbackA2aHttp private constructor(
    private val refuseBeforeBody: (String, String, Map<String, String>, A2aCaller) -> A2aHttpResponse?,
    private val respond: suspend (String, String, Map<String, String>, String, A2aCaller) -> A2aHttpResponse,
    port: Int,
    threads: Int,
) : AutoCloseable {
    constructor(core: A2aServer, port: Int) : this(core::refusalBeforeBody, core::handle, port, threads = 4)

    private val server = ServerSocket()
    private val pool = Executors.newFixedThreadPool(threads) { task -> Thread(task, "aive-loopback").apply { isDaemon = true } }

    private val acceptor: Thread

    /** The port it listens on (differs from the one asked for only when that was 0). */
    val port: Int

    init {
        try {
            // Without this a restart within a minute or two finds its own old connections still holding the port.
            server.reuseAddress = true
            server.bind(InetSocketAddress(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), port), 16)
        } catch (failure: IOException) {
            server.close()
            pool.shutdownNow()
            throw failure
        }
        this.port = server.localPort
        acceptor = thread(name = "aive-a2a-accept", isDaemon = true) { accept() }
    }

    /** Stops listening. The port is free again when this returns. */
    override fun close() {
        server.close()
        pool.shutdownNow()
        // The system keeps the port until the thread waiting for a caller has let go of it, which is just after the socket is closed.
        try {
            acceptor.join(MAX_CLOSE_MILLIS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun accept() {
        while (!server.isClosed) {
            val socket = try {
                server.accept()
            } catch (_: IOException) {
                continue
            }
            try {
                pool.execute { serve(socket) }
            } catch (_: RejectedExecutionException) {
                socket.close()
            }
        }
    }

    private fun serve(socket: Socket) = socket.use {
        try {
            val request = Reader(socket)
            val head = request.head()
            val response = if (head == null) refusal(400, "bad request") else answer(socket, request, head)
            socket.getOutputStream().apply {
                write(encode(response))
                flush()
            }
            // Said and done: what the caller still sends is read off for a moment, so the answer is not lost to a reset connection.
            socket.shutdownOutput()
            request.discard()
        } catch (_: IOException) {
            // The caller went away or took too long; there is nobody to answer.
        }
    }

    private fun answer(socket: Socket, request: Reader, head: Head): A2aHttpResponse {
        val caller = A2aCaller(address = socket.inetAddress?.hostAddress.orEmpty(), isLoopback = socket.inetAddress?.isLoopbackAddress == true)
        refuseBeforeBody(head.method, head.path, head.headers, caller)?.let { return it }
        if (head.header("Transfer-Encoding") != null) return refusal(411, "send a Content-Length")
        val length = when (val declared = head.header("Content-Length")) {
            null -> 0L
            else -> declared.toLongOrNull()?.takeIf { it >= 0 } ?: return refusal(400, "bad request")
        }
        if (length > A2aServer.MAX_BODY_BYTES) return refusal(413, "request too large")
        if (head.header("Expect").equals("100-continue", ignoreCase = true)) {
            socket.getOutputStream().apply {
                write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
                flush()
            }
        }
        val body = request.body(length.toInt()) ?: return refusal(400, "bad request")
        return try {
            runBlocking { respond(head.method, head.path, head.headers, body.decodeToString(), caller) }
        } catch (_: Exception) {
            refusal(500, "internal error")
        }
    }

    private fun refusal(status: Int, reason: String) = A2aHttpResponse(status, """{"error":"$reason"}""")

    private fun encode(response: A2aHttpResponse): ByteArray {
        val body = response.body.encodeToByteArray()
        val head = buildString {
            append("HTTP/1.1 ").append(response.status).append(' ').append(REASONS[response.status] ?: "Status").append("\r\n")
            append("Content-Type: ").append(response.contentType).append("; charset=utf-8\r\n")
            append("Cache-Control: no-store\r\n")
            append("X-Content-Type-Options: nosniff\r\n")
            response.headers.forEach { (name, value) -> append(name).append(": ").append(value).append("\r\n") }
            append("Content-Length: ").append(body.size).append("\r\n")
            append("Connection: close\r\n\r\n")
        }
        return head.toByteArray(Charsets.ISO_8859_1) + body
    }

    private class Head(val method: String, val path: String, val headers: Map<String, String>) {
        fun header(name: String): String? = headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
    }

    /** Reads one request, all of it within [MAX_REQUEST_MILLIS]. */
    private class Reader(private val socket: Socket) {
        private val input = BufferedInputStream(socket.getInputStream())
        private val deadline = System.nanoTime() + MAX_REQUEST_MILLIS * 1_000_000L

        /** The next read may take what is left of the request's time. */
        private fun allowRead() {
            if (input.available() > 0) return
            val left = (deadline - System.nanoTime()) / 1_000_000L
            if (left <= 0) throw SocketTimeoutException("The request took too long")
            socket.soTimeout = left.toInt()
        }

        /** The request line and headers; null when they are not HTTP or are too long. */
        fun head(): Head? {
            val bytes = ByteArrayOutputStream()
            var newlines = 0
            while (newlines < 2) {
                allowRead()
                val next = input.read()
                if (next < 0 || bytes.size() >= MAX_HEAD_BYTES) return null
                bytes.write(next)
                if (next == '\n'.code) newlines++ else if (next != '\r'.code) newlines = 0
            }
            val lines = bytes.toByteArray().toString(Charsets.ISO_8859_1).split("\n").map { it.removeSuffix("\r") }.filter { it.isNotEmpty() }
            val first = lines.firstOrNull()?.split(' ') ?: return null
            if (first.size != 3 || !first[2].startsWith("HTTP/1.") || !first[1].startsWith("/")) return null
            val headers = LinkedHashMap<String, String>()
            lines.drop(1).forEach { line ->
                val colon = line.indexOf(':')
                if (colon <= 0) return null
                // The first of a repeated header counts, as with the desktop's server.
                headers.getOrPut(line.substring(0, colon).trim().lowercase()) { line.substring(colon + 1).trim() }
            }
            return Head(first[0], first[1], headers)
        }

        /** Exactly [length] bytes; null when the caller stops short. */
        fun body(length: Int): ByteArray? {
            val bytes = ByteArray(length)
            var read = 0
            while (read < length) {
                allowRead()
                val count = input.read(bytes, read, length - read)
                if (count < 0) return null
                read += count
            }
            return bytes
        }

        fun discard() {
            socket.soTimeout = DISCARD_MILLIS
            val scrap = ByteArray(8_192)
            var left = MAX_DISCARD_BYTES
            while (left > 0) {
                val count = input.read(scrap)
                if (count < 0) return
                left -= count
            }
        }
    }

    companion object {
        /**
         * The same host for another loopback protocol ([com.hereliesaz.geministrator.commands.CommandMcpServer]), on a port of the
         * system's choosing. [threads] is how many requests may be in hand at once: one that waits for a person holds its thread.
         */
        fun serving(
            refuseBeforeBody: (String, String, Map<String, String>, A2aCaller) -> A2aHttpResponse?,
            respond: suspend (String, String, Map<String, String>, String, A2aCaller) -> A2aHttpResponse,
            threads: Int,
        ): LoopbackA2aHttp = LoopbackA2aHttp(refuseBeforeBody, respond, port = 0, threads = threads)

        /** How long one request may take to arrive; the desktop's servers allow as much. */
        private const val MAX_REQUEST_MILLIS = 15_000L

        /** Letting go of the port takes a moment, not longer. */
        private const val MAX_CLOSE_MILLIS = 1_000L
        private const val MAX_HEAD_BYTES = 32 * 1024
        private const val DISCARD_MILLIS = 500
        private const val MAX_DISCARD_BYTES = 256 * 1024
        private val REASONS = mapOf(
            200 to "OK", 202 to "Accepted", 400 to "Bad Request", 401 to "Unauthorized", 403 to "Forbidden", 404 to "Not Found", 405 to "Method Not Allowed",
            411 to "Length Required", 413 to "Content Too Large", 429 to "Too Many Requests", 500 to "Internal Server Error",
        )
    }
}
