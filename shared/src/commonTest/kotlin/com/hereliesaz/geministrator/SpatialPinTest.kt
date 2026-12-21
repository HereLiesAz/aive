package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.memory.WebLayout
import com.hereliesaz.geministrator.memory.WebPoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpatialPinTest {
    private val layout = WebLayout(
        positions = mapOf("a" to WebPoint(0f, 0f), "b" to WebPoint(10f, 0f), "c" to WebPoint(0f, 10f)),
        radius = 100f,
    )

    @Test
    fun a_lone_note_holds_a_share_of_the_layouts_radius_around_it() {
        val (x, y, r) = pinCenterAndRadius(layout, listOf("b"))!!
        assertEquals(10f, x, .001f)
        assertEquals(0f, y)
        assertEquals(15f, r, .001f)
    }

    @Test
    fun a_cluster_is_held_whole_with_a_margin() {
        val (x, y, r) = pinCenterAndRadius(layout, listOf("a", "b"))!!
        assertEquals(5f, x, .001f)
        assertEquals(0f, y)
        assertEquals(15f, r, .001f)
        assertTrue(pinCenterAndRadius(WebLayout(layout.positions, 10f), listOf("a", "b"))!!.third > 5f)
    }

    @Test
    fun notes_that_are_not_placed_hold_nothing() {
        assertNull(pinCenterAndRadius(layout, listOf("zzz")))
        assertNull(pinCenterAndRadius(layout, emptyList()))
    }
}
