package com.hereliesaz.geministrator

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HudLayoutRulesTest {
    @Test
    fun onAPhoneTheMemorySearchStartsBelowTheWholeHeader() {
        assertEquals(HUD_TOP_RESERVE, memorySearchTop(desktop = false))
        assertTrue(memorySearchTop(false) >= 104.dp)
        assertEquals(92.dp, memorySearchTop(desktop = true))
    }

    @Test
    fun aLongInstallErrorIsOneLineWithTheRestBehindDetails() {
        val raw = "Could not install Claude Code: the runtime npm was not found on this computer and the install script exited with status 127, so nothing was changed.\nstderr line 2\nstderr line 3"
        val line = oneLineOf(raw)
        assertTrue(line.hasMore)
        assertTrue(line.text.length <= 92)
        assertFalse(line.text.contains('\n'))
        assertTrue(line.text.endsWith("…"))
        assertEquals(OneLine("Not installed.", false), oneLineOf("Not installed."))
        assertEquals(OneLine("First.", true), oneLineOf("First.\nSecond."))
    }

    @Test
    fun theChatScrimKeepsTextAtLeastAaOverTheBrightestScene() {
        val white = relativeLuminance(1.0, 1.0, 1.0)
        val dark = relativeLuminance(4 / 255.0, 20 / 255.0, 22 / 255.0)
        for (alpha in listOf(CHAT_SCRIM_TOP_ALPHA, CHAT_SCRIM_BOTTOM_ALPHA)) {
            // The brightest possible scene is white; a yellow burst is darker, so it is covered too.
            assertTrue(scrimContrast(white, white, dark, alpha / 255.0) >= 4.5, "alpha $alpha")
        }
        // The old scrim was clear at the top, which is what made the text unreadable.
        assertTrue(scrimContrast(white, white, dark, 0.0) < 4.5)
    }
}
