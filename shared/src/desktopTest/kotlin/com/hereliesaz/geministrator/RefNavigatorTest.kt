package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Each kind of reference goes to its own destination, and one with nowhere wired does nothing and says so. */
class RefNavigatorTest {
    @Test
    fun eachKindGoesToItsDestination() {
        val went = mutableListOf<String>()
        val nav = RefNavigator().apply {
            creature = { went += "creature:$it" }
            note = { went += "note:$it" }
            place = { went += "place:$it" }
        }
        assertTrue(nav.go(Ref.Creature("c1")))
        assertTrue(nav.go(Ref.Note("n1")))
        assertTrue(nav.go(Ref.Place(HudPlace.Memory)))
        assertEquals(listOf("creature:c1", "note:n1", "place:Memory"), went)
    }

    @Test
    fun aReferenceWithNothingWiredDoesNothing() {
        val nav = RefNavigator().apply { creature = {} }
        assertFalse(nav.go(Ref.Note("n1")))
        assertFalse(nav.go(Ref.Place(HudPlace.Colony)))
    }

    @Test
    fun clickLabelsNameTheThing() {
        assertEquals("Show Scout", Ref.Creature("c").clickLabel("Scout"))
        assertEquals("Open Episode 1", Ref.Note("n").clickLabel("Episode 1"))
        assertEquals("Go to Colony", Ref.Place(HudPlace.Colony).clickLabel("Colony"))
    }
}
