package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.resources.memresp_awake
import com.hereliesaz.geministrator.resources.memresp_napping
import com.hereliesaz.geministrator.resources.memresp_sleeping
import com.hereliesaz.geministrator.resources.memresp_closed
import com.hereliesaz.geministrator.resources.memresp_minutes_ago
import com.hereliesaz.geministrator.resources.memresp_name_habits
import com.hereliesaz.geministrator.resources.memresp_name_recollection
import com.hereliesaz.geministrator.resources.memresp_name_sort
import com.hereliesaz.geministrator.resources.memresp_name_procedures
import com.hereliesaz.geministrator.resources.memresp_name_meaning
import com.hereliesaz.geministrator.memory.SleepState
import com.hereliesaz.geministrator.memory.MemoryResponsibilityDefaults
import org.jetbrains.compose.resources.StringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.hereliesaz.geministrator.memory.MemoryResponsibility
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.memresp_never
import com.hereliesaz.geministrator.resources.memresp_row
import com.hereliesaz.geministrator.resources.memresp_lead
import org.jetbrains.compose.resources.stringResource

/** One ongoing memory responsibility as the Keeper reads it: what it is for, how often, its budget, and when it last ran and spent. */
internal data class ResponsibilityRow(
    val id: String, val description: String, val everyMinutes: Long, val budgetUnits: Int, val heavy: Boolean,
    /** Minutes since it last ran, or null when it has never run. */
    val lastRanMinutesAgo: Long?, val lastUnitsSpent: Int,
)

/** The rows, most recently run first and never-run last then by id; nothing here changes a responsibility. */
internal fun responsibilityRows(all: List<MemoryResponsibility>, now: Long): List<ResponsibilityRow> =
    all.map { r ->
        ResponsibilityRow(r.id, r.description, r.intervalMillis / 60_000L, r.budgetUnits, r.heavy,
            r.lastRunAtEpochMillis?.let { ((now - it).coerceAtLeast(0L)) / 60_000L }, r.lastUnitsSpent)
    }.sortedWith(compareBy<ResponsibilityRow> { it.lastRanMinutesAgo == null }.thenBy { it.lastRanMinutesAgo ?: 0L }.thenBy { it.id })

/** Settings > Memory: what the memory does on its own while the swarm is idle (read only; the Keeper's switches are elsewhere). */
@Composable
internal fun MemoryResponsibilitiesPanel(keeper: MemoryKeeperActions) {
    val sleep by keeper.controller.sleep.collectAsState()
    val rows = responsibilityRows(keeper.controller.responsibilities, keeper.now())
    if (rows.isEmpty()) return
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(Res.string.memresp_lead, stringResource(sleepWords(sleep))), style = deviceDim)
        rows.forEach { row ->
            val last = row.lastRanMinutesAgo?.let { stringResource(Res.string.memresp_minutes_ago, it.toString()) } ?: stringResource(Res.string.memresp_never)
            val name = responsibilityName(row.id)?.let { stringResource(it) } ?: row.id
            SectionItem { Text(stringResource(Res.string.memresp_row, name, row.description, row.everyMinutes.toString(), row.budgetUnits.toString(), last, row.lastUnitsSpent.toString()), style = deviceDim) }
        }
    }
}

private fun sleepWords(state: SleepState): StringResource = when (state) {
    SleepState.Awake -> Res.string.memresp_awake
    SleepState.Napping -> Res.string.memresp_napping
    SleepState.Sleeping -> Res.string.memresp_sleeping
    SleepState.DeepRem -> Res.string.memresp_closed
}

/** A responsibility's name in plain words; null for one this screen has no words for. */
private fun responsibilityName(id: String): StringResource? = when (id) {
    MemoryResponsibilityDefaults.HABIT_REVIEW -> Res.string.memresp_name_habits
    MemoryResponsibilityDefaults.RECOLLECTION_LINK -> Res.string.memresp_name_recollection
    MemoryResponsibilityDefaults.MEMORY_SORT -> Res.string.memresp_name_sort
    MemoryResponsibilityDefaults.PROCEDURE_REVIEW -> Res.string.memresp_name_procedures
    MemoryResponsibilityDefaults.SEMANTIC_ASSOCIATOR -> Res.string.memresp_name_meaning
    else -> null
}
