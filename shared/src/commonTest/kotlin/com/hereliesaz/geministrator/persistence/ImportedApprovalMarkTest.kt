package com.hereliesaz.geministrator.persistence

import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.workflow.ApprovalGate
import com.hereliesaz.geministrator.workflow.ApprovalGateId
import com.hereliesaz.geministrator.workflow.ApprovalGateKind
import com.hereliesaz.geministrator.workflow.ApprovalGateStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ImportedApprovalMarkTest {
    private fun gate(id: String, status: ApprovalGateStatus, note: String? = null) = ApprovalGate(
        id = ApprovalGateId(id), workflowRunId = WorkflowRunId("r"), taskDefinitionId = TaskDefinitionId("t"),
        kind = ApprovalGateKind.PlanApproval, reason = "why", status = status, decisionNote = note, createdAtEpochMillis = 1L,
    )

    @Test
    fun anApprovalThatArrivesInAFileSaysItWasNotCheckedHereAndPendingOnesAreRejected() {
        val imported = PersistenceSnapshot(
            approvalGates = listOf(gate("a", ApprovalGateStatus.Approved, "looks fine"), gate("b", ApprovalGateStatus.Pending)),
        ).asUntrustedImport(importedAtEpochMillis = 5L)
        val approved = imported.approvalGates.first { it.id.value == "a" }
        assertEquals(ApprovalGateStatus.Approved, approved.status)
        assertTrue(approved.decisionNote!!.startsWith(IMPORTED_APPROVAL_NOTE) && approved.decisionNote!!.endsWith("looks fine"))
        assertEquals(ApprovalGateStatus.Rejected, imported.approvalGates.first { it.id.value == "b" }.status)
        // importing again does not stack the mark
        val again = imported.asUntrustedImport(importedAtEpochMillis = 6L).approvalGates.first { it.id.value == "a" }
        assertEquals(approved.decisionNote, again.decisionNote)
    }
}
