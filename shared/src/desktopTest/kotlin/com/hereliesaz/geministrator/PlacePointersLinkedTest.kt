package com.hereliesaz.geministrator

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Sentences that pointed at a place in plain text stay retired: the screens that showed them are gone (the app is one
 * world, docs/Keepers-Room.md), and this fails if one of the pointers comes back. It does not check that any screen
 * offers a link.
 */
class PlacePointersLinkedTest {
    private fun strings(): String = File("src/commonMain/composeResources/values/strings.xml").readText()

    @Test
    fun retiredPointersStayOutOfProse() {
        val text = strings()
        listOf(
            "or set one up from any swarm",
            "Remove the package in the Store instead",
            "Link a source in the Keeper’s room",
            "Switch some on in the Roster",
            "Raise it on this creature’s Mind, in the hive",
            "Answer it on this creature’s Needs, in the hive",
        ).forEach { retired -> assertTrue(retired !in text, "\"$retired\" points at a place without a link") }
    }
}
