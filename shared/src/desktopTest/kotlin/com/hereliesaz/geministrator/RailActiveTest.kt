package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Regression: opening Settings from Swarm left both rail items underlined. */
class RailActiveTest {
    @Test fun placeIsLitWhileSettingsIsShut() = assertTrue(railItemActive(HudPlace.Swarm, HudPlace.Swarm, settingsShown = false))
    @Test fun otherPlacesAreNotLit() = assertFalse(railItemActive(HudPlace.Swarm, HudPlace.Memory, settingsShown = false))
    @Test fun settingsOpenUnlightsEveryPlace() = HudPlace.entries.forEach { assertFalse(railItemActive(HudPlace.Swarm, it, settingsShown = true)) }
}
