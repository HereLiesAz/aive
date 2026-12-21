package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.memory.MemoryEngineKind
import com.hereliesaz.geministrator.memory.MemoryModelRow
import com.hereliesaz.geministrator.memory.MemoryModelState

/*
 * The one-line status under a section's name in a dialog's index (SectionMenu). Only the facts are decided here, as plain values, so they can
 * be tested; SectionSummaryText (SettingsMemoryPages.kt) words them from string resources.
 */

/** What an index row says under its title. */
internal sealed interface SectionLine {
    /** The section's own fixed one-line description. */
    data object Lead : SectionLine

    /** [installed] of the [total] releasable on-device models are installed. */
    data class ModelsInstalled(val installed: Int, val total: Int) : SectionLine

    /** This device cannot run on-device memory models. */
    data object ModelsUnavailable : SectionLine

    /** [onModels] of the [total] stages are done by a model (on-device or hosted) rather than plain code. */
    data class EnginesOnModels(val onModels: Int, val total: Int) : SectionLine

    /** [episodes] are held in memory. */
    data class Held(val episodes: Int) : SectionLine
}

/** The Models row: none where there is no model manager, else how many of the releasable models are installed (unreleased ones are not counted). */
internal fun modelsLine(hasManager: Boolean, rows: List<MemoryModelRow>): SectionLine {
    if (!hasManager) return SectionLine.ModelsUnavailable
    val releasable = rows.filter { it.state != MemoryModelState.NotReleased }
    return SectionLine.ModelsInstalled(releasable.count { it.state == MemoryModelState.Installed }, releasable.size)
}

/** The Engines row: how many stages use a model. */
internal fun enginesLine(chosen: List<MemoryEngineKind>): SectionLine =
    SectionLine.EnginesOnModels(chosen.count { it != MemoryEngineKind.Programmatic }, chosen.size)

/** The Backup row: what is held. */
internal fun heldLine(episodes: Int): SectionLine = SectionLine.Held(episodes.coerceAtLeast(0))
