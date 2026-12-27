package com.hereliesaz.aive

import android.webkit.WebSettings
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature

/**
 * Makes a chat site's view identify itself as Chrome: [userAgent] (already free of the embedded-view markers) and the client hints, whose
 * brand list otherwise still says "Android WebView". Where this WebView cannot set the hints, only the user agent changes. A site can tell
 * by other signals; Google's sign-in may still refuse.
 */
internal fun WebSettings.identifyAsChrome(userAgent: String) {
    userAgentString = userAgent
    if (!WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) return
    val own = WebSettingsCompat.getUserAgentMetadata(this)
    val brands = own.brandVersionList.map { brand ->
        if (brand.brand != "Android WebView") {
            brand
        } else {
            UserAgentMetadata.BrandVersion.Builder()
                .setBrand("Google Chrome").setMajorVersion(brand.majorVersion).setFullVersion(brand.fullVersion).build()
        }
    }
    WebSettingsCompat.setUserAgentMetadata(this, UserAgentMetadata.Builder(own).setBrandVersionList(brands).build())
}
