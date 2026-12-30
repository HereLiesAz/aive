package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.workflow.isTerminal
import com.hereliesaz.geministrator.queen.askWithin
import com.hereliesaz.geministrator.workflow.improvement.QueenScoreBatch
import com.hereliesaz.geministrator.workflow.improvement.endedSignature
import com.hereliesaz.geministrator.workflow.improvement.owedReview
import com.hereliesaz.geministrator.workflow.improvement.parseSwarmReview
import com.hereliesaz.geministrator.workflow.improvement.swarmReviewPrompt
import com.hereliesaz.geministrator.workflow.improvement.verdictOn
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/** How long her whole answer may take. */
private const val SWARM_REVIEW_TIMEOUT_MILLIS = 90_000L

/** How often she is asked before the swarm is left unreviewed: once, and once more for an answer that gives no full order. */
private const val SWARM_REVIEW_ASKS = 2

/** Whether [run] has ended and owes a review. One brought in from a project file does not run here and is not reviewed. */
private fun owesReview(run: WorkflowRun): Boolean = run.reviewOwed && run.status.isTerminal() && run.definitionSnapshot != null

/**
 * Reviews [run] and any swarm it ran inside itself, which no cycle of its own ever ends. A review that does not complete (no
 * Source, a spend cap, no full order) leaves the penalty standing.
 */
internal suspend fun ApplicationRuntime.reviewEndedSwarms(run: WorkflowRun) {
    val stored = loadRunHistory().flatMap { it.second }
    val nested = mutableListOf<WorkflowRun>()
    var parents = setOf<WorkflowRunId>(run.id)
    while (parents.isNotEmpty()) {
        val children = stored.filter { child ->
            child.id.value.startsWith(com.hereliesaz.geministrator.workflow.WorkflowRunNestedWorkflowClient.CHILD_RUN_PREFIX) &&
                child.parentWorkflowRunIds.any { it in parents } && nested.none { it.id == child.id }
        }
        nested += children
        parents = children.map { it.id }.toSet()
    }
    for (ended in listOf(run) + nested) reviewEndedSwarm(ended)
}

/** The queen's review of one ended swarm (workflow/improvement/SwarmReview.kt). */
@OptIn(ExperimentalTime::class)
private suspend fun ApplicationRuntime.reviewEndedSwarm(run: WorkflowRun) {
    val store = queenScoreStore ?: return
    if (!owesReview(run)) return
    val owed = owedReview(run)
    if (owed.creatures.isEmpty()) return
    val signature = endedSignature(run)
    if (store.state().reviews.any { it.runId == run.id.value && it.ended == signature }) return
    // The penalty shows from the moment the swarm ends, until her review lifts it.
    swarmMarksChanged()
    val (models, roles) = trainingModels()
    models ?: return
    val memory = com.hereliesaz.geministrator.memory.DirectChatMemory(listOf(run.id.value), captureWorkflowId = run.id.value)
    try {
        val queen = memory.configuredVoice(models.queen, BuiltInRoles.Orchestrator.id.value, "review:${run.id.value}", rolesInEffect())
        val prompt = swarmReviewPrompt(run, roles + run.roleSnapshot, owed.creatures, store.state().verdictOn(run.id.value))
        repeat(SWARM_REVIEW_ASKS) { ask ->
            val again = if (ask == 0) "" else "\nYour last answer did not give every creature one place. Answer again in the shape above."
            val reply = askWithin(queen, prompt + again, SWARM_REVIEW_TIMEOUT_MILLIS, models.mayCall) ?: return
            val (poor, order) = parseSwarmReview(reply, owed.creatures) ?: return@repeat
            store.append { QueenScoreBatch(review = owed.copy(atEpochMillis = Clock.System.now().toEpochMilliseconds(), order = order, poor = poor)) }
            swarmMarksChanged()
            return
        }
    } finally {
        memory.flushReplies()
    }
}
