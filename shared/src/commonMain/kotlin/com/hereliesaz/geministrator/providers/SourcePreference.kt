package com.hereliesaz.geministrator.providers

import com.russhwolf.settings.Settings

/**
 * Which Sources the keeper wants used first. With [subscriptionFirst] on, work goes to what costs nothing more (a vendor CLI under the
 * keeper's own login, then free Sources) before any API key that bills every call; with [allowPerCall] off, a Source that bills every
 * call is never used for work the keeper did not pin to it. Kept on this device.
 */
data class SourcePreference(val subscriptionFirst: Boolean = false, val allowPerCall: Boolean = true)

object SourcePreferenceStore {
    private const val FIRST_KEY = "aive.sources.subscription-first.v1"
    private const val PER_CALL_KEY = "aive.sources.allow-per-call.v1"

    // Null where the platform has no settings store yet (a unit test without an Android context): the preference is then simply off.
    private val settings: Settings? by lazy { runCatching { Settings() }.getOrNull() }

    /** Replaced in tests. */
    internal var override: SourcePreference? = null

    val current: SourcePreference
        get() = override ?: SourcePreference(
            subscriptionFirst = settings?.getBoolean(FIRST_KEY, false) ?: false,
            allowPerCall = settings?.getBoolean(PER_CALL_KEY, true) ?: true,
        )

    fun set(preference: SourcePreference) {
        settings?.putBoolean(FIRST_KEY, preference.subscriptionFirst)
        settings?.putBoolean(PER_CALL_KEY, preference.allowPerCall)
    }
}
