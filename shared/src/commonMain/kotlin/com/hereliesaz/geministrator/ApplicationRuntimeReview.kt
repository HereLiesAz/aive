package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.workflow.isTerminal
import com.hereliesaz.geministrator.queen.askWithin
import com.hereliesaz.geministrator.workflow.improvement.QueenScoreBatch
import com.hereliesaz.geministrator.workflow.improvement.SwarmReview
import com.hereliesaz.geministrator.workflow.improvement.endedSignature
import com.hereliesaz.geministrator.workflow.improvement.owedReview
import com.hereliesaz.geministrator.workflow.improvement.parseSwarmReview
import com.hereliesaz.geministrator.workflow.improvement.swarmReviewPrompt
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

/** How long her whole answer may take. */
private const val SWARM_REVIEW_TIMEOUT_MILLIS = 90_000L

/** How often she is asked before the swarm is left unreviewed: once, and once more for an answer that gives no full order. */
private const val SWARM_REVIEW_ASKS = 2

/** Whether [run] has ended and owes a review. One brought in from a project file does not run here and is not reviewed. */
internal fun owesReview(run: WorkflowRun): Boolean = run.reviewOwed && run.status.isTerminal() && run.definitionSnapshot != null

/**
 * Reviews [run] and any swarm it ran inside itself, which no cycle of its own ever ends.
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

/**
 * The queen's review of one ended swarm (workflow/improvement/SwarmReview.kt). One she cannot complete (no Source, a spend cap,
 * no full order) is kept empty, which costs every creature. One cut off by the app closing is not kept at all: it is taken up
 * at the next opening.
 */
private suspend fun ApplicationRuntime.reviewEndedSwarm(run: WorkflowRun) {
    val store = queenScoreStore ?: return
    if (!owesReview(run)) return
    val owed = owedReview(run)
    if (owed.creatures.isEmpty()) return
    if (store.state().reviews.any { it.runId == owed.runId && it.ended == owed.ended }) return
    val given = try {
        askForReview(run, owed)
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Exception) {
        null
    }
    // Closing can also show as a call that failed; a cancelled review is not one she could not complete.
    coroutineContext.ensureActive()
    store.append { QueenScoreBatch(review = given ?: owed) }
    swarmMarksChanged()
}

/** Her completed review of [run], or null when she cannot give one. */
private suspend fun ApplicationRuntime.askForReview(run: WorkflowRun, owed: SwarmReview): SwarmReview? {
    val (models, roles) = trainingModels()
    models ?: return null
    val memory = com.hereliesaz.geministrator.memory.DirectChatMemory(listOf(run.id.value), captureWorkflowId = run.id.value)
    try {
        val queen = memory.configuredVoice(models.queen, BuiltInRoles.Orchestrator.id.value, "review:${run.id.value}", rolesInEffect())
        val prompt = swarmReviewPrompt(run, roles + run.roleSnapshot, owed.creatures)
        repeat(SWARM_REVIEW_ASKS) { ask ->
            val again = if (ask == 0) "" else "\nYour last answer did not give every creature one place. Answer again in the shape above."
            val reply = askWithin(queen, prompt + again, SWARM_REVIEW_TIMEOUT_MILLIS, models.mayCall) ?: return null
            val (poor, order) = parseSwarmReview(reply, owed.creatures) ?: return@repeat
            return owed.copy(order = order, poor = poor)
        }
        return null
    } finally {
        memory.flushReplies()
    }
}
