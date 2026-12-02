package com.hereliesaz.geministrator

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import com.hereliesaz.geministrator.tour.ExpectKind
import com.hereliesaz.geministrator.tour.LessonPayload
import com.hereliesaz.geministrator.tour.TourController
import com.hereliesaz.geministrator.tour.TourExpect
import com.hereliesaz.geministrator.tour.TourOverlayHost
import com.hereliesaz.geministrator.tour.TourPreparation
import com.hereliesaz.geministrator.tour.TourTargetId
import com.hereliesaz.geministrator.tour.tourTarget
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test

/** How the tour layer and its "preparing" pill look over the world's own colour (written out where AIVE_SHOTS names a folder). */
class TourLayerLookTest {
    @AfterTest
    fun reset() { TourController.stop(); TourController.preparation = TourPreparation.None }

    private fun shoot(name: String, prepare: () -> Unit) {
        val bytes = ImageComposeScene(width = 900, height = 560, density = Density(1f)) {
            LoadAzphaltFonts()
            Box(Modifier.fillMaxSize().background(Color(0xFF0E3A52))) {
                Box(Modifier.size(120.dp).background(Color(0xFF2A7A8C)).tourTarget(TourTargetId.PROMPTS))
                TourOverlayHost()
            }
        }.use { scene ->
            prepare()
            scene.render(0L)
            scene.render(100_000_000L)
            requireNotNull(scene.render(200_000_000L).encodeToData(EncodedImageFormat.PNG)).bytes
        }
        System.getenv("AIVE_SHOTS")?.let { File(it, "$name.png").apply { parentFile.mkdirs() }.writeBytes(bytes) }
    }

    @Test
    fun theLessonCard() = shoot("tour-card") {
        TourController.start(runKey = null, total = 3)
        TourController.addLesson(LessonPayload(
            target = "PROMPTS", sentence = "This is where the hive asks you things. Tap it to carry on.",
            expect = TourExpect(ExpectKind.Tapped, "PROMPTS"), explain = "It holds the plan and what waits on you.",
            ifMissed = "Look for the box near the bottom.", checkIn = "Are you with me so far?", anotherWay = "Try the bell.", smaller = listOf("x", "y"),
        ))
    }

    @Test
    fun thePreparingPill() = shoot("tour-preparing") { TourController.preparation = TourPreparation.Preparing }

    @Test
    fun theFailedPill() = shoot("tour-failed") { TourController.preparation = TourPreparation.Failed }
}
