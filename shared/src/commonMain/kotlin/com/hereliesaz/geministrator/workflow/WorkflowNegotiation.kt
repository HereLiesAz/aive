package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import kotlinx.coroutines.CancellationException

/** What the negotiation hands back to the proposer after a round that did not end it. */
data class WorkflowNegotiationFeedback(val round: Int, val reasons: List<String>)

/** How a negotiation ended. None of these applies anything: the Keeper or the caller does, after reading it. */
sealed interface WorkflowNegotiationOutcome {
    val rounds: Int

    /** The gate found no gate or capability changed; still only a proposal until applied by the caller. */
    data class Accepted(val proposal: WorkflowRevisionProposal, override val rounds: Int) : WorkflowNegotiationOutcome

    /** The revision widens a capability or weakens recovery. It waits for the Keeper; the loop never grants it. */
    data class NeedsKeeper(val proposal: WorkflowRevisionProposal, val findings: List<WorkflowRevisionFinding>, override val rounds: Int) : WorkflowNegotiationOutcome

    /** No acceptable proposal within the bound (or the proposer gave up); [reasons] are the last gate's. */
    data class Failed(val reasons: List<String>, override val rounds: Int) : WorkflowNegotiationOutcome
}

/**
 * The generate, revise and negotiate loop downstream of deliberation. A [proposer] (a creature, the queen, a peer; supplied
 * by the caller) writes a [WorkflowRevisionProposal] against [base]; every proposal goes through [WorkflowRevisionGate]
 * (validator, dependencies, approval, verification, tool, effect, executor, token, retry and escalation gates).
 * A Reject goes back to the proposer with the gate's reasons for a revised attempt, up to [maxRounds]; a NeedsKeeper stops
 * the loop at once, since widening authority is not something negotiation may settle; an Accept ends it. The proposer
 * never sees more than the gate's reasons, and it cannot change the gate. A proposer that returns null gives up.
 */
object WorkflowNegotiation {
    const val DEFAULT_MAX_ROUNDS = 3

    suspend fun negotiate(
        base: WorkflowDefinition,
        roles: Collection<RoleDefinition> = emptyList(),
        maxRounds: Int = DEFAULT_MAX_ROUNDS,
        proposer: suspend (base: WorkflowDefinition, baseHash: String, feedback: WorkflowNegotiationFeedback?) -> WorkflowRevisionProposal?,
    ): WorkflowNegotiationOutcome {
        val baseHash = WorkflowRevisionGate.hashOf(base)
        var feedback: WorkflowNegotiationFeedback? = null
        var last = listOf("No proposal was made.")
        for (round in 1..maxRounds.coerceAtLeast(1)) {
            val proposal = try {
                proposer(base, baseHash, feedback)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return WorkflowNegotiationOutcome.Failed(listOf("The proposer failed."), round)
            } ?: return WorkflowNegotiationOutcome.Failed(last, round - 1)
            when (val verdict = WorkflowRevisionGate.check(base, proposal, roles)) {
                WorkflowRevisionVerdict.Accept -> return WorkflowNegotiationOutcome.Accepted(proposal, round)
                is WorkflowRevisionVerdict.NeedsKeeper -> return WorkflowNegotiationOutcome.NeedsKeeper(proposal, verdict.findings, round)
                is WorkflowRevisionVerdict.Reject -> {
                    last = verdict.reasons
                    feedback = WorkflowNegotiationFeedback(round, verdict.reasons)
                }
            }
        }
        return WorkflowNegotiationOutcome.Failed(last, maxRounds.coerceAtLeast(1))
    }
}
