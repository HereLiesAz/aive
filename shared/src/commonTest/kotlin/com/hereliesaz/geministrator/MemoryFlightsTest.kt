package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.TaskDefinitionId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The clerks: spores float by their creature, a tardigrade carries them to the network, and a finished run shows it at rest. */
class MemoryFlightsTest {
    private val home = SpatialPoint(4f, 0f, 1f)
    private val creatures = mapOf("a" to home)
    private val placed = mapOf("s1" to SpatialPoint(0f, 6f, 0f), "s2" to SpatialPoint(1f, 6f, 1f), "s3" to SpatialPoint(-1f, 6.5f, 0f))
    private val burst = CompletionBurst(TaskDefinitionId("a"), 10_000L, setOf("s1", "s2", "s3"))
    private fun at(dt: Long) = memoryFlights(10_000L + dt, listOf(burst), creatures, placed)

    @Test
    fun nothingIsInFlightBeforeTheBurstOrOnceTheClerkHasDone() {
        assertTrue(at(-1).isAtRest)
        assertTrue(at(SPORE_RELEASE_MILLIS + SPORE_CARRY_MILLIS + CLERK_TEND_MILLIS).isAtRest)
        assertTrue(memoryFlights(10_500L, emptyList(), creatures, placed).isAtRest)
        // A task with no spores, or one the scene does not hold, has no clerk.
        assertTrue(memoryFlights(10_500L, listOf(burst.copy(spores = emptySet())), creatures, placed).isAtRest)
        assertTrue(memoryFlights(10_500L, listOf(burst), emptyMap(), placed).isAtRest)
        assertTrue(memoryFlights(10_500L, listOf(burst), creatures, emptyMap()).isAtRest)
    }

    @Test
    fun theReleasedSporesFloatBesideTheirCreatureWhileTheClerkComes() {
        val early = at(100)
        assertEquals(setOf("s1", "s2", "s3"), early.spores.keys)
        early.spores.values.forEach { assertTrue((it - home).length() < 1.4f, "beside its creature: $it") }
        assertEquals(1, early.clerks.size)
        assertEquals("clerk:a", early.clerks.single().id)
        // The clerk starts at the network and is at the creature when the release ends.
        val network = SpatialPoint(0f, 6f + .5f / 3f, 1f / 3f - 1f / 3f)
        assertTrue((early.clerks.single().position - network).length() < 3f)
        val arrived = at(SPORE_RELEASE_MILLIS - 1).clerks.single().position
        assertTrue((arrived - (home + SpatialPoint(.9f, .5f, 0f))).length() < .05f, "at the creature: $arrived")
    }

    @Test
    fun theClerkCarriesThemAlongTheRoadAndTheySettleInTheirPlaces() {
        val carrying = at(SPORE_RELEASE_MILLIS + SPORE_CARRY_MILLIS / 2)
        val clerk = carrying.clerks.single().position
        // Neither at the creature nor at the network: on the road, the spores trailing it.
        assertTrue((clerk - home).length() > 2f && (clerk - placed.getValue("s1")).length() > 2f)
        carrying.spores.values.forEach { assertTrue((it - clerk).length() < 4f, "trailing the clerk: $it") }
        // Settled: every spore is at rest in the network (none named), the clerk tending.
        val tending = at(SPORE_RELEASE_MILLIS + SPORE_CARRY_MILLIS + 1)
        assertTrue(tending.spores.isEmpty())
        assertEquals(1, tending.clerks.size)
        // Just before it settles, each spore has eased almost onto its own place.
        val nearly = at(SPORE_RELEASE_MILLIS + SPORE_CARRY_MILLIS - 5).spores
        placed.forEach { (id, rest) -> assertTrue((nearly.getValue(id) - rest).length() < .3f, "$id nearly in place") }
    }

    @Test
    fun theWorldIsRebuiltPerStepAndOnlyWhileAClerkIsAtWork() {
        assertEquals(10_000L, flightClock(10_499L))
        assertEquals(10_500L, flightClock(10_500L))
        assertEquals(-500L, flightClock(-1L))
        assertTrue(flightsActive(10_000L, listOf(burst)))
        assertFalse(flightsActive(9_999L, listOf(burst)))
        assertFalse(flightsActive(10_000L + SPORE_RELEASE_MILLIS + SPORE_CARRY_MILLIS + CLERK_TEND_MILLIS, listOf(burst)))
        assertFalse(flightsActive(10_100L, listOf(burst.copy(spores = emptySet()))))
    }

