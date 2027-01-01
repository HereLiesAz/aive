package com.hereliesaz.geministrator

import com.russhwolf.settings.Settings

/**
 * Whether an agent is asked to score each ended swarm as well as the queen (Swarm, Guest scorer), kept on this device and off
 * until turned on, since each scoring is another request to a model. Only the person sets it: scoring is no part of what an
 * agent queen may change (`rust/crates/aive-queen/src/authority.rs`).
 */
internal class GuestScorerStore(private val settings: Settings) {
    val enabled: Boolean get() = settings.getBoolean(ENABLED_KEY, false)

    fun set(enabled: Boolean) {
        if (enabled) settings.putBoolean(ENABLED_KEY, true) else settings.remove(ENABLED_KEY)
    }

    companion object {
        const val ENABLED_KEY: String = "aive.guest-scorer.enabled.v1"
    }
}
