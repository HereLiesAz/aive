package com.hereliesaz.geministrator

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/** The rail of places runs along the bottom edge on every layout. */
class HudRailTest {
    private fun shot(name: String, w: Int, h: Int, workspace: Boolean, settings: Boolean = true, settingsOpen: Boolean = false): ByteArray {
        val model = HudModel(
            place = HudPlace.Colony, crumb = "", labels = emptyList(), card = null, drag = HudDrag.Orbit, zoom = .5f, qualityLabel = "Balanced", anchor = null,
            places = listOf(HudPlace.Colony, HudPlace.Train, HudPlace.Work, HudPlace.Memory, HudPlace.Evolve),
        )
        return ImageComposeScene(width = w, height = h, density = Density(1f)) {
            LoadAzphaltFonts()
            androidx.compose.runtime.CompositionLocalProvider(
                LocalSourcesOpener provides (if (settings) ({}) else null), LocalSettingsOpen provides settingsOpen,
            ) {
                Box(Modifier.fillMaxSize().background(Color(0xFF103B45))) {
                    WorldHud(model, HudCommands({}, {}, {}, {}, {}, {}, {}), workspace)
                }
            }
        }.use { scene ->
            scene.render(0L); scene.render(100_000_000L)
            requireNotNull(scene.render(200_000_000L).encodeToData(EncodedImageFormat.PNG)).bytes
        }.also { bytes ->
            ScreenshotChecks.check(name, bytes, w, h)
            System.getenv("AIVE_SHOTS")?.let { File(it, "$name.png").apply { parentFile.mkdirs() }.writeBytes(bytes) }
        }
    }

    @Test
    fun theRailRunsAlongTheBottomOfTheDesktopWindow() = assertTrue(shot("hud-rail-desktop", 1100, 640, workspace = true).isNotEmpty())

    @Test
    fun theRailRunsAlongTheBottomOfAPhone() = assertTrue(shot("hud-rail-phone", 420, 800, workspace = false).isNotEmpty())

    @Test
    fun settingsIsAnItemOnTheRailAndLitWhileItIsOpen() {
        val shut = shot("hud-rail-settings-shut", 420, 800, workspace = false)
        val open = shot("hud-rail-settings-open", 420, 800, workspace = false, settingsOpen = true)
        val without = shot("hud-rail-no-settings", 420, 800, workspace = false, settings = false)
        assertTrue(!shut.contentEquals(without), "the rail holds one more item when the platform has settings")
        assertTrue(!shut.contentEquals(open), "the Settings item is lit while it is open")
    }
}
