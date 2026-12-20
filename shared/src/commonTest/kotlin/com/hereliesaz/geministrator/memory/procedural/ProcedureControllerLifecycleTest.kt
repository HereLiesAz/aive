package com.hereliesaz.geministrator.memory.procedural

import com.hereliesaz.geministrator.memory.InMemoryMemoryStore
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
        val episodes = InMemoryMemoryStore()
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
            banks = MemoryBanks.inMemory(mapOf("workflow" to episodes)),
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
        // Importing what is already held changes nothing: the same immutable version is the same record.
        controller.importProceduresJson(exported)
        assertEquals(listOf(def), procedures.own("workflow").read().definitions)
        assertEquals(1, procedures.own("workflow").read().artifacts.size)

        // A procedure the bank gained since the export is not replaced away by importing the older file.
        val later = ProcedureArtifact.fromSource("workflow", "a later script")
        val laterDef = def.copy(ref = ProcedureReference("workflow", "check-lint", 1), summary = "Check lint", contentDigest = later.digest)
        assertTrue(procedures.own("workflow").commit(1, ProcedureMutation(definitionsToAdd = listOf(laterDef), artifactsToAdd = listOf(later))))
        controller.importProceduresJson(exported)
        assertEquals(setOf(def.ref, laterDef.ref), procedures.own("workflow").read().definitions.map { it.ref }.toSet())

        // A file with a procedure the bank does not hold adds it beside the others.
        val third = ProcedureArtifact.fromSource("workflow", "a third script")
        val thirdDef = def.copy(ref = ProcedureReference("workflow", "check-docs", 1), summary = "Check docs", contentDigest = third.digest)
        controller.importProceduresJson(
            ProcedureArchives.export("workflow", ProcedureSnapshot(definitions = listOf(thirdDef), artifacts = listOf(third))),
        )
        assertEquals(setOf(def.ref, laterDef.ref, thirdDef.ref), procedures.own("workflow").read().definitions.map { it.ref }.toSet())
        assertEquals(3, procedures.own("workflow").read().artifacts.size)
        // The contextual episode it came from is held as well.
        assertEquals(source, episodes.read().episodes.single().id)
        assertFailsWith<IllegalArgumentException> { controller.importProceduresJson("not an archive") }
    }
}
