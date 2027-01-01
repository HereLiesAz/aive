package com.hereliesaz.geministrator

import com.hereliesaz.conveyance.h2g2.H2g2WorkflowState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpatialVeinsTest {
    private fun creature(id: String, position: SpatialPoint, form: SpatialForm = SpatialForm.Creature) =
        SpatialCreature(id, id, null, position, 1, H2g2WorkflowState.Pending, form)

    private fun vein(providerId: String, flow: VeinFlow, vararg fed: String) =
        TissueCapillary(providerId, fed.toList(), flow, if (flow == VeinFlow.Feeding) fed.toList() else emptyList())

    private fun scene(vararg veins: TissueCapillary) = SpatialHiveScene(
        "run", "workflow",
        creature("queen", SpatialPoint.Origin, SpatialForm.Nucleus),
        listOf(
            creature(SPATIAL_ANTAGONIST_ID, SpatialPoint(-3f, 0f, 0f), SpatialForm.Antagonist),
            creature("a", SpatialPoint(3f, 0f, 0f)),
            creature("b", SpatialPoint(0f, 3f, 0f), SpatialForm.Egg),
        ),
        emptyList(), SpatialMemoryProjection(emptyList(), emptyList()), veins = veins.toList(),
    )

    /** A trunk from x = 20 to x = 2, and one limb from its end past the creature at (0, 3, 0). */
    private val tree = listOf(
        SpatialVessel(
            listOf(SpatialPoint(20f, 0f, 0f), SpatialPoint(10f, 0f, 0f), SpatialPoint(2f, 0f, 0f)), listOf(.04f, .035f, .03f),
            SpatialVesselPart.Trunk, "s",
        ),
        SpatialVessel(
            listOf(SpatialPoint(2f, 0f, 0f), SpatialPoint(0f, 3f, 0f), SpatialPoint(-2f, 5f, 0f)), listOf(.02f, .012f, .004f),
            SpatialVesselPart.Limb, "s", parent = 0, parentAt = 2,
        ),
    )

    @Test
    fun theTreesAreGrownFromTheCreaturesTheirSourcesFeedAndNotFromTheAntagonist() {
        val plan = assertNotNull(scene(vein("s", VeinFlow.Waiting, "a", "b")).veinPlan())
        assertEquals(listOf(SpatialPoint.Origin, SpatialPoint(3f, 0f, 0f), SpatialPoint(0f, 3f, 0f)), plan.bodies.map { it.position })
        assertEquals(listOf(1, 2), plan.sources.single().fed)
        assertNull(scene().veinPlan())
        assertNull(scene(vein("s", VeinFlow.Waiting, "gone")).veinPlan())
    }

    @Test
    fun aTreeKeepsItsShapeAsItsSourceStartsAndFinishes() {
        assertEquals(scene(vein("s", VeinFlow.Feeding, "a")).veinPlan(), scene(vein("s", VeinFlow.Finished, "a")).veinPlan())
        assertEquals(veinSlot("s"), veinSlot("s"))
        assertTrue(veinSlot(ProviderCatalog.ANTHROPIC_ID) != veinSlot(ProviderCatalog.GEMINI_ID))
    }

    @Test
    fun theTreesAreGrownAgainOnlyWhenWhatTheyGrowFromChanges() {
        var grown = 0
        val grower = SpatialVeinGrower { grown++; tree }
        val plan = assertNotNull(scene(vein("s", VeinFlow.Waiting, "a")).veinPlan())
        grower.vessels(plan)
        grower.vessels(plan.copy())
        assertEquals(1, grown)
        grower.vessels(assertNotNull(scene(vein("s", VeinFlow.Waiting, "a", "b")).veinPlan()))
        assertEquals(2, grown)
    }

    @Test
    fun onlyAFinishedSourcesVesselsAreDimmed() {
        assertTrue(tree.dimmedFor(listOf(vein("s", VeinFlow.Finished, "a"))).all { it.finished })
        assertTrue(tree.dimmedFor(listOf(vein("s", VeinFlow.Waiting, "a"))).none { it.finished })
        assertEquals(tree.map { it.points }, tree.dimmedFor(listOf(vein("s", VeinFlow.Finished, "a"))).map { it.points })
    }

    @Test
    fun aRouteRunsFromOutsideAlongTheTrunkAndLimbToTheCreature() {
        val route = veinRoute(tree, "s", SpatialPoint(0f, 3f, 0f))
        assertEquals(
            listOf(SpatialPoint(20f, 0f, 0f), SpatialPoint(10f, 0f, 0f), SpatialPoint(2f, 0f, 0f), SpatialPoint(0f, 3f, 0f)), route,
        )
        assertEquals(emptyList(), veinRoute(tree, "nobody", SpatialPoint.Origin))
        assertEquals(route.takeLast(3), routeTail(route, 5f))
    }

    @Test
    fun pulsesTravelOnlyWhileASourceFeedsRunningWork() {
        val positions = mapOf("b" to SpatialPoint(0f, 3f, 0f))
        assertEquals(emptyList(), veinPulseRoutes(tree, listOf(vein("s", VeinFlow.Waiting, "b")), positions))
        assertEquals(emptyList(), veinPulseRoutes(tree, listOf(vein("s", VeinFlow.Finished, "b")), positions))
        val routes = veinPulseRoutes(tree, listOf(vein("s", VeinFlow.Feeding, "b")), positions)
        assertEquals(1, routes.size)
        val pulses = veinPulseLights(1_000L, routes, reduced = false)
        assertEquals(3, pulses.size)
        assertTrue(veinPulseLights(2_000L, routes, reduced = false) != pulses)
        assertEquals(emptyList(), veinPulseLights(1_000L, routes, reduced = true))
        assertTrue(veinPulseLights(0L, List(40) { routes.single() }, reduced = false).size <= MAX_VEIN_PULSES)
    }

    @Test
    fun aNameSitsWhereItsVeinEntersTheViewAndIsNeverUpsideDown() {
        // The view is x from -5 to 5 and y from -5 to 5; the route comes in from the right and runs left, downhill on the screen.
        val route = List(41) { SpatialPoint(20f - it, it * -.05f, 0f) }
        val screen = { p: SpatialPoint -> (p.x / 10f + .5f) to (.5f - p.y / 10f) }
        val place = assertNotNull(veinNamePlace(route, 1f, screen))
        assertTrue(place.x <= .86f && place.x > .6f)
        assertTrue(place.degrees > -90f && place.degrees <= 90f)
        assertTrue(place.degrees < 0f)
        assertNull(veinNamePlace(route, 1f) { null })
    }
}
