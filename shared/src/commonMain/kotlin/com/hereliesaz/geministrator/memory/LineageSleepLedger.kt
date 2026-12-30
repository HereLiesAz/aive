package com.hereliesaz.geministrator.memory

import com.russhwolf.settings.Settings
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * The revisions of a lineage's banks, own first, when deep REM last consolidated across them (docs/architecture/SLEEP.md): the same revisions
 * mean nothing is left to look at. It holds no memory. A record that cannot be read only means that the lineages are looked at again.
 */
internal class LineageSleepLedger(private val settings: Settings) {
    fun of(workflow: String): List<Long>? = load()[workflow]

    /** Records [revisions] for [workflow], and lets go of workflows that are not among [known]. */
    fun record(workflow: String, revisions: List<Long>, known: Collection<String>) {
        val kept = known.toHashSet() + workflow
        settings.putString(KEY, Json.encodeToString(FORMAT, load().filterKeys { it in kept } + (workflow to revisions)))
    }

    private fun load(): Map<String, List<Long>> =
        settings.getStringOrNull(KEY)?.let { raw -> runCatching { Json.decodeFromString(FORMAT, raw) }.getOrNull() }.orEmpty()

    private companion object {
        const val KEY = "aive.memory.lineage-sleep.v1"
        val FORMAT = MapSerializer(String.serializer(), ListSerializer(Long.serializer()))
    }
}
