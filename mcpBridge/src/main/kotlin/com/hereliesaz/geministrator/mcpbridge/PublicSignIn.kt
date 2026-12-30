package com.hereliesaz.geministrator.mcpbridge

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** One answer of the sign-in pages. */
internal class SignInReply(val status: Int, val type: String, val body: String, val location: String? = null)

/**
 * The OAuth sign-in in front of `aive-mcp --http` on the user's own public address (docs/MCP.md, "A public address, for ChatGPT"). ChatGPT cannot
 * be given a bearer token; it can only be sent to a sign-in page. This one asks for the token the user set, and gives ChatGPT one of its own that
 * ends after an hour and is renewed for up to 30 days.
 *
 * It is as small as the flow allows: one client (ChatGPT's published client id) with its one published return address, authorization code with
 * PKCE S256, no client registration and no request to anywhere. Codes and tokens are random, kept as hashes, in memory only: restarting the
 * program ends every sign-in.
 */
internal class PublicSignIn(publicUrl: String, private val token: String, private val now: () -> Long = System::currentTimeMillis) {
    /** The public origin, which is also the issuer: `https://` and a host, with a port when it is not 443. */
    val issuer: String = originOf(publicUrl)
    val host: String = URI(issuer).host.lowercase()
    val resource: String = "$issuer/mcp"
    val challenge: String = "Bearer resource_metadata=\"$issuer$RESOURCE_METADATA\""

    private class Code(val challenge: String, val ends: Long)
    private val codes = HashMap<String, Code>()
    private val access = HashMap<String, Long>()
    private val refresh = HashMap<String, Long>()
    private val random = SecureRandom()

    /** Whether [given] is a token this sign-in gave out that has not ended. */
    @Synchronized
    fun accepts(given: String): Boolean = (access[hash(given)] ?: 0L) > now()

    /** Answers [path]; null when it is not one of the sign-in's. [query] and [form] are still encoded. */
    fun answer(method: String, path: String, query: String?, form: String): SignInReply? = when (path) {
        RESOURCE_METADATA, "$RESOURCE_METADATA/mcp" -> json(200, buildJsonObject {
            put("resource", resource)
            put("authorization_servers", JsonArray(listOf(JsonPrimitive(issuer))))
            put("bearer_methods_supported", JsonArray(listOf(JsonPrimitive("header"))))
        })
        SERVER_METADATA -> json(200, buildJsonObject {
            put("issuer", issuer)
            put("authorization_endpoint", issuer + AUTHORIZE)
            put("token_endpoint", issuer + TOKEN)
            put("response_types_supported", JsonArray(listOf(JsonPrimitive("code"))))
            put("grant_types_supported", JsonArray(listOf(JsonPrimitive("authorization_code"), JsonPrimitive("refresh_token"))))
            put("code_challenge_methods_supported", JsonArray(listOf(JsonPrimitive("S256"))))
            put("token_endpoint_auth_methods_supported", JsonArray(listOf(JsonPrimitive("none"))))
            put("client_id_metadata_document_supported", true)
            put("authorization_response_iss_parameter_supported", true)
        })
        AUTHORIZE -> when (method) {
            "GET" -> authorize(fields(query.orEmpty()), typed = null)
            "POST" -> fields(form).let { authorize(it, typed = it["token"].orEmpty()) }
            else -> page(405, "Use the link ChatGPT gave you.")
        }
        TOKEN -> if (method == "POST") exchange(fields(form)) else refused("invalid_request")
        else -> null
    }

    private fun authorize(asked: Map<String, String>, typed: String?): SignInReply {
        // Nothing is ever sent to an address that is not ChatGPT's own, so a wrong request stops on this page.
        val wrong = asked["client_id"] != CLIENT || asked["redirect_uri"] != RETURN || asked["response_type"] != "code" ||
            asked["code_challenge_method"] != "S256" || !challengeShape.matches(asked["code_challenge"].orEmpty()) || asked["resource"] != resource
        if (wrong) return page(400, "This is not a sign-in The Aive can answer. Start it from ChatGPT, with this server's address ending in /mcp.")
        if (typed == null) return form(asked, "")
        if (!same(typed.trim(), token)) return form(asked, "<p>That is not the token.</p>")
        val code = secret()
        synchronized(this) {
            prune()
            codes[hash(code)] = Code(asked.getValue("code_challenge"), now() + CODE_MILLIS)
        }
        val back = listOfNotNull("code" to code, asked["state"]?.let { "state" to it }, "iss" to issuer)
            .joinToString("&") { (name, value) -> "$name=" + URLEncoder.encode(value, Charsets.UTF_8) }
        return SignInReply(302, HTML, "", location = "$RETURN?$back")
    }

