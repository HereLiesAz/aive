package com.hereliesaz.geministrator

import com.hereliesaz.conveyance.h2g2.H2g2TerrariumRelationshipKind
import com.hereliesaz.conveyance.h2g2.H2g2WorkflowState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What the old hive showed on a creature or a tether is still shown, as a form in the world. */
class SpatialMarksTest {
    private fun tissue(
        echo: Map<String, EchoState> = emptyMap(), held: Set<String> = emptySet(), surface: Set<String> = emptySet(), failed: Set<String> = emptySet(),
        knots: Map<Pair<String, String>, TerrariumKnot> = emptyMap(),
    ) = TissueScene(emptyList(), emptyMap(), null, knots = knots, atSurface = surface, echo = echo, held = held, failed = failed)

    @Test
    fun theTissuesRecordsBecomeMarks() {
        val t = tissue(
            echo = mapOf("a" to EchoState.Insane, "b" to EchoState.Fevered, "c" to EchoState.SelfAbsorbed, "d" to EchoState.Grounded),
            held = setOf("a", "d"), surface = setOf("b"), failed = setOf("e"),
        )
        assertEquals(listOf(SPATIAL_MARK_INSANE, SPATIAL_MARK_HELD), spatialMarks(t, "a"))
        assertEquals(listOf(SPATIAL_MARK_FEVERED, SPATIAL_MARK_SURFACE), spatialMarks(t, "b"))
        // Echo's two quiet states draw nothing, as before; a creature the tissue says nothing about wears nothing.
        assertEquals(emptyList(), spatialMarks(t, "c"))
        assertEquals(listOf(SPATIAL_MARK_HELD), spatialMarks(t, "d"))
        assertEquals(listOf(SPATIAL_MARK_FAILED), spatialMarks(t, "e"))
        assertEquals(emptyList(), spatialMarks(t, "none"))
    }

    private fun scene(creatures: List<SpatialCreature>, links: List<SpatialConnection> = emptyList()): SpatialHiveScene {
        val queen = SpatialCreature("queen", "Queen", null, SpatialPoint.Origin, 1, H2g2WorkflowState.Pending, SpatialForm.Nucleus)
        return SpatialHiveScene("run", "wf", queen, creatures, links, SpatialMemoryProjection(emptyList(), emptyList()))
    }

    private fun creature(id: String, at: SpatialPoint, marks: List<String> = emptyList()) =
        SpatialCreature(id, id, null, at, 7, H2g2WorkflowState.Pending, SpatialForm.Creature, marks = marks)

    @Test
    fun theFrameCarriesTheMarksAndDrawsTheRingsAsRealGeometry() {
        val plain = creature("a", SpatialPoint(3f, 0f, 0f))
        val marked = creature("a", SpatialPoint(3f, 0f, 0f), listOf(SPATIAL_MARK_HELD, SPATIAL_MARK_FEVERED))
        val frame = scene(listOf(marked)).renderFrame(SpatialTissueJournal("run"))
        assertEquals(listOf(SPATIAL_MARK_HELD, SPATIAL_MARK_FEVERED), frame.bodies.single { it.id == "a" }.marks)
        val withMarks = SpatialRenderFrame(listOf(frame.bodies.single { it.id == "a" }), emptyList(), emptyList()).triangles()
        val without = SpatialRenderFrame(listOf(scene(listOf(plain)).renderFrame(SpatialTissueJournal("run")).bodies.single { it.id == "a" }), emptyList(), emptyList()).triangles()
        assertTrue(withMarks.size > without.size && withMarks.all(Float::isFinite), "rings add finite geometry")
    }

    @Test
    fun aCreatureWhoseWorkFailedDoesNotLookLikeAHealthyOne() {
        fun drawn(marks: List<String>): FloatArray {
            val body = scene(listOf(creature("a", SpatialPoint(3f, 0f, 0f), marks))).renderFrame(SpatialTissueJournal("run")).bodies.single { it.id == "a" }
            return SpatialRenderFrame(listOf(body), emptyList(), emptyList()).triangles()
        }
        assertTrue(drawn(listOf(SPATIAL_MARK_FAILED)).size > drawn(emptyList()).size)
    }

    @Test
    fun aTetherThatWaitsForSomethingOtherThanSuccessIsDashed() {
        fun kinds(knot: String?) = scene(
            listOf(creature("a", SpatialPoint(3f, 0f, 0f))),
            listOf(SpatialConnection("queen", "a", H2g2TerrariumRelationshipKind.Transfer, false, knot)),
        ).renderFrame(SpatialTissueJournal("run")).cords.filter { it.kind != "Memory" }.map { it.kind }
        assertEquals(listOf("Dependency"), kinds(null))
        assertEquals(listOf("ConditionalFailure"), kinds(TerrariumKnot.OnFailure.name))
        assertEquals(listOf("ConditionalAny"), kinds(TerrariumKnot.OnAnyOutcome.name))
        // The dashed strand is geometry too, and dashes leave gaps: fewer triangles than the whole strand.
        val dashed = SpatialRenderFrame(emptyList(), emptyList(), listOf(SpatialRenderCord(spatialHyphaPoints("x", SpatialPoint.Origin, SpatialPoint(4f, 0f, 0f)), .027f, "ConditionalFailure"))).triangles()
        val whole = SpatialRenderFrame(emptyList(), emptyList(), listOf(SpatialRenderCord(spatialHyphaPoints("x", SpatialPoint.Origin, SpatialPoint(4f, 0f, 0f)), .027f, "Dependency"))).triangles()
        assertTrue(dashed.isNotEmpty() && dashed.all(Float::isFinite) && dashed.size != whole.size)
    }
}
