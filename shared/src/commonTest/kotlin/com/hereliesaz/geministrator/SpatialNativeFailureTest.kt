package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.memory.WebGroup
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** A native core that will not load must reach the keeper as a named notice, not as a crash while the world is composed. */
class SpatialNativeFailureTest {
    private val queen = SpatialCreature("queen", "Queen", null, SpatialPoint.Origin, 1, com.hereliesaz.conveyance.h2g2.H2g2WorkflowState.Pending, SpatialForm.Nucleus)
    private val spore = SpatialSpore("memory-one", WebGroup.Phrase, "Phrase", 1f, SpatialPoint(1f, -2f, 0f))
    private val world = SpatialHiveScene("run", "workflow", queen, emptyList(), emptyList(), SpatialMemoryProjection(listOf(spore), emptyList()))
    private val missing: (SpatialHiveScene, List<SpatialTissueBranch>, Pair<String, String>?, SpatialPoint?) -> SpatialFrameParts =
        { _, _, _, _ -> throw NativeCoreUnavailable("the library 'aive_ffi' did not load (no such file)") }

    @Test
    fun buildingTheFrameReportsTheNamedFailureInsteadOfThrowing() {
        val result = world.renderFrameOrNativeFailure(SpatialTissueJournal("run"), parts = missing)

        val failure = result.exceptionOrNull()
        assertTrue(failure is NativeCoreUnavailable)
        // The words the error classifier reads as the native-core kind, so the keeper gets the plain message.
        assertEquals(ErrorKind.NativeCore, classifyError(failure.message.orEmpty()))
    }

    @Test
    fun theFrameIsNeverBuiltAnotherWayWhenTheNativeCoreIsMissing() {
        assertFailsWith<NativeCoreUnavailable> { world.renderFrame(SpatialTissueJournal("run"), parts = missing) }
    }

    @Test
    fun otherFailuresStillThrow() {
        val broken: (SpatialHiveScene, List<SpatialTissueBranch>, Pair<String, String>?, SpatialPoint?) -> SpatialFrameParts = { _, _, _, _ -> error("bug") }
        assertFailsWith<IllegalStateException> { world.renderFrameOrNativeFailure(SpatialTissueJournal("run"), parts = broken) }
    }

    @Test
    fun aWorkingSelectionBuildsTheFrame() {
        val result = world.renderFrameOrNativeFailure(SpatialTissueJournal("run"))

        assertEquals(listOf("memory-one"), result.getOrThrow().spores.map { it.id })
    }

    @Test
    fun theFramesLightReportsTheNamedFailureInsteadOfThrowing() {
        val frame = SpatialRenderFrame(listOf(SpatialRenderBody("queen", SpatialPoint.Origin, 1, "Nucleus", "Running", 0f, .42f)), emptyList(), emptyList())
        val missingLights: (Long, SpatialHiveScene, SpatialRenderFrame, List<SporeUse>, List<TransferPulse>, Map<String, Float>, Map<String, Float>,
            List<CompletionBurst>, Map<String, Float>) -> List<SpatialLight> =
            { _, _, _, _, _, _, _, _, _ -> throw NativeCoreUnavailable("the library 'aive_ffi' did not load (no such file)") }

        val result = spatialLightsOrNativeFailure(0L, world, frame, emptyList(), emptyList(), emptyMap(), emptyMap(), lights = missingLights)

        val failure = result.exceptionOrNull()
        assertTrue(failure is NativeCoreUnavailable)
        assertEquals(ErrorKind.NativeCore, classifyError(failure.message.orEmpty()))
    }

    @Test
    fun otherFailuresOfTheLightStillThrow() {
        val frame = SpatialRenderFrame(emptyList(), emptyList(), emptyList())
        val broken: (Long, SpatialHiveScene, SpatialRenderFrame, List<SporeUse>, List<TransferPulse>, Map<String, Float>, Map<String, Float>,
            List<CompletionBurst>, Map<String, Float>) -> List<SpatialLight> = { _, _, _, _, _, _, _, _, _ -> error("bug") }
        assertFailsWith<IllegalStateException> {
            spatialLightsOrNativeFailure(0L, world, frame, emptyList(), emptyList(), emptyMap(), emptyMap(), lights = broken)
        }
    }
}
