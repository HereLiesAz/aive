package com.hereliesaz.geministrator

import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BrowserSessionReceiverTest {
    private val http = HttpClient.newHttpClient()

    private fun post(receiver: BrowserSessionReceiver, token: String, body: String): Int {
        val port = receiver.code.substringBefore('-')
        val request = HttpRequest.newBuilder(URI("http://127.0.0.1:$port/session"))
            .header("Authorization", "Bearer $token")
            .POST(HttpRequest.BodyPublishers.ofString(body)).build()
        return http.send(request, HttpResponse.BodyHandlers.ofString()).statusCode()
    }

    @Test
    fun onlyTheCodeHolderWithASignedInJarIsTaken() {
        BrowserSessionReceiver(WebVendor.Claude).use { receiver ->
            val token = receiver.code.substringAfter('-')
            val signedIn = """{"cookies":[{"name":"sessionKey","value":"abc"},{"name":"bad","value":"a;b"}]}"""
            assertEquals(401, post(receiver, "0".repeat(32), signedIn))
            assertEquals(422, post(receiver, token, """{"cookies":[{"name":"other","value":"x"}]}"""))
            assertFalse(receiver.received.isCompleted)
            assertEquals(200, post(receiver, token, signedIn))
            assertTrue(receiver.received.isCompleted)
        }
    }

    /** A vendor added without its address in the manifest could never be read by the extension. */
    @Test
    fun theExtensionMayReadEveryVendorsCookies() {
        val manifest = File("../browser-extension/manifest.json").readText()
        WebVendor.entries.flatMap { it.cookieUrls }.forEach { url ->
            val labels = URI(url).host.split('.')
            val covered = (0..labels.size - 2).any { "\"https://*.${labels.drop(it).joinToString(".")}/*\"" in manifest }
            assertTrue(covered, "browser-extension/manifest.json does not cover $url")
        }
    }
}
