package com.hereliesaz.geministrator

import com.hereliesaz.conveyance.h2g2.H2g2
import com.hereliesaz.conveyance.h2g2.menu.Pill
import com.hereliesaz.conveyance.h2g2.menu.PillMetrics
import com.russhwolf.settings.Settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.azrienoch_vf
import org.jetbrains.compose.resources.Font
import org.jetbrains.compose.resources.stringResource

/**
 * Marks text that changes while the screen is open (progress, status, errors) so screen readers
 * announce the new text without moving focus. Descendants are merged so a note or record reads as
 * one message.
 */
internal fun Modifier.azphaltLiveRegion(): Modifier =
    semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }

internal object Azphalt {
    // The palette is conveyance-h2g2's (HG2Gui's own values), not a second copy that can drift from it.
    val Ink = H2g2.ink
    val Yellow = H2g2.yellow
    val White = H2g2.white

    val hues: List<Color> = H2g2.hues

    val caps: List<Color> = H2g2.caps

    data class Ground(
        val name: String,
        val page: Color,
        val foldLight: Color,
        val foldDark: Color,
        val weight: Int = 1,
    )

    /** The library's grounds, in its order and weights, as aive's own [Ground] (which [currentGround] persists by name). */
    val grounds: List<Ground> = com.hereliesaz.conveyance.h2g2.grounds.map {
        Ground(it.name, it.page, it.foldLight, it.foldDark, it.weight)
    }

    private val settings = Settings()
    private const val GROUND_STORAGE_KEY = "aive.appearance.ground.v1"

    var currentGround: Ground by mutableStateOf(
        groundNamed(settings.getStringOrNull(GROUND_STORAGE_KEY)) ?: grounds.first(),
    )
        private set

    /** The ground called [name] (as saved, for example "Teal"), or null when there is none. */
    fun groundNamed(name: String?): Ground? = grounds.firstOrNull { it.name == name }

    /**
     * Makes the ground called [name] current and remembers it on this device. An unknown name
     * changes nothing and returns false.
     */
    fun setGround(name: String): Boolean {
        val ground = groundNamed(name) ?: return false
        currentGround = ground
        settings.putString(GROUND_STORAGE_KEY, ground.name)
        return true
    }

    /** Re-reads the saved ground, after something other than [setGround] wrote it (a setup import). */
    fun reloadGround() {
        groundNamed(settings.getStringOrNull(GROUND_STORAGE_KEY))?.let { currentGround = it }
    }

    fun hueIndex(seed: String): Int = seed.hashCode().mod(hues.size)
    fun hue(seed: String): Color = hues[hueIndex(seed)]
    fun cap(seed: String): Color = caps[hueIndex(seed)]
}

/** The app-wide Material scheme: every role derived from the current ground's page colour. */
internal val GeministratorColors
    get() = azphaltColorScheme(Azphalt.currentGround.page)

/**
 * The app's one face, bundled under composeResources/font (licence in THIRD_PARTY_NOTICES.md):
 * Azrienoch with its serif axis up, Black for [display] and the other weights for [text]. They start
 * as the platform sans-serif and become the bundled faces once [LoadAzphaltFonts] has run at the root
 * of a window; [azphaltTypography] and the HUD fonts read them on every access, so text recomposes
 * when they arrive.
 */
internal object AzphaltFonts {
    var display: FontFamily by mutableStateOf(FontFamily.SansSerif)
        private set
    var text: FontFamily by mutableStateOf(FontFamily.SansSerif)
        private set

    internal fun use(display: FontFamily, text: FontFamily) {
        if (this.display != display) this.display = display
        if (this.text != text) this.text = text
    }
}

/** One weight of Azrienoch with its serif axis (`SERF`, 0-100) turned all the way up: the keeper's face for every word in the app. */
@Composable
internal fun azrienoch(weight: FontWeight): androidx.compose.ui.text.font.Font =
    Font(
        Res.font.azrienoch_vf, weight,
        variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight), FontVariation.Setting("SERF", 100f)),
    )

/**
 * The Material type scale in the app's faces: [display] for the display and headline styles, [text] for the rest.
 * Without it every `Text` that names no family falls back to the platform sans-serif.
 */
internal fun azphaltTypography(display: FontFamily, text: FontFamily, base: Typography = Typography()): Typography = base.copy(
    displayLarge = base.displayLarge.copy(fontFamily = display),
    displayMedium = base.displayMedium.copy(fontFamily = display),
    displaySmall = base.displaySmall.copy(fontFamily = display),
    headlineLarge = base.headlineLarge.copy(fontFamily = display),
    headlineMedium = base.headlineMedium.copy(fontFamily = display),
    headlineSmall = base.headlineSmall.copy(fontFamily = display),
    titleLarge = base.titleLarge.copy(fontFamily = text),
    titleMedium = base.titleMedium.copy(fontFamily = text),
    titleSmall = base.titleSmall.copy(fontFamily = text),
    bodyLarge = base.bodyLarge.copy(fontFamily = text),
    bodyMedium = base.bodyMedium.copy(fontFamily = text),
    bodySmall = base.bodySmall.copy(fontFamily = text),
    labelLarge = base.labelLarge.copy(fontFamily = text),
    labelMedium = base.labelMedium.copy(fontFamily = text),
    labelSmall = base.labelSmall.copy(fontFamily = text),
)

/** The app-wide Material type scale, in whichever faces [AzphaltFonts] holds now. */
internal val GeministratorTypography
    get() = azphaltTypography(AzphaltFonts.display, AzphaltFonts.text)

/** Loads the bundled faces into [AzphaltFonts]. Call once near the root of each window. */
@Composable
internal fun LoadAzphaltFonts() {
    // Azrienoch is one variable font (wght 100-900; serif is all the way up, width and grade stay at their defaults), so each
    // weight the type scale names is an instance of the same file rather than a separate face.
    val display = FontFamily(azrienoch(FontWeight.Black))
    val text = FontFamily(
        azrienoch(FontWeight.Normal),
        azrienoch(FontWeight.Medium),
        azrienoch(FontWeight.SemiBold),
        azrienoch(FontWeight.Bold),
        azrienoch(FontWeight.ExtraBold),
        azrienoch(FontWeight.Black),
    )
    SideEffect { AzphaltFonts.use(display, text) }
}
