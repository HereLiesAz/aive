package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.orchestration.planRevisionRounds
import com.hereliesaz.geministrator.queen.askQueenRules
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable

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
 *
 * Where each round leaves the negotiation is the queen's rule, in Rust (`aive-queen`, `revision.negotiation`); the proposer is
 * called from here.
 */
object WorkflowNegotiation {
    suspend fun negotiate(
        base: WorkflowDefinition,
        roles: Collection<RoleDefinition> = emptyList(),
        maxRounds: Int = planRevisionRounds(),
        proposer: suspend (base: WorkflowDefinition, baseHash: String, feedback: WorkflowNegotiationFeedback?) -> WorkflowRevisionProposal?,
    ): WorkflowNegotiationOutcome {
        val baseHash = WorkflowRevisionGate.hashOf(base)
        var feedback: WorkflowNegotiationFeedback? = null
        var last = emptyList<String>()
        var round = 1
        while (true) {
            var failed = false
            val proposal = try {
                proposer(base, baseHash, feedback)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
                null
            }
            val verdict = proposal?.let { WorkflowRevisionGate.check(base, it, roles) }
            val heard = when (verdict) {
                null -> if (failed) "failed" else "gaveUp"
                WorkflowRevisionVerdict.Accept -> "accept"
                is WorkflowRevisionVerdict.NeedsKeeper -> "needsKeeper"
                is WorkflowRevisionVerdict.Reject -> {
                    last = verdict.reasons
                    "reject"
                }
            }
            val standing: RevisionNegotiationStanding = askQueenRules("revision.negotiation", RevisionNegotiationTurn(round, maxRounds, heard))
            when (standing.end) {
                "accepted" -> return WorkflowNegotiationOutcome.Accepted(checkNotNull(proposal), standing.rounds)
                "needsKeeper" -> {
                    val findings = (verdict as WorkflowRevisionVerdict.NeedsKeeper).findings
                    return WorkflowNegotiationOutcome.NeedsKeeper(checkNotNull(proposal), findings, standing.rounds)
                }
                "failed" -> return WorkflowNegotiationOutcome.Failed(standing.reason?.let { listOf(it) } ?: last, standing.rounds)
                "again" -> {
                    feedback = WorkflowNegotiationFeedback(round, last)
                    round++
                }
                else -> error("Unknown negotiation standing '${standing.end}'")
            }
        }
    }
}

/** A round of the negotiation and what it brought. */
@Serializable
private data class RevisionNegotiationTurn(val round: Int, val maxRounds: Int, val heard: String)

/** Where the negotiation stands: [reason] is why it failed, when that is not the gate's last reasons. */
@Serializable
private data class RevisionNegotiationStanding(val end: String, val rounds: Int, val reason: String?)
