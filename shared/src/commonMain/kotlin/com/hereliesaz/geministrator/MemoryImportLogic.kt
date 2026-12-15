package com.hereliesaz.geministrator

/*
 * Pure pieces of the import line of Settings > Memory (SettingsMemoryImport.kt): whether a chosen file could be one bank's export,
 * and what failed. The controller's importJson does the real check (a whole graph, one swarm's own records).
 */

/** What importing one bank's file came to. */
internal enum class MemoryImportOutcome { Replaced, NotAnExport, OtherSwarm, NoBank, Failed }

/** A cheap look before asking: a bank's export is one JSON object. */
internal fun looksLikeBankExport(content: String): Boolean {
    val text = content.trim()
    return text.startsWith("{") && text.endsWith("}")
}

/** Maps what the controller threw to a reason the person can act on. */
internal fun importOutcomeOf(failure: Throwable): MemoryImportOutcome = when {
    failure is com.hereliesaz.geministrator.memory.MemoryCrossBankException -> MemoryImportOutcome.OtherSwarm
    failure is IllegalStateException && failure.message?.contains("selected", ignoreCase = true) == true -> MemoryImportOutcome.NoBank
    failure is IllegalArgumentException && failure.message?.contains("tagged with", ignoreCase = true) == true -> MemoryImportOutcome.OtherSwarm
    failure is kotlinx.serialization.SerializationException -> MemoryImportOutcome.NotAnExport
    else -> MemoryImportOutcome.Failed
}
