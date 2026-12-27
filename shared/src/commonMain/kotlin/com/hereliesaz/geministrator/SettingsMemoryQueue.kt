package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.resources.confirm_stop_trying
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.hereliesaz.geministrator.memory.MemoryElapsedUnit
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.mempanel_cost_calls
import com.hereliesaz.geministrator.resources.mempanel_cost_engine
import com.hereliesaz.geministrator.resources.mempanel_cost_made
import com.hereliesaz.geministrator.resources.mempanel_cost_none
import com.hereliesaz.geministrator.resources.mempanel_queue_banked
import com.hereliesaz.geministrator.resources.mempanel_queue_discard
import com.hereliesaz.geministrator.resources.mempanel_queue_discard_note
import com.hereliesaz.geministrator.resources.mempanel_queue_parked_none
import com.hereliesaz.geministrator.resources.mempanel_queue_parked_row
import com.hereliesaz.geministrator.resources.mempanel_queue_parked_row_plain
import com.hereliesaz.geministrator.resources.mempanel_queue_parked_title
import com.hereliesaz.geministrator.resources.mempanel_queue_quiet
import com.hereliesaz.geministrator.resources.mempanel_queue_retry
import com.hereliesaz.geministrator.resources.mempanel_queue_retry_all
import com.hereliesaz.geministrator.resources.mempanel_queue_since_days
import com.hereliesaz.geministrator.resources.mempanel_queue_since_hours
import com.hereliesaz.geministrator.resources.mempanel_queue_since_minutes
import com.hereliesaz.geministrator.resources.mempanel_queue_since_now
import com.hereliesaz.geministrator.resources.mempanel_queue_waiting
import com.hereliesaz.geministrator.resources.mempanel_queue_working
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/*
 * Settings > Memory: the consolidation queue (docs/Memory-layer.md). The activity line and the entries parked after
 * failing their attempts, each with retry and stop, and retry all. The controller does the work; the pure pieces are MemoryQueueLogic.kt.
 */

@Composable
internal fun MemoryQueuePanel(keeper: MemoryKeeperActions) {
    val controller = keeper.controller
    val scope = rememberLoggedScope()
    val activity by controller.activity.collectAsState()
    val snapshot by controller.snapshot.collectAsState()
    val parked = parkedRows(snapshot)

    fun work(block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                // A failed retry or discard leaves the entry parked; the list shows it again.
            }
        }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            when (val line = activityLine(activity, snapshot, keeper.now())) {
                is ActivityLine.Working -> stringResource(Res.string.mempanel_queue_working, line.step, line.steps)
                is ActivityLine.Waiting -> stringResource(Res.string.mempanel_queue_waiting, line.count)
                is ActivityLine.Since -> when (line.elapsed.unit) {
                    MemoryElapsedUnit.JustNow -> stringResource(Res.string.mempanel_queue_since_now)
                    MemoryElapsedUnit.Minutes -> stringResource(Res.string.mempanel_queue_since_minutes, line.elapsed.amount.toInt())
                    MemoryElapsedUnit.Hours -> stringResource(Res.string.mempanel_queue_since_hours, line.elapsed.amount.toInt())
                    MemoryElapsedUnit.Days -> stringResource(Res.string.mempanel_queue_since_days, line.elapsed.amount.toInt())
                }
                ActivityLine.Quiet -> stringResource(Res.string.mempanel_queue_quiet)
            },
            style = deviceDim,
        )
        if (activity.banked > 0) Text(stringResource(Res.string.mempanel_queue_banked, activity.banked), style = deviceDim)

        if (parked.isEmpty()) {
            Text(stringResource(Res.string.mempanel_queue_parked_none), style = deviceDim)
        } else {
            Text(stringResource(Res.string.mempanel_queue_parked_title), style = deviceDim)
            parked.forEach { row ->
                SectionItem {
                val error = parkedErrorLine(row.error)
                Text(
                    if (error == null) stringResource(Res.string.mempanel_queue_parked_row_plain, row.stage.ordinal + 1, row.attempt)
                    else stringResource(Res.string.mempanel_queue_parked_row, row.stage.ordinal + 1, row.attempt, error),
                    style = deviceDim,
                )
                HudAction(stringResource(Res.string.mempanel_queue_retry), { work { controller.retry(row.id) } }, tag = "memory-queue-retry-${row.id.value}")
                ConfirmAction(stringResource(Res.string.mempanel_queue_discard), stringResource(Res.string.confirm_stop_trying), "memory-queue-discard-${row.id.value}") { work { controller.discard(row.id) } }
                }
            }
            Text(stringResource(Res.string.mempanel_queue_discard_note), style = deviceDim)
            if (parked.size > 1) {
                HudAction(stringResource(Res.string.mempanel_queue_retry_all), { work { controller.retryAllParked() } }, tag = "memory-queue-retry-all")
            }
        }
    }
}

/** What summarizing has cost since this start (summaryMetrics). Read-only. */
@Composable
internal fun MemorySummaryCost(keeper: MemoryKeeperActions) {
    val metrics by keeper.controller.summaryMetrics.collectAsState()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (!hasSummaryCost(metrics)) {
            Text(stringResource(Res.string.mempanel_cost_none), style = deviceDim)
        } else {
            Text(stringResource(Res.string.mempanel_cost_calls, metrics.modelCalls, metrics.modelFailures, metrics.embeddingCalls, metrics.embeddingFailures), style = deviceDim)
            Text(
                stringResource(Res.string.mempanel_cost_made, metrics.summaries, metrics.pairSummaries, metrics.pairSummaryViolations, metrics.treeNodes, summarySeconds(metrics).toInt()),
                style = deviceDim,
            )
            metrics.byEngine.entries.sortedBy { it.key }.forEach { (engine, count) ->
                SectionItem { Text(stringResource(Res.string.mempanel_cost_engine, engine, count), style = deviceDim) }
            }
        }
    }
}
