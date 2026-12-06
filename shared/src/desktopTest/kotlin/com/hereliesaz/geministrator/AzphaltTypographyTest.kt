package com.hereliesaz.geministrator

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Every word is Azrienoch: the Material type scale carries the bundled faces, so a `Text` that names no family is not sans-serif. */
class AzphaltTypographyTest {
    private fun Typography.slots() = mapOf(
        "displayLarge" to displayLarge, "displayMedium" to displayMedium, "displaySmall" to displaySmall,
        "headlineLarge" to headlineLarge, "headlineMedium" to headlineMedium, "headlineSmall" to headlineSmall,
        "titleLarge" to titleLarge, "titleMedium" to titleMedium, "titleSmall" to titleSmall,
        "bodyLarge" to bodyLarge, "bodyMedium" to bodyMedium, "bodySmall" to bodySmall,
        "labelLarge" to labelLarge, "labelMedium" to labelMedium, "labelSmall" to labelSmall,
    )

    @Test
    fun noSlotKeepsThePlatformFace() {
        val display = FontFamily.Serif
        val text = FontFamily.Monospace
        val slots = azphaltTypography(display, text).slots()
        assertEquals(15, slots.size)
        slots.forEach { (name, style) ->
            assertTrue(style.fontFamily == display || style.fontFamily == text, "$name keeps ${style.fontFamily}")
        }
        assertEquals(display, slots.getValue("headlineSmall").fontFamily)
        assertEquals(text, slots.getValue("titleLarge").fontFamily)
    }

    @Test
    fun theThemeHandsTheBundledFacesToUnstyledText() {
        var bodyFamily: FontFamily? = null
        var displayFamily: FontFamily? = null
        ImageComposeScene(width = 100, height = 100, density = Density(1f)) {
            LoadAzphaltFonts()
            MaterialTheme(typography = GeministratorTypography) {
                bodyFamily = MaterialTheme.typography.bodyLarge.fontFamily
                displayFamily = MaterialTheme.typography.displayLarge.fontFamily
            }
        }.use { scene ->
            scene.render(0L); scene.render(100_000_000L)
        }
        assertEquals(AzphaltFonts.text, bodyFamily)
        assertEquals(AzphaltFonts.display, displayFamily)
        assertNotEquals(FontFamily.SansSerif, bodyFamily, "the bundled face has not replaced the platform sans-serif")
        assertNotEquals(FontFamily.Default, bodyFamily)
    }
}
