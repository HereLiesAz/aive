package com.hereliesaz.geministrator.memory

/*
 * The pure parts of Settings > Memory: what an imported setup file would change in where memory work
 * is done. The screen (SettingsMemory.kt) only draws these.
 */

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
