package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.TaskDefinitionId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The clerks have two animations, each a function of the clock: collecting a finished creature's spores, and walking the network. */
class MemoryFlightsTest {
    private val home = SpatialPoint(4f, 0f, 1f)
    private val creatures = mapOf("a" to home)
    private val placed = mapOf("s1" to SpatialPoint(0f, 6f, 0f), "s2" to SpatialPoint(1f, 6f, 1f), "s3" to SpatialPoint(-1f, 6.5f, 0f))
    private val burst = CompletionBurst(TaskDefinitionId("a"), 10_000L, setOf("s1", "s2", "s3"))
    private fun strand(id: String, vararg at: SpatialPoint) = SpatialAssociation(id, "a", "b", "Mentions", 1f, at.toList())
    private val strands = listOf(strand("s-1", SpatialPoint(0f, 6f, 0f), SpatialPoint(0f, 6f, 8f)), strand("s-2", SpatialPoint(2f, 7f, 0f), SpatialPoint(2f, 7f, 8f)))

    @Test
    fun aClerkGoesToTheFinishedCreatureAndBackWithItsSpores() {
        val plan = { dt: Long -> moverPlan(10_000L + dt, listOf(burst), creatures, placed, emptyList()) }
        val clerk = { dt: Long -> plan(dt).filterIsInstance<CollectingClerk>().single().positionAt(10_000L + dt) }
        val network = SpatialPoint(0f, 6f + .5f / 3f, 1f / 3f)
        assertTrue((clerk(0) - network).length() < .01f, "starts at the network")
        assertTrue((clerk(COLLECT_MILLIS / 2) - home).length() < .01f, "at the creature, halfway")
        assertTrue((clerk(COLLECT_MILLIS - 1) - network).length() < .01f, "back at the network")
        // Done: no clerk is collecting any more, and before the burst none is.
        assertEquals(ClerkState.Collecting, plan(0).filterIsInstance<CollectingClerk>().single().state)
        assertTrue(plan(COLLECT_MILLIS).none { it is CollectingClerk })
        assertTrue(plan(-1).none { it is CollectingClerk })
        // No spores, or no creature in the scene, or none in the network: nothing to collect.
        assertTrue(moverPlan(10_500L, listOf(burst.copy(spores = emptySet())), creatures, placed, emptyList()).isEmpty())
        assertTrue(moverPlan(10_500L, listOf(burst), emptyMap(), placed, emptyList()).isEmpty())
        assertTrue(moverPlan(10_500L, listOf(burst), creatures, emptyMap(), emptyList()).isEmpty())
    }

    @Test
    fun clerksNotCollectingWalkTheNetworkSlowlyUpAndDown() {
        val spores = { n: Int -> (1..n).associate { "s$it" to SpatialPoint(it.toFloat(), 6f, 0f) } }
        val patrols = { n: Int, busy: List<CompletionBurst> -> moverPlan(0L, busy, creatures, spores(n), strands).filterIsInstance<PatrollingClerk>() }
        // About one clerk for every ten spores, one to four, and none where there is no network to tend.
        assertEquals(1, patrols(3, emptyList()).size)
        assertEquals(3, patrols(30, emptyList()).size)
        assertEquals(MAX_CLERKS, patrols(400, emptyList()).size)
        assertTrue(moverPlan(0L, emptyList(), creatures, spores(30), emptyList()).isEmpty())
        assertTrue(moverPlan(0L, emptyList(), creatures, emptyMap(), strands).isEmpty())
        // The busy ones are not also patrolling.
        val busy = burst.copy(spores = setOf("s1"))
        assertEquals(2, moverPlan(10_500L, listOf(busy), creatures, spores(30), strands).filterIsInstance<PatrollingClerk>().size)
        // Up and down: out along the strand and back, slowly (a strand of 8 units takes 45 seconds).
        val one = patrols(3, emptyList()).single()
        assertTrue(one.positionAt(PATROL_MILLIS).z > one.positionAt(0L).z && one.positionAt(PATROL_MILLIS).z > one.positionAt(2 * PATROL_MILLIS - 100L).z)
        assertTrue((one.positionAt(10_000L) - one.positionAt(12_000L)).length() < .4f)
        // Never all in step.
        assertEquals(3, patrols(30, emptyList()).map { it.positionAt(5_000L) }.toSet().size)
    }

    @Test
    fun theWorldIsLeftAloneWhileTheClerksWalk() {
        val queen = SpatialCreature("queen", "Queen", null, SpatialPoint.Origin, 1, com.hereliesaz.conveyance.h2g2.H2g2WorkflowState.Pending, SpatialForm.Nucleus)
        val scene = SpatialHiveScene("run", "wf", queen, emptyList(), emptyList(), SpatialMemoryProjection(emptyList(), emptyList()))
        val journal = SpatialTissueJournal("run")
        val spores = (1..12).associate { "s$it" to SpatialPoint(it.toFloat(), 6f, 0f) }
        val at = { t: Long -> moverPlan(t, emptyList(), creatures, spores, strands) }
        // The plan is data: the same clerks are equal at any time, so the frame, and the world's mesh, are not rebuilt as time passes.
        assertEquals(at(0L), at(20_000L))
        val here = scene.renderFrame(journal, at(0L))
        assertEquals(1, here.movers.size)
        assertEquals(TARDIGRADE_FORM, here.movers.single().form)
        assertTrue(here.bodies.none { it.form == TARDIGRADE_FORM }, "kept apart from the world's bodies")
        assertEquals(scene.renderFrame(journal), here.withoutMovers())
        // The clerk is real geometry, built once at the origin, and the renderer moves it.
        val mesh = here.moverTriangles()
        assertTrue(mesh.vertices.isNotEmpty() && mesh.vertices.all(Float::isFinite))
        assertEquals(mesh.vertices.size / SPATIAL_VERTEX_FLOATS, mesh.counts.sum())
        assertTrue(here.staticTriangles().contentEquals(here.withoutMovers().staticTriangles()))
        assertEquals(here.staticTriangles().size + mesh.vertices.size, here.triangles().size)
    }
}

/** A change in which clerks there are rewrites only the buffer's tail; the world is sent again only when it changes. */
class SpatialMeshUploadTest {
    private val frame = SpatialRenderFrame(emptyList(), emptyList(), emptyList())
    private val world = SpatialWorldMesh.of(FloatArray(32) { it.toFloat() })

    @Test
    fun onlyTheMoversChangingIsATailWriteAndAnythingElseIsAFullUpload() {
        val first = SpatialMeshSnapshot(frame, world, FloatArray(16) { 1f }, intArrayOf(1))
        val changed = SpatialMeshSnapshot(frame, world, FloatArray(16) { 2f }, intArrayOf(1))
        assertTrue(moversOnlyChanged(first, changed), "the same world, other movers")
        assertFalse(moversOnlyChanged(null, first), "nothing uploaded yet")
        // A new world (even equal in content) is a different array: the world is sent again.
        assertFalse(moversOnlyChanged(first, SpatialMeshSnapshot(frame, SpatialWorldMesh.of(world.vertices.copyOf()), FloatArray(16), intArrayOf(1))))
        // Movers that no longer fit the room kept for them are a full upload, with a buffer sized for them.
        val many = SpatialMeshSnapshot(frame, world, FloatArray(MOVER_RESERVE_FLOATS + 16), intArrayOf(1))
        assertFalse(moversOnlyChanged(first, many))
        assertFalse(moversOnlyChanged(many, first))
    }
}
