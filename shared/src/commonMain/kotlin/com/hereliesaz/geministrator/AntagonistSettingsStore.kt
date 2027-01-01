package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.queen.AntagonistChoices
import com.hereliesaz.geministrator.queen.AntagonistChoicesInUse
import com.russhwolf.settings.Settings

/**
 * The user's numbers for the Antagonists (Swarm, Antagonist): creatures to each, takeovers each and attempts each, kept on
 * this device. A number never set is not stored, so it follows the usual one. Creating the store publishes what is kept and
 * every change publishes again, so a swarm is held to the current numbers at its next cycle ([AntagonistChoicesInUse]).
 * Only the person sets them: an agent queen is refused them (`rust/crates/aive-queen/src/authority.rs`).
 */
internal class AntagonistSettingsStore(private val settings: Settings) {
    init {
        AntagonistChoicesInUse.current = choices
    }

    val choices: AntagonistChoices
        get() = AntagonistChoices(
            creaturesPer = settings.getIntOrNull(CREATURES_KEY),
            takeovers = settings.getIntOrNull(TAKEOVERS_KEY),
            attempts = settings.getIntOrNull(ATTEMPTS_KEY),
        )

    /** Keeps [next]; a null number is put back to the usual one. The native core holds each within its bounds. */
    fun set(next: AntagonistChoices) {
        write(CREATURES_KEY, next.creaturesPer)
        write(TAKEOVERS_KEY, next.takeovers)
        write(ATTEMPTS_KEY, next.attempts)
        AntagonistChoicesInUse.current = choices
    }

    private fun write(key: String, number: Int?) {
        if (number == null) settings.remove(key) else settings.putInt(key, number)
    }

    companion object {
        const val CREATURES_KEY: String = "aive.antagonist.creatures-per.v1"
        const val TAKEOVERS_KEY: String = "aive.antagonist.takeovers.v1"
        const val ATTEMPTS_KEY: String = "aive.antagonist.attempts.v1"
    }
}