    @Synchronized
    private fun exchange(given: Map<String, String>): SignInReply {
        prune()
        if (given["client_id"] != CLIENT) return refused("invalid_client")
        if (given["resource"].let { it != null && it != resource }) return refused("invalid_target")
        when (given["grant_type"]) {
            "authorization_code" -> {
                // Taken whatever comes next: a code is good for one try.
                val code = codes.remove(hash(given["code"].orEmpty())) ?: return refused("invalid_grant")
                val verifier = given["code_verifier"].orEmpty()
                val proof = Base64.getUrlEncoder().withoutPadding().encodeToString(sha(verifier))
                if (given["redirect_uri"] != RETURN || !same(proof, code.challenge)) return refused("invalid_grant")
            }
            "refresh_token" -> refresh.remove(hash(given["refresh_token"].orEmpty())) ?: return refused("invalid_grant")
            else -> return refused("unsupported_grant_type")
        }
        val pass = secret()
        val renewal = secret()
        access[hash(pass)] = now() + ACCESS_MILLIS
        refresh[hash(renewal)] = now() + REFRESH_MILLIS
        return json(200, buildJsonObject {
            put("access_token", pass)
            put("token_type", "Bearer")
            put("expires_in", ACCESS_MILLIS / 1000)
            put("refresh_token", renewal)
        })
    }

    private fun prune() {
        val at = now()
        codes.values.removeIf { it.ends <= at }
        access.values.removeIf { it <= at }
        refresh.values.removeIf { it <= at }
    }

    private fun form(asked: Map<String, String>, note: String): SignInReply {
        val kept = listOf("client_id", "redirect_uri", "response_type", "code_challenge", "code_challenge_method", "resource", "state")
            .mapNotNull { name -> asked[name]?.let { "<input type=\"hidden\" name=\"$name\" value=\"${escape(it)}\">" } }.joinToString("")
        return page(200, "ChatGPT asks to use The Aive on your computer. It could read your hives and runs and ask for new ones; it cannot approve anything. Type the token you set for aive-mcp to allow it.",
            "$note<form method=\"post\" action=\"$AUTHORIZE\">$kept<label>Token <input type=\"password\" name=\"token\" autocomplete=\"off\" required></label> <button type=\"submit\">Allow ChatGPT</button></form>")
    }

    private fun page(status: Int, text: String, rest: String = "") = SignInReply(
        status, HTML,
        "<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width\"><title>The Aive</title></head><body><h1>The Aive</h1><p>$text</p>$rest</body></html>",
    )

    private fun json(status: Int, body: JsonObject) = SignInReply(status, "application/json", body.toString())
    private fun refused(error: String) = json(if (error == "invalid_client") 401 else 400, buildJsonObject { put("error", error) })
    private fun secret(): String = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))
    private fun sha(text: String): ByteArray = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
    private fun hash(text: String): String = Base64.getEncoder().encodeToString(sha(text))
    private fun same(a: String, b: String) = MessageDigest.isEqual(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))
    private fun escape(text: String) = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")

    /** The fields of an encoded form or query; a name given twice makes the whole thing empty, so no two readers can disagree about it. */
    private fun fields(encoded: String): Map<String, String> {
        val pairs = runCatching {
            encoded.split('&').filter { it.isNotEmpty() }.map {
                URLDecoder.decode(it.substringBefore('='), Charsets.UTF_8) to URLDecoder.decode(it.substringAfter('=', ""), Charsets.UTF_8)
            }
        }.getOrDefault(emptyList())
        return if (pairs.distinctBy { it.first }.size == pairs.size) pairs.toMap() else emptyMap()
    }

    companion object {
        /** ChatGPT's own client id and return address, as OpenAI publishes them for servers that name themselves in their answers. */
        const val CLIENT = "https://chatgpt.com/oauth/client.json"
        const val RETURN = "https://chatgpt.com/connector_platform_oauth_redirect"
        const val RESOURCE_METADATA = "/.well-known/oauth-protected-resource"
        const val SERVER_METADATA = "/.well-known/oauth-authorization-server"
        const val AUTHORIZE = "/authorize"
        const val TOKEN = "/token"
        const val HTML = "text/html; charset=utf-8"
        const val CODE_MILLIS = 60_000L
        const val ACCESS_MILLIS = 3_600_000L
        const val REFRESH_MILLIS = 30L * 24 * 3_600_000L
        private val challengeShape = Regex("[A-Za-z0-9_-]{43}")

        /** [url] as an origin. Throws [IllegalArgumentException] in plain words when it is not `https://` and a host alone. */
        fun originOf(url: String): String {
            val parsed = runCatching { URI(url.trim().trimEnd('/')) }.getOrNull()
            require(parsed != null && parsed.scheme.equals("https", ignoreCase = true) && !parsed.host.isNullOrBlank()) { "The public address must be https:// and a host name" }
            require(parsed.rawUserInfo == null && parsed.rawPath.isNullOrEmpty() && parsed.rawQuery == null && parsed.rawFragment == null) { "The public address must be only https:// and a host name, with no path" }
            return "https://" + parsed.host.lowercase() + if (parsed.port == -1 || parsed.port == 443) "" else ":${parsed.port}"
        }
    }
}
