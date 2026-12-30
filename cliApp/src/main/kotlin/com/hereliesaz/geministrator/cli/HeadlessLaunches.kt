package com.hereliesaz.geministrator.cli

import com.hereliesaz.geministrator.ApplicationRuntime
import com.hereliesaz.geministrator.hostbridge.HostDesk
import com.hereliesaz.geministrator.hostbridge.HostDeskItem
import com.hereliesaz.geministrator.orchestration.OrchestrationAgentRuntime
import com.hereliesaz.geministrator.orchestration.PlanDecision
import com.hereliesaz.geministrator.orchestration.PlanReviewer
import com.hereliesaz.geministrator.remote.OutsideLaunches
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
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

/** [OutsideLaunches] of this engine: a reviewed plan waits on [desk], where only `aive desk` answers it. */
internal class HeadlessLaunches(
    runtime: ApplicationRuntime,
    planner: OrchestrationAgentRuntime?,
    reviewer: PlanReviewer?,
    desk: PlanDesk,
    say: (String) -> Unit = ::println,
) : OutsideLaunches(
    runtime = runtime,
    planner = planner,
    reviewer = reviewer,
    ask = { origin, decision, wanted ->
        say("A plan for $origin is waiting for you: run 'aive desk' on this computer.")
        desk.ask(origin, decision, wanted)
    },
) {
    constructor(engine: HeadlessEngine) : this(engine.runtime, engine.planner, engine.reviewer, engine.planDesk)
}
