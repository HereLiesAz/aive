package com.hereliesaz.geministrator

import kotlin.concurrent.Volatile

/**
 * The consumer chat apps reached through the keeper's own signed-in account (docs/Web-Sessions.md): Claude, ChatGPT and Gemini on the web.
 * This is how the unofficial desktop and phone apps for them work: there is no API key. They hold the session cookies a browser gets when
 * a person signs in, and either talk to the site's own chat service with them (the private route) or drive the page itself (the hidden page).
 */
enum class WebVendor(
    val providerId: String,
    val displayName: String,
    /** Where a signed-in page opens (a new chat). */
    val chatUrl: String,
    /** Where the keeper signs in. */
    val signInUrl: String,
    /** Addresses whose cookies make up the session: read after sign-in, and put back before the hidden page opens. */
    val cookieUrls: List<String>,
    /** Name prefixes of the cookie a signed-in visit carries (as of today). Seen: signed in. Not seen: signed out, or the site renamed it. */
    val sessionCookies: List<String>,
) {
    Claude(
        ProviderCatalog.CLAUDE_WEB_ID, "Claude", "https://claude.ai/new", "https://claude.ai/login",
        listOf("https://claude.ai"), listOf("sessionKey"),
    ),
    ChatGpt(
        ProviderCatalog.CHATGPT_WEB_ID, "ChatGPT", "https://chatgpt.com/", "https://chatgpt.com/auth/login",
        listOf("https://chatgpt.com"), listOf("__Secure-next-auth.session-token"),
    ),
    Gemini(
        ProviderCatalog.GEMINI_WEB_ID, "Gemini", "https://gemini.google.com/app",
        "https://accounts.google.com/ServiceLogin?continue=https%3A%2F%2Fgemini.google.com%2Fapp",
        listOf("https://gemini.google.com", "https://accounts.google.com"), listOf("__Secure-1PSID", "SAPISID"),
    ),
    ;

    /** Whether [cookieHeader] holds a cookie a signed-in visit carries. */
    fun looksSignedIn(cookieHeader: String): Boolean = cookieNames(cookieHeader).any { name -> sessionCookies.any { name.startsWith(it) } }

    companion object {
        fun byProviderId(id: String): WebVendor? = entries.firstOrNull { it.providerId == id }

        /** The cookie names in a `Cookie` header value (`a=1; b=2`). */
        fun cookieNames(cookieHeader: String): List<String> =
            cookieHeader.split(';').map { it.substringBefore('=').trim() }.filter { it.isNotEmpty() }

        /** Several `Cookie` header values as one: a name given twice keeps its last value. */
        fun mergeCookies(vararg headers: String): String {
            val merged = LinkedHashMap<String, String>()
            headers.forEach { header ->
                header.split(';').forEach { pair ->
                    val name = pair.substringBefore('=').trim()
                    if (name.isNotEmpty() && '=' in pair) merged[name] = pair.substringAfter('=').trim()
                }
            }
            return merged.entries.joinToString("; ") { (name, value) -> "$name=$value" }
        }
    }
}

/** What a sign-in came to: [signedIn] once a session is kept; otherwise [message] says why not, in words fit for the keeper. */
data class WebSignInResult(val signedIn: Boolean, val message: String? = null)

/**
 * What the Sources page needs of a platform's web-session support: whether a session is kept, a way to sign in and one to sign out. The rest
 * (replaying the session, the unseen page) is the provider's own business (providers/llm WebSession).
 */
interface WebSessionAccounts {
    /** The browser identity this platform's page presents; the private route sends the same, since a site ties its checks to it. */
    val userAgent: String

    /** A session is kept for [vendor] (it may still have expired: the next ask finds out). */
    fun signedIn(vendor: WebVendor): Boolean

    /**
     * Opens the site's own sign-in page in a window the keeper types into. Aive never sees a password: only the cookies the site sets are kept,
     * in this device's secure store. Returns once the window closes.
     */
    suspend fun signIn(vendor: WebVendor): WebSignInResult

    /** Forgets the kept session for [vendor] (and anything the platform's page left behind). */
    fun signOut(vendor: WebVendor)
}

/** The platform's web-session accounts, set once at start-up; null where there is none (the Sources are then not listed). */
object WebSessionAccountsHost {
    @Volatile
    var accounts: WebSessionAccounts? = null

    fun install(support: WebSessionAccounts) {
        accounts = support
        ProviderCatalog.webSessionsAvailable = true
    }
}

/**
 * True when [url] is Google's own sign-in page. Google refuses to sign anyone in inside an app's embedded browser ("this browser or app may
 * not be secure"), so a chat site's "Continue with Google" cannot work in the sign-in window; the keeper is told to use the site's email
 * sign-in instead. Only the host is read: the address's path and query are never looked at or kept.
 */
fun isGoogleSignInUrl(url: String?): Boolean {
    val host = url?.trim()?.substringAfter("://", "")?.substringBefore('/')?.substringBefore('?')?.substringBefore('#')
        ?.substringAfter('@')?.substringBefore(':')?.lowercase().orEmpty()
    return host == "accounts.google.com"
}
