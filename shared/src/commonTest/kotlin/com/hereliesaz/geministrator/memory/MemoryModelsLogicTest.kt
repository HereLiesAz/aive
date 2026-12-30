package com.hereliesaz.geministrator.memory

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The rules behind the Memory place > Models and engines: the list, the offered engines, what an install does, and the policy bounds. */
class MemoryModelsLogicTest {
    private val embedder = MemoryMicroAgentRole.AssociationLinker

    @Test
    fun listShowsTheEmbedderFirst() {
        val rows = memoryModelRows(
            listOf(
                MemoryLocalModelStatus("small-task", "Small tasks", "small.tar.gz", installed = false),
                MemoryLocalModelStatus(embedder.name, embedder.name, "embedder.tar.gz", installed = false),
            ),
        )
        assertEquals(listOf(embedder.name, "small-task"), rows.map { it.id })
        assertTrue(rows.first().canInstall)
    }

    @Test
    fun statusMapsToState() {
        val rows = memoryModelRows(
            listOf(
                MemoryLocalModelStatus("a", "A", "a", installed = true),
                MemoryLocalModelStatus("b", "B", "b", installed = false, installing = true),
                MemoryLocalModelStatus("c", "C", "c", installed = false, error = "no network"),
            ),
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
    fun onlyTheEmbeddingStageIsOfferedALocalModel() {
        assertEquals(listOf(MemoryEngineKind.Programmatic, MemoryEngineKind.LocalModel), offeredEngines(embedder, hasLocalModels = true))
        assertEquals(listOf(MemoryEngineKind.Programmatic), offeredEngines(embedder, hasLocalModels = false))
        (MemoryMicroAgentRole.entries - embedder).forEach { role ->
            assertEquals(listOf(MemoryEngineKind.Programmatic, MemoryEngineKind.HostedModel), offeredEngines(role, hasLocalModels = true), role.name)
        }
    }

    @Test
    fun stageNoteSaysWhyAStageFellBack() {
        val role = MemoryMicroAgentRole.Sectioner
        val fell = MemoryEngineAssembly(emptyList(), mapOf(role to MemoryEngineKind.Programmatic), mapOf(role to "No hosted provider available"))
        assertEquals(StageNote.FellBack("No hosted provider available"), stageNote(role, MemoryEngineKind.HostedModel, fell, embedderInstalled = false))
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
        assertEquals(base.copy(maxPacketItems = 20), MemoryPolicyField.PacketItems.nudge(base, -1))
        assertEquals(0.75f, base.likenessThreshold)
        assertEquals(0.77f, MemoryPolicyField.Similarity.nudge(base, +1).likenessThreshold, 0.0001f)
    }

    @Test
    fun attentionChoiceIsTheNearestLevel() {
        assertEquals(MemoryAttentionChoice.Even, MemoryAttentionChoice.nearest(0.5f))
        assertEquals(MemoryAttentionChoice.Low, MemoryAttentionChoice.nearest(0.1f))
        assertEquals(MemoryAttentionChoice.High, MemoryAttentionChoice.nearest(0.9f))
    }
}
