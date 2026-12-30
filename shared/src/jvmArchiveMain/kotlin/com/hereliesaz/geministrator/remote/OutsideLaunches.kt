package com.hereliesaz.geministrator.remote

import com.hereliesaz.geministrator.ApplicationRuntime
import com.hereliesaz.geministrator.ApplicationRuntimeState
import com.hereliesaz.geministrator.ExternalWorkflowLaunchRequest
import com.hereliesaz.geministrator.launchOrchestratedWorkflow
import com.hereliesaz.geministrator.orchestration.OrchestrationAgentRuntime
import com.hereliesaz.geministrator.orchestration.PlanDecision
import com.hereliesaz.geministrator.orchestration.PlanReviewer
import com.hereliesaz.geministrator.orchestration.ReviewedPlanStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Starts the runs that came from outside the keeper's own typing where no screen of The Aive takes them: another agent over A2A, or the
 * keeper's paired app over the relay. One at a time, never over an unfinished run, with the objective marked as outside content. A reviewed
 * plan is put to the keeper through [ask], and the run then waits at every gate, as any other.
 */
open class OutsideLaunches(
    private val runtime: ApplicationRuntime,
    private val planner: OrchestrationAgentRuntime?,
    private val reviewer: PlanReviewer?,
    /** Where a plan waits when [ask] ends without an answer (it throws). While one waits, nothing else is planned: it would be overwritten. */
    private val planStore: ReviewedPlanStore? = null,
    /** With no planner: start the starter hive, as the app does, or refuse. */
    private val starterWithoutPlanner: Boolean = false,
    private val ask: suspend (origin: String, decision: PlanDecision, wanted: () -> Boolean) -> Boolean,
) {
    private val oneAtATime = Mutex()

    /** How one launch ended: [failure] is null when it started, and [runId] is the run now shown. */
    class Outcome(val failure: String?, val runId: String?)

    /** Takes each request of [pending] in turn and hands its outcome to [handled], which removes it from the queue. Never returns. */
    suspend fun serve(
        origin: String,
        pending: StateFlow<List<ExternalWorkflowLaunchRequest>>,
        handled: suspend (requestId: Long, outcome: Outcome) -> Unit,
    ) {
        while (true) {
            val request = pending.first { it.isNotEmpty() }.first()
            val outcome = launch(origin, request) { pending.value.any { it.requestId == request.requestId } }
            handled(request.requestId, outcome)
            // A joined queue ([joinLaunchQueues]) follows its sources a moment later.
            pending.first { queue -> queue.none { it.requestId == request.requestId } }
        }
    }

    /** Plans and starts [request] while it is still [wanted]; a run whose request was withdrawn meanwhile is cancelled. */
    suspend fun launch(origin: String, request: ExternalWorkflowLaunchRequest, wanted: () -> Boolean = { true }): Outcome = oneAtATime.withLock {
        val before = shownRun()
        val failure = try {
            check(wanted()) { "The request was withdrawn" }
            check(!runtime.hasUnfinishedActiveRun()) { BUSY }
            check(planStore?.pending(System.currentTimeMillis()) == null) { PLAN_WAITING }
            if (planner == null && starterWithoutPlanner) startStarter(request) else startPlanned(origin, request, wanted)
            null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (problem: Exception) {
            problem.message ?: "Launch failed"
        }
        val after = shownRun()
        when {
            failure != null -> Outcome(failure, after?.value)
            after == null || after == before -> Outcome("The plan was not started", after?.value)
            else -> {
                if (!wanted()) runtime.cancelActiveRun(after)
                Outcome(null, after.value)
            }
        }
    }

    private suspend fun startPlanned(origin: String, request: ExternalWorkflowLaunchRequest, wanted: () -> Boolean) {
        runtime.launchOrchestratedWorkflow(
            projectName = request.projectName,
            objective = request.objective,
            orchestrationRuntime = checkNotNull(planner) { "No planning provider is set up in this engine" },
            repository = request.repository,
            planReviewer = reviewer,
            confirmPlan = { decision ->
                // Asked again after the wait: a schedule or another program may have started a run meanwhile.
                ask(origin, decision, wanted).also { yes -> if (yes) check(!runtime.hasUnfinishedActiveRun()) { BUSY } }
            },
            planStore = planStore,
            objectiveProvenance = request.objectiveProvenance,
        )
    }

    private suspend fun startStarter(request: ExternalWorkflowLaunchRequest) {
        runtime.launchStarterWorkflow(
            projectName = request.projectName,
            objective = request.objective,
            repository = request.repository,
            objectiveProvenance = request.objectiveProvenance,
        )
    }

    private suspend fun shownRun() =
        (runtime.state.first { it !is ApplicationRuntimeState.Loading } as? ApplicationRuntimeState.Live)?.presentation?.run?.id

    private companion object {
        const val BUSY = "The Aive is busy with another run; try again when it has finished"
        const val PLAN_WAITING = "A plan is already waiting for the user in The Aive; it must be answered there first"
    }
}

/**
 * The relay's queue ([remote]) and the agent server's ([agents]) as the one queue a runtime takes launches from. Each numbers its requests
 * from 1, so an agent's request carries its number negated here; [handJoinedLaunch] turns it back.
 */
fun joinLaunchQueues(
    scope: CoroutineScope,
    remote: StateFlow<List<ExternalWorkflowLaunchRequest>>,
    agents: StateFlow<List<ExternalWorkflowLaunchRequest>>,
): StateFlow<List<ExternalWorkflowLaunchRequest>> =
    combine(remote, agents) { relay, others -> joined(relay, others) }.stateIn(scope, SharingStarted.Eagerly, joined(remote.value, agents.value))

private fun joined(
    remote: List<ExternalWorkflowLaunchRequest>,
    agents: List<ExternalWorkflowLaunchRequest>,
): List<ExternalWorkflowLaunchRequest> = remote + agents.map { it.copy(requestId = -it.requestId) }

/** Hands a joined queue's [requestId] back to the queue it came from, with the number it has there. */
inline fun handJoinedLaunch(requestId: Long, remote: (Long) -> Unit, agents: (Long) -> Unit) {
    if (requestId < 0) agents(-requestId) else remote(requestId)
}
