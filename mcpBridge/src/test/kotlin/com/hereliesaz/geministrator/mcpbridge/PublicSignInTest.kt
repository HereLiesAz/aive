package com.hereliesaz.geministrator.mcpbridge

import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PublicSignInTest {
    private val token = "0123456789abcdef0123456789abcdef"
    private val verifier = "a-verifier-of-at-least-forty-three-characters-long"
    private var clock = 1_000L
    private val signIn = PublicSignIn("https://aive.example", token) { clock }

    private fun allow(asked: Map<String, String> = asked(verifier), typed: String = token) = signIn.answer("POST", "/authorize", null, form(asked + ("token" to typed)))!!
    private fun code() = allow().location!!.substringAfter("code=").substringBefore("&")
    private fun trade(fields: Map<String, String>) = signIn.answer("POST", "/token", null, form(fields))!!
    private fun SignInReply.field(name: String) = Json.parseToJsonElement(body).jsonObject[name]!!.jsonPrimitive.content

    @Test
    fun theRightTokenSendsACodeToChatGptAloneAndTheCodeBuysAnAccessToken() {
        val back = allow(asked(verifier) + ("state" to "a&b"))
        assertEquals(302, back.status)
        assertTrue(back.location!!.startsWith("https://chatgpt.com/connector_platform_oauth_redirect?code="))
        assertTrue("state=a%26b" in back.location!! && back.location!!.endsWith("iss=https%3A%2F%2Faive.example"))
        val given = trade(exchange(back.location!!.substringAfter("code=").substringBefore("&"), verifier))
        assertEquals(200, given.status)
        assertTrue(signIn.accepts(given.field("access_token")))
        assertFalse(signIn.accepts(given.field("refresh_token")), "a renewal token is not a pass")
        clock += PublicSignIn.ACCESS_MILLIS
        assertFalse(signIn.accepts(given.field("access_token")), "it ends")
    }

    @Test
    fun aWrongTokenAWrongClientOrAnotherReturnAddressGetsNoCode() {
        assertNull(allow(typed = "wrong").location)
        assertNull(allow(typed = "").location)
        listOf("client_id" to "https://evil.example/c.json", "redirect_uri" to "https://evil.example/", "code_challenge_method" to "plain", "code_challenge" to "short", "resource" to "https://other.example/mcp").forEach { wrong ->
            val answer = allow(asked(verifier) + wrong)
            assertEquals(400, answer.status, wrong.first)
            assertNull(answer.location)
        }
        val twice = signIn.answer("POST", "/authorize", null, form(asked(verifier) + ("token" to token)) + "&redirect_uri=https%3A%2F%2Fevil.example")!!
        assertEquals(400, twice.status)
    }

    @Test
    fun aCodeWorksOnceForAMinuteAndOnlyWithItsVerifier() {
        val once = code()
        assertEquals(200, trade(exchange(once, verifier)).status)
        assertEquals(400, trade(exchange(once, verifier)).status)
        val guessed = code()
        assertEquals(400, trade(exchange(guessed, "x".repeat(50))).status)
        assertEquals(400, trade(exchange(guessed, verifier)).status, "a wrong try spends it")
        val late = code()
        clock += PublicSignIn.CODE_MILLIS
        assertEquals(400, trade(exchange(late, verifier)).status)
    }

    @Test
    fun aRenewalTokenIsReplacedEachTimeItIsUsed() {
        val first = trade(exchange(code(), verifier)).field("refresh_token")
        val renew = { value: String -> trade(mapOf("grant_type" to "refresh_token", "client_id" to PublicSignIn.CLIENT, "refresh_token" to value)) }
        val second = renew(first)
        assertEquals(200, second.status)
        assertTrue(signIn.accepts(second.field("access_token")))
        assertEquals(400, renew(first).status)
        assertEquals(200, renew(second.field("refresh_token")).status)
    }

    @Test
    fun whatTheRequestSaysCannotAddMarkupToThePage() {
        val page = signIn.answer("GET", "/authorize", form(asked(verifier) + ("state" to "\"><script>x</script>")), "")!!
        assertEquals(200, page.status)
        assertFalse("<script>" in page.body)
        assertFalse(token in page.body)
    }

    @Test
    fun itDescribesItselfAsTheProtocolAsksAndTakesOnlyAnHttpsOrigin() {
        assertEquals("https://aive.example/mcp", signIn.answer("GET", "/.well-known/oauth-protected-resource", null, "")!!.field("resource"))
        assertEquals("https://aive.example", signIn.answer("GET", "/.well-known/oauth-authorization-server", null, "")!!.field("issuer"))
        assertNull(signIn.answer("GET", "/.well-known/other", null, ""))
        assertEquals("https://aive.example:8443", PublicSignIn.originOf("https://AIVE.example:8443/"))
        listOf("http://aive.example", "aive.example", "https://aive.example/x", "https://me@aive.example", "").forEach { assertFailsWith<IllegalArgumentException>(it) { PublicSignIn.originOf(it) } }
    }

    companion object {
        fun form(fields: Map<String, String>) = fields.entries.joinToString("&") { "${it.key}=" + URLEncoder.encode(it.value, Charsets.UTF_8) }

        fun asked(verifier: String) = mapOf(
            "response_type" to "code", "client_id" to PublicSignIn.CLIENT, "redirect_uri" to PublicSignIn.RETURN, "code_challenge_method" to "S256",
            "code_challenge" to Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray())),
            "resource" to "https://aive.example/mcp",
        )

        fun exchange(code: String, verifier: String) = mapOf(
            "grant_type" to "authorization_code", "client_id" to PublicSignIn.CLIENT, "redirect_uri" to PublicSignIn.RETURN, "code" to code, "code_verifier" to verifier,
            "resource" to "https://aive.example/mcp",
        )
    }
}
