package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class CreatureBodyViewTest {
    @Test
    fun aBreedIsTheSameCreatureAsTheWorldSeedsFromItsKey() {
        val body = stableCreatureBody("feedback-listener")
        assertEquals(spatialSeed("breed:feedback-listener"), body.genome?.bodySeed)
        assertEquals("Creature", body.form)
        assertNotEquals(stableCreatureBody("architect").seed, body.seed)
    }

    @Test
    fun aBreedsMeshIsAWholeFiniteBodyAndStable() {
        val mesh = stableCreatureMesh("feedback-listener")
        assertTrue(mesh.size >= 3 * SPATIAL_VERTEX_FLOATS && mesh.size % (3 * SPATIAL_VERTEX_FLOATS) == 0)
        assertTrue(mesh.all { it.isFinite() })
        assertContentEquals(mesh, stableCreatureMesh("feedback-listener"))
    }
}
