package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.memory.MemoryLineageLog

/*
 * Pure pieces of the bank section of Settings > Memory (SettingsMemoryBanks.kt): the banks to choose from, which one is shown,
 * which cannot be read, and the neighborhoods a swarm belongs to, for widening one neighborhood to include another.
 */

/** One bank in the list. */
internal data class BankRow(val bank: String, val selected: Boolean, val unreadable: Boolean)

/**
 * Every known bank, in the order given, plus the selected one when it is not yet known (it then shows as empty). The selected
 * bank is the given one, else the first known (what the controller falls back to).
 */
internal fun bankRows(known: List<String>, selected: String?, unreadable: Set<String>): List<BankRow> {
    val shown = selected ?: known.firstOrNull()
    val all = if (selected != null && selected !in known) known + selected else known
    return all.distinct().map { BankRow(it, it == shown, it in unreadable) }
}

/** Neighborhood ids the lineage log has seen, sorted: those a swarm was recorded under and those already widened. */
internal fun lineageNeighborhoods(log: MemoryLineageLog): List<String> =
    (log.workflows.mapNotNull { it.projectId } + log.expansions.flatMap { listOf(it.projectId, it.incorporatesProjectId) })
        .filter(String::isNotBlank).distinct().sorted()

/** What a widened neighborhood says: it now includes another. Newest first. */
internal fun expansionRows(log: MemoryLineageLog): List<Pair<String, String>> =
    log.expansions.sortedByDescending { it.recordedAtEpochMillis }.map { it.projectId to it.incorporatesProjectId }

/** A widening is offered only between two different neighborhoods that are both known. */
internal fun canExpand(known: List<String>, projectId: String?, incorporates: String?): Boolean =
    projectId != null && incorporates != null && projectId != incorporates && projectId in known && incorporates in known
