package com.hereliesaz.geministrator

import kotlin.concurrent.Volatile

/**
 * The consumer chat apps reached through the keeper's own signed-in account (docs/Web-Sessions.md). This is how the unofficial desktop and
 * phone apps for them work: there is no API key. They hold the session cookies a browser gets when a person signs in, and either talk to the
 * site's own chat service with them (the private route, where one is written) or drive the page itself (the hidden page).
 *
 * One entry is one site's whole adapter: its addresses, the cookie that says signed in, the API Source it stands in for and the selectors the
 * hidden page is read with. Adding a site is adding an entry. The selectors and cookie names are NOT verified against the live sites.
 */
enum class WebVendor(
    val providerId: String,
    val displayName: String,
    /** Whose service it is, as its Source page says it. */
    val who: String,
    /** The API-key Source this account takes the place of, or null where the company has none here. */
    val apiSourceId: String?,
    /** Where a signed-in page opens (a new chat). */
    val chatUrl: String,
    /** Where the keeper signs in. */
    val signInUrl: String,
    /** Addresses whose cookies make up the session: read after sign-in, and put back before the hidden page opens. */
    val cookieUrls: List<String>,
    /** Name prefixes of the cookie a signed-in visit carries (as of today). Seen: signed in. Not seen: signed out, or the site renamed it. */
    val sessionCookies: List<String>,
    /** The question box. */
    val boxSelector: String,
    /** Each answer on the page; the last one is read. */
    val answerSelector: String,
    /** What is on the page only while an answer is being written. */
    val busySelector: String,
    /** The button that opens the page's list of models. */
    val modelSelector: String,
) {
    Claude(
        ProviderCatalog.CLAUDE_WEB_ID, "Claude", "Anthropic's Claude", ProviderCatalog.ANTHROPIC_ID,
        "https://claude.ai/new", "https://claude.ai/login", listOf("https://claude.ai"), listOf("sessionKey"),
        "div[contenteditable=true], textarea",
        "[data-is-streaming], .font-claude-response, .font-claude-message",
        "button[aria-label*='Stop'], button[aria-label*='stop']",
        "[data-testid=model-selector-dropdown], button[aria-label*='model' i]",
    ),
    ChatGpt(
        ProviderCatalog.CHATGPT_WEB_ID, "ChatGPT", "OpenAI's ChatGPT", ProviderCatalog.OPENAI_ID,
        "https://chatgpt.com/", "https://chatgpt.com/auth/login", listOf("https://chatgpt.com"), listOf("__Secure-next-auth.session-token"),
        "#prompt-textarea, div[contenteditable=true], textarea",
        "[data-message-author-role=assistant]",
        "[data-testid=stop-button], button[aria-label*='Stop']",
        "[data-testid=model-switcher-dropdown-button], button[aria-label*='model' i]",
    ),
    Gemini(
        ProviderCatalog.GEMINI_WEB_ID, "Gemini", "Google's Gemini", ProviderCatalog.GEMINI_ID, "https://gemini.google.com/app",
        "https://accounts.google.com/ServiceLogin?continue=https%3A%2F%2Fgemini.google.com%2Fapp",
        listOf("https://gemini.google.com", "https://accounts.google.com"), listOf("__Secure-1PSID", "SAPISID"),
        "rich-textarea .ql-editor, div[contenteditable=true], textarea",
        "model-response message-content, .model-response-text, message-content",
        "button[aria-label*='Stop'], mat-icon[fonticon=stop], .stop-icon",
        "[data-test-id=bard-mode-menu-button], bard-mode-switcher button, button[aria-label*='mode' i]",
    ),
    Grok(
        ProviderCatalog.GROK_WEB_ID, "Grok", "xAI's Grok", ProviderCatalog.XAI_ID,
        "https://grok.com/", "https://grok.com/", listOf("https://grok.com"), listOf("sso"),
        "textarea, div[contenteditable=true]",
        ".message-bubble .response-content-markdown, .response-content-markdown",
        "button[aria-label*='Stop']",
        "#model-select-trigger, button[aria-label*='model' i]",
    ),
    Perplexity(
        ProviderCatalog.PERPLEXITY_WEB_ID, "Perplexity", "Perplexity", ProviderCatalog.PERPLEXITY_ID,
        "https://www.perplexity.ai/", "https://www.perplexity.ai/", listOf("https://www.perplexity.ai"),
        listOf("__Secure-next-auth.session-token", "__Secure-pplx.session"),
        "#ask-input, textarea, div[contenteditable=true]",
        "[id^=markdown-content], .prose",
        "button[aria-label*='Stop']",
        "button[aria-label*='model' i]",
    ),
    Mistral(
        ProviderCatalog.MISTRAL_WEB_ID, "Le Chat", "Mistral's Le Chat", ProviderCatalog.MISTRAL_ID,
        "https://chat.mistral.ai/chat", "https://chat.mistral.ai/chat", listOf("https://chat.mistral.ai", "https://auth.mistral.ai"), listOf("ory_session_"),
        "div[contenteditable=true], textarea",
        "[data-message-author-role=assistant]",
        "button[aria-label*='Stop']",
        "button[aria-label*='model' i]",
    ),
    Kimi(
        ProviderCatalog.KIMI_WEB_ID, "Kimi", "Moonshot's Kimi", null,
        "https://www.kimi.com/", "https://www.kimi.com/", listOf("https://www.kimi.com"), listOf("kimi-auth"),
        ".chat-input-editor, div[contenteditable=true], textarea",
        ".chat-content-item-assistant .markdown, .segment-assistant .markdown",
        ".send-button-container.stop, button[aria-label*='Stop']",
        ".current-model, .model-name, button[aria-label*='model' i]",
    ),
    ;

    /** Whether [cookieHeader] holds a cookie a signed-in visit carries. */
    fun looksSignedIn(cookieHeader: String): Boolean = cookieNames(cookieHeader).any { name -> sessionCookies.any { name.startsWith(it) } }

    companion object {
        fun byProviderId(id: String): WebVendor? = entries.firstOrNull { it.providerId == id }

        /** The signed-in account that takes the place of the API Source [apiSourceId], or null when there is none. */
        fun standingInFor(apiSourceId: String): WebVendor? = entries.firstOrNull { it.apiSourceId == apiSourceId }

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

    /** [signIn] learns nothing until the keeper closes its window, so the row says to close it. */
    val signInEndsWhenClosed: Boolean get() = false

    /** This platform can take a session from the keeper's own browser, through Aive's extension (browser-extension/). */
    val takesBrowserSession: Boolean get() = false

    /**
     * Waits for the extension to hand over [vendor]'s session cookies and keeps them as a sign-in would, for sites that refuse to sign
     * anyone in inside an app's window. [onCode] gets the pairing code the keeper pastes into the extension.
     */
    suspend fun signInFromBrowser(vendor: WebVendor, onCode: (String) -> Unit): WebSignInResult = WebSignInResult(false)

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
