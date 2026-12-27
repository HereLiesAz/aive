package com.hereliesaz.geministrator

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import org.jetbrains.skia.EncodedImageFormat
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertTrue

/** On a desktop window what waits on the keeper has a column of its own: empty it draws nothing, and however full every answer can be reached. */
class WorldPromptDialogsTest {
    @Test
    fun theDialogColumnIsEmptyWhenNothingWaits() {
        val ground = Color(0xFF103B45)
        val png = ImageComposeScene(width = 440, height = 300, density = Density(1f)) {
            Box(Modifier.fillMaxSize().background(ground)) {
                WorldPromptDialogs(
                    liveWorkflow = null, plan = null, asks = null,
                    onQueenSuggestion = { _, _ -> }, onQueenTakeover = { _, _ -> },
                )
            }
        }.use { scene -> requireNotNull(scene.render(0L).encodeToData(EncodedImageFormat.PNG)).bytes }
        val image = ImageIO.read(png.inputStream())
        val background = image.getRGB(0, 0)
        assertTrue((0 until image.height).all { y -> (0 until image.width).all { x -> image.getRGB(x, y) == background } }, "nothing is drawn")
    }

    /** Regression: the column had no scroll, so in a short window the answers of the lower asks were clipped away. */
    @OptIn(ExperimentalTestApi::class)
    @Test
    fun theLastAsksAnswerCanBeScrolledToInAShortColumn() = runComposeUiTest {
        var answered = false
        val asks = WorldAsks(platform = List(6) { i ->
            PlatformAsk("ask$i", "Update $i", "A newer version is ready to install.", listOf(PlatformAskAction("Install") { if (i == 5) answered = true }))
        })
        setContent {
            LoadAzphaltFonts()
            Box(Modifier.size(width = 440.dp, height = 240.dp)) {
                WorldPromptDialogs(liveWorkflow = null, plan = null, asks = asks, onQueenSuggestion = { _, _ -> }, onQueenTakeover = { _, _ -> })
            }
        }
        onNodeWithTag("platform-ask-ask5-0").performScrollTo().assertIsDisplayed().performClick()
        waitForIdle()
        assertTrue(answered)
    }
}
