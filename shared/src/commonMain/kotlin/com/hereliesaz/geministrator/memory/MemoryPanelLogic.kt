package com.hereliesaz.geministrator.memory

/*
 * The pure parts of Settings > Memory: what the retention choices mean, and what an imported setup file would change in where memory work
 * is done. The screen (SettingsMemory.kt) only draws these.
 */

/**
 * How long raw history is kept, as the keeper chooses it. [KeepAll] is the default and deletes nothing. Each other choice removes the raw
 * text of episodes older than its days, from the moment it is confirmed and as time goes on; the memories made from it, their dates and counts stay.
 */
enum class RawRetentionChoice(val days: Int?) {
    KeepAll(null),
    Days30(30),
    Days90(90),
    Days365(365),
    ;

    fun toRetention(): MemoryRawRetention =
        if (days == null) MemoryRawRetention.KeepAll
        else MemoryRawRetention(MemoryRawRetention.Mode.CapByAge, maxAgeMillis = days * MILLIS_PER_DAY)

    companion object {
        const val MILLIS_PER_DAY: Long = 86_400_000L

        /** The choice [retention] is, or null when it is something this screen does not offer (a size cap, or a number of days it has no button for). */
        fun of(retention: MemoryRawRetention): RawRetentionChoice? = when (retention.mode) {
            MemoryRawRetention.Mode.KeepAll -> KeepAll
            MemoryRawRetention.Mode.CapByAge -> entries.firstOrNull { it.days != null && it.days * MILLIS_PER_DAY == retention.maxAgeMillis }
            MemoryRawRetention.Mode.CapBySize -> null
        }
    }
}

/** A memory stage's name as the keeper reads it: "SummarySynthesizer" is "summary synthesizer". */
fun MemoryMicroAgentRole.stageWords(): String =
    name.fold(StringBuilder()) { out, c ->
        if (c.isUpperCase() && out.isNotEmpty()) out.append(' ')
        out.append(c.lowercaseChar())
    }.toString()

/**
 * The stages [imported] would hand to a hosted model that [current] does not already hand to the same one: a stage that is hosted in the file and
 * is not hosted now, or is hosted by another source or model. In stage order. Empty when the file changes nothing about where memory work goes.
 */
fun newHostedMemoryStages(imported: MemoryLayerSettings?, current: MemoryLayerSettings?): List<MemoryMicroAgentRole> {
    if (imported == null) return emptyList()
    return imported.engines
        .filter { (role, engine) ->
            engine.kind == MemoryEngineKind.HostedModel && run {
                val now = current?.engineFor(role)
                now == null || now.kind != MemoryEngineKind.HostedModel || now.providerId != engine.providerId || now.model != engine.model
            }
        }
        .keys
        .sortedBy { it.ordinal }
}
