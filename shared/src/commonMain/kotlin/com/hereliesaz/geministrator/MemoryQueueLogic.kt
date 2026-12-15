package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.memory.ConsolidateNowState
import com.hereliesaz.geministrator.memory.MemoryActivity
import com.hereliesaz.geministrator.memory.MemoryConsolidationStage
import com.hereliesaz.geministrator.memory.MemoryElapsed
import com.hereliesaz.geministrator.memory.MemoryQueueId
import com.hereliesaz.geministrator.memory.MemoryQueueStatus
import com.hereliesaz.geministrator.memory.MemorySnapshot
import com.hereliesaz.geministrator.memory.memoryElapsed
import com.hereliesaz.geministrator.memory.waitingToConsolidate

/*
 * Pure pieces of the consolidation queue section of Settings > Memory (SettingsMemoryQueue.kt): which entries are parked,
 * and the one line that says what consolidation is doing. Nothing here touches the controller.
 */

/** One parked entry (it failed its attempts), as the section lists it. */
internal data class ParkedRow(val id: MemoryQueueId, val stage: MemoryConsolidationStage, val attempt: Int, val error: String?)

/** Parked entries, oldest first; an entry already discarded is complete and never listed. */
internal fun parkedRows(snapshot: MemorySnapshot): List<ParkedRow> = snapshot.queue
    .filter { it.status == MemoryQueueStatus.Failed }
    .sortedBy { it.sequence }
    .map { ParkedRow(it.id, it.stage, it.attempt, it.lastError?.takeIf(String::isNotBlank)) }

/** The activity line's meaning, before it is worded. */
internal sealed interface ActivityLine {
    /** A packet is being consolidated: [step] of [steps]. */
    data class Working(val step: Int, val steps: Int) : ActivityLine

    /** Entries wait their turn. */
    data class Waiting(val count: Int) : ActivityLine

    /** Nothing waits; the last real work was this long ago (since this start). */
    data class Since(val elapsed: MemoryElapsed) : ActivityLine

    /** Nothing waits and nothing has been consolidated since this start. */
    data object Quiet : ActivityLine
}

internal fun activityLine(activity: MemoryActivity, snapshot: MemorySnapshot, nowEpochMillis: Long): ActivityLine {
    val working = activity.working
    val waiting = snapshot.waitingToConsolidate()
    val last = activity.lastConsolidatedAtEpochMillis
    return when {
        working != null -> ActivityLine.Working(working.ordinal + 1, MemoryConsolidationStage.entries.size - 1)
        waiting > 0 -> ActivityLine.Waiting(waiting)
        last != null -> ActivityLine.Since(memoryElapsed(last, nowEpochMillis))
        else -> ActivityLine.Quiet
    }
}

/** Whether the Consolidate now button is offered; when not, [ConsolidateNowState] says which reason to give. */
internal fun canConsolidateNow(state: ConsolidateNowState): Boolean = state == ConsolidateNowState.Ready

/** A parked entry's error cut to one short line for the list. */
internal fun parkedErrorLine(error: String?, max: Int = 120): String? =
    error?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim()?.let { if (it.length > max) it.take(max - 1) + "…" else it }
