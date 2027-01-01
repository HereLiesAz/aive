package com.hereliesaz.geministrator

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlinx.coroutines.test.runTest

class GitHubDeviceLoginTest {
    private fun login(vararg tokenReplies: String): GitHubDeviceLogin {
        val replies = ArrayDeque(tokenReplies.toList())
        val engine = MockEngine { request ->
            val body = if (request.url.encodedPath == "/login/device/code") {
                """{"device_code":"d","user_code":"AB-12","verification_uri":"https://github.com/login/device","interval":5,"expires_in":900}"""
            } else {
                replies.removeFirst().also { if (it == OFFLINE) error(OFFLINE) }
            }
            respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }
        return GitHubDeviceLogin(HttpClient(engine), clientId = "id")
    }

    @Test fun itWaitsForTheKeeperAndReturnsTheToken() = runTest {
        val login = login("""{"error":"authorization_pending"}""", """{"error":"slow_down","interval":10}""", """{"access_token":"t"}""")
        val challenge = login.begin()
        assertEquals("AB-12", challenge.userCode)
        assertEquals("t", login.await(challenge))
    }

    @Test fun aFailedRequestDoesNotEndTheWait() = runTest {
        val login = login(OFFLINE, OFFLINE, """{"access_token":"t"}""")
        assertEquals("t", login.await(login.begin()))
    }

    @Test fun aRefusalIsThrown() = runTest {
        val login = login("""{"error":"access_denied"}""")
        assertEquals("access_denied", assertFailsWith<IllegalStateException> { login.await(login.begin()) }.message)
    }

    @Test fun aBuildWithNoAppOffersNoSignIn() {
        assertFalse(GitHubDeviceLogin(HttpClient(MockEngine { respond("") }), clientId = "").configured)
    }

    @Test
    fun theAccountIsNamedAndItsPictureKeptWithoutSendingItTheToken() = runTest {
        val engine = MockEngine { request ->
            if (request.url.host == "api.github.com") {
                assertEquals("Bearer t", request.headers["Authorization"])
                respond("""{"login":"az","name":"Az","avatar_url":"https://avatars.example/u/1"}""")
            } else {
                assertEquals(null, request.headers["Authorization"])
                respond(byteArrayOf(1, 2, 3))
            }
        }
        assertEquals(GitHubAccount("az", "Az", "AQID", "t".hashCode()), GitHubDeviceLogin(HttpClient(engine)).account("t"))
    }

    private companion object {
        const val OFFLINE = "offline"
    }
}
