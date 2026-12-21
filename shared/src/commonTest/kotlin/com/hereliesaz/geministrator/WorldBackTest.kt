package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WorldBackTest {
    private fun pick(
        dockedDialog: Boolean = false, place: Boolean = false, settings: Boolean = false,
        queen: Boolean = false, creature: Boolean = false,
    ) = surfaceToClose(dockedDialog, place, settings, queen, creature)

    @Test fun withNothingOpenBackIsLeftToThePlatform() {
        assertNull(pick())
    }

    @Test fun eachSurfaceAloneIsTheOneToClose() {
        assertEquals(BackSurface.DockedDialog, pick(dockedDialog = true))
        assertEquals(BackSurface.Place, pick(place = true))
        assertEquals(BackSurface.Settings, pick(settings = true))
        assertEquals(BackSurface.Queen, pick(queen = true))
        assertEquals(BackSurface.Creature, pick(creature = true))
    }

    @Test fun aDialogIsClosedBeforeAnythingUnderIt() {
        assertEquals(BackSurface.DockedDialog, pick(dockedDialog = true, place = true, settings = true, queen = true, creature = true))
    }

    @Test fun thePlaceThenSettingsThenTheQueenThenTheCreatureGoInThatOrder() {
        assertEquals(BackSurface.Place, pick(place = true, settings = true, queen = true, creature = true))
        assertEquals(BackSurface.Settings, pick(settings = true, queen = true, creature = true))
        assertEquals(BackSurface.Queen, pick(queen = true, creature = true))
        assertEquals(BackSurface.Creature, pick(creature = true))
    }

    @Test fun pressingBackAgainWalksDownToNothing() {
        // The state a keeper left open, closed one press at a time: four presses, then the platform has Back.
        var open = mutableSetOf(BackSurface.Place, BackSurface.Queen, BackSurface.Creature)
        val closed = mutableListOf<BackSurface>()
        while (true) {
            val next = pick(
                place = BackSurface.Place in open, queen = BackSurface.Queen in open,
                creature = BackSurface.Creature in open,
            ) ?: break
            closed += next
            open = open.apply { remove(next) }
        }
        assertEquals(listOf(BackSurface.Place, BackSurface.Queen, BackSurface.Creature), closed)
    }
}
