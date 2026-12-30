package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.a2a.A2aCaller
import com.hereliesaz.geministrator.a2a.A2aHttpResponse
import com.hereliesaz.geministrator.a2a.A2aServer
import com.sun.net.httpserver.HttpExchange
import kotlinx.coroutines.runBlocking

/** [A2aServer] over the JDK's HTTP server, the same for every host that listens. */
object A2aHttpServing {
    /** Answers one request with [core] and closes the exchange. */
    fun serve(core: A2aServer, exchange: HttpExchange) {
        try {
            val headers = exchange.requestHeaders.entries.associate { (name, values) -> name to values.firstOrNull().orEmpty() }
            val remote = exchange.remoteAddress?.address
            val caller = A2aCaller(
                address = remote?.hostAddress.orEmpty(),
                isLoopback = remote?.isLoopbackAddress == true,
            )
            val path = exchange.requestURI.rawPath
            // Who is asking, the Host and the token are judged from the headers; a refused caller's body is never read.
            val refused = core.refusalBeforeBody(exchange.requestMethod, path, headers, caller)
            val response = when {
                refused != null -> refused
                HttpRequestGuard.declaresTooLarge(exchange, A2aServer.MAX_BODY_BYTES) -> A2aHttpResponse(413, """{"error":"request too large"}""")
                else -> {
                    val bytes = HttpRequestGuard.readBody(exchange, A2aServer.MAX_BODY_BYTES)
                    if (bytes.size > A2aServer.MAX_BODY_BYTES) {
                        A2aHttpResponse(413, """{"error":"request too large"}""")
                    } else {
                        runCatching {
                            runBlocking {
                                core.handle(exchange.requestMethod, path, headers, bytes.decodeToString(), caller)
                            }
                        }.getOrElse {
                            A2aHttpResponse(500, """{"error":"internal error"}""")
                        }
                    }
                }
            }
            val body = response.body.encodeToByteArray()
            exchange.responseHeaders.add("Content-Type", "${response.contentType}; charset=utf-8")
            exchange.responseHeaders.add("Cache-Control", "no-store")
            exchange.responseHeaders.add("X-Content-Type-Options", "nosniff")
            response.headers.forEach { (name, value) -> exchange.responseHeaders.add(name, value) }
            exchange.sendResponseHeaders(response.status, if (body.isEmpty()) -1L else body.size.toLong())
            if (body.isNotEmpty()) exchange.responseBody.write(body)
        } finally {
            exchange.close()
        }
    }
}
