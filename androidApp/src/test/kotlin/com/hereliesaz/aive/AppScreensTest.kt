package com.hereliesaz.aive

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppScreensTest {
    @Test
    fun deepRemSeesWhetherAScreenIsAlive() {
        assertFalse(AppScreens.open)
        AppScreens.created()
        AppScreens.created()
        AppScreens.destroyed()
        assertTrue(AppScreens.open)
        AppScreens.destroyed()
        assertFalse(AppScreens.open)
    }
}
