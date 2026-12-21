package com.hereliesaz.geministrator.memory

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The rules behind Settings > Memory > Models and engines: the list, the offered engines, what an install does, and the policy bounds. */
class MemoryModelsLogicTest {
    private val embedder = MemoryMicroAgentRole.AssociationLinker

    @Test
    fun listShowsTheEmbedderFirstAndEveryUnreleasedClerkAsNotReleased() {
        val rows = memoryModelRows(listOf(MemoryLocalModelStatus(embedder.name, embedder.name, "embedder.tar.gz", installed = false)), released = { false })
        assertEquals(embedder.name, rows.first().id)
        assertTrue(rows.first().canInstall)
        val unreleased = rows.drop(1)
        assertEquals(MemoryMicroAgentRole.entries.size - 1, unreleased.size)
        assertTrue(unreleased.all { it.state == MemoryModelState.NotReleased && !it.canInstall && !it.canRemove })
    }

    @Test
    fun theSummarySynthesizerOffersItsLocalModelAndTheOtherClerksDoNot() {
        assertEquals(
            MemoryEngineKind.entries,
            offeredEngines(MemoryMicroAgentRole.SummarySynthesizer, hasLocalModels = true, clerkReleased = MemoryClerkCatalog.released(MemoryMicroAgentRole.SummarySynthesizer) != null),
        )
        assertEquals(null, MemoryClerkCatalog.released(MemoryMicroAgentRole.Sectioner))
        val rows = memoryModelRows(emptyList())
        assertTrue(rows.none { it.id == MemoryMicroAgentRole.SummarySynthesizer.name })
        assertTrue(rows.any { it.id == MemoryMicroAgentRole.Sectioner.name && it.state == MemoryModelState.NotReleased })
    }

    @Test
    fun statusMapsToState() {
        val rows = memoryModelRows(
            listOf(
                MemoryLocalModelStatus("a", "A", "a", installed = true),
                MemoryLocalModelStatus("b", "B", "b", installed = false, installing = true),
                MemoryLocalModelStatus("c", "C", "c", installed = false, error = "no network"),
            ),
            released = { true },
        )
        assertEquals(listOf(MemoryModelState.Installed, MemoryModelState.Installing, MemoryModelState.NotInstalled), rows.map { it.state })
        assertTrue(rows[0].canRemove)
        assertEquals("no network", rows[2].error)
    }

    @Test
    fun installingTheEmbedderTurnsOnTheLocalEngineAndRemovingReturnsIt() {
        val on = MemoryLayerSettings().afterModelChange(embedder.name, installed = true)
        assertEquals(MemoryEngineKind.LocalModel, on.engineFor(embedder).kind)
        val off = on.afterModelChange(embedder.name, installed = false)
        assertEquals(MemoryEngineKind.Programmatic, off.engineFor(embedder).kind)
    }

    @Test
    fun aHostedChoiceIsNeverOverriddenAndOtherIdsChangeNothing() {
        val hosted = MemoryLayerSettings().withEngine(MemoryMicroAgentRole.Sectioner, MemoryStageEngine(MemoryEngineKind.HostedModel))
        assertEquals(hosted, hosted.afterModelChange(MemoryMicroAgentRole.Sectioner.name, installed = true))
        assertEquals(hosted, hosted.afterModelChange(MemoryMicroAgentRole.Sectioner.name, installed = false))
        assertEquals(hosted, hosted.afterModelChange("some-litert-model", installed = true))
    }

    @Test
    fun offeredEnginesFollowThePlatformAndTheRelease() {
        assertEquals(
            listOf(MemoryEngineKind.Programmatic, MemoryEngineKind.LocalModel),
            offeredEngines(embedder, hasLocalModels = true, clerkReleased = false),
        )
        assertEquals(listOf(MemoryEngineKind.Programmatic), offeredEngines(embedder, hasLocalModels = false, clerkReleased = false))
        assertEquals(
            listOf(MemoryEngineKind.Programmatic, MemoryEngineKind.HostedModel),
            offeredEngines(MemoryMicroAgentRole.Sectioner, hasLocalModels = true, clerkReleased = false),
        )
        assertEquals(MemoryEngineKind.entries, offeredEngines(MemoryMicroAgentRole.Sectioner, hasLocalModels = true, clerkReleased = true))
    }

    @Test
    fun stageNoteSaysWhyAStageFellBack() {
        val role = MemoryMicroAgentRole.Sectioner
        val fell = MemoryEngineAssembly(emptyList(), mapOf(role to MemoryEngineKind.Programmatic), mapOf(role to "No local model available"))
        assertEquals(StageNote.FellBack("No local model available"), stageNote(role, MemoryEngineKind.LocalModel, fell, embedderInstalled = false))
        val quiet = MemoryEngineAssembly(emptyList(), emptyMap(), emptyMap())
        assertNull(stageNote(role, MemoryEngineKind.Programmatic, quiet, embedderInstalled = false))
        assertEquals(StageNote.EmbedderMissing, stageNote(embedder, MemoryEngineKind.LocalModel, quiet, embedderInstalled = false))
        assertNull(stageNote(embedder, MemoryEngineKind.LocalModel, quiet, embedderInstalled = true))
    }

    @Test
    fun policyFieldsStayInsideTheirBoundsAndTheirOwnChecks() {
        MemoryPolicyField.entries.forEach { field ->
            var policy = MemoryConsolidationPolicy()
            repeat(200) { policy = field.nudge(policy, -1) }
            assertEquals(field.min, field.read(policy), 0.001f)
            assertFalse(field.canNudge(policy, -1))
            repeat(200) { policy = field.nudge(policy, +1) }
            assertEquals(field.max, field.read(policy), 0.001f)
            assertFalse(field.canNudge(policy, +1))
        }
    }

    @Test
    fun oneStepChangesOnlyItsField() {
        val base = MemoryConsolidationPolicy()
        assertEquals(base.copy(maxAttempts = 4), MemoryPolicyField.Attempts.nudge(base, +1))
        assertEquals(base.copy(condensationBatchSize = 2), MemoryPolicyField.BatchSize.nudge(base, -1))
        assertEquals(0.84f, MemoryPolicyField.SimilarityToCondense.nudge(base, +1).minimumSimilarityWeight, 0.0001f)
    }

    @Test
    fun attentionChoiceIsTheNearestLevel() {
        assertEquals(MemoryAttentionChoice.Even, MemoryAttentionChoice.nearest(0.5f))
        assertEquals(MemoryAttentionChoice.Low, MemoryAttentionChoice.nearest(0.1f))
        assertEquals(MemoryAttentionChoice.High, MemoryAttentionChoice.nearest(0.9f))
    }
}
