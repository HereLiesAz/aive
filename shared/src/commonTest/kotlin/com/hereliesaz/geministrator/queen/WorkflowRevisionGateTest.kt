package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.domain.ApprovalPolicy
import com.hereliesaz.geministrator.domain.TaskContract
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TemplateRef
import com.hereliesaz.geministrator.domain.VerificationPolicy
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.workflow.WorkflowRevisionGate
import com.hereliesaz.geministrator.workflow.WorkflowRevisionProposal
import com.hereliesaz.geministrator.workflow.WorkflowRevisionVerdict
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** A revision is checked against its base: gates never shrink, capabilities never grow without the Keeper, and nothing is applied. */
class WorkflowRevisionGateTest {
    private val gated = qTask("a").copy(approvalPolicy = ApprovalPolicy.HumanApproval, verificationPolicy = VerificationPolicy.Required(engineerRole.id))
    private val base = qDefinition(gated, qTask("b").copy(dependsOn = setOf(TaskDefinitionId("a"))))

    private fun propose(proposed: WorkflowDefinition, hash: String = WorkflowRevisionGate.hashOf(base)) =
        WorkflowRevisionGate.check(base, WorkflowRevisionProposal(hash, proposed, "why", "queen"))

    private fun contract(tools: List<String> = emptyList(), allowance: Long? = null) =
        TaskContract(template = TemplateRef("t", 1), allowedTools = tools, tokenAllowance = allowance)

    @Test
    fun anUnchangedRevisionIsAccepted() {
        assertEquals(WorkflowRevisionVerdict.Accept, propose(base.copy(description = "reworded")))
    }

    @Test
    fun aStaleBaseIsRejected() {
        assertIs<WorkflowRevisionVerdict.Reject>(propose(base, hash = "nope"))
    }

    @Test
    fun aGraphTheValidatorRefusesIsRejected() {
        val broken = base.copy(tasks = base.tasks.map { if (it.id.value == "b") it.copy(dependsOn = setOf(TaskDefinitionId("zzz"))) else it })
        assertIs<WorkflowRevisionVerdict.Reject>(propose(broken))
    }

    @Test
    fun droppingApprovalOrVerificationOrTheStepIsRejected() {
        val noApproval = base.copy(tasks = base.tasks.map { if (it.id.value == "a") it.copy(approvalPolicy = ApprovalPolicy.None) else it })
        assertIs<WorkflowRevisionVerdict.Reject>(propose(noApproval))
        val noVerify = base.copy(tasks = base.tasks.map { if (it.id.value == "a") it.copy(verificationPolicy = VerificationPolicy.None) else it })
        assertIs<WorkflowRevisionVerdict.Reject>(propose(noVerify))
        val removed = assertIs<WorkflowRevisionVerdict.Reject>(propose(qDefinition(qTask("b"))))
        assertTrue(removed.reasons.isNotEmpty())
    }

    @Test
    fun droppingAWaitForAnApprovalOrReleasingAHoldIsRejected() {
        val cut = base.copy(tasks = base.tasks.map { if (it.id.value == "b") it.copy(dependsOn = emptySet()) else it })
        val verdict = assertIs<WorkflowRevisionVerdict.Reject>(propose(cut))
        assertTrue(verdict.reasons.single().contains("approval 'a'"))
        val held = qDefinition(qTask("a").copy(holdOutput = true))
        val released = held.copy(tasks = listOf(held.tasks.single().copy(holdOutput = false)))
        val proposal = WorkflowRevisionProposal(WorkflowRevisionGate.hashOf(held), released, "why", "queen")
        assertIs<WorkflowRevisionVerdict.Reject>(WorkflowRevisionGate.check(held, proposal))
    }

    @Test
    fun anAddedToolOrMoreSpendGoesToTheKeeper() {
        val withTool = base.copy(tasks = base.tasks.map { if (it.id.value == "b") it.copy(contract = contract(listOf("web"))) else it })
        val verdict = assertIs<WorkflowRevisionVerdict.NeedsKeeper>(propose(withTool))
        assertTrue(verdict.findings.single().message.contains("web"))
        val spendBase = qDefinition(qTask("a").copy(contract = contract(allowance = 100)))
        val more = spendBase.copy(tasks = listOf(spendBase.tasks.single().copy(contract = contract(allowance = 500))))
        val less = spendBase.copy(tasks = listOf(spendBase.tasks.single().copy(contract = contract(allowance = 50))))
        val hash = WorkflowRevisionGate.hashOf(spendBase)
        fun check(d: WorkflowDefinition) = WorkflowRevisionGate.check(spendBase, WorkflowRevisionProposal(hash, d, "why", "queen"))
        assertIs<WorkflowRevisionVerdict.NeedsKeeper>(check(more))
        assertEquals(WorkflowRevisionVerdict.Accept, check(less))
    }

