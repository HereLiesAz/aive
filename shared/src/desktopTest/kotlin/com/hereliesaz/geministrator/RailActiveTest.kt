package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Regression: opening Settings from Colony left both rail items underlined. */
class RailActiveTest {
    @Test fun placeIsLitWhileSettingsIsShut() = assertTrue(railItemActive(HudPlace.Colony, HudPlace.Colony, settingsShown = false))
    @Test fun otherPlacesAreNotLit() = assertFalse(railItemActive(HudPlace.Colony, HudPlace.Memory, settingsShown = false))
    @Test fun settingsOpenUnlightsEveryPlace() = HudPlace.entries.forEach { assertFalse(railItemActive(HudPlace.Colony, it, settingsShown = true)) }
}
