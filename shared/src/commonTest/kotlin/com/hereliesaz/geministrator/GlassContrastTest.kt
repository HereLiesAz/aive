package com.hereliesaz.geministrator

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The one glass is translucent dark-tinted frost, and the cream text on it holds by the tint and the blur, not by an opaque panel: the tint is composited
 * (with the sheen at the top, the lightest it gets) over eight backdrops from black to white and ink and dim are measured against the result.
 *
 * What the numbers say. Sampled tint (20%): ink clears 4.5:1 over black, deep water, dark teal and mid teal (the blurred world's own range); dim clears it over
 * the three darkest. Over grey, a yellow burst, foam and white a 20% tint cannot hold 4.5:1 (ink 3.7, 2.1, 1.6, 1.3); making it do so would mean darkening the panel
 * to about 70% or more, which is the dark block the owner rejected, so those backdrops are not asserted; the text's own shadow (`readable`) carries them.
 * Flat tint (70%, where nothing is sampled): ink clears 4.5:1 over all eight, dim over the three darkest.
 */
class GlassContrastTest {
    private val backdrops = listOf(
        "black" to Color.Black, "deep water" to Color(0xFF020B0C), "dark teal" to Color(0xFF061A1C), "mid teal" to Color(0xFF2C6E6A),
        "grey" to Color(0xFF808080), "yellow burst" to Color(0xFFF0B25D), "foam" to Color(0xFFCFE8E4), "white" to Color.White,
    )

    private fun surface(tint: Color, world: Color): Color = FrostSheen.first().compositeOver(tint.compositeOver(world))

    private fun ratio(ink: Color, tint: Color, name: String) = contrastRatio(ink, surface(tint, backdrops.first { it.first == name }.second))

    @Test
    fun sampledGlassHoldsInkOverTheWorldsRangeAndDimOverTheDarkest() {
        for (name in listOf("black", "deep water", "dark teal", "mid teal")) assertTrue(ratio(HudInk, FrostTint, name) >= AZPHALT_MIN_TEXT_CONTRAST, "ink over $name")
        for (name in listOf("black", "deep water", "dark teal")) assertTrue(ratio(HudDim, FrostTint, name) >= AZPHALT_MIN_TEXT_CONTRAST, "dim over $name")
    }

    @Test
    fun flatGlassHoldsInkOverEveryBackdropAndDimOverTheDarkest() {
        for ((name, _) in backdrops) assertTrue(ratio(HudInk, FrostTintFlat, name) >= AZPHALT_MIN_TEXT_CONTRAST, "ink over $name")
        for (name in listOf("black", "deep water", "dark teal")) assertTrue(ratio(HudDim, FrostTintFlat, name) >= AZPHALT_MIN_TEXT_CONTRAST, "dim over $name")
    }

    @Test
    fun aMoodRingsWashLeavesInkAndDimReadableOnTheDarkest() {
        val washes = Mood.entries.map { it.wash } + EchoHue.copy(alpha = CHAT_WASH)
        for (mood in washes) for (name in listOf("black", "deep water", "dark teal")) {
            val washed = mood.compositeOver(surface(FrostTint, backdrops.first { it.first == name }.second))
            assertTrue(contrastRatio(HudInk, washed) >= AZPHALT_MIN_TEXT_CONTRAST, "ink over $name washed $mood")
            assertTrue(contrastRatio(HudDim, washed) >= AZPHALT_MIN_TEXT_CONTRAST, "dim over $name washed $mood")
        }
    }

    @Test
    fun theGlassStaysTranslucentAndDark() {
        // Translucent: the world shows through, in both cases. Never an opaque or near-opaque block.
        assertTrue(FrostTint.alpha in .1f..0.3f, "the sampled tint is a faint tint")
        assertTrue(FrostTintFlat.alpha < .8f && FrostTintFlat.alpha > FrostTint.alpha, "the flat tint is denser but the world still shows")
        // Cream ink on glass: the ink is the light one.
        assertTrue(contrastRatio(HudInk, Color.Black) > contrastRatio(HudInk, Color.White))
        assertTrue(HudLine.alpha in .1f..1f)
    }
}
