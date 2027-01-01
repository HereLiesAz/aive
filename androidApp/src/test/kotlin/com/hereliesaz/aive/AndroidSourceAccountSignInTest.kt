package com.hereliesaz.aive

import com.hereliesaz.geministrator.OpenRouterAccountAuthorization
import com.hereliesaz.geministrator.ProviderDeviceAuthorization
import com.hereliesaz.geministrator.BrowserSourceAccountSignIn
import com.hereliesaz.geministrator.ProviderCatalog
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidSourceAccountSignInTest {
    private val client = HttpClient(
        MockEngine { request ->
            val answer = when (request.url.encodedPath) {
                "/api/v1/auth/keys" -> """{"key":"sk-or-issued"}"""
                "/oauth/device" -> """{"device_code":"d","user_code":"ABCD","verification_uri":"https://huggingface.co/activate"}"""
                "/oauth/token" -> """{"error":"authorization_pending"}"""
                else -> error("Unexpected path: ${request.url}")
            }
            respond(answer, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        },
    )

    private fun signIn(ids: Map<String, String>) =
        BrowserSourceAccountSignIn(OpenRouterAccountAuthorization(client), ProviderDeviceAuthorization(client, ids))

    @After
    fun close() = client.close()

    @Test
    fun onlyRegisteredSourcesAreOffered() {
        val signIn = signIn(mapOf(ProviderCatalog.HUGGING_FACE_ID to "", ProviderCatalog.POLLINATIONS_ID to "pk_public"))
        assertTrue(signIn.offers(ProviderCatalog.OPENROUTER_ID))
        assertTrue(signIn.offers(ProviderCatalog.POLLINATIONS_ID))
        assertFalse(signIn.offers(ProviderCatalog.HUGGING_FACE_ID))
        assertFalse(signIn.offers(ProviderCatalog.GROQ_ID))
    }

    @Test
    fun openRouterTakesACodeBackAndTheOthersShowOne() = runBlocking {
        val signIn = signIn(mapOf(ProviderCatalog.HUGGING_FACE_ID to "public"))
        val routed = signIn.begin(ProviderCatalog.OPENROUTER_ID)
        assertTrue(routed.url.startsWith("https://openrouter.ai/auth?code_challenge="))
        assertEquals(null, routed.userCode)
        assertEquals("sk-or-issued", signIn.finish(ProviderCatalog.OPENROUTER_ID, "code"))
        assertEquals("ABCD", signIn.begin(ProviderCatalog.HUGGING_FACE_ID).userCode)
        assertEquals(null, signIn.finish(ProviderCatalog.HUGGING_FACE_ID, null))
    }
}
