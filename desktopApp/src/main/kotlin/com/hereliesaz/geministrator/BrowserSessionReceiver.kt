package com.hereliesaz.geministrator

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.net.InetAddress
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Where Aive's browser extension (browser-extension/) hands over [vendor]'s session cookies: a server on this machine only, open for one
 * sign-in, answering only the holder of [code]. The first jar that looks signed in completes [received].
 */
internal class BrowserSessionReceiver(private val vendor: WebVendor) : AutoCloseable {
    private val token = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0)

    /** What the keeper pastes into the extension. */
    val code: String = "${server.address.port}-$token"

    /** The session as a `Cookie` header value. */
    val received = CompletableDeferred<String>()

    init {
        server.createContext("/wanted") { exchange ->
            answer(exchange, "GET") {
                200 to buildJsonObject {
                    put("name", vendor.displayName)
                    put("cookieUrls", buildJsonArray { vendor.cookieUrls.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } })
                }.toString()
            }
        }
        server.createContext("/session") { exchange ->
            answer(exchange, "POST") {
                val jar = jarOf(exchange.requestBody.readNBytes(MAX_BYTES).decodeToString())
                if (jar != null && vendor.looksSignedIn(jar)) {
                    received.complete(jar)
                    200 to "Taken."
                } else {
                    422 to "This browser is not signed in to ${vendor.displayName}. Sign in there, then press Send again."
                }
            }
        }
        server.start()
    }

    private fun answer(exchange: HttpExchange, method: String, reply: () -> Pair<Int, String>) {
        // HttpExchange is not AutoCloseable.
        try {
            val sent = exchange.requestHeaders.getFirst("Authorization").orEmpty()
            val (status, body) = when {
                !MessageDigest.isEqual(sent.toByteArray(), "Bearer $token".toByteArray()) -> 401 to "Wrong code."
                exchange.requestMethod != method -> 405 to "Wrong method."
                else -> reply()
            }
            val bytes = body.toByteArray()
            exchange.sendResponseHeaders(status, bytes.size.toLong())
            exchange.responseBody.write(bytes)
        } finally {
            exchange.close()
        }
    }

    /** The posted cookies as one header value; a pair that could not sit in a header is left out. Null when the body is not the expected shape. */
    private fun jarOf(body: String): String? = runCatching {
        Json.parseToJsonElement(body).jsonObject.getValue("cookies").jsonArray.mapNotNull { entry ->
            val name = entry.jsonObject["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val value = entry.jsonObject["value"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (name.isEmpty() || name.any { it <= ' ' || it == ';' || it == '=' } || value.any { it < ' ' || it == ';' }) null else "$name=$value"
        }.joinToString("; ")
    }.getOrNull()

    override fun close() = server.stop(0)

    private companion object {
        const val MAX_BYTES = 256 * 1024
    }
}
