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
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertTrue

/** On a desktop window the dialogs have a column of their own; with nothing waiting and Settings shut it draws nothing over the world. */
class WorldPromptDialogsTest {
    @Test
    fun theDialogColumnIsEmptyWhenNothingWaitsAndSettingsIsShut() {
        val ground = Color(0xFF103B45)
        val png = ImageComposeScene(width = 440, height = 300, density = Density(1f)) {
            Box(Modifier.fillMaxSize().background(ground)) {
                WorldPromptDialogs(
                    liveWorkflow = null, plan = null, settings = null, settingsOpen = false, onSettingsOpen = {}, asks = null,
                    onQueenSuggestion = { _, _ -> }, onQueenTakeover = { _, _ -> },
                )
            }
        }.use { scene -> requireNotNull(scene.render(0L).encodeToData(EncodedImageFormat.PNG)).bytes }
        val image = ImageIO.read(png.inputStream())
        val background = image.getRGB(0, 0)
        assertTrue((0 until image.height).all { y -> (0 until image.width).all { x -> image.getRGB(x, y) == background } }, "nothing is drawn")
    }
}
