package com.hereliesaz.geministrator.providers.cli

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.getAndUpdate

/** A Store kit or a plugin's text to be used for one run and not installed. [files] are its files for a CLI, placed in a project or in the user's folders. */
class OneRunKit(val label: String, val slug: String, val files: (cli: String, mayEdit: Boolean, place: Place) -> List<KitFile>) {
    enum class Place { Project, Home }
}

/** The kit waiting for a run, or being used by the run [claimedBy]. */
data class OneRunState(val kit: OneRunKit, val claimedBy: String? = null)

/**
 * The one kit chosen for "the next run" (docs/Local-CLI-Agents.md, "Role kits"). The first run that starts an agent the kit has files for takes
 * it, and every step of that run gets it; no other run does. It is kept in memory only: it goes when it is put aside, when another kit is
 * chosen, or when the app closes.
 */
object OneRunKits {
    private val current = MutableStateFlow<OneRunState?>(null)
    val state: StateFlow<OneRunState?> get() = current

    fun choose(kit: OneRunKit) { current.value = OneRunState(kit) }

    fun putAside() { current.value = null }

    /** The files for [cli] when the kit is free or already this run's ([runKey]); null when there is none for it. Taking it is what claims it. */
    fun take(runKey: String, cli: String, mayEdit: Boolean, place: OneRunKit.Place): Pair<OneRunKit, List<KitFile>>? {
        val waiting = current.value ?: return null
        val files = waiting.kit.files(cli, mayEdit, place)
        if (files.isEmpty()) return null
        val before = current.getAndUpdate { now -> if (now != null && now.kit === waiting.kit && now.claimedBy == null) now.copy(claimedBy = runKey) else now }
        return if (before != null && before.kit === waiting.kit && (before.claimedBy == null || before.claimedBy == runKey)) waiting.kit to files else null
    }
}
