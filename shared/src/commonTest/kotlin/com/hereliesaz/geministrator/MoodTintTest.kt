package com.hereliesaz.geministrator

import androidx.compose.ui.graphics.Color
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MoodTintTest {
    private fun step(status: TaskRunStatus, attempt: Int = 1) =
        TaskRun(id = TaskRunId("t"), taskDefinitionId = TaskDefinitionId("d"), status = status, attempt = attempt, assignedRoleId = null)

    private fun run(status: WorkflowRunStatus) = WorkflowRun(
        id = WorkflowRunId("r"), projectId = ProjectId("p"), workflowDefinitionId = WorkflowDefinitionId("w"), objective = "o",
        status = status, taskRuns = emptyMap(), createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L,
    )

    @Test fun aCreatureIsTintedOnlyWhenItNeedsKnowingAtOnce() {
        assertNull(creatureMood(step(TaskRunStatus.Running), null))
        assertNull(creatureMood(step(TaskRunStatus.Completed, attempt = 3), null))
        assertNull(creatureMood(step(TaskRunStatus.Cancelled, attempt = 3), null))
        assertEquals(Mood.Failing, creatureMood(step(TaskRunStatus.Failed, attempt = 2), null))
        assertEquals(Mood.Waiting, creatureMood(step(TaskRunStatus.AwaitingApproval), null))
        assertEquals(Mood.Strained, creatureMood(step(TaskRunStatus.Running, attempt = 2), null))
    }

    @Test fun theChatHasNoWashWithoutARunOrACount() {
        assertEquals(Color.Transparent, hiveEchoWash(null, emptyMap(), 1))
        assertEquals(Color.Transparent, hiveEchoWash(run(WorkflowRunStatus.Running), emptyMap(), null))
    }

    @Test fun noMoodIsNoWash() {
        assertEquals(Color.Transparent, moodWash(null))
    }
}
