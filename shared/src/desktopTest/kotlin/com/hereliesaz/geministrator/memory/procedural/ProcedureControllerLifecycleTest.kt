package com.hereliesaz.geministrator.memory.procedural

import com.hereliesaz.geministrator.memory.rustMemoryStore
import com.hereliesaz.geministrator.memory.rustMemoryBanks
import com.hereliesaz.geministrator.memory.MemoryBanks
import com.hereliesaz.geministrator.memory.MemoryConsolidationQueue
import com.hereliesaz.geministrator.memory.MemoryEngineProvider
import com.hereliesaz.geministrator.memory.MemoryLayerController
import com.hereliesaz.geministrator.memory.MemoryLayerSettingsStore
import com.hereliesaz.geministrator.memory.MemoryLineage
import com.hereliesaz.geministrator.memory.MemorySessionEnvelope
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ProcedureControllerLifecycleTest {
    @Test
    fun controllerImportOnlyAddsAndNeverReplacesOrRemovesProcedures() = runBlocking<Unit> {
        val episodes = rustMemoryStore()
        val lineage = MemoryLineage()
        lineage.registerWorkflow("workflow", "project", atEpochMillis = 1L)
        val procedures = ProcedureBankCatalog(lineage)
        val source = MemoryConsolidationQueue(episodes).enqueueSession(
            MemorySessionEnvelope(
                sourceSessionId = "session",
                projectId = "project",
                workflowRunId = "workflow",
                userPrompt = "The tests passed",
                parts = emptyList(),
                closedAtEpochMillis = 10L,
            ),
        ).episodeId
        val controller = MemoryLayerController(
            banks = rustMemoryBanks(mapOf("workflow" to episodes)),
            settingsStore = MemoryLayerSettingsStore(MapSettings()),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined),
            lineage = lineage,
            procedureCatalog = procedures,
            nowEpochMillis = { 11L },
        )
        controller.selectBank("workflow")
        val artifact = ProcedureArtifact.fromSource("workflow", "test-only script")
        val def = ProcedureDefinition(
            ref = ProcedureReference("workflow", "check-build", 1),
            kind = ProcedureKind.Reflex,
            summary = "Check build result",
            contentDigest = artifact.digest,
            sourceEpisodeIds = setOf(source),
            parameters = emptyList(),
            steps = listOf(ProcedureStep("check", "TestRunner", "test", ProcedureSideEffect.ReadOnly)),
            createdAtEpochMillis = 11L,
        )
        assertTrue(procedures.own("workflow").commit(0, ProcedureMutation(
            definitionsToAdd = listOf(def),
            artifactsToAdd = listOf(artifact),
        )))
        val exported = controller.exportProceduresJson()
        // Importing what is already held adds it again beside it: the same file twice is held twice, nothing replaced.
        controller.importProceduresJson(exported)
        val afterOne = procedures.own("workflow").read().definitions
        assertEquals(2, afterOne.size)
        assertEquals(def, afterOne.first())
        controller.importProceduresJson(exported)
        val afterTwo = procedures.own("workflow").read()
        assertEquals(3, afterTwo.definitions.size)
        assertEquals(def, afterTwo.definitions.first())
        assertEquals(3, afterTwo.definitions.map { it.ref.name }.toSet().size)
        assertEquals(1, afterTwo.artifacts.size) // identical source bytes are one source

        // A procedure the bank gained since the export is not replaced away by importing the older file.
        val later = ProcedureArtifact.fromSource("workflow", "a later script")
        val laterDef = def.copy(ref = ProcedureReference("workflow", "check-lint", 1), summary = "Check lint", contentDigest = later.digest)
        assertTrue(procedures.own("workflow").commit(afterTwo.revision, ProcedureMutation(definitionsToAdd = listOf(laterDef), artifactsToAdd = listOf(later))))
        controller.importProceduresJson(exported)
        val names = procedures.own("workflow").read().definitions.map { it.ref.name }
        assertEquals(5, names.size)
        assertTrue("check-lint" in names && "check-build" in names)
        // The contextual episode it came from is held as well.
        assertEquals(source, episodes.read().episodes.single().id)
        assertFailsWith<IllegalArgumentException> { controller.importProceduresJson("not an archive") }
    }
}
