package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The peripheral biosphere is deterministic, bounded and light. */
class SpatialSubstrateTest {
    private val none = emptyList<SpatialPoint>()

    @Test
    fun theSameSeedMakesTheSameCellsAndOtherSeedsMakeOthers() {
        assertTrue(substrateLayout(none, 7) == substrateLayout(none, 7))
        assertTrue(substrateLayout(none, 7) != substrateLayout(none, 8))
        assertTrue(substrateLayout(none).size in 40..68, "${substrateLayout(none).size} cells")
    }

    @Test
    fun noCellTouchesSomethingReal() {
        val real = listOf(SpatialPoint(3f, 1f, 2f), SpatialPoint(-4f, 0f, 1f))
        for (cell in substrateLayout(real, 3)) real.forEach { assertTrue((it - cell.position).length() >= 1.05f + cell.size) }
    }

    @Test
    fun theBiosphereIsAFewHundredThousandVerticesAtMost() {
        val frame = SpatialRenderFrame(emptyList(), emptyList(), emptyList(), substrateSeed = 123)
        val floats = frame.staticTriangles()
        val vertices = floats.size / SPATIAL_VERTEX_FLOATS
        println("SUBSTRATE verts=$vertices")
        assertTrue(floats.all(Float::isFinite))
        assertTrue(vertices in 1..600_000, "$vertices vertices")
    }
}

/** However long the memory is, the world draws a bounded part of it. */
class SpatialMemoryCapTest {
    @Test
    fun aVeryLongMemoryIsDrawnAsItsStrongestPart() {
        val spores = (0 until 5_000).map { SpatialSpore("s$it", com.hereliesaz.geministrator.memory.WebGroup.Source, "Episode", it / 5_000f, SpatialPoint(it.toFloat(), 0f, 0f)) }
        val links = (0 until 9_000).map { SpatialAssociation("a$it", "s${it % 5_000}", "s${(it * 7) % 5_000}", "Mentions", (it % 100) / 100f, listOf(SpatialPoint.Origin, SpatialPoint(1f, 0f, 0f))) }
        val queen = SpatialCreature("queen", "Queen", null, SpatialPoint.Origin, 1, com.hereliesaz.conveyance.h2g2.H2g2WorkflowState.Pending, SpatialForm.Nucleus)
        val scene = SpatialHiveScene("run", "wf", queen, emptyList(), emptyList(), SpatialMemoryProjection(spores, links))
        val frame = scene.renderFrame(SpatialTissueJournal("run"))
        assertTrue(frame.spores.size == SPATIAL_MAX_SPORES)
        assertTrue(frame.cords.count { it.kind == "Memory" } <= SPATIAL_MAX_ASSOCIATIONS)
        assertTrue(frame.spores.all { it.id.removePrefix("s").toInt() >= 5_000 - SPATIAL_MAX_SPORES }, "the strongest are the ones kept")
    }

    @Test fun translucentGeometryIsKeptLastAndFinite() {
        // A creature has no translucent geometry of its own (the queen's rays are added light, so she is not the body to test with).
        val body = SpatialRenderBody("a", SpatialPoint.Origin, 3, "Creature", "Working", 0f, 1f)
        val spore = SpatialRenderBody("s", SpatialPoint(2f, 0f, 0f), 5, "Spore", "Working", 0f, .2f)
        val mesh = SpatialRenderFrame(listOf(body), listOf(spore), emptyList(), substrateSeed = 7).staticMesh()
        assertTrue(mesh.glassFloats > 0 && mesh.glassFloats % SPATIAL_VERTEX_FLOATS == 0 && mesh.glassFloats < mesh.vertices.size)
        assertTrue(mesh.vertices.all { it.isFinite() })
        // No spore is drawn; the memory's strands are glass, even with no biosphere.
        val strand = SpatialRenderCord(listOf(SpatialPoint.Origin, SpatialPoint(2f, 1f, 0f)), .03f, "Memory")
        val web = SpatialRenderFrame(listOf(body), listOf(spore), listOf(strand)).staticMesh()
        assertTrue(web.glassFloats > 0 && web.vertices.all { it.isFinite() })
        val bare = SpatialRenderFrame(listOf(body), listOf(spore), emptyList()).staticMesh()
        assertEquals(0, bare.glassFloats)
    }
}
