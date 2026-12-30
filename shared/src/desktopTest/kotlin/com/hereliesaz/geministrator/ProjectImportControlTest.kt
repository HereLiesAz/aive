package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.persistence.ProjectFileChoice
import com.hereliesaz.geministrator.persistence.ProjectFileHive
import com.hereliesaz.geministrator.persistence.ProjectFilePreview
import com.hereliesaz.geministrator.persistence.SettingsWorkflowPersistence
import com.hereliesaz.geministrator.workflow.BundleTrust
import com.hereliesaz.geministrator.workflow.WorkflowRunFactory
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Settings, Setup file, **Import a neighborhood**: what is read, what the keeper may choose, and what then comes in. */
@OptIn(ExperimentalTestApi::class)
class ProjectImportControlTest {
    private class Files(private val content: String?) : ProjectFileService {
        override suspend fun detected(): List<ProjectFileDescriptor> = emptyList()
        override suspend fun saveDefault(fileName: String, content: String): ProjectFileDescriptor = error("not used")
        override suspend fun saveAs(fileName: String, content: String): ProjectFileDescriptor? = error("not used")
        override suspend fun read(descriptor: ProjectFileDescriptor): ProjectFileReadResult? = error("not used")
        override suspend fun chooseAndRead(): ProjectFileReadResult? =
            content?.let { ProjectFileReadResult(ProjectFileDescriptor("f", "Old.ive", "test"), it) }
    }

    private val project = Project(id = ProjectId("p"), name = "Old", createdAtEpochMillis = 1L, updatedAtEpochMillis = 2L)
    private val used = BuiltInRoles.ImplementationEngineer.copy(id = RoleDefinitionId("used-role"))
    private val spare = BuiltInRoles.ImplementationEngineer.copy(id = RoleDefinitionId("spare-role"))

    private fun hive(id: String, objective: String = "o") = WorkflowDefinition(
        id = WorkflowDefinitionId(id), name = id,
        tasks = listOf(TaskDefinition(id = TaskDefinitionId("t"), name = "T", objective = objective, roleId = used.id)),
    )

    private fun runOf(hive: WorkflowDefinition, id: String) = WorkflowRunFactory.create(
        definition = hive, workflowRunId = WorkflowRunId(id), projectId = project.id, objective = "o", nowEpochMillis = 3L,
        taskRunIdFactory = { TaskRunId("$id-t") },
    )

    private suspend fun file(): String {
        val source = SettingsWorkflowPersistence(MapSettings())
        source.projects.put(project)
        for (name in listOf("one", "two")) {
            source.definitions.put(hive(name))
            source.runs.put(runOf(hive(name), "run-$name"))
        }
        source.roles.put(used)
        source.roles.put(spare)
        return source.exportProjectFile(project.id, savedAtEpochMillis = 4L)
    }

    @Test
    fun onlyTheChosenHiveItsRunsAndItsRolesComeIn(): Unit = runBlocking {
        val here = SettingsWorkflowPersistence(MapSettings())
        here.importProjectFile(file(), ProjectFileChoice(setOf("one"), pastRuns = true, everyRole = false))
        assertNotNull(here.definitions.get(WorkflowDefinitionId("one")))
        assertNull(here.definitions.get(WorkflowDefinitionId("two")))
        assertNotNull(here.runs.get(WorkflowRunId("run-one")))
        assertNull(here.runs.get(WorkflowRunId("run-two")))
        assertEquals(false, here.roles.get(used.id)?.enabled)
        assertNull(here.roles.get(spare.id))
    }

    @Test
    fun hivesCanComeInWithoutTheirPastRuns(): Unit = runBlocking {
        val here = SettingsWorkflowPersistence(MapSettings())
        here.importProjectFile(file(), ProjectFileChoice(setOf("one", "two"), pastRuns = false, everyRole = true))
        assertEquals(2, here.definitions.all().size)
        assertEquals(emptyList(), here.runs.byProject(project.id))
        assertNotNull(here.roles.get(spare.id))
    }

    @Test
    fun whatIsHereStaysAndAnAlteredHiveComesInBesideIt(): Unit = runBlocking {
        val here = SettingsWorkflowPersistence(MapSettings())
        val mine = hive("one", objective = "mine")
        val going = runOf(hive("two"), "run-two")
        here.projects.put(project.copy(name = "Mine"))
        here.definitions.put(mine)
        here.runs.put(going)
        here.importProjectFile(file(), ProjectFileChoice(setOf("one", "two"), pastRuns = true, everyRole = true))
        assertEquals("Mine", here.projects.get(project.id)?.name)
        assertEquals(mine, here.definitions.get(mine.id))
        assertEquals(going, here.runs.get(going.id))
        // The altered hive came in beside yours, and its past swarm points at it.
        val ran = assertNotNull(here.runs.get(WorkflowRunId("run-one")))
        val copy = assertNotNull(here.definitions.get(ran.workflowDefinitionId))
        assertTrue(copy.id != mine.id)
        assertEquals("o", copy.tasks.single().objective)
    }

    @Test
    fun aFileThatCannotBeReadIsSaidAndNothingChosenIsSaid(): Unit = runBlocking {
        assertEquals("Nothing was chosen.", readProjectFile(Files(null)) { error("not read") }.message)
        val bad = readProjectFile(Files("{}")) { throw IllegalArgumentException("not one") }
        assertNull(bad.preview)
        assertEquals("Old.ive is not a neighborhood file this version can read.", bad.message)
    }

    @Test
    fun theSwitchesMakeTheChoice() = runComposeUiTest {
        var chosen: ProjectFileChoice? = null
        val preview = ProjectFilePreview("", "Old", listOf(ProjectFileHive("one", "One", 1, false), ProjectFileHive("two", "Two", 0, true)), newRoles = 1, trust = BundleTrust.ThisDevice)
        setContent { Column { ProjectFileParts(preview, busy = false, onCancel = {}) { chosen = it } } }
        onNodeWithTag("project-hive-two").performClick()
        onNodeWithTag("project-roles").performClick()
        onNodeWithTag("project-import-go").performClick()
        assertEquals(ProjectFileChoice(setOf("one"), pastRuns = true, everyRole = false), chosen)
        onNodeWithTag("project-hive-one").performClick()
        onNodeWithTag("project-import-go").assertIsNotEnabled()
    }

    @Test
    fun aFileChangedAfterItWasSignedSaysSo() = runComposeUiTest {
        val preview = ProjectFilePreview("", "Old", emptyList(), newRoles = 0, trust = BundleTrust.Altered)
        setContent { Column { ProjectFileParts(preview, busy = false, onCancel = {}) {} } }
        onNodeWithText("Old was changed after it was signed", substring = true).assertExists()
    }
}
