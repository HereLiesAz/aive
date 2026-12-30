package com.hereliesaz.geministrator.cli

import com.hereliesaz.geministrator.ApplicationRuntime
import com.hereliesaz.geministrator.ApplicationRuntimeState
import com.hereliesaz.geministrator.ExternalWorkflowLaunchRequest
import com.hereliesaz.geministrator.hostbridge.HostDesk
import com.hereliesaz.geministrator.hostbridge.HostDeskItem
import com.hereliesaz.geministrator.launchOrchestratedWorkflow
import com.hereliesaz.geministrator.orchestration.OrchestrationAgentRuntime
import com.hereliesaz.geministrator.orchestration.PlanDecision
import com.hereliesaz.geministrator.orchestration.PlanReviewer
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The keeper desk with one more kind of request on it: a plan made for a run that another agent, or the keeper's paired app, asked for.
 * Everything else is [inner]'s. Only `aive desk` answers here, as for every other request, so nothing remote can start a reviewed plan.
 */
internal class PlanDesk(
    private val inner: HostDesk,
    private val deskPresent: () -> Boolean,
    /** With no desk attached for this long, a waiting plan is declined; null lets it wait. */
    private val declineAfterMillis: Long?,
    private val now: () -> Long = System::currentTimeMillis,
    private val pollMillis: Long = 1_000L,
) : HostDesk by inner {
    private class Waiting(val item: HostDeskItem, val answer: CompletableDeferred<Boolean> = CompletableDeferred())

    private val plans = LinkedHashMap<String, Waiting>()

    /** Puts [decision] on the desk and waits for the answer. False when declined, unanswered with nobody there, or no longer [wanted]. */
    suspend fun ask(origin: String, decision: PlanDecision, wanted: () -> Boolean = { true }): Boolean {
        val id = "plan-${UUID.randomUUID()}"
        val waiting = Waiting(HostDeskItem(id, "a new run", "Start this plan for $origin", lines(decision), origin))
        synchronized(plans) { plans[id] = waiting }
        try {
            var lastPresent = now()
            while (wanted()) {
                withTimeoutOrNull(pollMillis) { waiting.answer.await() }?.let { return it && wanted() }
                if (deskPresent()) lastPresent = now()
                if (declineAfterMillis != null && now() - lastPresent >= declineAfterMillis) return false
            }
            return false
        } finally {
            synchronized(plans) { plans.remove(id) }
        }
    }

    override suspend fun waiting(): List<HostDeskItem> = inner.waiting() + synchronized(plans) { plans.values.map { it.item } }

    override suspend fun answer(id: String, yes: Boolean): String {
        val waiting = synchronized(plans) { plans[id] } ?: return inner.answer(id, yes)
        return when {
            !waiting.answer.complete(yes) -> "That plan was already answered."
            yes -> "Starting. Its steps still wait for you wherever they ask."
            else -> "Declined. Nothing was started."
        }
    }

    private fun lines(decision: PlanDecision): List<String> = buildList {
        add("Asked for: ${plain(decision.objective, OBJECTIVE_CHARS)}")
        decision.outcome.plan.steps.forEach { step ->
            add("${plain(step.name)} (${plain(decision.roleNames[step.roleId] ?: step.roleId)}): ${plain(step.objective)}")
        }
        decision.outcome.problem?.let { add("${plain(decision.reviewerName)}: ${plain(it)}") }
        decision.outcome.objections.forEach { add("${plain(decision.reviewerName)} objected: ${plain(it)}") }
    }

    private companion object {
        const val OBJECTIVE_CHARS = 1_200
        const val LINE_CHARS = 400

        /** One line with no control characters, so text from outside cannot move the cursor or hide a line. */
        fun plain(text: String, max: Int = LINE_CHARS): String {
            val clean = text.map { if (it.isISOControl()) ' ' else it }.joinToString("").trim()
            return if (clean.length <= max) clean else clean.take(max) + "..."
        }
    }
}

/**
 * Starts the runs that came from outside this computer's own terminal: another agent over A2A, or the keeper's paired app over the relay.
 * One at a time, never over an unfinished run, with the objective marked as outside content. A reviewed plan waits on [desk], and the run
 * then waits at every gate, as any other.
 */
internal class HeadlessLaunches(
    private val runtime: ApplicationRuntime,
    private val planner: OrchestrationAgentRuntime?,
    private val reviewer: PlanReviewer?,
    private val desk: PlanDesk,
    private val say: (String) -> Unit = ::println,
) {
    constructor(engine: HeadlessEngine) : this(engine.runtime, engine.planner, engine.reviewer, engine.planDesk)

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
        }
    }

    /** Plans and starts [request] while it is still [wanted]; a run whose request was withdrawn meanwhile is cancelled. */
    suspend fun launch(origin: String, request: ExternalWorkflowLaunchRequest, wanted: () -> Boolean = { true }): Outcome = oneAtATime.withLock {
        val before = shownRun()
        val failure = try {
            check(wanted()) { "The request was withdrawn" }
            check(!runtime.hasUnfinishedActiveRun()) { BUSY }
            runtime.launchOrchestratedWorkflow(
                projectName = request.projectName,
                objective = request.objective,
                orchestrationRuntime = checkNotNull(planner) { "No planning provider is set up in this engine" },
                repository = request.repository,
                planReviewer = reviewer,
                confirmPlan = { decision ->
                    say("A plan for $origin is waiting for you: run 'aive desk' on this computer.")
                    // Asked again after the wait: a schedule or another program may have started a run meanwhile.
                    desk.ask(origin, decision, wanted).also { yes -> if (yes) check(!runtime.hasUnfinishedActiveRun()) { BUSY } }
                },
                objectiveProvenance = request.objectiveProvenance,
            )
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

    private suspend fun shownRun() =
        (runtime.state.first { it !is ApplicationRuntimeState.Loading } as? ApplicationRuntimeState.Live)?.presentation?.run?.id

    private companion object {
        const val BUSY = "The Aive is busy with another run; try again when it has finished"
    }
}
