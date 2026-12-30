package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.queen.askWithin
import com.hereliesaz.geministrator.workflow.improvement.QueenScoreBatch
import com.hereliesaz.geministrator.workflow.improvement.SwarmReview
import com.hereliesaz.geministrator.workflow.improvement.dueReview
import com.hereliesaz.geministrator.workflow.improvement.nestedSwarms
import com.hereliesaz.geministrator.workflow.improvement.owingReview
import com.hereliesaz.geministrator.workflow.improvement.parseSwarmReview
import com.hereliesaz.geministrator.workflow.improvement.reviewByRules
import com.hereliesaz.geministrator.workflow.improvement.swarmReviewAsks
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Reviews [run] and any swarm it ran inside itself, which no cycle of its own ever ends: each that has ended and owes a review.
 * One brought in from a project file does not run here and is not reviewed.
 */
internal suspend fun ApplicationRuntime.reviewEndedSwarms(run: WorkflowRun) {
    val stored = loadRunHistory().flatMap { it.second }
    val nested = nestedSwarms(run, stored, com.hereliesaz.geministrator.workflow.WorkflowRunNestedWorkflowClient.CHILD_RUN_PREFIX)
    for (ended in owingReview(listOf(run) + nested)) reviewEndedSwarm(ended)
}

/**
 * The queen's review of one ended swarm (workflow/improvement/SwarmReview.kt). With no model she judges by rules. One her
 * model cannot complete (a spend cap, no full order) is kept empty, which costs every creature. One cut off by the app closing is not kept at all: it is taken up
 * at the next opening.
 */
private suspend fun ApplicationRuntime.reviewEndedSwarm(run: WorkflowRun) {
    val store = queenScoreStore ?: return
    val owed = dueReview(run, store.state().reviews) ?: return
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
    // No model: she is programmatic, and judges by rules.
    models ?: return reviewByRules(run)
    val memory = com.hereliesaz.geministrator.memory.DirectChatMemory(listOf(run.id.value), captureWorkflowId = run.id.value)
    try {
        val queen = memory.configuredVoice(models.queen, BuiltInRoles.Orchestrator.id.value, "review:${run.id.value}", rolesInEffect())
        val asks = swarmReviewAsks(run, roles + run.roleSnapshot, owed.creatures)
        for (prompt in asks.prompts) {
            val reply = askWithin(queen, prompt, asks.timeoutMillis, models.mayCall) ?: return null
            val (poor, order) = parseSwarmReview(reply, owed.creatures) ?: continue
            return owed.copy(order = order, poor = poor)
        }
        return null
    } finally {
        memory.flushReplies()
    }
}
