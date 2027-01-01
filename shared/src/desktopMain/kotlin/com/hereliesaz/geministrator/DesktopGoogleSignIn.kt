package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.net.boundedBodyText
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.google_sign_in_done_page
import com.hereliesaz.geministrator.resources.google_sign_in_stopped_page
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.ktor.client.HttpClient
import io.ktor.client.request.forms.FormDataContent
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.Parameters
import io.ktor.http.ParametersBuilder
import java.net.InetAddress
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.getString
import uniffi.aive_ffi.GoogleRedirect
import uniffi.aive_ffi.GoogleTokenOutcome
import uniffi.aive_ffi.googleAuthorizationUrl
import uniffi.aive_ffi.googleRedirect
import uniffi.aive_ffi.googleTokenReply

/**
 * Google's sign-in for installed desktop apps: the system browser, an answer on a loopback address of this computer, and PKCE. What is kept
 * is the refresh token; access tokens live in memory. [clientId] is the app's public "Desktop app" client. Google issues a secret with such a
 * client and its token endpoint takes it; an installed app cannot keep it secret, so it is not relied on for anything, and it is given to the
 * build, never written in the source (docs/Google-Drive.md).
 */
class DesktopGoogleSignIn(
    private val client: HttpClient,
    private val clientId: String,
    private val clientSecret: String = "",
    private val tokenUrl: String = "https://oauth2.googleapis.com/token",
    private val apiUrl: String = "https://www.googleapis.com",
    private val random: SecureRandom = SecureRandom(),
    private val waitMillis: Long = WAIT_MILLIS,
) : GoogleSignIn {
    private class Cached(val kept: String, val token: String, val goodUntilNanos: Long)

    private var cached: Cached? = null
    private val refreshing = Mutex()

    override suspend fun signIn(openPage: (String) -> Unit): String {
        NativeCore.require()
        val verifier = randomText(VERIFIER_BYTES)
        val challenge = base64Url(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))
        val state = randomText(STATE_BYTES)
        val done = getString(Res.string.google_sign_in_done_page)
        val stopped = getString(Res.string.google_sign_in_stopped_page)
        val reply = CompletableDeferred<GoogleRedirect>()
        // The loopback address only, on a port the system picks: nothing off this computer can reach it.
        val server = withContext(Dispatchers.IO) {
            HttpServer.create(InetSocketAddress(InetAddress.getByName(LOOPBACK), 0), 0)
        }
        val (redirect, code) = try {
            server.createContext("/") { exchange ->
                val asked = exchange.requestURI
                val outcome = googleRedirect(asked.rawPath + asked.rawQuery?.let { "?$it" }.orEmpty(), state)
                when (outcome) {
                    GoogleRedirect.NotOurs -> exchange.answer(404, "")
                    is GoogleRedirect.Code -> exchange.answer(200, done)
                    is GoogleRedirect.Refused -> exchange.answer(200, stopped)
                }
                if (outcome != GoogleRedirect.NotOurs) reply.complete(outcome)
            }
            server.start()
            val loopback = "http://$LOOPBACK:${server.address.port}"
            openPage(googleAuthorizationUrl(clientId, loopback, challenge, state))
            when (val outcome = withTimeoutOrNull(waitMillis) { reply.await() }) {
                is GoogleRedirect.Code -> loopback to outcome.code
                is GoogleRedirect.Refused -> throw GoogleDriveException(outcome.error)
                else -> throw GoogleDriveException("no answer came back from Google's page")
            }
        } finally {
            server.stop(0)
        }
        val granted = accepted(
            grant {
                append("grant_type", "authorization_code")
                append("code", code)
                append("code_verifier", verifier)
                append("redirect_uri", redirect)
            },
        )
        val kept = granted.refreshToken ?: throw GoogleDriveException("Google sent no token to keep")
        refreshing.withLock { cached = cacheOf(kept, granted) }
        return kept
    }

    override suspend fun accessToken(kept: String, refused: String?): String = refreshing.withLock {
        val held = cached?.takeIf { it.kept == kept && it.token != refused && System.nanoTime() - it.goodUntilNanos < 0 }
        held?.token ?: run {
            NativeCore.require()
            val granted = accepted(
                grant {
                    append("grant_type", "refresh_token")
                    append("refresh_token", kept)
                },
            )
            cacheOf(kept, granted).also { cached = it }.token
        }
    }

    override fun drive(kept: String): GoogleDrive = GoogleDrive(client, { accessToken(kept, it) }, apiUrl)

    private suspend fun grant(form: ParametersBuilder.() -> Unit): GoogleTokenOutcome {
        val response = client.post(tokenUrl) {
            setBody(
                FormDataContent(
                    Parameters.build {
                        append("client_id", clientId)
                        if (clientSecret.isNotBlank()) append("client_secret", clientSecret)
                        form()
                    },
                ),
            )
        }
        return googleTokenReply(response.status.value.toUShort(), response.boundedBodyText(MAX_REPLY_BYTES))
    }

    private fun accepted(outcome: GoogleTokenOutcome): GoogleTokenOutcome.Granted = when (outcome) {
        is GoogleTokenOutcome.Granted -> outcome
        GoogleTokenOutcome.ScopeNotGranted -> throw GoogleDriveException("the Google Drive box was not ticked, so the app was not let in")
        GoogleTokenOutcome.SignedOut -> throw GoogleSignedOutException()
        is GoogleTokenOutcome.Failed -> throw GoogleDriveException(outcome.message)
    }

    private fun cacheOf(kept: String, granted: GoogleTokenOutcome.Granted) =
        Cached(kept, granted.accessToken, System.nanoTime() + granted.freshSeconds.toLong() * NANOS_PER_SECOND)

    private fun randomText(bytes: Int): String = base64Url(ByteArray(bytes).also(random::nextBytes))

    private fun base64Url(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    private fun HttpExchange.answer(status: Int, words: String) {
        val safe = words.replace("&", "&amp;").replace("<", "&lt;")
        val page = if (words.isEmpty()) ByteArray(0) else "<!doctype html><meta charset=\"utf-8\"><title>The Aive</title><p>$safe</p>".toByteArray()
        responseHeaders.add("Content-Type", "text/html; charset=utf-8")
        sendResponseHeaders(status, if (page.isEmpty()) -1L else page.size.toLong())
        if (page.isNotEmpty()) responseBody.write(page)
        close()
    }

    private companion object {
        const val LOOPBACK = "127.0.0.1"
        const val VERIFIER_BYTES = 48
        const val STATE_BYTES = 24
        const val MAX_REPLY_BYTES = 64 * 1024
        const val NANOS_PER_SECOND = 1_000_000_000L
        const val WAIT_MILLIS = 5 * 60 * 1000L
    }
}
