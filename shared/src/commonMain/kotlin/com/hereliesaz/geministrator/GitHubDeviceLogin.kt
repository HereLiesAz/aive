package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.net.boundedBodyText
import com.hereliesaz.geministrator.net.boundedBytes
import io.ktor.client.HttpClient
import io.ktor.client.request.forms.FormDataContent
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.HttpHeaders
import io.ktor.http.Parameters
import kotlin.io.encoding.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Signing in to GitHub by its device flow: the app shows a code, the keeper enters it at GitHub in a browser, and GitHub hands the app a
 * token. No password passes through the app and it holds no client secret.
 */
class GitHubDeviceLogin(
    private val client: HttpClient,
    private val clientId: String = CLIENT_ID,
    private val baseUrl: String = "https://github.com",
    private val apiUrl: String = "https://api.github.com",
) {
    /** What the keeper is shown: the [userCode] to type at [verificationUrl], and the polling terms [await] keeps to. */
    data class Challenge(val userCode: String, val verificationUrl: String, val deviceCode: String, val intervalSeconds: Int, val expiresInSeconds: Int)

    /** The keeper's private repository, reached with [token] (docs/Private-Repository.md). */
    fun privateRepository(token: String): GitHubPrivateRepository = GitHubPrivateRepository(client, token, apiUrl)

    /** False in a build with no registered OAuth app: signing in is then not offered, and a token is pasted instead. */
    val configured: Boolean get() = clientId.isNotBlank()

    suspend fun begin(): Challenge {
        check(configured) { "No GitHub OAuth app is registered in this build" }
        val reply = post("$baseUrl/login/device/code", "client_id" to clientId, "scope" to SCOPES)
        val url = reply.text("verification_uri")
        check(url.startsWith("$baseUrl/")) { "GitHub returned an untrusted verification address" }
        return Challenge(
            userCode = reply.text("user_code"), verificationUrl = url, deviceCode = reply.text("device_code"),
            intervalSeconds = reply.number("interval") ?: 5, expiresInSeconds = reply.number("expires_in") ?: 900,
        )
    }

    /** Whose [token] this is. A picture that cannot be fetched is left out rather than failing the sign-in. */
    suspend fun account(token: String): GitHubAccount {
        val response = client.get("$apiUrl/user") {
            header(HttpHeaders.Authorization, "Bearer $token")
            header(HttpHeaders.Accept, "application/vnd.github+json")
        }
        check(response.status.value in 200..299) { "HTTP ${response.status.value}" }
        val user = Json.parseToJsonElement(response.boundedBodyText()).jsonObject
        val picture = user["avatar_url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.startsWith("https://") }
        return GitHubAccount(
            login = user.text("login"),
            name = user["name"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank),
            avatar = picture?.let { url -> avatar(url) },
            credential = token.hashCode(),
        )
    }

    private suspend fun avatar(url: String): String? = try {
        // Fetched without the token, and small: it is drawn at 40 dp.
        val response = client.get(url) { this.url.parameters.append("s", "96") }
        if (response.status.value in 200..299) Base64.encode(response.boundedBytes(AVATAR_MAX_BYTES)) else null
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    /**
     * Waits until the keeper has entered the code, and returns the access token. Throws when GitHub refuses or the code expires.
     * A request that fails does not end the wait: the keeper is in a browser meanwhile, and Android blocks a background app's
     * network, so the next one after they come back is the one that counts.
     */
    suspend fun await(challenge: Challenge): String {
        var interval = challenge.intervalSeconds.coerceAtLeast(1)
        var waited = 0
        var lastFailure: Exception? = null
        while (waited < challenge.expiresInSeconds) {
            delay(interval * 1000L)
            waited += interval
            val reply = try {
                post(
                    "$baseUrl/login/oauth/access_token",
                    "client_id" to clientId, "device_code" to challenge.deviceCode, "grant_type" to "urn:ietf:params:oauth:grant-type:device_code",
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                lastFailure = failed
                continue
            }
            lastFailure = null
            reply["access_token"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)?.let { return it }
            when (val error = reply["error"]?.jsonPrimitive?.contentOrNull) {
                "authorization_pending" -> Unit
                "slow_down" -> interval = reply.number("interval") ?: (interval + 5)
                else -> error(error ?: "no token")
            }
        }
        // Every request since the last answer failed: say why rather than that the code ran out.
        throw lastFailure ?: IllegalStateException("expired_token")
    }

    private suspend fun post(url: String, vararg form: Pair<String, String>): JsonObject {
        val response = client.post(url) {
            header(HttpHeaders.Accept, "application/json")
            setBody(FormDataContent(Parameters.build { form.forEach { (name, value) -> append(name, value) } }))
        }
        check(response.status.value in 200..299) { "HTTP ${response.status.value}" }
        return Json.parseToJsonElement(response.boundedBodyText()).jsonObject
    }

    private fun JsonObject.text(name: String): String =
        this[name]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank) ?: error(this["error"]?.jsonPrimitive?.contentOrNull ?: "no $name")

    private fun JsonObject.number(name: String): Int? = this[name]?.jsonPrimitive?.intOrNull

    companion object {
        private const val AVATAR_MAX_BYTES = 256 * 1024

        /** The app's own public OAuth app identifier (not a secret), from github.com/settings/developers with device flow enabled. */
        const val CLIENT_ID = "Ov23lietZqJaF2PJwFgQ"

        /** `repo` for reading, branching and merging requests; `workflow` to install and run the coding agent's Actions workflow. */
        const val SCOPES = "repo workflow"
    }
}
