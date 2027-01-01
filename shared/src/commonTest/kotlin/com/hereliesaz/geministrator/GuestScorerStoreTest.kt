package com.hereliesaz.geministrator

import com.russhwolf.settings.MapSettings
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GuestScorerStoreTest {
    @Test
    fun theGuestScorerIsOffUntilTurnedOnAndStaysAsSet() {
        val settings = MapSettings()
        assertFalse(GuestScorerStore(settings).enabled)
        GuestScorerStore(settings).set(true)
        assertTrue(GuestScorerStore(settings).enabled)
        GuestScorerStore(settings).set(false)
        assertFalse(GuestScorerStore(settings).enabled)
    }
}
