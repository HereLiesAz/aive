package com.hereliesaz.geministrator

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertTrue

class HudRailWidthTest {
    @Test
    fun theRailIsCappedBelowADesktopWindowButStillFillsAPhoneOrSmallTablet() {
        // A phone is under 600dp wide: the cap must not bite there. A desktop window is over 1000dp: the cap must.
        assertTrue(HUD_RAIL_MAX_WIDTH >= 600.dp)
        assertTrue(HUD_RAIL_MAX_WIDTH < 1000.dp)
    }
}