    @Test
    fun weakerRetryOrEscalationGoesToTheKeeper() {
        val fewer = base.copy(tasks = base.tasks.map { if (it.id.value == "b") it.copy(retryPolicy = it.retryPolicy.copy(maxAttempts = 1)) else it })
        assertIs<WorkflowRevisionVerdict.NeedsKeeper>(propose(fewer))
        val human = base.copy(tasks = base.tasks.map { if (it.id.value == "b") it.copy(escalationPolicy = com.hereliesaz.geministrator.domain.EscalationPolicy.RequireHumanDecision) else it })
        val humanBase = qDefinition(qTask("a").copy(escalationPolicy = com.hereliesaz.geministrator.domain.EscalationPolicy.RequireHumanDecision))
        val failing = humanBase.copy(tasks = listOf(humanBase.tasks.single().copy(escalationPolicy = com.hereliesaz.geministrator.domain.EscalationPolicy.FailWorkflow)))
        val v = WorkflowRevisionGate.check(humanBase, WorkflowRevisionProposal(WorkflowRevisionGate.hashOf(humanBase), failing, "why", "queen"))
        assertIs<WorkflowRevisionVerdict.NeedsKeeper>(v)
        assertEquals(WorkflowRevisionVerdict.Accept, propose(human))
    }

    @Test
    fun deterministicVerificationIsAGate() {
        val det = qDefinition(qTask("a").copy(verificationPolicy = VerificationPolicy.Deterministic("v")))
        val hash = WorkflowRevisionGate.hashOf(det)
        fun check(d: WorkflowDefinition) = WorkflowRevisionGate.check(det, WorkflowRevisionProposal(hash, d, "why", "queen"))
        assertIs<WorkflowRevisionVerdict.Reject>(check(qDefinition(qTask("a"))))
        assertIs<WorkflowRevisionVerdict.Reject>(check(qDefinition(qTask("b"))))
    }

    @Test
    fun aNullExecutorOnAnUnknownRoleGoesToTheKeeper() {
        // Only the executor changes: the step keeps its wait for the approval.
        val verdict = propose(base.copy(tasks = base.tasks.map { if (it.id.value == "b") it.copy(executor = null) else it }))
        assertIs<WorkflowRevisionVerdict.NeedsKeeper>(verdict)
    }

    @Test
    fun losingAToolRestrictionGoesToTheKeeper() {
        val restricted = qDefinition(qTask("a").copy(contract = contract(listOf("web"))))
        val hash = WorkflowRevisionGate.hashOf(restricted)
        fun check(task: com.hereliesaz.geministrator.domain.TaskDefinition) =
            WorkflowRevisionGate.check(restricted, WorkflowRevisionProposal(hash, qDefinition(task), "why", "queen"))
        assertIs<WorkflowRevisionVerdict.NeedsKeeper>(check(qTask("a")))
        assertIs<WorkflowRevisionVerdict.NeedsKeeper>(check(qTask("a").copy(contract = contract(listOf("web")).copy(startingPoint = true))))
    }

    @Test
    fun makingAStepOptionalWeakensRecovery() {
        val optional = base.copy(tasks = base.tasks.map { if (it.id.value == "b") it.copy(optional = true) else it })
        assertIs<WorkflowRevisionVerdict.NeedsKeeper>(propose(optional))
    }

    @Test
    fun aCreatureBackedRoleWithNoExecutorIsAcceptedWhenRolesAreSupplied() {
        val roleOnly = base.copy(tasks = base.tasks.map { if (it.id.value == "b") it.copy(executor = null) else it })
        val hash = WorkflowRevisionGate.hashOf(base)
        val verdict = WorkflowRevisionGate.check(base, WorkflowRevisionProposal(hash, roleOnly, "why", "queen"), listOf(engineerRole))
        assertEquals(WorkflowRevisionVerdict.Accept, verdict)
    }

    @Test
    fun anAmendmentThatDropsAnApprovalIsRejectedAndOneThatAddsAToolIsNotAcceptedSilently() {
        val noApproval = base.tasks.map { if (it.id.value == "a") it.copy(approvalPolicy = ApprovalPolicy.None) else it }
        assertIs<WorkflowRevisionVerdict.Reject>(WorkflowRevisionGate.checkAmendment(base, noApproval, listOf(engineerRole), "t"))
        val withTool = base.tasks + qTask("c").copy(contract = contract(listOf("web")))
        assertIs<WorkflowRevisionVerdict.NeedsKeeper>(WorkflowRevisionGate.checkAmendment(base, withTool, listOf(engineerRole), "t"))
        assertEquals(WorkflowRevisionVerdict.Accept, WorkflowRevisionGate.checkAmendment(base, base.tasks + qTask("d"), listOf(engineerRole), "t"))
    }
}
