package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import kotlin.test.Test
import kotlin.test.assertTrue

/** The fork form is taller than a short window when a hive has many roles: its buttons must still be reachable. */
class TimelineForkCardTest {
    private fun presentation(): LiveWorkflowPresentation {
        val tasks = BuiltInRoles.all.take(6).mapIndexed { i, role ->
            TaskDefinition(id = TaskDefinitionId("t$i"), name = "Step $i", objective = "Look", roleId = role.id)
        }
        val definition = WorkflowDefinition(WorkflowDefinitionId("d"), "D", tasks = tasks)
        val run = WorkflowRun(
            id = WorkflowRunId("r"), projectId = ProjectId("p"), workflowDefinitionId = definition.id, objective = "o",
            status = WorkflowRunStatus.Running, taskRuns = emptyMap(), createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L,
        )
        return LiveWorkflowPresentation(Project(ProjectId("p"), "P", createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L), definition, run, BuiltInRoles.all)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun forkAndCancelCanBeScrolledToInAShortWindow() = runComposeUiTest {
        var cancelled = false
        setContent {
            LoadAzphaltFonts()
            Box(Modifier.size(width = 440.dp, height = 320.dp)) {
                TimelineForkCard(presentation(), 2L, onFork = {}, onCancel = { cancelled = true })
            }
        }
        onNodeWithTag("timeline-fork-go").performScrollTo().assertIsDisplayed()
        onNodeWithTag("timeline-fork-cancel").performScrollTo().assertIsDisplayed().performClick()
        waitForIdle()
        assertTrue(cancelled)
    }
}
