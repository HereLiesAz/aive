package com.hereliesaz.aive

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.hereliesaz.geministrator.WebSignInResult
import com.hereliesaz.geministrator.WebVendor
import com.hereliesaz.geministrator.providers.llm.AiModePage
import com.hereliesaz.geministrator.providers.llm.ChatPageScripts
import com.hereliesaz.geministrator.providers.llm.WebSessionExpired
import com.hereliesaz.geministrator.providers.llm.WebSessionPlatform
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlin.coroutines.resume

/**
 * One user of the WebView cookie jar at a time. There is one jar for the whole process, and every user of it empties it: a chat page
 * ([AndroidWebSessions.withChat]), the sign-in window and the AI Mode view ([AndroidAiModeBrowser]) all hold this while theirs is in it.
 */
internal val webCookieGate = Mutex()

/**
 * Claude, ChatGPT and Gemini through the keeper's own signed-in account, on Android (docs/Web-Sessions.md). The keeper signs in on the site's own
 * page in [WebSignInActivity] (Aive never sees a password); the cookies the site sets are sealed with the Android Keystore
 * ([AndroidProviderCredentialStore.writeSession]) and the WebView's own copy is wiped. An ask replays them against the site's chat service, or, when
 * that is refused, opens an unseen WebView that carries them and drives the page ([withChat]). Every WebView is destroyed, and every cookie it
 * held removed, as soon as it is done.
 *
 * NOT verified on a device or against the live sites (no device or account here): Google may refuse its sign-in in an embedded view
 * (this view presents a browser identity without the embedded-view marker, which usually passes), and each site's page may differ from the one the scripts expect.
 */
internal class AndroidWebSessions(
    context: Context,
    private val store: AndroidProviderCredentialStore,
) : WebSessionPlatform {
    private val appContext = context.applicationContext

    /** The WebView's own identity without its embedded-view markers, so a sign-in page treats it as a browser. */
    override val userAgent: String by lazy {
        WebSettings.getDefaultUserAgent(appContext).replace("; wv", "").replace(Regex("Version/\\d+\\.\\d+ "), "")
    }

    override fun signedIn(vendor: WebVendor): Boolean = store.readSession(vendor.providerId) != null

    override fun cookieHeader(vendor: WebVendor): String? = store.readSession(vendor.providerId)

    override fun signOut(vendor: WebVendor) {
        store.clearSession(vendor.providerId)
    }

    override suspend fun signIn(vendor: WebVendor): WebSignInResult = withContext(Dispatchers.Main) {
        // Begun before waiting for the jar: beginning is what ends an earlier sign-in still holding it.
        val waiting = WebSignInCoordinator.begin(vendor, userAgent, store)
        webCookieGate.withLock {
            // Another sign-in may have replaced this one while it waited; then there is no window to open.
            if (!waiting.isCompleted) {
                try {
                    appContext.startActivity(Intent(appContext, WebSignInActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (failure: Exception) {
                    WebSignInCoordinator.finish(WebSignInResult(false, "The sign-in window could not open: ${failure.message ?: failure::class.simpleName}."))
                }
            }
            waiting.await()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override suspend fun <T> withChat(vendor: WebVendor, guest: Boolean, read: suspend (AiModePage) -> T): T = webCookieGate.withLock {
        withContext(Dispatchers.Main) {
            val jar = if (guest) "" else store.readSession(vendor.providerId) ?: throw WebSessionExpired(vendor)
            val cookies = CookieManager.getInstance()
            cookies.setAcceptCookie(true)
            val view = WebView(appContext)
            try {
                view.settings.javaScriptEnabled = true
                view.settings.domStorageEnabled = true
                view.settings.userAgentString = userAgent
                cookies.removeAllCookies(null)
                for (pair in jar.split(';').map { it.trim() }.filter { '=' in it }) {
                    for (url in vendor.cookieUrls) cookies.setCookie(url, "$pair; Path=/; Secure")
                }
                cookies.flush()
                view.loadUrl(vendor.chatUrl)
                read(AndroidChatPage(view))
            } finally {
                view.stopLoading()
                cookies.removeAllCookies(null)
                cookies.flush()
                view.clearCache(true)
                view.destroy()
            }
        }
    }
}

/** A signed-in chat page in a WebView: reads, runs scripts and types a question. */
private class AndroidChatPage(private val view: WebView) : AiModePage {
    override suspend fun text(): String = evaluate("(function(){return document.body ? document.body.innerText : ''})()")

    override suspend fun evaluate(script: String): String = suspendCancellableCoroutine { continuation ->
        view.evaluateJavascript(script) { raw ->
            // The script's string comes back JSON-quoted ("null" before a page exists).
            val value = runCatching { Json.decodeFromString<String>(raw.orEmpty()) }.getOrDefault("")
            if (continuation.isActive) continuation.resume(value)
        }
    }

    override suspend fun typeAndSend(question: String): Boolean {
        if (evaluate(ChatPageScripts.typeQuestion(question)) != "typed") return false
        // The page's send button wakes up after it sees input.
        delay(400)
        return evaluate(ChatPageScripts.SEND_QUESTION) == "sent"
    }
}

/** Hands the one sign-in in progress between [AndroidWebSessions] (which asks for it) and [WebSignInActivity] (which shows it). */
internal object WebSignInCoordinator {
    class Pending(val vendor: WebVendor, val userAgent: String, val store: AndroidProviderCredentialStore, val result: CompletableDeferred<WebSignInResult>)

    @Volatile
    var pending: Pending? = null
        private set

    /** The site whose sign-in reached Google's own page in the sign-in window (Google refuses it there); null otherwise. Read by the message box. */
    var googleBlockedFor: String? by androidx.compose.runtime.mutableStateOf<String?>(null)

    fun begin(vendor: WebVendor, userAgent: String, store: AndroidProviderCredentialStore): CompletableDeferred<WebSignInResult> {
        googleBlockedFor = null
        // A sign-in left open is closed with a word before the next one starts.
        pending?.result?.complete(WebSignInResult(false, "Another sign-in was started."))
        val result = CompletableDeferred<WebSignInResult>()
        pending = Pending(vendor, userAgent, store, result)
        return result
    }

    fun finish(result: WebSignInResult) {
        // A sign-in that worked leaves no stale "Google is blocked" note behind to read as a reply later.
        if (result.signedIn) googleBlockedFor = null
        pending?.result?.complete(result)
        pending = null
    }
}
