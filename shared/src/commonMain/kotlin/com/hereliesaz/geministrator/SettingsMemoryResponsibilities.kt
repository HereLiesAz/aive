package com.hereliesaz.geministrator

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
import com.hereliesaz.geministrator.resources.memresp_title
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
        HudCaption(stringResource(Res.string.memresp_title))
        Text(stringResource(Res.string.memresp_lead, sleep.name), style = deviceDim)
        rows.forEach { row ->
            val last = row.lastRanMinutesAgo?.let { "$it min ago" } ?: stringResource(Res.string.memresp_never)
            SectionItem { Text(stringResource(Res.string.memresp_row, row.id, row.description, row.everyMinutes.toString(), row.budgetUnits.toString(), last, row.lastUnitsSpent.toString()), style = deviceDim) }
        }
    }
}
