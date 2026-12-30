package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.persistence.WorkflowPersistence
import com.hereliesaz.geministrator.workflow.isTerminal

/** The runs in [persistence] a runtime would go on with and that have not finished, read without opening a runtime. */
suspend fun unfinishedStoredRuns(persistence: WorkflowPersistence): List<WorkflowRun> =
    LiveRunBook(persistence.inferenceSettings).load().mapNotNull { persistence.runs.get(it) }.filterNot { it.status.isTerminal() }

/**
 * Whether this run can get further while no person is there to answer. One that is frozen or stopped on spend cannot, nor one whose
 * steps all wait for a person or on such a step; a paused one can only finish what is under way.
 */
fun WorkflowRun.goesOnUnattended(): Boolean {
    if (status.isTerminal() || globalPause != null || spendPause != null) return false
    val (waiting, others) = taskRuns.values.partition(::creatureNeedsYou)
    if (others.any { it.status in UNDER_WAY }) return true
    if (keeperPause != null) return false
    // With nothing at work and nobody asked, the next pass starts the first steps or settles the end.
    return others.any { it.status in STARTS_BY_ITSELF } || (waiting.isEmpty() && status != WorkflowRunStatus.AwaitingHuman)
}

/** What of this run waits for a person, one stable key per question: a new question is a new key. */
fun WorkflowRun.waitsForPersonKeys(): Set<String> = if (status.isTerminal()) emptySet() else inboxItemKeys(this).toSet()

/**
 * Tells a session nobody watches when to stop looking: [stalled] is true once no run has a step under way and none has changed for
 * [limitMillis], as when a step waits for a Source that does not come back.
 */
class UnattendedStall(private val limitMillis: Long) {
    private var last: Map<WorkflowRunId, Any> = emptyMap()
    private var since: Long? = null

    fun stalled(runs: List<WorkflowRun>, nowMillis: Long): Boolean {
        val now = runs.associate { run -> run.id to (run.status to run.taskRuns.values.map { Triple(it.taskDefinitionId, it.status, it.attempt) }) }
        val moving = runs.any { run -> run.taskRuns.values.any { it.status in UNDER_WAY && !creatureNeedsYou(it) } }
        val from = since
        if (moving || from == null || now != last) {
            last = now
            since = nowMillis
            return false
        }
        return nowMillis - from >= limitMillis
    }
}

private val UNDER_WAY = setOf(TaskRunStatus.Planning, TaskRunStatus.Running, TaskRunStatus.Verifying)
private val STARTS_BY_ITSELF = setOf(TaskRunStatus.Ready, TaskRunStatus.Retrying)
