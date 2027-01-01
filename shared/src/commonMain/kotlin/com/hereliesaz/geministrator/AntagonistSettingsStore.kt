package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.queen.AntagonistAttempts
import com.hereliesaz.geministrator.queen.AntagonistChoices
import com.hereliesaz.geministrator.queen.AntagonistChoicesInUse
import com.hereliesaz.geministrator.queen.AntagonistFrequency
import com.russhwolf.settings.Settings

/**
 * The user's choices for the Antagonists (Swarm, Antagonist): how often there is one and how many attempts each has, kept on
 * this device by name. A default is not stored, and a stored value that is none of the choices reads as the default. Creating
 * the store publishes what is kept and every change publishes again, so a swarm is held to the current choices at its next
 * cycle ([AntagonistChoicesInUse]). Only the person chooses: an agent queen is refused
 * (`rust/crates/aive-queen/src/authority.rs`).
 */
internal class AntagonistSettingsStore(private val settings: Settings) {
    init {
        AntagonistChoicesInUse.current = choices
    }

    val choices: AntagonistChoices
        get() {
            val frequency = settings.getStringOrNull(FREQUENCY_KEY)
            val attempts = settings.getStringOrNull(ATTEMPTS_KEY)
            val usual = AntagonistChoices()
            return AntagonistChoices(
                frequency = AntagonistFrequency.entries.firstOrNull { it.name == frequency } ?: usual.frequency,
                attempts = AntagonistAttempts.entries.firstOrNull { it.name == attempts } ?: usual.attempts,
            )
        }

    fun set(next: AntagonistChoices) {
        val usual = AntagonistChoices()
        write(FREQUENCY_KEY, next.frequency.name.takeIf { next.frequency != usual.frequency })
        write(ATTEMPTS_KEY, next.attempts.name.takeIf { next.attempts != usual.attempts })
        AntagonistChoicesInUse.current = choices
    }

    private fun write(key: String, name: String?) {
        if (name == null) settings.remove(key) else settings.putString(key, name)
    }

    companion object {
        const val FREQUENCY_KEY: String = "aive.antagonist.frequency.v1"

        /** v2: v1 held a number, which cannot be read as a name. */
        const val ATTEMPTS_KEY: String = "aive.antagonist.attempts.v2"
    }
}
