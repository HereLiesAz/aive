package com.hereliesaz.geministrator

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.http.parseQueryString
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.runBlocking

/** The desktop sign-in against a stand-in for Google's token address, with a real request to the loopback address in the browser's place. */
class DesktopGoogleSignInTest {
    private class FakeTokens(
        var scope: String = GOOGLE_DRIVE_SCOPE,
        var refreshError: String? = null,
    ) {
        val forms = mutableListOf<Map<String, String>>()
        private var issued = 0

        val client = HttpClient(
            MockEngine { request ->
                val sent = parseQueryString(request.body.toByteArray().decodeToString())
                val form = sent.names().associateWith { sent[it].orEmpty() }
                forms += form
                val json = headersOf(HttpHeaders.ContentType, "application/json")
                val error = refreshError
                if (error != null && form["grant_type"] == "refresh_token") {
                    respond("""{"error":"$error"}""", HttpStatusCode.BadRequest, json)
                } else {
                    issued++
                    val kept = if (form["grant_type"] == "authorization_code") ""","refresh_token":"kept-1"""" else ""
                    respond("""{"access_token":"access-$issued","expires_in":3599,"scope":"$scope"$kept}""", HttpStatusCode.OK, json)
                }
            },
        )

        fun signIn() = DesktopGoogleSignIn(client, "the-client", "the-secret", waitMillis = 20_000L)
    }

    /** What the keeper's browser would send back, after first what some other page might try. Returns the asked-for query. */
    private fun browser(answer: String, asked: MutableMap<String, String>, statuses: MutableList<Int>): (String) -> Unit = { page ->
        val query = parseQueryString(URI(page).rawQuery)
        query.names().forEach { asked[it] = query[it].orEmpty() }
        val back = asked.getValue("redirect_uri")
        fun get(target: String): Int = (URI(back + target).toURL().openConnection() as HttpURLConnection).run {
            try {
                responseCode
            } finally {
                disconnect()
            }
        }
        statuses += get("/?code=forged&state=not-this-one")
        statuses += get("/?$answer&state=${asked.getValue("state")}")
    }

    @Test
    fun theCodeIsTradedWithTheVerifierThatMatchesTheChallenge(): Unit = runBlocking {
        val google = FakeTokens()
        val signIn = google.signIn()
        val asked = mutableMapOf<String, String>()
        val statuses = mutableListOf<Int>()

        val kept = signIn.signIn(browser("code=c-1", asked, statuses))

        assertEquals("kept-1", kept)
        // The request without this attempt's state ended nothing.
        assertEquals(listOf(404, 200), statuses)
        assertEquals(GOOGLE_DRIVE_SCOPE, asked["scope"])
        assertEquals("S256", asked["code_challenge_method"])
        val form = google.forms.single()
        assertEquals("c-1", form["code"])
        assertEquals("the-client", form["client_id"])
        assertEquals("the-secret", form["client_secret"])
        assertEquals(asked["redirect_uri"], form["redirect_uri"])
        val hashed = MessageDigest.getInstance("SHA-256").digest(form.getValue("code_verifier").toByteArray())
        assertEquals(Base64.getUrlEncoder().withoutPadding().encodeToString(hashed), asked["code_challenge"])

        // The token just granted is used again; one Drive turned down is replaced.
        assertEquals("access-1", signIn.accessToken(kept))
        assertEquals(1, google.forms.size)
        assertEquals("access-2", signIn.accessToken(kept, refused = "access-1"))
        assertEquals("kept-1", google.forms.last()["refresh_token"])
    }

    @Test
    fun aRefusalOrAnUntickedBoxKeepsNothing(): Unit = runBlocking {
        val refused = FakeTokens()
        assertFailsWith<GoogleDriveException> { refused.signIn().signIn(browser("error=access_denied", mutableMapOf(), mutableListOf())) }
        assertEquals(0, refused.forms.size)

        val unticked = FakeTokens(scope = "openid")
        assertFailsWith<GoogleDriveException> { unticked.signIn().signIn(browser("code=c-1", mutableMapOf(), mutableListOf())) }
    }

    @Test
    fun aWithdrawnSignInSaysToSignInAgain(): Unit = runBlocking {
        val google = FakeTokens(refreshError = "invalid_grant")
        assertFailsWith<GoogleSignedOutException> { google.signIn().accessToken("kept-1") }
    }

    @Test
    fun theKotlinAndRustScopesAreTheSame() {
        NativeCore.require()
        assertEquals(uniffi.aive_ffi.googleDriveScope(), GOOGLE_DRIVE_SCOPE)
    }
}
