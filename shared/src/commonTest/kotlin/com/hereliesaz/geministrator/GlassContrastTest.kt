package com.hereliesaz.geministrator

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The one light glass keeps its text readable by the pair of tint and ink, not by darkening the panel: over the lightest and the darkest worlds the
 * world can show (and a spread between), the frost composited over the backdrop is light, and ink and dim text meet 4.5:1 against it.
 */
class GlassContrastTest {
    private val backdrops = listOf(
        "black" to Color.Black, "deep water" to Color(0xFF020B0C), "dark teal" to Color(0xFF061A1C), "mid teal" to Color(0xFF2C6E6A),
        "grey" to Color(0xFF808080), "yellow burst" to Color(0xFFF0B25D), "foam" to Color(0xFFCFE8E4), "white" to Color.White,
    )
    private val tints = listOf("sampled" to GlassTint, "flat" to GlassTintFlat)

    @Test
    fun inkAndDimClearFourPointFiveOverEveryBackdropUnderEveryTint() {
        for ((tintName, tint) in tints) for ((name, world) in backdrops) {
            val surface = tint.compositeOver(world)
            assertTrue(contrastRatio(GlassInk, surface) >= AZPHALT_MIN_TEXT_CONTRAST, "ink over $name, $tintName tint")
            assertTrue(contrastRatio(GlassDim, surface) >= AZPHALT_MIN_TEXT_CONTRAST, "dim over $name, $tintName tint")
        }
    }

    @Test
    fun theGlassIsLightWhateverIsBehindIt() {
        for ((tintName, tint) in tints) for ((name, world) in backdrops) {
            assertTrue(tint.compositeOver(world).luminance() > .4f, "the $tintName glass over $name must stay light")
        }
    }

    @Test
    fun theTintIsTranslucentSoTheWorldShowsThrough() {
        assertTrue(GlassTint.alpha < 1f && GlassTint.alpha >= .6f)
        assertTrue(GlassTintFlat.alpha < 1f && GlassTintFlat.alpha >= GlassTint.alpha)
        assertTrue(GlassTint.luminance() > .85f && GlassTintFlat.luminance() > .85f, "the tint itself is a light frost")
    }

    @Test
    fun theHairlineIsDarkInkAndShowsOnTheGlass() {
        assertTrue(GlassHairline.alpha in .3f..1f)
        assertTrue(contrastRatio(GlassHairline.copy(alpha = 1f), GlassTint.compositeOver(Color.White)) >= AZPHALT_MIN_LARGE_CONTRAST)
    }
}