    @Test
    fun theFrameCarriesTheFlightAndAtRestIsExactlyTheStaticFrame() {
        val queen = SpatialCreature("queen", "Queen", null, SpatialPoint.Origin, 1, com.hereliesaz.conveyance.h2g2.H2g2WorkflowState.Pending, SpatialForm.Nucleus)
        val spore = SpatialSpore("s1", com.hereliesaz.geministrator.memory.WebGroup.Source, "Episode", 1f, placed.getValue("s1"))
        val scene = SpatialHiveScene("run", "wf", queen, emptyList(), emptyList(), SpatialMemoryProjection(listOf(spore), emptyList()))
        val journal = SpatialTissueJournal("run")
        val rest = scene.renderFrame(journal)
        assertEquals(rest, scene.renderFrame(journal, MemoryFlights()))
        assertTrue(rest.bodies.none { it.form == TARDIGRADE_FORM })
        val flying = scene.renderFrame(journal, MemoryFlights(mapOf("s1" to home), listOf(ClerkFlight("clerk:a", home, 9))))
        assertEquals(home, flying.spores.single().position)
        assertEquals(TARDIGRADE_FORM, flying.clerks.single { it.id == "clerk:a" }.form)
        assertTrue(flying.bodies.none { it.form == TARDIGRADE_FORM }) // kept apart from the world's bodies
        // The clerk is real geometry: finite, with a body and legs; and the world's mesh does not change when a clerk moves.
        val mesh = SpatialRenderFrame(emptyList(), emptyList(), emptyList(), flying.clerks).triangles()
        assertTrue(mesh.isNotEmpty() && mesh.all(Float::isFinite))
        assertTrue(flying.staticTriangles().contentEquals(flying.withoutClerks().staticTriangles()))
        val moved = scene.renderFrame(journal, MemoryFlights(mapOf("s1" to home), listOf(ClerkFlight("clerk:a", home + SpatialPoint(1f, 0f, 0f), 9))))
        assertTrue(flying.staticTriangles().contentEquals(moved.staticTriangles()), "a moving clerk leaves the world's mesh alone")
        assertEquals(flying.staticTriangles().size + flying.clerkTriangles().size, flying.triangles().size)
    }

    private fun strand(id: String, vararg at: SpatialPoint) = SpatialAssociation(id, "a", "b", "Mentions", 1f, at.toList())

    @Test
    fun clerksNotCollectingWalkTheNetworkSlowlyUpAndDown() {
        val strands = listOf(strand("s-1", SpatialPoint(0f, 6f, 0f), SpatialPoint(0f, 6f, 8f)), strand("s-2", SpatialPoint(2f, 7f, 0f), SpatialPoint(2f, 7f, 8f)))
        // About one clerk for every ten spores, one to four, and none where there is no network to tend.
        assertEquals(1, patrollingClerks(0L, strands, 3, 0).size)
        assertEquals(3, patrollingClerks(0L, strands, 30, 0).size)
        assertEquals(MAX_CLERKS, patrollingClerks(0L, strands, 400, 0).size)
        assertEquals(emptyList(), patrollingClerks(0L, emptyList(), 30, 0))
        assertEquals(emptyList(), patrollingClerks(0L, strands, 0, 0))
        // The clerks that are busy collecting are not also patrolling.
        assertEquals(1, patrollingClerks(0L, strands, 30, 2).size)
        assertEquals(0, patrollingClerks(0L, strands, 30, 3).size)
        // Up and down: out along the strand and back again, each clerk on a strand of its own where there are several.
        val one = { t: Long -> patrollingClerks(t, strands, 3, 0).single().position }
        val out = one(PATROL_MILLIS)
        assertTrue(out.z > one(0L).z && out.z > one(2 * PATROL_MILLIS - 100L).z, "out and back: ${one(0L)} ${out} ${one(2 * PATROL_MILLIS - 100L)}")
        // Slowly: a strand of 8 units takes 45 seconds, so two seconds is about a third of a unit at most.
        assertTrue((one(10_000L) - one(12_000L)).length() < .4f)
        // Never all in step.
        val three = patrollingClerks(5_000L, strands, 30, 0).map { it.position }
        assertEquals(3, three.toSet().size)
        assertEquals(0L, patrolClock(1_999L))
        assertEquals(2_000L, patrolClock(2_001L))
    }

    @Test
    fun theWorldsMeshIsBuiltOnceAndTheClerksAreJoinedToIt() {
        val queen = SpatialCreature("queen", "Queen", null, SpatialPoint.Origin, 1, com.hereliesaz.conveyance.h2g2.H2g2WorkflowState.Pending, SpatialForm.Nucleus)
        val scene = SpatialHiveScene("run", "wf", queen, emptyList(), emptyList(), SpatialMemoryProjection(emptyList(), emptyList()))
        val journal = SpatialTissueJournal("run")
        val patrol = patrollingClerks(0L, listOf(strand("s", SpatialPoint(0f, 6f, 0f), SpatialPoint(0f, 6f, 8f))), 12, 0)
        val here = scene.renderFrame(journal, MemoryFlights(clerks = patrol))
        val later = scene.renderFrame(journal, MemoryFlights(clerks = patrollingClerks(20_000L, listOf(strand("s", SpatialPoint(0f, 6f, 0f), SpatialPoint(0f, 6f, 8f))), 12, 0)))
        assertTrue(here.clerks.isNotEmpty() && here.withoutClerks() == later.withoutClerks())
        assertTrue(here.staticTriangles().contentEquals(later.staticTriangles()))
        assertTrue(!here.clerkTriangles().contentEquals(later.clerkTriangles()), "the clerk has moved")
    }
}
