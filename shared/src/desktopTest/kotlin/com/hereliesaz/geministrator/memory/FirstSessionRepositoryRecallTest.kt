package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.orchestration.MemoryQueryPlan
import com.hereliesaz.geministrator.orchestration.MemoryQuerySpec
import com.hereliesaz.geministrator.providers.AgentOrchestrationContext
import com.hereliesaz.geministrator.providers.AgentTaskRequest
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import com.hereliesaz.geministrator.orchestration.MemoryResolution as QueryResolution

/** A project's first session against a repository recalls by the repository before any provider session is bound. */
class FirstSessionRepositoryRecallTest {
    @Test
    fun theEntryRecallOfAProjectsFirstSessionAlreadyHasTheRepositoryLink(): Unit = runBlocking {
        val store = rustMemoryStore()
        MemoryConsolidationQueue(store).enqueueSession(
            MemorySessionEnvelope(
                "s-older",
                workflowRunId = "older",
                userPrompt = "Fix the keystore signing for the release build.",
                parts = listOf(
                    MemorySessionPart(MemorySourceKind.AgentNote, "Agent", "The keystore password moved to the CI secrets."),
                ),
                closedAtEpochMillis = 1L,
            ),
        )
        val controller = MemoryLayerController(
            banks = rustMemoryBanks(mapOf("older" to store)),
            settingsStore = MemoryLayerSettingsStore(MapSettings()),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined),
            nowEpochMillis = { 1_000L },
        )
        controller.registerWorkflow("older", "project-a", repositoryId = "local:/repo")
        controller.drain()
        controller.setDefaultAttentionLevel(1f)
        assertEquals(emptyList(), controller.lineage.heredityOf("fresh"))

        val request = AgentTaskRequest(
            TaskRunId("agent"), "Check the keystore signing", "", emptyList(),
            orchestrationContext = AgentOrchestrationContext(
                projectId = ProjectId("project-new"),
                workflowRunId = WorkflowRunId("fresh"),
                repositoryId = "local:/repo",
            ),
        )
        val plan = MemoryQueryPlan(
            listOf(MemoryQuerySpec("keystore", QueryResolution.GranularEvidence, "TEST")),
            enoughEvidence = false,
        )
        // Only the entry recall: no session is started, so nothing but the recall itself can have recorded the link.
        val recalled = controller.promptContextProvider.recallForNewSession(request, plan)

        assertEquals(listOf("older"), controller.lineage.heredityOf("fresh"))
        assertTrue(recalled.blockAddresses.flatten().isNotEmpty(), "${recalled.blocks}")
    }
}
