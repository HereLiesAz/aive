package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.events.TaskEscalated
import com.hereliesaz.geministrator.events.TaskFailed
import com.hereliesaz.geministrator.queen.askWithin
import com.hereliesaz.geministrator.queen.cappedModel
import com.hereliesaz.geministrator.queen.trainingRunInfo
import com.hereliesaz.geministrator.workflow.HabitApproval
import com.hereliesaz.geministrator.workflow.definitionFor
import com.hereliesaz.geministrator.workflow.improvement.LaterFailure
import com.hereliesaz.geministrator.workflow.improvement.QueenScoreBatch
import com.hereliesaz.geministrator.workflow.improvement.SwarmReview
import com.hereliesaz.geministrator.workflow.improvement.swarmsInDoubt
import com.hereliesaz.geministrator.workflow.improvement.dueReview
import com.hereliesaz.geministrator.workflow.improvement.fileRecords
import com.hereliesaz.geministrator.workflow.improvement.guestScoringAsks
import com.hereliesaz.geministrator.workflow.improvement.isCheck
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
    for (ended in owingReview(listOf(run) + nested)) {
        reviewEndedSwarm(ended)
        guestScoreEndedSwarm(ended)
    }
}

/**
 * The guest scorer's turn at one ended swarm, where the person has turned it on (workflow/improvement/SwarmReview.kt). It is
 * nobody's debt: one that cannot be asked (no Source, a spend cap, no full order, the app closing) leaves nothing and costs
 * nobody anything, and is not asked again.
 */
private suspend fun ApplicationRuntime.guestScoreEndedSwarm(run: WorkflowRun) {
    if (!guestScorerOn()) return
    val store = queenScoreStore ?: return
    val given = try {
        val asked = dueReview(run, store.state().guestReviews) ?: return
        askGuestScorer(run, asked)
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Exception) {
        null
    }
    coroutineContext.ensureActive()
    if (given == null) return
    store.append { QueenScoreBatch(guestReview = given) }
    swarmMarksChanged()
}

/**
 * The guest's scoring of [run], or null when it gives none. It is asked through the person's linked Sources with no pin, no
 * role and no instructions but the question, and its spend is held to the hourly cap.
 */
private suspend fun ApplicationRuntime.askGuestScorer(run: WorkflowRun, asked: SwarmReview): SwarmReview? {
    val base = collectiveModelFor?.invoke(null) ?: return null
    val model = cappedModel(base) { queenCallAllowed() }
    val asks = guestScoringAsks(run, rolesInEffect() + run.roleSnapshot, asked.creatures)
    for (prompt in asks.prompts) {
        val reply = askWithin(model, prompt, asks.timeoutMillis) { true } ?: return null
        val (poor, order) = parseSwarmReview(reply, asked.creatures) ?: continue
        return asked.copy(order = order, poor = poor)
    }
    return null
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

/**
 * The swarms something later gives reason to doubt, each with why. Either a swarm continuing them failed a test or CI step,
 * the provider not at fault, and the step still stands failed; or what they committed was later read as taken back
 * ([fileRecords]). Training and dispute-test swarms give no reason.
 */
internal suspend fun ApplicationRuntime.doubtedSwarms(): Map<String, String> {
    val store = queenScoreStore ?: return emptyMap()
    return try {
        val runs = loadRunHistory().flatMap { it.second }.distinctBy { it.id }
        val later = runs.filter { it.parentWorkflowRunIds.isNotEmpty() }.mapNotNull { run -> checkFailure(run) }
        val files = fileRecords(
            runs.filterNot { it.id.value.startsWith("dispute-test-run-") }.mapNotNull { run ->
                val definition = run.definitionSnapshot ?: persistence.definitionFor(run) ?: return@mapNotNull null
                if (trainingRunInfo(definition) != null) null else run to definition
            },
        )
        if (later.isEmpty() && files.commits.isEmpty()) emptyMap() else swarmsInDoubt(later, store.state(), files)
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Exception) {
        emptyMap()
    }
}

/** When [run], as a continuation, first failed a check that still stands failed; null when it has not. */
private suspend fun ApplicationRuntime.checkFailure(run: WorkflowRun): LaterFailure? {
    if (run.id.value.startsWith("dispute-test-run-")) return null
    val definition = run.definitionSnapshot ?: persistence.definitionFor(run) ?: return null
    if (trainingRunInfo(definition) != null) return null
    val work = definition.tasks.filter { it.executor !is TaskExecutor.HumanApproval }
    if (work.all { HabitApproval.operationOf(it.name) != null }) return null
    val failed = run.taskRuns.values
        .filter { it.status == TaskRunStatus.Failed || it.status == TaskRunStatus.Escalated }
        .map { it.taskDefinitionId }
        .filter { id -> definition.tasks.firstOrNull { it.id == id }?.executor?.isCheck() == true }
        .toSet()
    if (failed.isEmpty()) return null
    val at = persistence.events.forRun(run.id).mapNotNull { event ->
        when {
            event is TaskFailed && !event.providerFault && event.taskDefinitionId in failed -> event.occurredAtEpochMillis
            event is TaskEscalated && !event.providerFault && event.taskDefinitionId in failed -> event.occurredAtEpochMillis
            else -> null
        }
    }.minOrNull() ?: return null
    return LaterFailure(run.parentWorkflowRunIds.map { it.value }, at)
}
