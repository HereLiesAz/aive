package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.domain.ApprovalPolicy
import com.hereliesaz.geministrator.domain.TaskContract
import com.hereliesaz.geministrator.domain.TemplateRef
import com.hereliesaz.geministrator.workflow.WorkflowNegotiation
import com.hereliesaz.geministrator.workflow.WorkflowNegotiationFeedback
import com.hereliesaz.geministrator.workflow.WorkflowNegotiationOutcome
import com.hereliesaz.geministrator.workflow.WorkflowRevisionProposal
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The loop only ever routes proposals through the gate: rejects are fed back, widening goes to the Keeper, nothing is applied. */
class WorkflowNegotiationTest {
    private val base = qDefinition(qTask("a").copy(approvalPolicy = ApprovalPolicy.HumanApproval))

    @Test
    fun aRejectedProposalIsRevisedFromTheGatesReasons() = runTest {
        val seen = mutableListOf<WorkflowNegotiationFeedback?>()
        val outcome = WorkflowNegotiation.negotiate(base) { b, hash, feedback ->
            seen += feedback
            val approval = if (feedback == null) ApprovalPolicy.None else ApprovalPolicy.HumanApproval
            WorkflowRevisionProposal(hash, b.copy(tasks = b.tasks.map { it.copy(approvalPolicy = approval) }), "why", "queen")
        }
        assertEquals(2, assertIs<WorkflowNegotiationOutcome.Accepted>(outcome).rounds)
        assertNull(seen[0])
        assertTrue(assertNotNull(seen[1]).reasons.isNotEmpty())
    }

    @Test
    fun wideningGoesToTheKeeperAtOnceAndNeverLoops() = runTest {
        var calls = 0
        val outcome = WorkflowNegotiation.negotiate(base) { b, hash, _ ->
            calls++
            val contract = TaskContract(template = TemplateRef("t", 1), allowedTools = listOf("web"))
            WorkflowRevisionProposal(hash, b.copy(tasks = b.tasks.map { it.copy(contract = contract) }), "why", "peer")
        }
        assertIs<WorkflowNegotiationOutcome.NeedsKeeper>(outcome)
        assertEquals(1, calls)
    }

    @Test
    fun aProposerThatNeverFixesItFailsAtTheBound() = runTest {
        var calls = 0
        val outcome = WorkflowNegotiation.negotiate(base, maxRounds = 2) { b, hash, _ ->
            calls++
            WorkflowRevisionProposal(hash, b.copy(tasks = b.tasks.map { it.copy(approvalPolicy = ApprovalPolicy.None) }), "why", "queen")
        }
        assertEquals(2, calls)
        assertTrue(assertIs<WorkflowNegotiationOutcome.Failed>(outcome).reasons.isNotEmpty())
    }

    @Test
    fun givingUpOrFailingEndsTheLoop() = runTest {
        assertIs<WorkflowNegotiationOutcome.Failed>(WorkflowNegotiation.negotiate(base) { _, _, _ -> null })
        assertIs<WorkflowNegotiationOutcome.Failed>(WorkflowNegotiation.negotiate(base) { _, _, _ -> error("boom") })
    }
}
