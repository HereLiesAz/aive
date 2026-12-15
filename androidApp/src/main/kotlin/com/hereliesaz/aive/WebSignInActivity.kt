package com.hereliesaz.aive

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.hereliesaz.geministrator.WebSignInResult
import com.hereliesaz.geministrator.WebVendor
import com.hereliesaz.geministrator.isGoogleSignInUrl

/**
 * The window a chat site's own sign-in page opens in (docs/Web-Sessions.md). The keeper types their password into the site, not into Aive: when
 * they press Done, only the cookies the site set are read, sealed with the Keystore, and the view's own copy is wiped. Closing the window or pressing
 * Back keeps nothing.
 */
internal class WebSignInActivity : ComponentActivity() {
    private var web: WebView? = null
    private var done = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pending = WebSignInCoordinator.pending
        if (pending == null) {
            finish()
            return
        }
        val vendor = pending.vendor
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()

        val note = TextView(this).apply {
            text = "Sign in to ${vendor.displayName} the way you would in a browser. Aive never sees your password: when you press Done it keeps only the session the site gives you, in this device's secure store. " + getString(R.string.web_sign_in_google_hint)
            setTextColor(Color.parseColor("#C9D6D8"))
            textSize = 13f
            setPadding(dp(16), dp(10), dp(16), dp(10))
        }
        val view = WebView(this).also { web = it }
        view.settings.javaScriptEnabled = true
        view.settings.domStorageEnabled = true
        view.settings.userAgentString = pending.userAgent
        val cookies = CookieManager.getInstance()
        cookies.setAcceptCookie(true)
        cookies.setAcceptThirdPartyCookies(view, true)
        // A clean jar: nothing an earlier visit left in this view is read as the keeper's session.
        cookies.removeAllCookies(null)
        view.webViewClient = object : WebViewClient() {
            // Google will not sign anyone in inside an embedded browser: say so as soon as the page heads there.
            override fun onPageStarted(webView: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                super.onPageStarted(webView, url, favicon)
                if (isGoogleSignInUrl(url)) {
                    WebSignInCoordinator.googleBlockedFor = vendor.displayName
                    note.text = getString(R.string.web_sign_in_google_blocked, vendor.displayName)
                }
            }
        }

        val doneButton = Button(this).apply {
            text = "Done"
            setOnClickListener { keep(pending) }
        }
        val cancelButton = Button(this).apply {
            text = "Cancel"
            setOnClickListener { leave(WebSignInResult(false, "Sign-in was cancelled.")) }
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(dp(12), dp(6), dp(12), dp(6))
            addView(cancelButton)
            addView(doneButton)
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#061A1C"))
            addView(note, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(view, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        // Drawn behind the system bars like the rest of the app: keep the controls clear of them.
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        setContentView(root)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val page = web
                if (page != null && page.canGoBack()) page.goBack() else leave(WebSignInResult(false, "Sign-in was cancelled."))
            }
        })
        view.loadUrl(vendor.signInUrl)
    }

    /** Reads the session the site set, seals it, and closes. */
    private fun keep(pending: WebSignInCoordinator.Pending) {
        val vendor = pending.vendor
        val cookies = CookieManager.getInstance()
        cookies.flush()
        val jar = WebVendor.mergeCookies(*vendor.cookieUrls.map { cookies.getCookie(it).orEmpty() }.toTypedArray())
        if (jar.isBlank()) {
            leave(WebSignInResult(false, "${vendor.displayName} set no session. Sign in first, then press Done."))
            return
        }
        try {
            pending.store.writeSession(vendor.providerId, jar)
        } catch (failure: Exception) {
            leave(WebSignInResult(false, "The session could not be kept in this device's secure store: ${failure.message ?: failure::class.simpleName}."))
            return
        }
        // Kept, but a visit that is not signed in sets cookies too: say so when the site's usual session cookie was not seen.
        val unsure = if (vendor.looksSignedIn(jar)) null else
            "Kept, but ${vendor.displayName}'s usual session cookie was not seen. If it will not answer, sign in again."
        leave(WebSignInResult(true, unsure))
    }

    private fun leave(result: WebSignInResult) {
        if (done) return
        done = true
        wipe()
        WebSignInCoordinator.finish(result)
        finish()
    }

    private fun wipe() {
        runCatching {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
            web?.apply {
                stopLoading()
                clearCache(true)
                destroy()
            }
            web = null
        }
    }

    override fun onDestroy() {
        // Closed some other way (the task was swiped away): keep nothing and say so.
        if (!done) {
            done = true
            wipe()
            WebSignInCoordinator.finish(WebSignInResult(false, "The sign-in window was closed."))
        }
        super.onDestroy()
    }
}
