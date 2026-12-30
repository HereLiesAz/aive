package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.domain.ArtifactId
import com.hereliesaz.geministrator.domain.ArtifactKind
import com.hereliesaz.geministrator.domain.ArtifactRef
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.workflow.GENEALOGY_GOVERNANCE_SERVICE
import com.hereliesaz.geministrator.workflow.genealogyCarryForward
import com.hereliesaz.geministrator.workflow.improvement.ImprovementSource
import com.hereliesaz.geministrator.workflow.improvement.ProposalStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GenealogyFollowUpTest {
    private val definition = qDefinition(qTask("work"), qTask("check"))

    private fun run(shared: Int, status: WorkflowRunStatus = WorkflowRunStatus.Completed) = qRun(
        qTaskRun("work", TaskRunStatus.Completed),
        qTaskRun(
            "check", TaskRunStatus.Completed,
            artifacts = listOf(
                ArtifactRef(
                    id = ArtifactId("g"), kind = ArtifactKind.Verification, taskRunId = TaskRunId("r-check"), label = "report", textContent = "report",
                    metadata = mapOf("source" to GENEALOGY_GOVERNANCE_SERVICE, "comparedPairCount" to "3", "sharedPairCount" to "$shared"),
                    createdAtEpochMillis = 10,
                ),
            ),
        ),
        status = status,
    )

    @Test
    fun aStepWhoseAnswersSharedSourcesIsCarriedOnce() {
        val row = genealogyCarryForward(definition, run(2), emptyList(), 5L).single()
        assertEquals(ImprovementSource.Genealogy, row.source)
        assertEquals("check", row.target)
        assertTrue(row.evidence.startsWith("2 of 3 pairs"))
        // A row the keeper dismissed stays dismissed when a later run of the same hive finds the same.
        assertTrue(genealogyCarryForward(definition, run(2), listOf(row.copy(status = ProposalStatus.Dismissed)), 6L).isEmpty())
    }

    @Test
    fun separateAnswersAndRunsStillGoingLeaveNothing() {
        assertTrue(genealogyCarryForward(definition, run(0), emptyList(), 5L).isEmpty())
        assertTrue(genealogyCarryForward(definition, run(2, WorkflowRunStatus.Running), emptyList(), 5L).isEmpty())
    }
}
