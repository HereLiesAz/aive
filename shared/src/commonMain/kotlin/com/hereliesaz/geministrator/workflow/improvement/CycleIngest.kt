package com.hereliesaz.geministrator.workflow.improvement

import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.queen.askQueenRules
import kotlinx.serialization.Serializable

/** One run of the history, as far as reading cycles back needs it. */
@Serializable
private data class ImprovementPastRun(
    val hive: String,
    val status: WorkflowRunStatus,
    val atEpochMillis: Long,
    /** Whether its last step left stored text. */
    val written: Boolean,
    val ingested: Boolean,
)

@Serializable
private data class ImprovementHistory(val runs: List<ImprovementPastRun>)

/**
 * Reads finished self-improvement cycles into the keeper's ledger (docs/architecture/SELF_IMPROVEMENT.md §3a). A cycle
 * is read when it finishes while the app is showing it, and again, from the run history, each time the app starts, so
 * a cycle that finished while the app was closed, or while another run was on screen, is not lost. Reading is
 * idempotent (the ledger takes a cycle once, by its run id) and changes nothing but the list of proposals.
 */
object CycleIngest {
    /** At most this many finished cycles are read back from history in one go, newest first, so a long history is not a flood of old proposals. */
    val MAX_BACKFILL: Int get() = improvementLimits.maxBackfill

    /** The proposal text a cycle's last step wrote. */
    fun finalText(run: WorkflowRun): String =
        run.taskRuns[TaskDefinitionId(SelfImprovementLoop.FINAL_STEP)]?.artifacts?.mapNotNull { it.textContent }?.joinToString("\n").orEmpty()

    /** Reads [run] into [store], stamped with when it finished. True when it was new. */
    suspend fun ingest(store: ImprovementStore, run: WorkflowRun): Boolean {
        val (cycle, proposals) = readCycle(run.id.value, finalText(run), run.updatedAtEpochMillis)
        return store.ingest(cycle, proposals)
    }

    /**
     * Reads every finished cycle in [history] that the ledger has not seen, oldest first, and returns the runs it added.
     * A finished cycle whose last step left no stored text is skipped, not recorded as a cycle that proposed nothing.
     */
    suspend fun backfill(store: ImprovementStore, history: List<WorkflowRun>): List<WorkflowRun> {
        val state = store.state()
        val past = history.map {
            ImprovementPastRun(it.workflowDefinitionId.value, it.status, it.updatedAtEpochMillis, finalText(it).isNotBlank(), state.hasIngested(it.id.value))
        }
        return askQueenRules<ImprovementHistory, List<Int>>("improvement.backfill", ImprovementHistory(past))
            .map { history[it] }
            .filter { ingest(store, it) }
    }
}
