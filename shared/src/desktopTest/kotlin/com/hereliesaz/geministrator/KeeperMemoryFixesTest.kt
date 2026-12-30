package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.memory.MemoryEngineProvider
import com.hereliesaz.geministrator.memory.MemoryLayerController
import com.hereliesaz.geministrator.memory.MemoryLayerSettingsStore
import com.hereliesaz.geministrator.memory.rustMemoryBanks
import com.hereliesaz.geministrator.workflow.WorkflowRunFactory
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** What the keeper chooses or sends about memory, training and past hives is kept, shown and acted on. */
@OptIn(ExperimentalTestApi::class)
class KeeperMemoryFixesTest {
    private fun controller(settings: MapSettings = MapSettings()) = MemoryLayerController(
        banks = rustMemoryBanks(), settingsStore = MemoryLayerSettingsStore(settings),
        engineProvider = object : MemoryEngineProvider {},
        scope = CoroutineScope(Dispatchers.Unconfined), nowEpochMillis = { 1000L },
    )

    private val files = object : ProjectFileService {
        override suspend fun detected() = emptyList<ProjectFileDescriptor>()
        override suspend fun saveDefault(fileName: String, content: String) = ProjectFileDescriptor(fileName, fileName, "test")
        override suspend fun saveAs(fileName: String, content: String): ProjectFileDescriptor? = null
        override suspend fun read(descriptor: ProjectFileDescriptor): ProjectFileReadResult? = null
        override suspend fun chooseAndRead() = ProjectFileReadResult(ProjectFileDescriptor("a", "a.json", "test"), "{}")
    }

    @Test
    fun theAttentionChoiceIsKept() {
        val device = MapSettings()
        controller(device).setDefaultAttentionLevel(0.75f)
        assertEquals(0.75f, controller(device).settings.value.attentionLevel)
    }

    @Test
    fun aSentNoteIsHandedToBisociateOnce() {
        BisociateSeed.offer("the blue door")
        assertEquals("the blue door", BisociateSeed.take())
        assertNull(BisociateSeed.take())
    }

    @Test
    fun importingNamesTheSwarmItAddsTo() = runComposeUiTest {
        val layer = controller()
        runBlocking { layer.selectBank("wf-a") }
        setContent { LoadAzphaltFonts(); MemoryImportPanel(MemoryKeeperActions(layer, files, null)) }
        onNodeWithTag("memory-import-into-wf-a").assertIsSelected()
        onNodeWithTag("memory-import-choose").performClick()
        waitForIdle()
        onNodeWithText("This adds to wf-a", substring = true).assertExists()
    }

    @Test
    fun habitFormationIsSetBeforeAnySwarmHasRemembered() = runComposeUiTest {
        // In a column, as a frame has it: loose rows would stack and the click would land on the last.
        setContent { LoadAzphaltFonts(); Column { MemoryHabitsPanel(MemoryKeeperActions(controller(), null, null)) } }
        onNodeWithTag("memory-page-formation").performClick()
        onNodeWithTag("habit-formation-runs-more").assertExists()
    }

    @Test
    fun pastHivesAreSearchedBeyondTheNewestShown() {
        val definition = WorkflowDefinition(WorkflowDefinitionId("d"), "d", tasks = listOf(TaskDefinition(TaskDefinitionId("t"), "Step", "Do it", BuiltInRoles.ImplementationEngineer.id)))
        val runs = (0..20).map { index ->
            Project(ProjectId("p"), "Project", createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L) to WorkflowRunFactory.create(
                definition = definition, workflowRunId = WorkflowRunId("run-$index"), projectId = ProjectId("p"),
                objective = if (index == 20) "Paint the mural" else "Objective", nowEpochMillis = 0L, taskRunIdFactory = { TaskRunId("tr") },
            )
        }
        assertEquals(12, shownRuns(runs, "").size)
        assertEquals(listOf("run-20"), shownRuns(runs, "mural").map { it.second.id.value })
    }

    @Test
    fun trainingIsAnnouncedThoughTheDialogThatStartedItHasShut() = runBlocking {
        val app = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val started = CompletableDeferred<Boolean>()
        var said = 0
        val dialog = launch(Dispatchers.Unconfined) { trainAnnounced(app, { started.await() }) { said++ } }
        dialog.cancel()
        started.complete(true)
        assertEquals(1, said)
    }
}
